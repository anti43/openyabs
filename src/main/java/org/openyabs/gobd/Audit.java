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

import static org.openyabs.gobd.GobdUtil.csvCell;
import static org.openyabs.gobd.GobdUtil.fmtDate;
import static org.openyabs.gobd.GobdUtil.fmtDec;
import static org.openyabs.gobd.GobdUtil.str;

import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import mpv5.db.objects.Item;

/**
 * For the tax and financial audit: verification of archived documents,
 * SHA-256 hash chains and manifests, plus OECD SAF-T &amp; GoBD Z1-Z3 exports.
 */
final class Audit {

    private final Gobd g;

    Audit(Gobd g) {
        this.g = g;
    }

    /**
     * Checks the archived invoices and income, both hash chains, yearly SHA256SUMS
     * manifests, and the chain of the audit log. Version 2 locks are also checked
     * against the live database.
     *
     * @return "OK: ..." or "FEHLER: ..." / "ERROR: ..."
     */
    String checkArchive() throws IOException {
        Object[][] rows = g.q("SELECT document_id, document_number, archive_path, sha256_hash, prev_sha256_hash, hash_version, chain_seq,"
                + " finalized_at, finalized_by, artifact_format, file_sha256, cancels_document_id, record_data FROM gobd_document_lock"
                + " ORDER BY chain_seq ASC, finalized_at ASC, document_id ASC");
        Object[][] income = g.q("SELECT revenue_id, document_number, archive_path, file_sha256, chain_hash, prev_chain_hash, hash_version, chain_seq,"
                + " imported_at, imported_by, original_name, artifact_format, file_size, record_data FROM gobd_income_lock"
                + " ORDER BY chain_seq ASC, imported_at ASC, revenue_id ASC");
        List<String> errors = new ArrayList<String>();
        Map<Path, Map<String, String>> shaManifestCache = new HashMap<>();
        String expectedPrev = GobdUtil.GENESIS_HASH;
        int verified = 0;
        for (Object[] r : rows) {
            String docNum = str(r[1]);
            File archived = g.localArchived(str(r[2]));
            Path file = archived == null ? Paths.get(str(r[2])) : archived.toPath();
            String stored = str(r[3]);
            String storedPrev = str(r[4]);
            boolean v2 = GobdUtil.toInt(r[5], 1) >= 2;
            int before = errors.size();
            if (!storedPrev.equals(expectedPrev)) {
                errors.add(g.tr("audit.check.docChainBreak", docNum, expectedPrev, storedPrev));
            }
            expectedPrev = stored;
            if (!Files.exists(file)) {
                errors.add(g.tr("audit.check.docFileMissing", docNum, file));
                continue;
            }
            if (v2) {
                String record = str(r[12]);
                String storedFileSha = str(r[10]).trim();
                if (!GobdUtil.sha256(file).equalsIgnoreCase(storedFileSha)) {
                    errors.add(g.tr("audit.check.docFileTampered", docNum));
                }
                Path sums = file.getParent() == null ? null : file.getParent().resolve("SHA256SUMS");
                if (sums != null && Files.exists(sums)) {
                    Map<String, String> manifest = shaManifestCache.computeIfAbsent(sums, Audit::readShaSums);
                    String listedSha = manifest.get(file.getFileName().toString());
                    if (listedSha == null || !listedSha.equalsIgnoreCase(storedFileSha)) {
                        errors.add(g.tr("audit.check.shaSumsMismatch", sums.getFileName(), file.getFileName()));
                    }
                }
                if (!GobdUtil.recordHash(record, storedPrev).equalsIgnoreCase(stored)) {
                    errors.add(g.tr("audit.check.docHashMismatch", docNum));
                }
                String core = g.itemCoreInDb(GobdUtil.toLong(r[0], -1));
                String now = Gobd.documentRecord(r[6], r[0], r[1], r[7], r[8], r[9], r[10], r[11], core == null ? "<fehlt>" : core,
                        g.positionsCoreInDb(GobdUtil.toLong(r[0], -1)));
                if (!now.equals(record)) {
                    errors.add(g.tr("audit.check.docContentMismatch", docNum, diff(record, now)));
                }
            } else if (!GobdUtil.chained(Files.readAllBytes(file), storedPrev).equalsIgnoreCase(stored)) {
                errors.add(g.tr("audit.check.docFileTampered", docNum));
            }
            if (errors.size() == before) {
                verified++;
            }
        }
        String expectedIncomePrev = GobdUtil.GENESIS_HASH;
        int verifiedIncome = 0;
        for (Object[] r : income) {
            String num = str(r[1]);
            Path file = Paths.get(str(r[2]));
            String expectedSha = str(r[3]);
            String storedChain = str(r[4]);
            String storedPrev = str(r[5]);
            boolean v2 = GobdUtil.toInt(r[6], 1) >= 2;
            int before = errors.size();
            if (!storedPrev.equals(expectedIncomePrev)) {
                errors.add(g.tr("audit.check.incChainBreak", num, expectedIncomePrev, storedPrev));
            }
            expectedIncomePrev = storedChain;
            if (!Files.exists(file)) {
                errors.add(g.tr("audit.check.incFileMissing", num, file));
                continue;
            }
            if (!GobdUtil.sha256(file).equalsIgnoreCase(expectedSha)) {
                errors.add(g.tr("audit.check.incFileTampered", num));
            }
            if (v2) {
                String record = str(r[13]);
                if (!GobdUtil.recordHash(record, storedPrev).equalsIgnoreCase(storedChain)) {
                    errors.add(g.tr("audit.check.incHashMismatch", num));
                }
                Object[] db = g.row("SELECT cnumber, dateadded, accountsids, netvalue, taxpercentvalue, brutvalue, description FROM revenues WHERE ids = "
                        + GobdUtil.toLong(r[0], -1));
                String now = Gobd.incomeRecord(r[7], r[0], r[1], r[8], r[9], r[10], r[11], r[3], r[12], db == null ? "<fehlt>" : Gobd.moneyCoreOfRow(db));
                if (!now.equals(record)) {
                    errors.add(g.tr("audit.check.incContentMismatch", num, diff(record, now)));
                }
            } else if (!GobdUtil.chained(Files.readAllBytes(file), storedPrev).equalsIgnoreCase(storedChain)) {
                errors.add(g.tr("audit.check.incHashMismatch", num));
            }
            if (errors.size() == before) {
                verifiedIncome++;
            }
        }
        int[] audit = checkAuditLog(errors);
        int[] seals = g.inventory.check(errors);
        if (!errors.isEmpty()) {
            return g.tr("audit.check.failPrefix", String.join("\n- ", errors));
        }
        if (rows.length == 0 && income.length == 0) {
            return g.tr("audit.check.chainEmpty", audit[0]);
        }
        String legacy = audit[1] > 0 ? g.tr("audit.check.legacySuffix", audit[1]) : "";
        return g.tr("audit.check.ok", verified, verifiedIncome, audit[0], legacy, seals[0], seals[1]);
    }

