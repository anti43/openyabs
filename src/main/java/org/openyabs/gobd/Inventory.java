/*
 This file is part of YaBS.

 YaBS is free software: you can redistribute it and/or modify
 it under the terms of the GNU General Public License as published by
 the Free Software Foundation, either version 3 of the License, or
 (at your option) any later version.

 YaBS is distributed in the hope that it will be useful,
 but WITHOUT ANY WARRANTY; without even the implied warranty of
 MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 GNU General Public License for more details.

 You should have received a copy of the GNU General Public License
 along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package org.openyabs.gobd;

import static org.openyabs.gobd.GobdUtil.str;
import static org.openyabs.gobd.GobdUtil.trunc;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Expense;
import mpv5.db.objects.Item;
import mpv5.db.objects.Revenue;
import mpv5.db.objects.SubItem;
import mpv5.logging.Log;

/**
 * The inventory seal (Bestandsversiegelung): the plugin may be started after
 * years without it, or stopped and started again. It does not claim
 * protection for the time it did not run; it documents what there was.
 * <ul>
 * <li>At every start the hash of every tax relevant record is computed
 * (invoices with positions, income, expenses, receipts, older audit entries
 * without hash, older locks) and compared with the last state known to the
 * plugin (gobd_seal_state).</li>
 * <li>Records the plugin did not know are sealed now (with this date).
 * Records changed or deleted without the plugin (plugin off, other
 * workstations without it, SQL) are logged in the audit chain and in
 * gobd_seal_item with the old and the new content: the original content
 * stays visible (GoBD Rz. 58).</li>
 * <li>While the plugin runs, it keeps the state with every save; a change of
 * a sealed record (one it did not see being made) is logged with the old
 * content.</li>
 * <li>Every seal is a link of a hash chain of its own (gobd_seal) and an
 * entry of the audit log, with the time without the plugin, the numbers and
 * a hash over the whole state.</li>
 * </ul>
 */
final class Inventory {

    static final String INVOICE = "INVOICE";
    static final String REVENUE = "REVENUE";
    static final String EXPENSE = "EXPENSE";
    static final String EXPENSE_RECEIPT = "EXPENSE_RECEIPT";
    static final String REVENUE_RECEIPT = "REVENUE_RECEIPT";
    static final String AUDIT = "AUDIT_LEGACY";
    static final String LOCK = "LOCK_V1";

    private final Gobd g;
    /**
     * Saves are followed (track) once the first seal of this start is
     * written; before, the records saved are remembered and followed after it
     */
    private volatile boolean ready = false;
    private final java.util.Set<String> pending = java.util.concurrent.ConcurrentHashMap.newKeySet();

    Inventory(Gobd g) {
        this.g = g;
    }

    /**
     * The plugin stops: no following of saves until the next seal
     */
    void stop() {
        ready = false;
        pending.clear();
    }

    /**
     * Seals at the start of the plugin, then follows the saves made
     * meanwhile
     *
     * @return the result
     */
    Result sealAtStart() throws Exception {
        try {
            return seal(null);
        } finally {
            ready = true;
            List<String> keys = new ArrayList<String>(pending);
            pending.clear();
            for (String k : keys) {
                track(k.substring(0, k.indexOf(':')), Long.parseLong(k.substring(k.indexOf(':') + 1)));
            }
        }
    }

