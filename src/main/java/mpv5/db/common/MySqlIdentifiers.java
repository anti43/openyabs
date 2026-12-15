/*
 *  This file is part of YaBS.
 *
 *      YaBS is free software: you can redistribute it and/or modify
 *      it under the terms of the GNU General Public License as published by
 *      the Free Software Foundation, either version 3 of the License, or
 *      (at your option) any later version.
 *
 *      YaBS is distributed in the hope that it will be useful,
 *      but WITHOUT ANY WARRANTY; without even the implied warranty of
 *      MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *      GNU General Public License for more details.
 *
 *      You should have received a copy of the GNU General Public License
 *      along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 */
package mpv5.db.common;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.Locale;
import java.util.Set;

/**
 * MySQL 8.0.2 and later reserve words which YaBS uses as table names (the
 * table {@code groups}, MySQL keyword since 8.0.2 for window frames); MariaDB
 * does not. On MySQL these names are quoted with backticks in every statement
 * of the connection ({@link #wrap(Connection)}), outside of string literals,
 * comments and names already quoted.
 */
public final class MySqlIdentifiers {

    /**
     * the names used by YaBS which are reserved words of MySQL
     */
    static final Set<String> RESERVED = Set.of("groups");

    private MySqlIdentifiers() {
    }

    /**
     * @param sql
     * @return the statement with the reserved names quoted
     */
    public static String quote(String sql) {
        if (sql == null || !sql.toLowerCase(Locale.ROOT).contains("groups")) {
            return sql;
        }
        StringBuilder b = new StringBuilder(sql.length() + 8);
        int n = sql.length();
        int i = 0;
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '\'' || c == '"' || c == '`') {
                //a literal or a quoted name: as it is (doubled quote and backslash escapes)
                int j = i + 1;
                while (j < n) {
                    char d = sql.charAt(j);
                    if (d == '\\' && c != '`' && j + 1 < n) {
                        j += 2;
                        continue;
                    }
                    if (d == c) {
                        if (j + 1 < n && sql.charAt(j + 1) == c) {
                            j += 2;
                            continue;
                        }
                        break;
                    }
                    j++;
                }
                j = Math.min(j + 1, n);
                b.append(sql, i, j);
                i = j;
            } else if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                int j = sql.indexOf('\n', i);
                j = j < 0 ? n : j;
                b.append(sql, i, j);
                i = j;
            } else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int j = sql.indexOf("*/", i + 2);
                j = j < 0 ? n : j + 2;
                b.append(sql, i, j);
                i = j;
            } else if (Character.isLetter(c) || c == '_') {
                int j = i + 1;
                while (j < n && (Character.isLetterOrDigit(sql.charAt(j)) || sql.charAt(j) == '_' || sql.charAt(j) == '$')) {
                    j++;
                }
                String word = sql.substring(i, j);
                if (RESERVED.contains(word.toLowerCase(Locale.ROOT))) {
                    b.append('`').append(word).append('`');
                } else {
                    b.append(word);
                }
                i = j;
            } else if (Character.isDigit(c) || c == '$') {
                //a number or a name starting with a digit (e.g. 1groups): as one token
                int j = i + 1;
                while (j < n && (Character.isLetterOrDigit(sql.charAt(j)) || sql.charAt(j) == '_' || sql.charAt(j) == '$')) {
                    j++;
                }
                b.append(sql, i, j);
                i = j;
            } else {
                b.append(c);
                i++;
            }
        }
        return b.toString();
    }

    /**
     * @param c a connection to MySQL/MariaDB
     * @return the connection, which quotes the reserved names of every
     * statement
     */
    public static Connection wrap(Connection c) {
        if (c == null || Proxy.isProxyClass(c.getClass()) && Proxy.getInvocationHandler(c) instanceof Handler) {
            return c;
        }
        return (Connection) Proxy.newProxyInstance(MySqlIdentifiers.class.getClassLoader(),
                new Class<?>[]{Connection.class}, new Handler(c, null));
    }

    private static final class Handler implements InvocationHandler {

        private final Object target;
        /**
         * the wrapped connection (for statements)
         */
        private final Connection connection;

        Handler(Object target, Connection connection) {
            this.target = target;
            this.connection = connection;
        }

        @Override
        public Object invoke(Object proxy, Method m, Object[] args) throws Throwable {
            String name = m.getName();
            if (args != null && args.length > 0 && args[0] instanceof String
                    && (name.startsWith("execute") || name.equals("addBatch") || name.startsWith("prepare") || name.equals("nativeSQL"))) {
                args = args.clone();
                args[0] = quote((String) args[0]);
            }
            if (name.equals("getConnection") && connection != null && (args == null || args.length == 0)) {
                return connection;
            }
            if (name.equals("unwrap") && args != null && args.length == 1 && ((Class<?>) args[0]).isInstance(proxy)) {
                return proxy;
            }
            if (name.equals("equals") && args != null && args.length == 1) {
                return proxy == args[0];
            }
            if (name.equals("hashCode") && (args == null || args.length == 0)) {
                return System.identityHashCode(proxy);
            }
            Object r;
            try {
                r = m.invoke(target, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
            if (r instanceof Statement) {
                Connection owner = connection != null ? connection : (Connection) proxy;
                Class<?> type = r instanceof CallableStatement ? CallableStatement.class
                        : r instanceof PreparedStatement ? PreparedStatement.class : Statement.class;
                return Proxy.newProxyInstance(MySqlIdentifiers.class.getClassLoader(), new Class<?>[]{type}, new Handler(r, owner));
            }
            return r;
        }
    }
}
