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
package org.openyabs.datev;

import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import mpv5.db.common.DatabaseConnection;
import mpv5.globals.GlobalSettings;
import mpv5.logging.Log;
import org.openyabs.datev.DatevFormat.BookingLine;

/**
 * Export log of the DATEV exports, so that a second import of the same data
 * into DATEV is flagged before saving:
 * <ul>
 * <li>Buchungsstapel (EXTF): one record per booking line ({@code Buchungs GUID},
 * else {@code Belegfeld 1 + Belegdatum + Umsatz + Gegenkonto}).</li>
 * <li>Belegpaket (ZIP, XML-Schnittstelle online): one record per document
 * (number, type and invoice date) with what DATEV got (gross amount, pay date,
 * cancelled), so a document exported again is told apart from one that
 * changed since (paid in the meantime, corrected).</li>
 * </ul>
 * The two logs are separate: a document is in a package and, booked, in a
 * batch, and that is no duplicate. The records are kept in the table
 * {@code datev_exportlog} of the database (the global settings take only
 * 250 characters per value), without a database in memory. Each export
 * (time, file, period, count, SHA-256) is kept in the global settings.
 */
public final class DatevExportLog {

    private static final String K_STAPEL_PREFIX = DatevConfig.PREFIX + "exportprotokoll.stapel.";
    private static final String K_PAKET_PREFIX = DatevConfig.PREFIX + "exportprotokoll.belegpaket.";
    /**
     * the keys of the batch lines as one value (before the table; read once
     * into the table)
     */
    private static final String K_SCHLUESSEL = DatevConfig.PREFIX + "exportprotokoll.schluessel";
    static final String KIND_BATCH = "EXTF";
    static final String KIND_PACKAGE = "ZIP";
    static final String TABLE = "datev_exportlog";
    private static final int MAX_VALUE = 250;

    /**
     * the log without a database (tests, no connection)
     */
    private static final Map<String, Record> MEMORY = new LinkedHashMap<String, Record>();
    /**
     * the connection the table was made for
     */
    private static Connection prepared;

    private DatevExportLog() {
    }

    /**
     * A logged booking line or document
     */
    static final class Record {

        final String key;
        /**
         * what was exported (documents: gross, pay date, cancelled)
         */
        final String fingerprint;
        /**
         * when (yyyyMMddHHmmss)
         */
        final String exported;
        final String file;

        Record(String key, String fingerprint, String exported, String file) {
            this.key = key;
            this.fingerprint = fingerprint == null ? "" : fingerprint;
            this.exported = exported == null ? "" : exported;
            this.file = file == null ? "" : file;
        }

        /**
         * @return the time of the export as dd.MM.yyyy HH:mm, empty if not
         * known
         */
        String exportedText() {
            try {
                return exported.length() >= 12
                        ? new SimpleDateFormat("dd.MM.yyyy HH:mm").format(new SimpleDateFormat("yyyyMMddHHmm").parse(exported.substring(0, 12)))
                        : "";
            } catch (Exception e) {
                return "";
            }
        }
    }

    // ------------------------------------------------------------------ booking batch

    /**
     * Builds the canonical deduplication key of a booking line.
     */
    public static String lineKey(BookingLine l) {
        if (l == null) {
            return "";
        }
        if (l.buchungsGuid != null && !l.buchungsGuid.trim().isEmpty()) {
            return l.buchungsGuid.trim();
        }
        return (l.belegfeld1 == null ? "" : l.belegfeld1.trim()) + "|"
                + (l.belegdatum == null ? "" : l.belegdatum.trim()) + "|"
                + DatevFormat.formatAmount(l.umsatz) + "|"
                + (l.gegenkonto == null ? "" : l.gegenkonto.trim());
    }