    /**
     * Creates the tables
     */
    void initSchema() {
        String text = g.largeTextType();
        String idPk = g.identityPrimaryKey();
        g.createTable("gobd_seal", "CREATE TABLE gobd_seal (id " + idPk + ", chain_seq BIGINT NOT NULL,"
                + " sealed_at TIMESTAMP NOT NULL, sealed_by VARCHAR(100) NOT NULL, reason VARCHAR(30) NOT NULL, without_plugin_since TIMESTAMP,"
                + " records BIGINT NOT NULL, new_records BIGINT NOT NULL, changed_records BIGINT NOT NULL, deleted_records BIGINT NOT NULL,"
                + " state_hash CHAR(64) NOT NULL, record_data " + text + " NOT NULL, prev_hash CHAR(64) NOT NULL, seal_hash CHAR(64) NOT NULL)");
        g.createTable("gobd_seal_state", "CREATE TABLE gobd_seal_state (entity_type VARCHAR(30) NOT NULL, entity_id BIGINT NOT NULL,"
                + " record_hash CHAR(64) NOT NULL, core " + text + " NOT NULL, sealed_in BIGINT, updated_at TIMESTAMP NOT NULL,"
                + " PRIMARY KEY (entity_type, entity_id))");
        g.createTable("gobd_seal_item", "CREATE TABLE gobd_seal_item (id " + idPk + ", seal_seq BIGINT,"
                + " changed_at TIMESTAMP NOT NULL, changed_by VARCHAR(100) NOT NULL, entity_type VARCHAR(30) NOT NULL, entity_id BIGINT NOT NULL,"
                + " change_kind VARCHAR(30) NOT NULL, old_hash CHAR(64), new_hash CHAR(64), old_core " + text + ", new_core " + text + ")");
        try {
            g.createUniqueIndex("gobd_seal_seq", "gobd_seal", "chain_seq");
        } catch (Gobd.GobdException e) {
            Log.Debug(Inventory.class, e);
        }
    }

    // ---------------------------------------------------------------- the records
    /**
     * @return all tax relevant records now: "TYPE:id" -> core (sorted)
     */
    Map<String, String> current() {
        Map<String, String> now = new TreeMap<String, String>();
        Map<Long, StringBuilder> positions = new HashMap<Long, StringBuilder>();
        for (Object[] p : g.q("SELECT itemsids, description, quantityvalue, externalvalue, discount, taxpercentvalue FROM subitems"
                + " ORDER BY itemsids ASC, ids ASC")) {
            StringBuilder b = positions.computeIfAbsent(GobdUtil.toLong(p[0], -1), k -> new StringBuilder());
            if (b.length() > 0) {
                b.append(" ;; ");
            }
            b.append(Gobd.positionLine(p[1], p[2], p[3], p[4], p[5]));
        }
        for (Object[] r : g.q("SELECT ids, " + Gobd.ITEM_CORE_COLUMNS + " FROM items WHERE inttype IN (" + types() + ")")) {
            long id = GobdUtil.toLong(r[0], -1);
            StringBuilder pos = positions.get(id);
            now.put(key(INVOICE, id), invoiceCore(java.util.Arrays.copyOfRange(r, 1, r.length), pos == null ? "" : pos.toString()));
        }
        for (Object[] r : g.q("SELECT ids, " + Gobd.MONEY_CORE_COLUMNS + " FROM revenues")) {
            now.put(key(REVENUE, GobdUtil.toLong(r[0], -1)), Gobd.moneyCoreOfRow(java.util.Arrays.copyOfRange(r, 1, r.length)));
        }
        for (Object[] r : g.q("SELECT ids, " + Gobd.MONEY_CORE_COLUMNS + " FROM expenses")) {
            now.put(key(EXPENSE, GobdUtil.toLong(r[0], -1)), Gobd.moneyCoreOfRow(java.util.Arrays.copyOfRange(r, 1, r.length)));
        }
        for (Object[] r : g.q("SELECT ids, expensesids, originalname, filesize, sha256 FROM expense_receipts")) {
            now.put(key(EXPENSE_RECEIPT, GobdUtil.toLong(r[0], -1)), receiptCore(r));
        }
        for (Object[] r : g.q("SELECT ids, revenuesids, originalname, filesize, sha256 FROM revenue_receipts")) {
            now.put(key(REVENUE_RECEIPT, GobdUtil.toLong(r[0], -1)), receiptCore(r));
        }
        for (Object[] a : g.q("SELECT " + Audit.AUDIT_COLUMNS + " FROM gobd_audit_log WHERE row_hash IS NULL")) {
            now.put(key(AUDIT, GobdUtil.toLong(a[0], -1)), Audit.AuditChain.record(a));
        }
        for (Object[] r : g.q("SELECT " + LOCK_COLUMNS + " FROM gobd_document_lock WHERE hash_version IS NULL")) {
            now.put(key(LOCK, GobdUtil.toLong(r[0], -1)), lockCore(r));
        }
        return now;
    }