    private static Map<String, String> readShaSums(Path sumsFile) {
        Map<String, String> map = new HashMap<>();
        try {
            for (String line : Files.readAllLines(sumsFile, StandardCharsets.UTF_8)) {
                String trimmed = line == null ? "" : line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                    continue;
                }
                int sp = trimmed.indexOf(' ');
                if (sp <= 0) {
                    sp = trimmed.indexOf('\t');
                }
                if (sp > 0) {
                    String hash = trimmed.substring(0, sp).trim().toLowerCase(Locale.ROOT);
                    String name = trimmed.substring(sp).trim();
                    if (!hash.isEmpty() && !name.isEmpty()) {
                        map.put(name, hash);
                    }
                }
            }
        } catch (IOException ignored) {
        }
        return map;
    }

    /**
     * Checks the hash chain of the audit log
     *
     * @param errors gets the problems
     * @return {chained entries, older entries without hash}
     */
    int[] checkAuditLog(List<String> errors) {
        Object[][] rows = g.q("SELECT " + AUDIT_COLUMNS + " FROM gobd_audit_log ORDER BY id ASC");
        AuditChain chain = new AuditChain(errors, g);
        for (Object[] a : rows) {
            chain.accept(a);
        }
        return new int[]{chain.chained, chain.legacy};
    }

    /**
     * The columns of the audit log in the order {@link AuditChain} reads them
     */
    static final String AUDIT_COLUMNS = "id, created_at, user_id, entity_type, entity_id, action, old_value, new_value, file_hash, details,"
            + " prev_hash, row_hash";

    /**
     * Checks the audit log entry by entry (in the order of the ids)
     */
    static final class AuditChain {

        final List<String> errors;
        final Gobd g;
        String expected = GobdUtil.GENESIS_HASH;
        boolean started = false;
        int chained = 0;
        int legacy = 0;

        AuditChain(List<String> errors) {
            this(errors, null);
        }

        AuditChain(List<String> errors, Gobd g) {
            this.errors = errors;
            this.g = g;
        }

        /**
         * @param a a row with {@link #AUDIT_COLUMNS}
         */
        void accept(Object[] a) {
            String hash = str(a[11]).trim();
            if (hash.isEmpty()) {
                if (started) {
                    errors.add(msg("audit.check.auditNoHash", a[0]));
                } else {
                    legacy++;
                }
                return;
            }
            started = true;
            String prev = str(a[10]).trim();
            if (!prev.equals(expected)) {
                errors.add(msg("audit.check.auditBroken", a[0]));
            }
            if (!GobdUtil.recordHash(record(a), prev).equals(hash)) {
                errors.add(msg("audit.check.auditTampered", a[0]));
            }
            expected = hash;
            chained++;
        }

        private String msg(String key, Object arg) {
            return g != null ? g.tr(key, arg) : GobdI18n.tr(null, key, arg);
        }

        static String record(Object[] a) {
            return Gobd.auditRecord(a[1], str(a[2]), str(a[3]), a[4], str(a[5]), (String) a[6], (String) a[7], (String) a[8], str(a[9]));
        }
    }

    /**
     * Writes the complete audit log (all years) as a UTF-8 text file that any
     * text editor opens: one entry per line (CSV with ;), with prev_hash and
     * row_hash and how they are computed, so the chain can be checked outside
     * YaBS too; at the end the result of the check and the end of the chain.
     * Read straight from the database (no limit of rows, little memory).
     *
     * @return the file (read only) in &lt;archive&gt;/audit-log/
     */
    synchronized Path exportAuditLogText() throws Exception {
        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
        Path dir = g.archiveRoot().resolve("audit-log");
        Files.createDirectories(dir);
        Path file = GobdUtil.uniquePath(dir, "GoBD_Audit_Log_" + ts, "txt");
        List<String> errors = new ArrayList<String>();
        AuditChain chain = new AuditChain(errors);
        int count = 0;
        try (java.io.BufferedWriter w = Files.newBufferedWriter(file, StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE_NEW)) {
            w.write(String.join(System.lineSeparator(),
                    "# OpenYaBS - GoBD-Audit-Log (vollstaendig, alle Jahre)",
                    "# Erstellt: " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")) + " von " + Gobd.currentUser(),
                    "# Quelle: Tabelle gobd_audit_log, sortiert nach id. Zeichensatz UTF-8, Trennzeichen ;",
                    "# Werte wie im gehashten Datensatz: Zeilenumbruch als \\n, Backslash als \\\\, kein Wert als <null>.",
                    "# Hash-Kette: row_hash = SHA256(Datensatz + \"\\n\" + prev_hash), erster prev_hash = 64 Nullen.",
                    "#   Datensatz = die Zeilen created_at=...\\nuser=...\\nentity_type=...\\nentity_id=...\\naction=...",
                    "#   \\nold=...\\nnew=...\\nfile_hash=...\\ndetails=... (Werte dieser Datei, ohne die Anfuehrungszeichen).",
                    "# Eintraege ohne row_hash sind aelter als die Hash-Kette.",
                    "#",
                    "id;created_at;user_id;entity_type;entity_id;action;old_value;new_value;file_hash;details;prev_hash;row_hash"));
            w.write(System.lineSeparator());
            java.sql.Connection c = Db.connection();
            synchronized (c) {
                try (java.sql.PreparedStatement ps = c.prepareStatement("SELECT " + AUDIT_COLUMNS + " FROM gobd_audit_log ORDER BY id ASC")) {
                    ps.setFetchSize(500);
                    try (java.sql.ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            Object[] a = new Object[12];
                            for (int i = 0; i < a.length; i++) {
                                a[i] = rs.getObject(i + 1);
                                if (a[i] instanceof java.sql.Clob) {
                                    java.sql.Clob clob = (java.sql.Clob) a[i];
                                    a[i] = clob.getSubString(1, (int) clob.length());
                                }
                            }
                            chain.accept(a);
                            w.write(auditLine(a));
                            w.write(System.lineSeparator());
                            count++;
                        }
                    }
                }
            }
            w.write(String.join(System.lineSeparator(),
                    "#",
                    "# Eintraege: " + count + " (" + chain.chained + " in der Hash-Kette, " + chain.legacy + " aeltere ohne Hash)",
                    "# Kettenende (letzter row_hash): " + (chain.started ? chain.expected : "-"),
                    errors.isEmpty() ? "# Pruefung der Kette: OK" : "# Pruefung der Kette: FEHLER"));
            w.write(System.lineSeparator());
            for (String e : errors) {
                w.write("#   - " + e);
                w.write(System.lineSeparator());
            }
        }
        GobdUtil.makeReadOnly(file);
        return file;
    }

    /**
     * @param a a row with {@link #AUDIT_COLUMNS}
     * @return the line of the text export
     */
    static String auditLine(Object[] a) {
        StringBuilder b = new StringBuilder();
        b.append(str(a[0]));
        for (int i = 1; i < a.length; i++) {
            Object v = a[i];
            String text;
            if (i == 1) {
                text = GobdUtil.fmtTimestamp(v);
            } else if (i == 6 || i == 7) {
                //as in the hashed record (Gobd.auditRecord)
                text = v == null ? "<null>" : str(v);
            } else if (i == 8) {
                text = v == null || str(v).trim().isEmpty() ? "<null>" : str(v).trim();
            } else if (i >= 10) {
                text = str(v).trim();
            } else {
                text = str(v);
            }
            b.append(';').append('"').append(GobdUtil.recordValue(text).replace("\"", "\"\"")).append('"');
        }
        return b.toString();
    }

    /**
     * @return the keys of the record lines that differ
     */
    static String diff(String expected, String actual) {
        List<String> keys = new ArrayList<String>();
        String[] a = expected.split("\n", -1);
        String[] b = actual.split("\n", -1);
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            String x = i < a.length ? a[i] : "";
            String y = i < b.length ? b[i] : "";
            if (!x.equals(y)) {
                String line = x.isEmpty() ? y : x;
                keys.add(line.contains("=") ? line.substring(0, line.indexOf('=')) : line);
            }
        }
        return keys.isEmpty() ? "-" : String.join(", ", keys);
    }

    /**
     * Checks the receipts of expenses and income against the database, the
     * hash chain of the receipts and the SHA256SUMS files
     *
     * @return "OK: ..." or "FEHLER: ..." / "ERROR: ..."
     */
    String checkReceipts() throws IOException {
        g.chainReceipts();
        Object[][] income = g.q("SELECT revenue_id, document_number, original_name, archive_path, file_size, file_sha256 FROM gobd_income_lock ORDER BY chain_seq ASC");
        List<String> errors = new ArrayList<String>();
        int[] expenses = checkReceipts(Gobd.Receipts.EXPENSE, errors);
        int[] revenues = checkReceipts(Gobd.Receipts.REVENUE, errors);
        if (expenses[0] == 0 && expenses[1] == 0 && revenues[0] == 0 && revenues[1] == 0 && income.length == 0 && errors.isEmpty()) {
            return g.tr("audit.check.receiptEmpty");
        }
        int verifiedIncome = 0;
        for (Object[] r : income) {
            String label = "Einnahme " + r[1] + " (#" + r[0];
            Path f = Paths.get(str(r[3]));
            String expected = str(r[5]);
            if (!Files.exists(f)) {
                errors.add(g.tr("audit.check.incFileMissing", r[1], f));
                continue;
            }
            if (!GobdUtil.sha256(f).equalsIgnoreCase(expected)) {
                errors.add(g.tr("audit.check.incFileTampered", r[1]));
                continue;
            }
            Path sums = f.getParent().resolve("SHA256SUMS");
            if (!Files.exists(sums) || !new String(Files.readAllBytes(sums), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT).contains(expected.toLowerCase(Locale.ROOT))) {
                errors.add(g.tr("audit.check.shaSumsMismatch", sums.getFileName(), r[2]));
                continue;
            }
            verifiedIncome++;
        }
        if (errors.isEmpty()) {
            return g.tr("audit.check.receiptOk", expenses[0], expenses[1], revenues[0], revenues[1], verifiedIncome);
        }
        return g.tr("audit.check.receiptFailPrefix", String.join("\n- ", errors));
    }

    /**
     * Checks the receipts of a kind (files, SHA256SUMS) and their hash chain
     * (links, records against the database, receipts removed from the
     * database)
     *
     * @param kind
     * @param errors gets the problems
     * @return {receipts verified, links in the chain}
     */
    int[] checkReceipts(Gobd.Receipts kind, List<String> errors) throws IOException {
        Object[][] receipts = g.rows("SELECT ids, " + kind.ownerColumn + ", originalname, archivepath, filesize, sha256 FROM " + kind.table + " ORDER BY ids ASC");
        Object[][] chain = g.q("SELECT id, " + kind.chainOwnerColumn + ", chain_seq, receipt_ref, original_name, archive_path, file_size, sha256, chain_hash,"
                + " prev_chain_hash, imported_at, imported_by, record_data FROM " + kind.chainTable + " ORDER BY chain_seq ASC");
        int verified = 0;
        Set<String> refs = new HashSet<String>();
        for (Object[] r : receipts) {
            refs.add(str(r[0]));
            String label = kind.receiptName + " #" + r[0] + " (" + r[2] + ", " + kind.bookingName + " #" + r[1] + ")";
            Path f = Paths.get(str(r[3]));
            String expected = str(r[5]).trim();
            if (!Files.exists(f)) {
                errors.add(label + ": File missing (" + f + ")");
                continue;
            }
            if (!GobdUtil.sha256(f).equalsIgnoreCase(expected)) {
                errors.add(label + ": SHA-256 mismatch");
                continue;
            }
            Path sums = f.getParent() == null ? null : f.getParent().resolve("SHA256SUMS");
            if (sums != null && Files.exists(sums)
                    && !new String(Files.readAllBytes(sums), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT).contains(expected.toLowerCase(Locale.ROOT))) {
                errors.add(label + ": SHA-256 missing in " + sums.getFileName());
                continue;
            }
            verified++;
        }
        //the chain: also finds receipts removed from the database
        String expectedPrev = GobdUtil.GENESIS_HASH;
        for (Object[] c : chain) {
            String label = kind.receiptName + " #" + c[3] + " (" + c[4] + ")";
            String prev = str(c[9]);
            if (!prev.equals(expectedPrev)) {
                errors.add(label + ": Chain break detected");
            }
            expectedPrev = str(c[8]);
            String record = str(c[12]);
            if (!GobdUtil.recordHash(record, prev).equalsIgnoreCase(str(c[8]))) {
                errors.add(label + ": Chain hash mismatch");
            }
            if (!refs.contains(str(c[3]))) {
                errors.add(label + ": Receipt removed from database (" + kind.table + ")");
            }
            Object[] booking = g.row("SELECT " + Gobd.MONEY_CORE_COLUMNS + " FROM " + kind.bookingTable + " WHERE ids = " + GobdUtil.toLong(c[1], -1));
            String now = Gobd.receiptRecord(kind, c[2], c[3], c[1], c[4], c[6], c[7], c[10], c[11],
                    booking == null ? "<fehlt>" : Gobd.moneyCoreOfRow(booking));
            if (!now.equals(record)) {
                errors.add(label + ": Database tampering detected: " + diff(record, now));
            }
        }
        return new int[]{verified, chain.length};
    }

    /**
     * @param year
     * @return index.xml of the GDPdU description standard for the year
     */
    static String indexXml(int year) {
        return GobdUtil.resource("index.xml").replace("@YEAR@", String.valueOf(year));
    }

    /**
     * @return gdpdu-01-09-2004.dtd
     */
    static String dtd() {
        return GobdUtil.resource("gdpdu-01-09-2004.dtd");
    }

    /**
     * Writes the full-year GoBD Z3 + OECD SAF-T auditor ZIP export.
     *
     * @param year Calendar year
     * @return Path to created ZIP archive
     */
    synchronized Path exportZ3(int year) throws IOException {
        return exportAuditArchive(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31));
    }

    /**
     * Writes the combined OECD SAF-T &amp; GoBD Z3 auditor ZIP archive for {@code [from, to]}
     * containing {@code saft.xml}, GDPdU {@code index.xml} + DTD + CSV tables, {@code hash_chains.csv},
     * archived PDF/A &amp; XML originals, technical documentation, and {@code SHA256SUMS.txt}.
     */
    synchronized Path exportAuditArchive(LocalDate from, LocalDate to) throws IOException {
        LocalDate start = from != null ? from : LocalDate.of(LocalDate.now().getYear(), 1, 1);
        LocalDate end = to != null ? to : LocalDate.of(start.getYear(), 12, 31);
        if (end.isBefore(start)) {
            LocalDate tmp = start;
            start = end;
            end = tmp;
        }
        added.clear();
        addedPaths.clear();
        Map<String, String> entryHashes = new LinkedHashMap<>();

        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
        boolean fullSingleYear = start.getYear() == end.getYear()
                && start.equals(LocalDate.of(start.getYear(), 1, 1))
                && end.equals(LocalDate.of(start.getYear(), 12, 31));
        int docYear = end.getYear();
        String fileBase = fullSingleYear
                ? "YaBS_GoBD_Z3_Export_" + docYear + "_" + ts + ".zip"
                : "YaBS_GoBD_SAFT_Export_" + start + "_" + end + "_" + ts + ".zip";
        Path zipPath = g.archiveRoot().resolve(fileBase);

        List<Object[]> locks = new ArrayList<Object[]>();
        for (Object[] r : g.rows("SELECT g.document_id, g.document_number, g.status, g.finalized_at, g.finalized_by, g.customer_snapshot,"
                + " g.positions_snapshot, g.archive_path, g.artifact_format, g.sha256_hash, g.prev_sha256_hash, g.cancels_document_id, i.dateadded,"
                + " i.datetodo, i.contactsids, (COALESCE(i.netvalue, 0) - COALESCE(i.discountvalue, 0)), COALESCE(i.taxvalue, 0),"
                + " (COALESCE(i.netvalue, 0) - COALESCE(i.discountvalue, 0) + COALESCE(i.taxvalue, 0)) FROM gobd_document_lock g"
                + " LEFT JOIN items i ON g.document_id = i.ids ORDER BY g.chain_seq ASC, g.finalized_at ASC")) {
            if (inRange(r[12] != null ? r[12] : r[3], start, end)) {
                locks.add(r);
            }
        }
        for (Object[] s : g.rows("SELECT s.entity_id, i.cnumber, s.record_hash, i.dateadded, i.datetodo, i.contactsids,"
                + " (COALESCE(i.netvalue, 0) - COALESCE(i.discountvalue, 0)), COALESCE(i.taxvalue, 0),"
                + " (COALESCE(i.netvalue, 0) - COALESCE(i.discountvalue, 0) + COALESCE(i.taxvalue, 0))"
                + " FROM gobd_seal_state s JOIN items i ON i.ids = s.entity_id WHERE s.entity_type = 'INVOICE' AND s.sealed_in IS NOT NULL"
                + " AND NOT EXISTS (SELECT 1 FROM gobd_document_lock l WHERE l.document_id = s.entity_id) ORDER BY s.entity_id ASC")) {
            if (inRange(s[3], start, end)) {
                locks.add(new Object[]{s[0], s[1], "BESTAND_VERSIEGELT", null, null, null, null, null, null, str(s[2]).trim(), null, null,
                    s[3], s[4], s[5], s[6], s[7], s[8]});
            }
        }
        Set<String> docIds = new HashSet<String>();
        for (Object[] r : locks) {
            docIds.add(str(r[0]));
        }

        try (OutputStream out = Files.newOutputStream(zipPath); ZipOutputStream zos = new ZipOutputStream(out)) {
            entry(zos, entryHashes, "index.xml", indexXml(docYear));
            entry(zos, entryHashes, "gdpdu-01-09-2004.dtd", dtd());
            entry(zos, entryHashes, "saft.xml", SaftExporter.buildSaftXml(g, start, end));

            StringBuilder docs = new StringBuilder("document_id;document_number;status;issue_date;delivery_date;contact_id;net_amount;tax_amount;"
                    + "gross_amount;artifact_format;sha256_hash;prev_sha256_hash;cancels_document_id;customer_snapshot\n");
            for (Object[] r : locks) {
                docs.append(r[0]).append(";").append(q(r[1])).append(";").append(q(r[2])).append(";").append(fmtDate(r[12])).append(";")
                        .append(fmtDate(r[13])).append(";").append(r[14] == null ? 0 : r[14]).append(";").append(fmtDec(r[15])).append(";")
                        .append(fmtDec(r[16])).append(";").append(fmtDec(r[17])).append(";").append(q(r[8])).append(";").append(q(r[9])).append(";")
                        .append(q(r[10])).append(";").append(q(r[11])).append(";").append(q(r[5])).append("\n");
            }
            entry(zos, entryHashes, "rechnungen.csv", docs.toString());

            StringBuilder pos = new StringBuilder("position_id;document_id;description;quantity;unit_price;tax_rate\n");
            List<String> ids = new ArrayList<String>();
            for (String id : docIds) {
                ids.add(String.valueOf(GobdUtil.toLong(id, -1)));
            }
            for (int off = 0; off < ids.size(); off += 500) {
                String in = String.join(", ", ids.subList(off, Math.min(ids.size(), off + 500)));
                for (Object[] p : g.rows("SELECT s.ids, s.itemsids, s.description, s.quantityvalue, s.externalvalue, s.taxpercentvalue FROM subitems s"
                        + " WHERE s.itemsids IN (" + in + ") ORDER BY s.itemsids ASC, s.ids ASC")) {
                    pos.append(p[0]).append(";").append(p[1]).append(";").append(q(p[2])).append(";").append(fmtDec(p[3])).append(";")
                            .append(fmtDec(p[4])).append(";").append(fmtDec(p[5])).append("\n");
                }
            }
            entry(zos, entryHashes, "rechnungspositionen.csv", pos.toString());

            StringBuilder cust = new StringBuilder("contact_id;customer_number;company;name;street;zip;city;country;tax_number\n");
            for (Object[] c : g.rows("SELECT ids, cnumber, company, cname, street, zip, city, country, taxnumber FROM contacts ORDER BY ids ASC")) {
                cust.append(c[0]);
                for (int i = 1; i <= 8; i++) {
                    cust.append(";").append(q(c[i]));
                }
                cust.append("\n");
            }
            entry(zos, entryHashes, "kunden.csv", cust.toString());

            StringBuilder audit = new StringBuilder("id;created_at;user_id;entity_type;entity_id;action;old_value;new_value;file_hash;details\n");
            for (Object[] a : g.rows("SELECT id, created_at, user_id, entity_type, entity_id, action, old_value, new_value, file_hash, details"
                    + " FROM gobd_audit_log ORDER BY id ASC")) {
                if (inRange(a[1], start, end)) {
                    audit.append(a[0]).append(";").append(q(a[1])).append(";").append(q(a[2])).append(";").append(q(a[3])).append(";")
                            .append(a[4]).append(";").append(q(a[5])).append(";").append(q(a[6])).append(";").append(q(a[7])).append(";")
                            .append(q(a[8])).append(";").append(q(a[9])).append("\n");
                }
            }
            entry(zos, entryHashes, "audit_log.csv", audit.toString());

            StringBuilder exp = new StringBuilder("expense_id;cnumber;description;date_added;date_paid;is_paid;account_id;net_amount;tax_percent;gross_amount\n");
            for (Object[] e : g.rows("SELECT ids, cnumber, description, dateadded, dateend, ispaid, accountsids, netvalue, taxpercentvalue, brutvalue"
                    + " FROM expenses ORDER BY ids ASC")) {
                if (inRange(e[3], start, end)) {
                    exp.append(e[0]).append(";").append(q(e[1])).append(";").append(q(e[2])).append(";").append(fmtDate(e[3])).append(";")
                            .append(fmtDate(e[4])).append(";").append(e[5] != null && e[5].toString().equals("1") ? "JA" : "NEIN").append(";")
                            .append(e[6] == null ? 0 : e[6]).append(";").append(fmtDec(e[7])).append(";").append(fmtDec(e[8])).append(";")
                            .append(fmtDec(e[9])).append("\n");
                }
            }
            entry(zos, entryHashes, "ausgaben.csv", exp.toString());

            List<Object[]> receipts = new ArrayList<Object[]>();
            StringBuilder rec = new StringBuilder("receipt_id;expense_id;original_name;file_size;sha256;mime_type;imported_at;imported_by\n");
            for (Object[] r : g.rows("SELECT ids, expensesids, originalname, archivepath, filesize, sha256, mimetype, imported_at, imported_by"
                    + " FROM expense_receipts ORDER BY ids ASC")) {
                if (inRange(r[7], start, end)) {
                    receipts.add(r);
                    rec.append(r[0]).append(";").append(r[1]).append(";").append(q(r[2])).append(";").append(r[4]).append(";")
                            .append(q(r[5])).append(";").append(q(r[6])).append(";").append(q(r[7])).append(";").append(q(r[8])).append("\n");
                }
            }
            entry(zos, entryHashes, "eingangsbelege.csv", rec.toString());

            List<Object[]> revenues = new ArrayList<Object[]>();
            StringBuilder rev = new StringBuilder("revenue_id;cnumber;description;date_added;date_paid;is_paid;account_id;net_amount;tax_percent;"
                    + "gross_amount;artifact_format;file_sha256;chain_hash;prev_chain_hash\n");
            for (Object[] r : g.rows("SELECT r.ids, r.cnumber, r.description, r.dateadded, r.dateend, r.status, r.accountsids, r.netvalue,"
                    + " r.taxpercentvalue, r.brutvalue, l.artifact_format, l.file_sha256, l.chain_hash, l.prev_chain_hash, l.archive_path"
                    + " FROM revenues r LEFT JOIN gobd_income_lock l ON r.ids = l.revenue_id ORDER BY r.ids ASC")) {
                if (inRange(r[3], start, end)) {
                    revenues.add(r);
                    boolean paid = r[5] != null && r[5].toString().equals(String.valueOf(Item.STATUS_PAID));
                    rev.append(r[0]).append(";").append(q(r[1])).append(";").append(q(r[2])).append(";").append(fmtDate(r[3])).append(";")
                            .append(fmtDate(r[4])).append(";").append(paid ? "JA" : "NEIN").append(";").append(r[6] == null ? 0 : r[6]).append(";")
                            .append(fmtDec(r[7])).append(";").append(fmtDec(r[8])).append(";").append(fmtDec(r[9])).append(";").append(q(r[10]))
                            .append(";").append(q(r[11])).append(";").append(q(r[12])).append(";").append(q(r[13])).append("\n");
                }
            }
            entry(zos, entryHashes, "einnahmen.csv", rev.toString());
            entry(zos, entryHashes, "hash_chains.csv", buildHashChainsCsv(start, end));

            for (Object[] r : locks) {
                file(zos, entryHashes, "belege/", r[7]);
            }
            for (Object[] r : receipts) {
                file(zos, entryHashes, "belege/eingangsbelege/", r[3]);
            }
            for (Object[] r : revenues) {
                file(zos, entryHashes, "belege/einnahmen/", r[14]);
            }
            for (Object[] r : g.rows("SELECT archivepath, imported_at FROM revenue_receipts ORDER BY ids ASC")) {
                if (inRange(r[1], start, end)) {
                    file(zos, entryHashes, "belege/einnahmen/", r[0]);
                }
            }
            entry(zos, entryHashes, "VERFAHRENSDOKUMENTATION_TECHNIK.txt", String.join("\n",
                    "=======================================================================",
                    "OpenYaBS - Technical Procedures & Compliance Documentation",
                    "=======================================================================",
                    "Audit period: " + start + " .. " + end,
                    "Export timestamp: " + ts,
                    "Jurisdiction / Retention policy: " + g.countryCode() + " (" + g.retentionYears() + " years, ISO 15489 / GoBD)",
                    "Cross-border EN 16931 enabled: " + g.euroEn16931CrossBorder() + " (Format: " + g.euroFormat().name() + ")",
                    "",
                    "Implemented Standards:",
                    "  - EN 16931 (CII / UBL electronic invoicing + cross-border pre-flight)",
                    "  - Factur-X / ZUGFeRD (ISO 19005-3 PDF/A-3 + CII XML)",
                    "  - XRechnung (EN 16931 CIUS & Peppol UBL 2.1)",
                    "  - GoBD (immutability, traceability, SHA-256 chaining, Z1-Z3 access)",
                    "  - ISO 15489 (records management & 5-10 year retention locks)",
                    "  - ISO 19005 (PDF/A archival)",
                    "  - OECD SAF-T 2.00 (saft.xml + hash_chains.csv + SHA256SUMS.txt)",
                    "",
                    "National caveats:",
                    "  National clearance portals (e.g. Italy SDI, France PPF/Chorus Pro) and",
                    "  national POS fiscal signing devices (e.g. Germany TSE, Austria RKSV)",
                    "  must be operated separately where legally required.",
                    "",
                    "Hash chain specification:",
                    "  chain_hash = SHA256(canonical_record || \"\\n\" || prev_hash)",
                    "  Archive checksum manifest for all entries: SHA256SUMS.txt"));

            StringBuilder sumsTxt = new StringBuilder();
            for (Map.Entry<String, String> eh : entryHashes.entrySet()) {
                sumsTxt.append(eh.getValue()).append("  ").append(eh.getKey()).append("\n");
            }
            entry(zos, null, "SHA256SUMS.txt", sumsTxt.toString());
        }
        return zipPath;
    }

    private String buildHashChainsCsv(LocalDate from, LocalDate to) {
        StringBuilder sb = new StringBuilder("chain_type;chain_seq;entity_id;reference;timestamp;file_sha256;chain_hash;prev_chain_hash;status\n");
        for (Object[] r : g.rows("SELECT g.chain_seq, g.document_id, g.document_number, g.finalized_at, g.file_sha256, g.sha256_hash,"
                + " g.prev_sha256_hash, g.status, i.dateadded FROM gobd_document_lock g LEFT JOIN items i ON g.document_id = i.ids"
                + " ORDER BY g.chain_seq ASC, g.document_id ASC")) {
            if (inRange(r[8] != null ? r[8] : r[3], from, to)) {
                sb.append("DOCUMENT_LOCK;").append(q(r[0])).append(";").append(q(r[1])).append(";").append(q(r[2])).append(";")
                        .append(q(GobdUtil.fmtTimestamp(r[3]))).append(";").append(q(r[4])).append(";").append(q(r[5])).append(";")
                        .append(q(r[6])).append(";").append(q(r[7])).append("\n");
            }
        }
        for (Object[] r : g.rows("SELECT chain_seq, revenue_id, document_number, imported_at, file_sha256, chain_hash, prev_chain_hash, status"
                + " FROM gobd_income_lock ORDER BY chain_seq ASC, revenue_id ASC")) {
            if (inRange(r[3], from, to)) {
                sb.append("INCOME_LOCK;").append(q(r[0])).append(";").append(q(r[1])).append(";").append(q(r[2])).append(";")
                        .append(q(GobdUtil.fmtTimestamp(r[3]))).append(";").append(q(r[4])).append(";").append(q(r[5])).append(";")
                        .append(q(r[6])).append(";").append(q(r[7])).append("\n");
            }
        }
        for (Object[] r : g.rows("SELECT chain_seq, expense_id, original_name, imported_at, sha256, chain_hash, prev_chain_hash"
                + " FROM gobd_receipt ORDER BY chain_seq ASC, id ASC")) {
            if (inRange(r[3], from, to)) {
                sb.append("EXPENSE_RECEIPT;").append(q(r[0])).append(";").append(q(r[1])).append(";").append(q(r[2])).append(";")
                        .append(q(GobdUtil.fmtTimestamp(r[3]))).append(";").append(q(r[4])).append(";").append(q(r[5])).append(";")
                        .append(q(r[6])).append(";CHAINED\n");
            }
        }
        for (Object[] r : g.rows("SELECT chain_seq, revenue_id, original_name, imported_at, sha256, chain_hash, prev_chain_hash"
                + " FROM gobd_revenue_receipt ORDER BY chain_seq ASC, id ASC")) {
            if (inRange(r[3], from, to)) {
                sb.append("REVENUE_RECEIPT;").append(q(r[0])).append(";").append(q(r[1])).append(";").append(q(r[2])).append(";")
                        .append(q(GobdUtil.fmtTimestamp(r[3]))).append(";").append(q(r[4])).append(";").append(q(r[5])).append(";")
                        .append(q(r[6])).append(";CHAINED\n");
            }
        }
        for (Object[] r : g.rows("SELECT id, entity_id, entity_type, created_at, file_hash, row_hash, prev_hash, action"
                + " FROM gobd_audit_log ORDER BY id ASC")) {
            if (inRange(r[3], from, to)) {
                sb.append("AUDIT_LOG;").append(q(r[0])).append(";").append(q(r[1])).append(";").append(q(r[2])).append(";")
                        .append(q(GobdUtil.fmtTimestamp(r[3]))).append(";").append(q(r[4])).append(";").append(q(r[5])).append(";")
                        .append(q(r[6])).append(";").append(q(r[7])).append("\n");
            }
        }
        return sb.toString();
    }

    private static boolean inRange(Object dateObj, LocalDate from, LocalDate to) {
        String d = fmtDate(dateObj);
        if (d.length() < 10) {
            return false;
        }
        try {
            LocalDate dt = LocalDate.parse(d.substring(0, 10));
            return !dt.isBefore(from) && !dt.isAfter(to);
        } catch (Exception ignored) {
            return false;
        }
    }

    private static String q(Object o) {
        return "\"" + csvCell(o) + "\"";
    }

    private static void entry(ZipOutputStream zos, Map<String, String> entryHashes, String name, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        zos.putNextEntry(new ZipEntry(name));
        zos.write(bytes);
        zos.closeEntry();
        if (entryHashes != null) {
            entryHashes.put(name, GobdUtil.sha256(bytes));
        }
    }

    private final Set<String> added = new HashSet<String>();
    private final Set<Path> addedPaths = new HashSet<Path>();

    private void file(ZipOutputStream zos, Map<String, String> entryHashes, String folder, Object path) throws IOException {
        if (path == null || path.toString().trim().isEmpty()) {
            return;
        }
        Path f = Paths.get(path.toString());
        if (!Files.isRegularFile(f) || !addedPaths.add(f.toAbsolutePath().normalize())) {
            return;
        }
        String parent = f.getParent() == null || f.getParent().getFileName() == null ? "" : f.getParent().getFileName() + "/";
        String fileName = f.getFileName().toString();
        String name = folder + parent + fileName;
        for (int i = 2; !added.add(name); i++) {
            int dot = fileName.lastIndexOf('.');
            name = folder + parent + (dot > 0 ? fileName.substring(0, dot) + "_" + i + fileName.substring(dot) : fileName + "_" + i);
        }
        byte[] bytes = Files.readAllBytes(f);
        zos.putNextEntry(new ZipEntry(name));
        zos.write(bytes);
        zos.closeEntry();
        if (entryHashes != null) {
            entryHashes.put(name, GobdUtil.sha256(bytes));
        }
    }
}