    /**
     * Computes a lowercase hex SHA-256 digest of the exported file bytes.
     */
    public static String sha256(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(data == null ? new byte[0] : data);
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) {
                sb.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Returns all booking lines in {@code lines} whose deduplication key was
     * already recorded in a previous DATEV export.
     */
    public static List<BookingLine> findDuplicates(Collection<BookingLine> lines) {
        if (lines == null || lines.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> keys = new ArrayList<String>();
        for (BookingLine l : lines) {
            keys.add(lineKey(l));
        }
        Map<String, Record> known = load(KIND_BATCH, keys);
        List<BookingLine> dups = new ArrayList<BookingLine>();
        for (BookingLine l : lines) {
            String k = lineKey(l);
            if (!k.isEmpty() && known.containsKey(k)) {
                dups.add(l);
            }
        }
        return dups;
    }

    /**
     * Records a completed DATEV export (batch SHA-256, file name, period, and exported line keys).
     */
    public static void recordExport(String fileName, Date from, Date to, Collection<BookingLine> lines, byte[] content) {
        String ts = now();
        List<Record> records = new ArrayList<Record>();
        if (lines != null) {
            for (BookingLine l : lines) {
                String k = lineKey(l);
                if (!k.isEmpty()) {
                    records.add(new Record(k, "", ts, fileName));
                }
            }
        }
        store(KIND_BATCH, records);
        summary(K_STAPEL_PREFIX, ts, fileName, from, to, lines == null ? 0 : lines.size(), content);
    }

    /**
     * Returns all recorded export batches (timestamp -> summary string).
     */
    public static Map<String, String> batches() {
        return summaries(K_STAPEL_PREFIX);
    }

    // ------------------------------------------------------------------ document package

    /**
     * @param d
     * @return which document: type, number and invoice date
     */
    static String docKey(DatevXml.Doc d) {
        return (d.credit ? "G" : "R") + "|" + (d.number == null ? "" : d.number.trim()) + "|" + DatevFormat.yyyymmdd(d.date);
    }

    /**
     * @param d
     * @return what DATEV gets of the document that can change after the
     * export: gross amount, pay date, cancelled
     */
    static String docFingerprint(DatevXml.Doc d) {
        return DatevFormat.formatAmount(d.gross()) + "|" + DatevFormat.yyyymmdd(d.paidAt) + "|" + (d.cancelled ? "S" : "");
    }

    /**
     * The documents of a package that are in an earlier package
     */
    static final class PackageCheck {

        /**
         * exported before as they are now: a second import makes a
         * duplicate in DATEV
         */
        final List<DatevXml.Doc> unchanged = new ArrayList<DatevXml.Doc>();
        /**
         * exported before, changed since (paid, amount, cancelled)
         */
        final List<DatevXml.Doc> changed = new ArrayList<DatevXml.Doc>();
        /**
         * the earlier export of each of them
         */
        final Map<DatevXml.Doc, Record> previous = new LinkedHashMap<DatevXml.Doc, Record>();

        boolean isEmpty() {
            return unchanged.isEmpty() && changed.isEmpty();
        }

        /**
         * @param d
         * @return what changed since the earlier export, empty if nothing
         */
        String changes(DatevXml.Doc d) {
            Record r = previous.get(d);
            if (r == null) {
                return "";
            }
            String[] was = (r.fingerprint + "||").split("\\|", -1);
            String[] now = (docFingerprint(d) + "||").split("\\|", -1);
            List<String> c = new ArrayList<String>();
            if (!was[0].equals(now[0])) {
                c.add("Betrag " + was[0] + " → " + now[0]);
            }
            if (!was[1].equals(now[1])) {
                c.add(was[1].isEmpty() ? "seitdem bezahlt (" + day(now[1]) + ")"
                        : now[1].isEmpty() ? "nicht mehr bezahlt" : "Zahlungsdatum " + day(was[1]) + " → " + day(now[1]));
            }
            if (!was[2].equals(now[2])) {
                c.add(now[2].isEmpty() ? "nicht mehr storniert" : "seitdem storniert");
            }
            return String.join(", ", c);
        }
    }

    /**
     * @param docs the documents of a package
     * @return the documents that were in an earlier package
     */
    static PackageCheck checkPackage(Collection<DatevXml.Doc> docs) {
        PackageCheck c = new PackageCheck();
        if (docs == null || docs.isEmpty()) {
            return c;
        }
        List<String> keys = new ArrayList<String>();
        for (DatevXml.Doc d : docs) {
            keys.add(docKey(d));
        }
        Map<String, Record> known = load(KIND_PACKAGE, keys);
        for (DatevXml.Doc d : docs) {
            Record r = known.get(docKey(d));
            if (r == null) {
                continue;
            }
            c.previous.put(d, r);
            if (r.fingerprint.equals(docFingerprint(d))) {
                c.unchanged.add(d);
            } else {
                c.changed.add(d);
            }
        }
        return c;
    }

    /**
     * Records a written document package: each document with what DATEV got,
     * and the package (time, file, period, count, SHA-256)
     */
    static void recordPackage(String fileName, Date from, Date to, Collection<DatevXml.Doc> docs, byte[] content) {
        String ts = now();
        List<Record> records = new ArrayList<Record>();
        if (docs != null) {
            for (DatevXml.Doc d : docs) {
                records.add(new Record(docKey(d), docFingerprint(d), ts, fileName));
            }
        }
        store(KIND_PACKAGE, records);
        summary(K_PAKET_PREFIX, ts, fileName, from, to, docs == null ? 0 : docs.size(), content);
    }

    /**
     * @return all recorded document packages (timestamp -> summary string)
     */
    static Map<String, String> packages() {
        return summaries(K_PAKET_PREFIX);
    }

    // ------------------------------------------------------------------ both

    /**
     * Clears the export log (primarily for tests).
     */
    public static void clear() {
        synchronized (MEMORY) {
            MEMORY.clear();
        }
        Connection conn = connection();
        if (conn != null) {
            try (Statement st = conn.createStatement()) {
                st.executeUpdate("DELETE FROM " + TABLE);
            } catch (SQLException e) {
                Log.Debug(DatevExportLog.class, e.getMessage());
            }
        }
        GlobalSettings.removeProperty(K_SCHLUESSEL);
        for (String prefix : new String[]{K_STAPEL_PREFIX, K_PAKET_PREFIX}) {
            for (String[] pair : GlobalSettings.getProperties(prefix).getList()) {
                if (pair != null && pair.length > 0 && pair[0] != null) {
                    GlobalSettings.removeProperty(prefix + pair[0]);
                }
            }
        }
    }

    private static String now() {
        return new SimpleDateFormat("yyyyMMddHHmmssSSS").format(new Date());
    }

    private static String day(String yyyymmdd) {
        return yyyymmdd.length() == 8 ? yyyymmdd.substring(6) + "." + yyyymmdd.substring(4, 6) + "." + yyyymmdd.substring(0, 4) : yyyymmdd;
    }

    private static void summary(String prefix, String ts, String fileName, Date from, Date to, int count, byte[] content) {
        String hash = sha256(content);
        String name = fileName == null ? "" : fileName.replace("|", "_");
        String rest = "|" + DatevFormat.yyyymmdd(from) + "-" + DatevFormat.yyyymmdd(to) + "|" + count + "|" + hash;
        if (name.length() + rest.length() > MAX_VALUE) {
            name = name.substring(0, Math.max(0, MAX_VALUE - rest.length()));
        }
        GlobalSettings.setProperty(prefix + ts, name + rest);
        try {
            GlobalSettings.save();
        } catch (Exception ignored) {
            // In unit tests without a running DB, GlobalSettings still holds properties in memory
        }
    }

    private static Map<String, String> summaries(String prefix) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        for (String[] pair : GlobalSettings.getProperties(prefix).getList()) {
            if (pair != null && pair.length >= 2 && pair[0] != null) {
                out.put(pair[0], pair[1]);
            }
        }
        return out;
    }

    private static String cut(String s) {
        return s == null ? "" : s.length() > MAX_VALUE ? s.substring(0, MAX_VALUE) : s;
    }

    /**
     * @return the records of these keys that are logged
     */
    private static Map<String, Record> load(String kind, Collection<String> keys) {
        Map<String, Record> out = new HashMap<String, Record>();
        Set<String> wanted = new LinkedHashSet<String>();
        for (String k : keys) {
            if (k != null && !k.isEmpty()) {
                wanted.add(cut(k));
            }
        }
        if (wanted.isEmpty()) {
            return out;
        }
        Connection conn = connection();
        if (conn == null) {
            synchronized (MEMORY) {
                for (String k : wanted) {
                    Record r = MEMORY.get(kind + "|" + k);
                    if (r != null) {
                        out.put(k, r);
                    }
                }
            }
            return out;
        }
        try (PreparedStatement ps = conn.prepareStatement("SELECT fingerprint, exported, cfile FROM " + TABLE
                + " WHERE kind = ? AND ckey = ?")) {
            for (String k : wanted) {
                ps.setString(1, kind);
                ps.setString(2, k);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        out.put(k, new Record(k, rs.getString(1), rs.getString(2), rs.getString(3)));
                    }
                }
            }
        } catch (SQLException e) {
            Log.Debug(DatevExportLog.class, e);
        }
        return out;
    }

    /**
     * Adds or replaces the records
     */
    private static void store(String kind, List<Record> records) {
        if (records.isEmpty()) {
            return;
        }
        Connection conn = connection();
        if (conn == null) {
            synchronized (MEMORY) {
                for (Record r : records) {
                    MEMORY.put(kind + "|" + cut(r.key), r);
                }
            }
            return;
        }
        try (PreparedStatement del = conn.prepareStatement("DELETE FROM " + TABLE + " WHERE kind = ? AND ckey = ?");
                PreparedStatement ins = conn.prepareStatement("INSERT INTO " + TABLE
                        + " (kind, ckey, fingerprint, exported, cfile) VALUES (?, ?, ?, ?, ?)")) {
            for (Record r : records) {
                String k = cut(r.key);
                del.setString(1, kind);
                del.setString(2, k);
                del.executeUpdate();
                ins.setString(1, kind);
                ins.setString(2, k);
                ins.setString(3, cut(r.fingerprint));
                ins.setString(4, cut(r.exported));
                ins.setString(5, cut(r.file));
                ins.executeUpdate();
            }
        } catch (SQLException e) {
            Log.Debug(DatevExportLog.class, e);
        }
    }

    /**
     * @return the connection of the database with the table, null without a
     * database (the log is then kept in memory)
     */
    private static synchronized Connection connection() {
        Connection conn;
        try {
            DatabaseConnection dc = DatabaseConnection.getConnector();
            conn = dc == null ? null : dc.getConnection();
            if (conn == null || conn.isClosed()) {
                return null;
            }
        } catch (Throwable t) {
            return null;
        }
        if (conn != prepared) {
            try {
                createTable(conn);
                prepared = conn;
                importLegacyKeys(conn);
            } catch (SQLException e) {
                Log.Debug(DatevExportLog.class, e);
                return null;
            }
        }
        return conn;
    }

    private static void createTable(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.executeUpdate("CREATE TABLE " + TABLE + " (kind VARCHAR(8) NOT NULL, ckey VARCHAR(250) NOT NULL,"
                    + " fingerprint VARCHAR(250), exported VARCHAR(32), cfile VARCHAR(250), PRIMARY KEY (kind, ckey))");
        } catch (SQLException e) {
            String state = e.getSQLState() == null ? "" : e.getSQLState();
            String msg = e.getMessage() == null ? "" : e.getMessage().toLowerCase(Locale.ROOT);
            if (!(state.equals("42S01") || state.equals("X0Y32") || state.equals("42P07") || msg.contains("already exists"))) {
                throw e;
            }
        }
    }

    /**
     * the keys of earlier versions (one value in the global settings) into
     * the table
     */
    private static void importLegacyKeys(Connection conn) {
        if (!GlobalSettings.hasProperty(K_SCHLUESSEL)) {
            return;
        }
        String raw = GlobalSettings.getProperty(K_SCHLUESSEL);
        List<Record> records = new ArrayList<Record>();
        if (raw != null && !"null".equals(raw)) {
            for (String part : raw.split(",")) {
                if (!part.trim().isEmpty()) {
                    records.add(new Record(part.trim(), "", "", ""));
                }
            }
        }
        store(KIND_BATCH, records);
        GlobalSettings.removeProperty(K_SCHLUESSEL);
        try {
            GlobalSettings.save();
        } catch (Exception ignored) {
            // without a database
        }
    }
}