    /**
     * @return the core of one record now, null if it is not there (or not
     * tax relevant any more)
     */
    String coreOf(String type, long id) {
        switch (type) {
            case INVOICE: {
                Object[] r = g.q1("SELECT " + Gobd.ITEM_CORE_COLUMNS + " FROM items WHERE ids = ? AND inttype IN (" + types() + ")", id);
                if (r == null) {
                    return null;
                }
                List<String> pos = new ArrayList<String>();
                for (Object[] p : g.q("SELECT description, quantityvalue, externalvalue, discount, taxpercentvalue FROM subitems WHERE itemsids = ?"
                        + " ORDER BY ids ASC", id)) {
                    pos.add(Gobd.positionLine(p[0], p[1], p[2], p[3], p[4]));
                }
                return invoiceCore(r, String.join(" ;; ", pos));
            }
            case REVENUE:
            case EXPENSE: {
                Object[] r = g.q1("SELECT " + Gobd.MONEY_CORE_COLUMNS + " FROM " + (type.equals(REVENUE) ? "revenues" : "expenses") + " WHERE ids = ?", id);
                return r == null ? null : Gobd.moneyCoreOfRow(r);
            }
            case EXPENSE_RECEIPT:
            case REVENUE_RECEIPT: {
                Object[] r = g.q1(type.equals(EXPENSE_RECEIPT)
                        ? "SELECT ids, expensesids, originalname, filesize, sha256 FROM expense_receipts WHERE ids = ?"
                        : "SELECT ids, revenuesids, originalname, filesize, sha256 FROM revenue_receipts WHERE ids = ?", id);
                return r == null ? null : receiptCore(r);
            }
            case AUDIT: {
                Object[] a = g.q1("SELECT " + Audit.AUDIT_COLUMNS + " FROM gobd_audit_log WHERE id = ? AND row_hash IS NULL", id);
                return a == null ? null : Audit.AuditChain.record(a);
            }
            case LOCK: {
                Object[] r = g.q1("SELECT " + LOCK_COLUMNS + " FROM gobd_document_lock WHERE document_id = ? AND hash_version IS NULL", id);
                return r == null ? null : lockCore(r);
            }
            default:
                return null;
        }
    }

    /**
     * The columns of older locks (hash chain version 1: only the file is
     * hashed); not chain_seq (renumbered once) and not status (cancelled by
     * the plugin)
     */
    static final String LOCK_COLUMNS = "document_id, document_number, finalized_at, finalized_by, customer_snapshot, positions_snapshot,"
            + " archive_path, artifact_format, sha256_hash, prev_sha256_hash, cancels_document_id";

    static String invoiceCore(Object[] itemCoreRow, String positions) {
        return GobdUtil.record("core", Gobd.itemCoreOfRow(itemCoreRow), "positions", positions);
    }

    static String receiptCore(Object[] r) {
        return GobdUtil.record("owner", r[1], "original_name", r[2], "file_size", r[3], "file_sha256", str(r[4]).trim().toLowerCase());
    }

    static String lockCore(Object[] r) {
        return GobdUtil.record("number", r[1], "finalized_at", GobdUtil.fmtTimestamp(r[2]), "finalized_by", r[3], "customer", r[4],
                "positions", r[5], "archive_path", r[6], "format", r[7], "sha256_hash", str(r[8]).trim(), "prev_sha256_hash", str(r[9]).trim(),
                "cancels", r[10]);
    }

    static String key(String type, long id) {
        return type + ":" + id;
    }

    private static String types() {
        return Gobd.ITEM_TYPES.stream().map(String::valueOf).collect(Collectors.joining(", "));
    }

