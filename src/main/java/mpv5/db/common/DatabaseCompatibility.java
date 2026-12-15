package mpv5.db.common;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.function.UnaryOperator;
import mpv5.globals.Constants;
import mpv5.globals.Messages;
import mpv5.logging.Log;

/**
 * Which YaBS may open a database: the minimum reader level in
 * {@code globalsettings} ({@value #KEY}).
 * <p>
 * The schema version ({@code yabs_dbversion}) only says which updates ran. An
 * older YaBS opens a database of a newer schema version without complaint
 * (the updates only add tables and columns) - also after a downgrade, e.g.
 * {@code snap revert}, which does not roll back the data in
 * {@code $SNAP_USER_COMMON}. That is fine as long as the older YaBS can work
 * with the data correctly. When a release stores something older releases
 * would ignore in a harmful way (a lock, a link between documents), it raises
 * {@link Constants#DATABASE_MIN_READER_LEVEL}: from then on, releases with a
 * lower {@link Constants#DATABASE_COMPAT_LEVEL} refuse the database instead of
 * silently working around the new data.
 * <p>
 * The level is independent of the schema version: a change without a schema
 * update (e.g. new meaning of a status) can raise it too. It is never lowered.
 * A database without the setting has level 0 (every YaBS may open it).
 */
public final class DatabaseCompatibility {

    /**
     * The setting in {@code globalsettings} (group 1)
     */
    public static final String KEY = "yabs_dbminreader";
    private static final String IDENT_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_";

    private DatabaseCompatibility() {
    }

    /**
     * A database this YaBS must not open: written by a newer YaBS which needs
     * a higher compatibility level
     */
    public static class IncompatibleDatabaseException extends RuntimeException {

        private static final long serialVersionUID = 1L;
        private final int required;
        private final int supported;

        public IncompatibleDatabaseException(int required, int supported, String message) {
            super(message);
            this.required = required;
            this.supported = supported;
        }

        /**
         * @return the minimum reader level of the database
         */
        public int getRequired() {
            return required;
        }

        /**
         * @return the level of this YaBS
         */
        public int getSupported() {
            return supported;
        }
    }

    /**
     * @param c the connection
     * @param prefix the table prefix of the connection (or null)
     * @return the minimum reader level of the database, 0 if not set
     * @throws SQLException
     * @throws IncompatibleDatabaseException if the stored value is no number
     */
    public static int read(Connection c, UnaryOperator<String> prefix) throws SQLException {
        String sql = "SELECT value FROM " + table(prefix) + " WHERE cname = ?";
        try (PreparedStatement s = c.prepareStatement(sql)) {
            s.setString(1, KEY);
            try (ResultSet rs = s.executeQuery()) {
                int level = 0;
                while (rs.next()) {
                    String v = rs.getString(1);
                    try {
                        level = Math.max(level, Integer.parseInt(v.trim()));
                    } catch (RuntimeException e) {
                        //better to refuse than to guess: an unknown level may be a newer one
                        throw new IncompatibleDatabaseException(Integer.MAX_VALUE, Constants.DATABASE_COMPAT_LEVEL,
                                "Unknown database compatibility level \"" + v + "\" (" + KEY + ")");
                    }
                }
                return level;
            }
        }
    }

    /**
     * Refuses the database if a newer YaBS raised its minimum reader level
     * above {@link Constants#DATABASE_COMPAT_LEVEL}. Call it before any update
     * of the database.
     *
     * @param c the connection
     * @param prefix the table prefix of the connection (or null)
     * @throws SQLException
     * @throws IncompatibleDatabaseException
     */
    public static void check(Connection c, UnaryOperator<String> prefix) throws SQLException {
        check(read(c, prefix), Constants.DATABASE_COMPAT_LEVEL);
    }

    /**
     * @param required the minimum reader level of the database
     * @param supported the level of this YaBS
     * @throws IncompatibleDatabaseException if required &gt; supported
     */
    static void check(int required, int supported) {
        if (required > supported) {
            throw new IncompatibleDatabaseException(required, supported,
                    String.format(Messages.DB_NEEDS_NEWER_YABS.toString(),
                            Constants.VERSION_NUMBER, required, supported));
        }
        Log.Debug(DatabaseCompatibility.class, "Database compatibility level " + required + ", YaBS supports " + supported);
    }

    /**
     * Raises the minimum reader level of the database to
     * {@link Constants#DATABASE_MIN_READER_LEVEL} (never lowers it). Call it
     * after the updates of the database.
     *
     * @param c the connection
     * @param prefix the table prefix of the connection (or null)
     * @return the level of the database afterwards
     * @throws SQLException
     */
    public static int stamp(Connection c, UnaryOperator<String> prefix) throws SQLException {
        return stamp(c, prefix, Constants.DATABASE_MIN_READER_LEVEL);
    }

    static int stamp(Connection c, UnaryOperator<String> prefix, int minReader) throws SQLException {
        int current;
        boolean exists;
        String t = table(prefix);
        String select = "SELECT COUNT(*) FROM " + t + " WHERE cname = ?";
        try (PreparedStatement s = c.prepareStatement(select)) {
            s.setString(1, KEY);
            try (ResultSet rs = s.executeQuery()) {
                exists = rs.next() && rs.getInt(1) > 0;
            }
        }
        current = exists ? read(c, prefix) : 0;
        if (current >= minReader && exists) {
            return current;
        }
        int level = Math.max(current, minReader);
        if (exists) {
            try (PreparedStatement s = c.prepareStatement("UPDATE " + t + " SET value = ? WHERE cname = ?")) {
                s.setString(1, String.valueOf(level));
                s.setString(2, KEY);
                s.executeUpdate();
            }
        } else {
            try (PreparedStatement s = c.prepareStatement("INSERT INTO " + t + " (cname, groupsids, value) VALUES (?, 1, ?)")) {
                s.setString(1, KEY);
                s.setString(2, String.valueOf(level));
                s.executeUpdate();
            }
        }
        if (!c.getAutoCommit()) {
            c.commit();
        }
        Log.Debug(DatabaseCompatibility.class, "Database compatibility level set to " + level);
        return level;
    }

    private static String table(UnaryOperator<String> prefix) {
        if (prefix == null) {
            return "globalsettings";
        }
        String marker = " INTO ";
        String applied = prefix.apply(marker + "globalsettings");
        String raw = applied != null && applied.startsWith(marker)
                ? applied.substring(marker.length())
                : "globalsettings";
        return sanitizeTableName(raw);
    }

    private static String sanitizeTableName(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "globalsettings";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            int idx = IDENT_CHARS.indexOf(raw.charAt(i));
            if (idx < 0) {
                throw new IllegalArgumentException("Invalid table identifier: " + raw);
            }
            sb.append(IDENT_CHARS.charAt(idx));
        }
        if (Character.isDigit(sb.charAt(0))) {
            throw new IllegalArgumentException("Invalid table identifier: " + raw);
        }
        return sb.toString();
    }
}