    static String hash(String core) {
        return GobdUtil.sha256(core.getBytes(StandardCharsets.UTF_8));
    }

    // ---------------------------------------------------------------- the seal
    /**
     * The result of a seal
     */
    static final class Result {

        final Gobd owner;
        long seq;
        long records;
        int added;
        List<String> changed = new ArrayList<String>();
        List<String> deleted = new ArrayList<String>();
        String reason;
        Timestamp withoutPluginSince;
        String sealHash;

        Result(Gobd owner) {
            this.owner = owner;
        }

        String message() {
            if (changed.isEmpty() && deleted.isEmpty()) {
                return owner != null
                        ? owner.tr("inventory.seal.ok", seq, reason, records, added)
                        : GobdI18n.tr(null, "inventory.seal.ok", seq, reason, records, added);
            }
            StringBuilder b = new StringBuilder(owner != null
                    ? owner.tr("inventory.seal.suspicious", seq, reason, changed.size(), deleted.size())
                    : GobdI18n.tr(null, "inventory.seal.suspicious", seq, reason, changed.size(), deleted.size()));
            if (withoutPluginSince != null) {
                b.append(" (").append(GobdUtil.fmtTimestamp(withoutPluginSince)).append(")");
            }
            List<String> all = new ArrayList<String>(changed);
            all.addAll(deleted);
            b.append("\n- ").append(String.join("\n- ", all.subList(0, Math.min(all.size(), 20))));
            if (all.size() > 20) {
                b.append("\n- ").append(owner != null
                        ? owner.tr("inventory.seal.more", all.size() - 20)
                        : GobdI18n.tr(null, "inventory.seal.more", all.size() - 20));
            }
            return b.toString();
        }

        boolean suspicious() {
            return !changed.isEmpty() || !deleted.isEmpty();
        }
    }

    /**
     * Seals the inventory: compares all records with the known state (in the
     * calling thread), then writes the differences, the new state and the
     * seal in one transaction (on the Swing thread, where every difference
     * is read again: a save in between is no difference)
     *
     * @param reason FIRST_ACTIVATION, START, MANUAL
     * @return the result
     */
    synchronized Result seal(String manualReason) throws Exception {
        Map<String, String> now = current();
        Map<String, String> known = new HashMap<String, String>();
        for (Object[] r : g.q("SELECT entity_type, entity_id, record_hash FROM gobd_seal_state")) {
            known.put(key(str(r[0]), GobdUtil.toLong(r[1], -1)), str(r[2]).trim());
        }
        List<String> differing = new ArrayList<String>();
        for (Map.Entry<String, String> e : now.entrySet()) {
            if (!hash(e.getValue()).equals(known.get(e.getKey()))) {
                differing.add(e.getKey());
            }
        }
        for (String k : known.keySet()) {
            if (!now.containsKey(k)) {
                differing.add(k);
            }
        }
        boolean first = known.isEmpty() && g.q1("SELECT id FROM gobd_seal" + g.limitOne()) == null;
        final String reason = manualReason != null ? manualReason : first ? "FIRST_ACTIVATION" : "START";
        final Timestamp since = first ? null : withoutPluginSince();
        final String user = trunc(Gobd.currentUser(), 100);
        final Timestamp at = Gobd.nowSeconds();
        return Gobd.addLink(c -> {
            Result res = new Result(g);
            res.reason = reason;
            res.withoutPluginSince = since;
            Object[] end = Gobd.chainEnd(c, "gobd_seal", "seal_hash");
            long seq = (Long) end[0];
            res.seq = seq;
            for (String k : differing) {
                String type = k.substring(0, k.indexOf(':'));
                long id = Long.parseLong(k.substring(k.indexOf(':') + 1));
                //at the start (saves are not followed yet, they are replayed after) the computed state
                //is still valid; while the plugin runs (manual seal) a save may have come in between
                String core = ready ? coreOf(type, id) : now.get(k);
                Object[] st = Db.first(c, "SELECT record_hash, core FROM gobd_seal_state WHERE entity_type = ? AND entity_id = ?", type, id);
                String oldHash = st == null ? null : str(st[0]).trim();
                String newHash = core == null ? null : hash(core);
                if (oldHash == null && newHash == null || oldHash != null && oldHash.equals(newHash)) {
                    continue;
                }
                if (oldHash == null) {
                    //not known to the plugin: sealed now
                    Db.update(c, "INSERT INTO gobd_seal_state (entity_type, entity_id, record_hash, core, sealed_in, updated_at) VALUES (?, ?, ?, ?, ?, ?)",
                            type, id, newHash, core, seq, at);
                    res.added++;
                } else if (newHash == null) {
                    Db.update(c, "DELETE FROM gobd_seal_state WHERE entity_type = ? AND entity_id = ?", type, id);
                    history(c, seq, at, user, type, id, "DELETED_WITHOUT_PLUGIN", oldHash, null, str(st[1]), null);
                    Gobd.logAudit(c, type, id, "DELETED_WITHOUT_PLUGIN", trunc(str(st[1]), 2000), null, oldHash,
                            "Ohne das GoBD-Plugin geloescht (festgestellt bei Versiegelung #" + seq + ").");
                    res.deleted.add(g.tr("inventory.seal.deletedWithoutPlugin", type, id));
                } else {
                    Db.update(c, "UPDATE gobd_seal_state SET record_hash = ?, core = ?, updated_at = ?, sealed_in = COALESCE(sealed_in, ?)"
                            + " WHERE entity_type = ? AND entity_id = ?", newHash, core, at, seq, type, id);
                    history(c, seq, at, user, type, id, "CHANGED_WITHOUT_PLUGIN", oldHash, newHash, str(st[1]), core);
                    Gobd.logAudit(c, type, id, "CHANGED_WITHOUT_PLUGIN", trunc(str(st[1]), 2000), trunc(core, 2000), newHash,
                            "Ohne das GoBD-Plugin geaendert (festgestellt bei Versiegelung #" + seq + "); alter Inhalt in gobd_seal_item.");
                    res.changed.add(g.tr("inventory.seal.changedWithoutPlugin", type, id, Audit.diff(str(st[1]), core)));
                }
            }
            //a hash over the whole state
            MessageDigest d = MessageDigest.getInstance("SHA-256");
            long n = 0;
            for (Object[] r : Db.query(c, "SELECT entity_type, entity_id, record_hash FROM gobd_seal_state ORDER BY entity_type ASC, entity_id ASC")) {
                d.update((str(r[0]) + ":" + r[1] + "=" + str(r[2]).trim() + "\n").getBytes(StandardCharsets.UTF_8));
                n++;
            }
            res.records = n;
            String stateHash = java.util.HexFormat.of().formatHex(d.digest());
            String prev = (String) end[1];
            String record = sealRecord(seq, at, user, reason, since, n, res.added, res.changed.size(), res.deleted.size(), stateHash);
            String h = GobdUtil.recordHash(record, prev);
            Db.update(c, "INSERT INTO gobd_seal (chain_seq, sealed_at, sealed_by, reason, without_plugin_since, records, new_records, changed_records,"
                    + " deleted_records, state_hash, record_data, prev_hash, seal_hash) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    seq, at, user, reason, since, n, (long) res.added, (long) res.changed.size(), (long) res.deleted.size(), stateHash, record, prev, h);
            Gobd.logAudit(c, "SEAL", seq, "INVENTORY_SEALED", null, "records=" + n + " | new=" + res.added + " | changed=" + res.changed.size()
                    + " | deleted=" + res.deleted.size() + " | state=" + stateHash, h,
                    "Bestandsversiegelung #" + seq + " (" + reason + ")" + (since == null ? ""
                    : res.added == 0 && res.changed.isEmpty() && res.deleted.isEmpty()
                    ? ": Keine Aenderung seit dem letzten Beenden gefunden."
                    : ", ohne Plugin seit " + GobdUtil.fmtTimestamp(since)));
            res.sealHash = h;
            return res;
        });
    }

    /**
     * The record of a seal that is hashed
     */
    static String sealRecord(Object seq, Object at, Object by, Object reason, Object since, Object records, Object added, Object changed,
            Object deleted, Object stateHash) {
        return GobdUtil.record("v", 1, "seq", seq, "sealed_at", GobdUtil.fmtTimestamp(at), "sealed_by", by, "reason", reason,
                "without_plugin_since", since == null ? "" : GobdUtil.fmtTimestamp(since), "records", records, "new", added, "changed", changed,
                "deleted", deleted, "state_hash", stateHash);
    }

    /**
     * @return since when the plugin did not run: its last stop after the
     * last seal, else the last entry of the audit log before this start (a
     * crash), null if none
     */
    Timestamp withoutPluginSince() {
        String limit = g.limitOne();
        Object[] seal = g.q1("SELECT sealed_at FROM gobd_seal ORDER BY chain_seq DESC" + limit);
        Object[] stop = g.q1("SELECT created_at FROM gobd_audit_log WHERE action = 'PLUGIN_STOPPED' ORDER BY id DESC" + limit);
        if (stop != null && (seal == null || ((Timestamp) stop[0]).after((Timestamp) seal[0]))) {
            return (Timestamp) stop[0];
        }
        //the last entry before this start (PLUGIN_STARTED is written before the seal)
        Object[] started = g.q1("SELECT id FROM gobd_audit_log WHERE action = 'PLUGIN_STARTED' ORDER BY id DESC" + limit);
        Object[] last = started == null
                ? g.q1("SELECT created_at FROM gobd_audit_log ORDER BY id DESC" + limit)
                : g.q1("SELECT created_at FROM gobd_audit_log WHERE id < ? ORDER BY id DESC" + limit, started[0]);
        return last == null ? null : (Timestamp) last[0];
    }

    private static void history(Connection c, Long seq, Timestamp at, String user, String type, long id, String kind, String oldHash,
            String newHash, String oldCore, String newCore) throws SQLException {
        Db.update(c, "INSERT INTO gobd_seal_item (seal_seq, changed_at, changed_by, entity_type, entity_id, change_kind, old_hash, new_hash, old_core,"
                + " new_core) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", seq, at, user, type, id, kind, oldHash, newHash, oldCore, newCore);
    }

    // ---------------------------------------------------------------- while the plugin runs
    /**
     * After a save or delete: the state follows. A change of a sealed record
     * (one the plugin did not see being made) is logged with the old content.
     *
     * @param obj the saved / deleted record
     */
    void track(DatabaseObject obj) {
        String type = null;
        long id = obj.__getIDS();
        if (obj instanceof Item && Gobd.isGobdItemType(((Item) obj).__getInttype())) {
            type = INVOICE;
        } else if (obj instanceof SubItem && ((SubItem) obj).__getItemsids() > 0) {
            type = INVOICE;
            id = ((SubItem) obj).__getItemsids();
        } else if (obj instanceof Revenue) {
            type = REVENUE;
        } else if (obj instanceof Expense) {
            type = EXPENSE;
        }
        if (type == null || id <= 0) {
            return;
        }
        track(type, id);
    }

    /**
     * @see #track(DatabaseObject)
     */
    void track(String type, long id) {
        if (!ready) {
            pending.add(key(type, id));
            return;
        }
        try {
            String core = coreOf(type, id);
            Db.tx(c -> {
                Object[] st = Db.first(c, "SELECT record_hash, core, sealed_in FROM gobd_seal_state WHERE entity_type = ? AND entity_id = ?", type, id);
                Timestamp at = Gobd.nowSeconds();
                String user = trunc(Gobd.currentUser(), 100);
                if (st == null) {
                    if (core != null) {
                        //created with the plugin: its own rules (finalizing) apply
                        Db.update(c, "INSERT INTO gobd_seal_state (entity_type, entity_id, record_hash, core, sealed_in, updated_at) VALUES (?, ?, ?, ?, NULL, ?)",
                                type, id, hash(core), core, at);
                    }
                    return null;
                }
                String oldHash = str(st[0]).trim();
                boolean sealed = st[2] != null;
                if (core == null) {
                    Db.update(c, "DELETE FROM gobd_seal_state WHERE entity_type = ? AND entity_id = ?", type, id);
                    if (sealed) {
                        history(c, null, at, user, type, id, "SEALED_RECORD_DELETED", oldHash, null, str(st[1]), null);
                        Gobd.logAudit(c, type, id, "SEALED_RECORD_DELETED", trunc(str(st[1]), 2000), null, oldHash,
                                "Versiegelter Bestandsdatensatz geloescht; alter Inhalt in gobd_seal_item.");
                    }
                    return null;
                }
                String newHash = hash(core);
                if (!newHash.equals(oldHash)) {
                    Db.update(c, "UPDATE gobd_seal_state SET record_hash = ?, core = ?, updated_at = ? WHERE entity_type = ? AND entity_id = ?",
                            newHash, core, at, type, id);
                    if (sealed) {
                        history(c, null, at, user, type, id, "SEALED_RECORD_CHANGED", oldHash, newHash, str(st[1]), core);
                        Gobd.logAudit(c, type, id, "SEALED_RECORD_CHANGED", trunc(str(st[1]), 2000), trunc(core, 2000), newHash,
                                "Versiegelter Bestandsdatensatz geaendert: " + Audit.diff(str(st[1]), core) + "; alter Inhalt in gobd_seal_item.");
                    }
                }
                return null;
            });
        } catch (Exception e) {
            //found again at the next seal (as a change without the plugin)
            Log.Debug(Inventory.class, e);
        }
    }

    // ---------------------------------------------------------------- the check
    /**
     * Checks the chain of the seals and compares the records with the known
     * state (a difference now: a change outside the plugin since the last
     * seal or save)
     *
     * @param errors gets the problems
     * @return {seals, records}
     */
    int[] check(List<String> errors) {
        String expected = GobdUtil.GENESIS_HASH;
        Object[][] seals = g.q("SELECT chain_seq, sealed_at, sealed_by, reason, without_plugin_since, records, new_records, changed_records,"
                + " deleted_records, state_hash, record_data, prev_hash, seal_hash FROM gobd_seal ORDER BY chain_seq ASC");
        for (Object[] s : seals) {
            String prev = str(s[11]).trim();
            if (!prev.equals(expected)) {
                errors.add("Kettenbruch vor Bestandsversiegelung #" + s[0] + "!");
            }
            String record = sealRecord(s[0], s[1], s[2], s[3], s[4], s[5], s[6], s[7], s[8], str(s[9]).trim());
            if (!record.equals(str(s[10])) || !GobdUtil.recordHash(record, prev).equals(str(s[12]).trim())) {
                errors.add("Bestandsversiegelung #" + s[0] + " wurde veraendert!");
            }
            expected = str(s[12]).trim();
        }
        Map<String, String> now = current();
        Map<String, String> known = new LinkedHashMap<String, String>();
        for (Object[] r : g.q("SELECT entity_type, entity_id, record_hash FROM gobd_seal_state ORDER BY entity_type, entity_id")) {
            known.put(key(str(r[0]), GobdUtil.toLong(r[1], -1)), str(r[2]).trim());
        }
        if (seals.length > 0) {
            for (Map.Entry<String, String> e : known.entrySet()) {
                String core = now.get(e.getKey());
                if (core == null) {
                    errors.add("Bestand: " + e.getKey() + " wurde ausserhalb des Plugins geloescht (seit der letzten Versiegelung)!");
                } else if (!hash(core).equals(e.getValue())) {
                    errors.add("Bestand: " + e.getKey() + " wurde ausserhalb des Plugins geaendert (seit der letzten Versiegelung)!");
                }
            }
        }
        return new int[]{seals.length, known.size()};
    }
}
