package mpv5.db.common;

import mpv5.handler.FutureCallback;
import java.awt.Color;
import java.awt.Cursor;
import java.beans.PropertyChangeEvent;
import java.beans.PropertyChangeListener;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.net.URI;
import java.sql.Blob;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.swing.JFrame;
import javax.swing.JProgressBar;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import mpv5.db.objects.User;
import mpv5.globals.Messages;
import mpv5.globals.Constants;
import mpv5.globals.LocalSettings;
import mpv5.logging.Log;
import mpv5.ui.dialogs.Popup;
import mpv5.ui.panels.DataPanel;
import mpv5.usermanagement.MPSecurityManager;
import mpv5.utils.arrays.ArrayUtilities;

import mpv5.utils.date.DateConverter;
import mpv5.utils.date.vTimeframe;
import mpv5.utils.files.FileDirectoryHandler;
import mpv5.utils.text.RandomText;
import mpv5.utils.text.TypeConversion;
import mpv5.utils.ui.TextFieldUtils;

/**
 *
 * Use this class to access the Yabs database.
 *
 * @see QueryHandler#instanceOf()
 * @see QueryHandler#getConnection()
 * @see QueryHandler#clone(mpv5.db.common.Context)
 */
public class QueryHandler implements Cloneable {

    private static QueryHandler instance;
    private static JProgressBar progressbar = new JProgressBar();

    private DatabaseConnection conn = null;
    private Connection sqlConn = null;
    private String table = "NOTABLE";
    //no frame without a display (headless start, tests)
    private static JFrame comp = java.awt.GraphicsEnvironment.isHeadless() ? null : new JFrame();
    private Context context;

    /**
     * !Use "Clone" method before actually do anything!
     *
     * @return The one and only instance of the database connection
     */
    public static synchronized QueryHandler instanceOf() {
        try {
            if (instance != null && instance.conn != null && DatabaseConnection.isClosed(instance.sqlConn)
                    && DatabaseConnection.getConnector() != null && DatabaseConnection.getConnector().getConnection() != null) {
                //closed by the database: reconnect, without the version check and fixes of a new handler
                instance.ensureOpen();
            }
            if (instance == null || instance.conn == null || instance.conn.getConnection() == null || !instance.conn.getConnection().isValid(999)) {
                instance = new QueryHandler();
            }
        } catch (SQLException ex) {
            Logger.getLogger(QueryHandler.class.getName()).log(Level.SEVERE, null, ex);
            instance = new QueryHandler();
        }
        return instance;
    }

    /**
     * Convenience method which calls clone and returns the cloned QH
     *
     * @param c
     * @return
     */
    /**
     * For another database (connection manager): a new handler, which checks
     * the version and updates the database, creates missing tables and runs
     * the fixes, like at start. {@link #reset()} only uses the new connection.
     *
     * @return the new handler
     */
    public static synchronized QueryHandler restart() {
        instance = null;
        //the locks noted belong to the former connection; the lock statements are prepared
        //per call on the current connection, nothing of them is cached
        DatabaseObjectLock.forgetAll();
        DatabaseObject.clearCache();
        mpv5.handler.TemplateHandler.clearCache();
        mpv5.handler.FormatHandler.clearCache();
        mpv5.db.objects.ValueProperty.clearScripts();
        return instanceOf();
    }

    public static synchronized QueryHandler instanceOf(Context c) {
        return instanceOf().clone(c);
    }
    private DataPanel viewToBeNotified = null;
    //   private static Integer ROW_LIMIT = null;
    private volatile int limit = 0;
    private boolean runInBackground = false;
    private static PreparedStatement ivpps;
    private static PreparedStatement uvpps;

    private QueryHandler() {
        try {
            conn = DatabaseConnection.instanceOf();
            sqlConn = conn.getConnection();
            versionCheck();
            //the update may have reconnected or rebuilt the database
            conn = DatabaseConnection.instanceOf();
            sqlConn = conn.getConnection();
            runFixes();
            createPs();
        } catch (DatabaseCompatibility.IncompatibleDatabaseException ex) {
            //nothing may work on this database: close it and let the caller decide (at start: YaBS ends)
            try {
                DatabaseConnection.shutdown();
            } catch (Exception e) {
                Log.Debug(e);
            }
            throw ex;
        } catch (Exception ex) {
            Log.Debug(ex);
            Popup.error(ex);
        }
    }

    private void versionCheck() {
        try {

            Statement versionCheck = sqlConn.createStatement();
            Log.Debug(this, "Checking database version..");
            ResultSet versionData = versionCheck.executeQuery("SELECT value FROM globalsettings WHERE cname = 'yabs_dbversion'");
            if (versionData.next()) {
                double dbversion = Double.valueOf(versionData.getString(1));
                Log.Debug(this, "Database version found: " + dbversion);
                //before any update: an older YaBS must not touch a database a newer one locked for it
                DatabaseCompatibility.check(sqlConn, DatabaseConnection::withPrefix);
                if (dbversion >= Constants.DATABASE_MAX_VERSION.doubleValue()) {
                    throw new UnsupportedOperationException("This database was updated by a newer YaBS (database version " + dbversion
                            + "). YaBS " + Constants.VERSION_NUMBER + " supports database versions " + Constants.DATABASE_VERSION
                            + " up to " + Constants.DATABASE_MAX_VERSION + ". Please install the current YaBS.");
                } else if (dbversion < Constants.DATABASE_VERSION.doubleValue()) {
                    String step = "YaBS " + Constants.VERSION_NUMBER + ": database " + dbversion + " -> " + Constants.DATABASE_VERSION;
                    Log.Debug(this, "Updating database for " + step);
                    try {
                        if (mpv5.Main.splash != null && mpv5.Main.splash.isShowing()) {
                            mpv5.Main.splash.nextStep(step);
                        }
                    } catch (Exception e) {
                        Log.Debug(this, e);
                    }
                    new DatabaseUpdater().updateFrom(dbversion);
                }
                DatabaseUpdater.ensureTables(sqlConn);
                try {
                    //the update may have reconnected
                    DatabaseCompatibility.stamp(DatabaseConnection.instanceOf().getConnection(), DatabaseConnection::withPrefix);
                } catch (Exception e) {
                    //the database works without: only older releases are not stopped
                    Log.Debug(this, "Compatibility level not written: " + e.getMessage());
                }
                Log.Debug(this, "Database version " + Math.max(dbversion, Constants.DATABASE_VERSION) + ", YaBS " + Constants.VERSION_NUMBER);
            } else {
                Log.Debug(this, "Database version info can not be found.");
                throw new UnsupportedOperationException("Database version cannot be validated! Required version: " + Constants.DATABASE_VERSION + "\n\n"
                        + "To solve this issue, you maybe want to run Yabs with the parameter -finstall");
            }
        } catch (DatabaseCompatibility.IncompatibleDatabaseException ex) {
            throw ex;
        } catch (Exception ex) {
            Log.Debug(ex);
            Popup.error(ex);
        }
    }

    private void runFixes() {
        try {
            Statement runfixes = sqlConn.createStatement();

            //Issue #239////////////////////////////////////////////////////////
            runfixes.setMaxRows(1);
            ResultSet firstgroup = runfixes.executeQuery("SELECT groupsids, ids FROM groups ORDER BY ids ASC");
            if (firstgroup.next()) {
                int gids = firstgroup.getInt(1);
                if (gids != 0) {
                    runfixes.execute("update groups set groupsids = 0 where ids = " + firstgroup.getInt(2));
                    Log.Debug(this, "Corrected group 1 to fix Issue #239");
                }
            }
            ResultSet firstpgroup = runfixes.executeQuery("SELECT productgroupsids, ids  FROM productgroups ORDER BY ids ASC");
            if (firstpgroup.next()) {
                int gids = firstpgroup.getInt(1);
                if (gids != 0) {
                    runfixes.execute("update productgroups set productgroupsids = 0 where ids = " + firstpgroup.getInt(2));
                    Log.Debug(this, "Corrected productgroup 1 to fix Issue #239");
                }
            }
            ResultSet firstaccount = runfixes.executeQuery("SELECT intparentaccount, ids  FROM accounts ORDER BY ids ASC");
            if (firstaccount.next()) {
                int gids = firstaccount.getInt(1);
                if (gids != 0) {
                    runfixes.execute("update accounts set intparentaccount = 0 where ids = " + firstaccount.getInt(2));
                    Log.Debug(this, "Corrected account 1 to fix Issue #239");
                }
            }
            ////////////////////////////////////////////////////////////////////
        } catch (Exception ex) {
            Log.Debug(this, ex.getMessage().toString());
            Popup.error(ex);
        }
    }

    /**
     * Set the global row limit for select queries. 0 is unlimited.
     *
     * @param limit
     * @deprecated does not do anything anymore
     */
    public static synchronized void setRowLimit(int limit) {
//      if (ROW_LIMIT == null || limit > ROW_LIMIT || limit < ROW_LIMIT) {
//         Log.Debug(QueryHandler.class, "Setting global row limit to: " + limit);
//         ROW_LIMIT = limit;
//      }
    }

    /**
     * <b>Do not use this during 'normal' program operation.</b>
     *
     * @see QueryHandler#instanceOf() instead
     * @param c
     */
    public QueryHandler(DatabaseConnection c) {
        try {
            conn = c;
            sqlConn = conn.getConnection();
        } catch (Exception ex) {
            Log.Debug(ex);
            Popup.error(ex);
        }
    }

    /**
     * Builds a select query which selects all fields from all rows where the
     * fields match the given value.
     *
     * @param value
     * @param fields
     * @return A query String select ids, bla
     */
    public String buildQuery(Object value, String... fields) {
        return buildQuery(fields, fields, "cname", value, "OR");
    }

    /**
     * Builds a select query which selects ids from all rows where the fields
     * match the given value.
     *
     * @param value
     * @param fields
     * @return A query String select ids, bla
     */
    public String buildIdQuery(Object value, String... fields) {
        return buildQuery(new String[]{"ids"}, fields, "cname", value, "OR");
    }

    /**
     * selct ids, columns
     *
     * @param columns
     * @param conditionColumns
     * @param order
     * @param value
     * @param command
     * @return
     */
    public String buildQuery(String[] columns, String[] conditionColumns, String order, Object value, String command) {
        String cols = "";
        if (columns != null && columns.length > 0) {
            for (int i = 0; i < columns.length; i++) {
                String column = columns[i];
                cols += "," + column;
            }
            cols = cols.substring(1);
        } else {
            cols = "*";
        }
        String conds = "";
        if (String.valueOf(value).startsWith("SQL:")) {
            conds = " WHERE (" + String.valueOf(value).replace("SQL:", "") + ")";
            if (context.getGroupRestrictionSQLString() != null) {
                conds += " AND " + context.getGroupRestrictionSQLString();
            }
            if (context.getNoTrashSQLString() != null) {
                conds += " AND " + context.getNoTrashSQLString();
            }
        } else {

            if (conditionColumns != null && conditionColumns.length > 0) {
                for (int i = 0; i < conditionColumns.length; i++) {
                    String string = conditionColumns[i];
                    if (value instanceof String) {
                        conds += " UPPER(" + string + ") LIKE '%" + String.valueOf(value).toUpperCase() + "%'  " + command + " ";
                    } else if (value instanceof Date) {
                        conds += string + " = '" + DateConverter.getSQLDateString((Date) value) + "'  " + command + " ";
                    } else {
                        conds += string + " = " + value + "  " + command + " ";
                    }
                }
                conds = " WHERE (" + conds.substring(0, conds.length() - 4) + ")";
                if (context.getGroupRestrictionSQLString() != null) {
                    conds += " AND " + context.getGroupRestrictionSQLString();
                }
                if (context.getNoTrashSQLString() != null) {
                    conds += " AND " + context.getNoTrashSQLString();
                }
            }
        }
        String query = "SELECT ids," + cols + " FROM " + table + conds;
        if (order != null) {
            query += " ORDER BY " + order;
        }

        return query;
    }

    /**
     * Checks the uniqueness of a unique constraint Works only for columns with
     * equal data type
     *
     * @param constraint {"column1","column2"}
     * @param values {"value1",value2<any/>}
     * @return true if the key constraint is not existing yet
     */
    public boolean checkConstraint(String[] constraint, Object[] values) {
        for (int i = 0; i < values.length; i++) {
            Object object = values[i];

            if (!(object instanceof Number)) {
                values[i] = "'" + object.toString() + "'";
            }

        }

        Object[][] val = select(context.getDbIdentity() + ".ids", constraint, values, false);
        if (val != null && val.length > 0) {
            Log.Debug(this, "Uniqueness check failed!");
            return false;
        } else {
            return true;
        }
    }

    /**
     * This is a convenience bridge between views and unique constraint checks.
     * If the given objects is from type JTextField or LabeledTextField, the
     * TextFields background will flash red<br/> if the uniqueness check fails,
     * nothing will happen otherwise
     *
     * @param uniqueColumns to be separated with a comma
     * @param object An array of textfields
     * @return true if no uniqueness failure has been hidden
     */
    public boolean checkUniqueness(String uniqueColumns, JTextField[] object) {
        boolean returnv = true;
        for (int i = 0; i < object.length; i++) {
            if (!checkUniqueness(uniqueColumns.split(",")[i], (object[i]).getText())) {
                TextFieldUtils.blinkerRed(object[i]);
                returnv = false;
            }
        }

        return returnv;
    }

    /**
     * Returns a full column
     *
     * @param columnName column1
     * @param maximumRowCount If >0 , this is the row count limit
     * @param q
     * @return The column
     * @throws NodataFoundException
     */
    public Object[] getColumn(String columnName, int maximumRowCount, QueryCriteria2 q) throws NodataFoundException {
        return ArrayUtilities.ObjectToSingleColumnArray(getColumns(new String[]{columnName}, maximumRowCount, q));
    }

    /**
     * Select multiple columns
     *
     * @param columnNames column1, column2, column3...
     * @param maximumRowCount
     * @param q
     * @return
     * @throws NodataFoundException <i><b>Omits trashed datasets
     * implicitly</b></i>
     */
    public Object[][] getColumns(String[] columnNames, int maximumRowCount, QueryCriteria2 q) throws NodataFoundException {
        ReturnValue data = null;
        String columnName = "";
        for (int i = 0; i < columnNames.length; i++) {
            String string = columnNames[i];
            if (i < columnNames.length - 1) {
                columnName += string + ",";
            } else {
                columnName += string;
            }
        }
        if (maximumRowCount > 0) {
            data = freeSelectQuery("SELECT TOP(" + maximumRowCount + ") "
                    + columnName + " FROM " + table + " " + context.getConditions(false) + " AND (" + q.getQuery() + ")", mpv5.usermanagement.MPSecurityManager.VIEW, null);
        } else {
            data = freeSelectQuery("SELECT "
                    + columnName + " FROM " + table + " " + context.getConditions(false) + " AND (" + q.getQuery() + ")", mpv5.usermanagement.MPSecurityManager.VIEW, null);
        }
        if (data.getData().length == 0) {
            throw new NodataFoundException();
        } else {
            return data.getData();
        }
    }

    /**
     * Set the context for this connection, usually not used as the Context is
     * set on Clone
     *
     * @param context
     * @return
     */
    public QueryHandler setContext(Context context) {
        table = context.getDbIdentity();
        if (DatabaseConnection.getPrefix() != null && DatabaseConnection.getPrefix().equals("null")) {
            table = DatabaseConnection.getPrefix() + table;
        }
        this.context = context;
        return this;
    }

    /**
     * Select the row with this IDS
     *
     * @param id
     * @return
     * @throws NodataFoundException If no such row exists
     */
    protected ReturnValue select(int id) throws NodataFoundException {
        return select(id, true);
    }

    /**
     * Select the row with this IDS
     *
     * @param id
     * @param noConditions
     * @return
     * @throws NodataFoundException If no such row exists <i><b>Omits trashed
     * datasets implicitly</b></i>
     */
    protected ReturnValue select(int id, boolean noConditions) throws NodataFoundException {
        ReturnValue data;
        if (noConditions) {
            data = freeSelectQuery("SELECT * FROM " + table + " WHERE " + table + ".ids = " + id, mpv5.usermanagement.MPSecurityManager.VIEW, null);
        } else {
            data = freeSelectQuery("SELECT * FROM " + table + " WHERE " + table + ".ids = " + id + " AND " + context.getConditions(false).substring(6, context.getConditions(false).length()), mpv5.usermanagement.MPSecurityManager.VIEW, null);
        }
        if (data.getData().length == 0) {
            throw new NodataFoundException(context, id);
        } else {
            return data;
        }
    }

    /**
     * Selects one or more columns from the current {@link Context}- No
     * condition checking!
     *
     * @param columns column1, column2, column3...
     * @return
     * @throws NodataFoundException
     */
    public ReturnValue freeSelect(String columns) throws NodataFoundException {
        ReturnValue data = freeSelectQuery("SELECT " + columns + " FROM " + table, mpv5.usermanagement.MPSecurityManager.VIEW, null);
        if (data.getData().length == 0) {
            throw new NodataFoundException(context);
        } else {
            return data;
        }
    }

    /**
     * This is a convenience method to retrieve data such as      <code>select("*", criterias.getKeys(), criterias.getValues())<code/>
     *
     * @param columns
     * @param criterias
     * @return
     * @throws NodataFoundException
     */
    public Object[][] select(String columns, QueryCriteria criterias) throws NodataFoundException {
        if (criterias.getKeys().length > 0) {
            return select(columns, criterias.getKeys(), criterias.getValues(), criterias.getIncludeInvisible());
        } else {
            return select(columns, criterias.getIncludeInvisible());
        }
    }

    /**
     * This is a convenience method to retrieve data such as      <code>select("*", criterias.getKeys(), criterias.getValues())<code/>
     *
     * @param columns
     * @return
     * @throws NodataFoundException
     */
    public Object[][] select(String columns, boolean withDeleted) throws NodataFoundException {
        return select(columns, new String[0], new Object[0], withDeleted);
    }

    /**
     * 0
     * Select data from a timeframe
     *
     * @param columns column1, column2, column3...
     * @param criterias
     * @param time
     * @param timeCol The column containing the date
     * @return
     * @throws NodataFoundException <i><b>Omits trashed datasets
     * implicitly</b></i>
     */
    public Object[][] select(String columns, QueryCriteria criterias, vTimeframe time, String timeCol) throws NodataFoundException {

        String dateCriterium = table + "." + timeCol + " >= '" + DateConverter.getSQLDateString(time.getStart()) + "' AND " + table + "." + timeCol + " <= '" + DateConverter.getSQLDateString(time.getEnd()) + "'";
        String query = "SELECT " + columns + " FROM " + table + " " + context.getReferences() + (criterias.getKeys().length > 0 ? " WHERE " : "");

        for (int i = 0; i < criterias.getKeys().length; i++) {
            Object object = criterias.getValues()[i];
            String column = criterias.getKeys()[i];
            query += table + "." + column + "=" + String.valueOf(object);

            if ((i + 1) != criterias.getValues().length) {
                query += " AND ";
            }
        }
        if (criterias.getKeys().length > 0 && !query.endsWith("AND ")) {
            query += " AND ";
        }
        query += context.getConditions(false).substring(6, context.getConditions(false).length()) + " AND ";
        query += dateCriterium;
        query += criterias.getOrder();
        ReturnValue p = freeSelectQuery(query, mpv5.usermanagement.MPSecurityManager.VIEW, null);
        if (p.hasData()) {
            return p.getData();
        } else {
            throw new NodataFoundException(context);
        }
    }

    /**
     *
     * @param columns column1, column2, column3...
     * @param criterias
     * @param time
     * @param timeCol
     * @return
     * @throws NodataFoundException
     */
    public ReturnValue select(String columns, QueryCriteria2 criterias, vTimeframe time, String timeCol) throws NodataFoundException {
        String dateCriterium = table + "." + timeCol + " >= '" + DateConverter.getSQLDateString(time.getStart()) + "' AND " + table + "." + timeCol + " <= '" + DateConverter.getSQLDateString(time.getEnd()) + "'";
        String query = "SELECT " + columns + " FROM " + table + " " + context.getReferences() + " WHERE ";

        if (criterias.getQuery().length() > 6) {
            query += criterias.getQuery() + " AND ";
        }
        query += context.getConditions(criterias.getIncludeInvisible()).substring(6, context.getConditions(criterias.getIncludeInvisible()).length()) + " AND ";
        query += dateCriterium;
        query += criterias.getOrder();
        ReturnValue p = freeSelectQuery(query, mpv5.usermanagement.MPSecurityManager.VIEW, null);
        if (p.hasData()) {
            return p;
        } else {
            throw new NodataFoundException(context);
        }
    }

    /**
     *
     * @param columns column1, column2, column3...
     * @param criterias
     * @return
     * @throws NodataFoundException
     */
    public ReturnValue select(String columns, QueryCriteria2 criterias) throws NodataFoundException {
        String query = "SELECT " + columns + " FROM " + table + " " + context.getReferences() + " WHERE ";

        if (criterias.getQuery().length() > 6) {
            query += criterias.getQuery() + " AND ";
        }
        query += context.getConditions(criterias.getIncludeInvisible()).substring(6, context.getConditions(criterias.getIncludeInvisible()).length());
        query += criterias.getOrder();
        ReturnValue p = freeSelectQuery(query, mpv5.usermanagement.MPSecurityManager.VIEW, null);
        if (p.hasData()) {
            return p;
        } else {
            throw new NodataFoundException(context);
        }
    }

    /**
     *
     * @param columns column1, column2, column3...
     * @param criterias
     * @return
     * @throws NodataFoundException
     */
    public List<Integer> selectIds(QueryCriteria2 criterias) throws NodataFoundException {
        ReturnValue data = select("ids", criterias);
        if (data.getData().length == 0) {
            throw new NodataFoundException(context);
        } else {
            List<Integer> l = new ArrayList<Integer>();
            List<Object[]> d = data.getDataAsList();
            try {
                for (int i = 0; i < d.size(); i++) {
                    l.add(Integer.valueOf(d.get(i)[0].toString()));
                }
            } catch (Exception exception) {
                Log.Debug(exception);
            } finally {
                return l;
            }
        }
    }

    /**
     *
     * @param columns column1, column2, column3...
     * @param criterias
     * @return
     * @throws NodataFoundException
     */
    public List<Integer> selectIds(QueryCriteria criterias) throws NodataFoundException {
        Object[][] data = select("ids", criterias);
        if (data.length == 0) {
            throw new NodataFoundException(context);
        } else {
            List<Integer> l = new ArrayList<Integer>();
            try {
                for (int i = 0; i < data.length; i++) {
                    l.add(Integer.valueOf(data[i][0].toString()));
                }
            } catch (Exception exception) {
                Log.Debug(exception);
            } finally {
                return l;
            }
        }
    }

    /**
     * Requires 'dateadded' column
     *
     * @param columns column1, column2, column3...
     * @param criterias
     * @param time
     * @return
     * @throws NodataFoundException
     */
    public Object[][] select(String columns, QueryCriteria criterias, vTimeframe time) throws NodataFoundException {
        return select(columns, criterias, time, "dateadded");
    }

    /**
     * Requires 'dateadded' column
     *
     * @param columns
     * @param criterias
     * @param time
     * @return
     * @throws NodataFoundException
     */
    public ReturnValue select(String columns, QueryCriteria2 criterias, vTimeframe time) throws NodataFoundException {
        return select(columns, criterias, time, "dateadded");
    }

    /**
     * Convenience method to retrieve * from where the criterias match
     *
     * @param criterias
     * @return
     * @throws mpv5.db.common.NodataFoundException
     */
    public ReturnValue select(QueryCriteria criterias) throws NodataFoundException {
        String query = "SELECT * FROM " + table + " " + context.getReferences() + " WHERE ";
        String[] keys = criterias.getKeys();
        for (int i = 0; i < keys.length; i++) {
            String column = keys[i];
            SaveString v = criterias.getValue(column);
            //a text: escaped, with a ' also its old form (see SqlText)
            query += "'".equals(v.getWrapper()) ? SqlText.equalsText(column, v.getRaw()) : column + "=" + v;

            if ((i + 1) != keys.length) {
                query += " AND ";
            } else {
                query += " AND " + context.getConditions(criterias.getIncludeInvisible()).substring(6, context.getConditions(criterias.getIncludeInvisible()).length());
            }
        }

        query += criterias.getOrder();
        ReturnValue data = freeSelectQuery(query, mpv5.usermanagement.MPSecurityManager.VIEW, null);
        if (!data.hasData()) {
            throw new NodataFoundException(context);
        } else {
            return data;
        }
    }

    /**
     * This is a convenience method to retrieve data such as "SELECT * FROM
     * table"
     *
     * @return All rows in the current context
     * @throws NodataFoundException
     */
    public ReturnValue select(boolean includeDeleted) throws NodataFoundException {
        ReturnValue data = freeSelectQuery("SELECT * FROM " + table + " " + context.getConditions(includeDeleted), mpv5.usermanagement.MPSecurityManager.VIEW, null);
        if (data.getData().length == 0) {
            throw new NodataFoundException(context);
        } else {
            return data;
        }
    }

    /**
     * This is a convenience method to retrieve data such as "SELECT ids FROM
     * table"
     *
     * @return All rows in the current context
     * @throws NodataFoundException
     */
    public List<Integer> selectIds(boolean includeDeleted) throws NodataFoundException {
        ReturnValue data = freeSelectQuery("SELECT ids FROM " + table + " " + context.getConditions(includeDeleted), mpv5.usermanagement.MPSecurityManager.VIEW, null);
        if (data.getData().length == 0) {
            throw new NodataFoundException(context);
        } else {
            List<Integer> l = new ArrayList<Integer>();
            List<Object[]> d = data.getDataAsList();
            try {
                for (int i = 0; i < d.size(); i++) {
                    l.add(Integer.valueOf(d.get(i)[0].toString()));
                }
            } catch (Exception exception) {
                Log.Debug(exception);
            } finally {
                return l;
            }
        }
    }

    /**
     *
     * @param columns If null, the column specified with "needle" is returned
     * @param needle
     * @param value
     * @param exactMatch
     * @return <i><b>Omits trashed datasets implicitly</b></i>
     */
    public Object[] getValuesFor(String[] columns, String needle, String value, boolean exactMatch) {
        String cols = needle;
        if (columns != null) {
            cols = "";
            for (int i = 0; i < columns.length; i++) {
                String string = columns[i];
                cols += string + ",";
            }
            cols = cols.substring(0, cols.length() - 1);
        }
        String f = " = '";
        String g = "'";

        if (!exactMatch) {
            f = " LIKE '%";
            g = "%'";
        }

        if (context != null) {
            if (value == null) {
                return ArrayUtilities.ObjectToSingleColumnArray(freeSelectQuery("SELECT " + cols + " FROM " + table + " " + context.getReferences() + " WHERE " + context.getConditions(false).substring(6, context.getConditions(false).length()), mpv5.usermanagement.MPSecurityManager.VIEW, null).getData());
            } else {
                return ArrayUtilities.ObjectToSingleColumnArray(freeSelectQuery("SELECT " + cols + " FROM " + table + " " + context.getReferences() + " WHERE " + needle + f + value + g + " AND " + context.getConditions(false).substring(6, context.getConditions(false).length()), mpv5.usermanagement.MPSecurityManager.VIEW, null).getData());
            }
        } else if (value == null) {
            return ArrayUtilities.ObjectToSingleColumnArray(freeSelectQuery("SELECT " + cols + " FROM " + table + " " + context.getReferences(), mpv5.usermanagement.MPSecurityManager.VIEW, null).getData());
        } else {
            return ArrayUtilities.ObjectToSingleColumnArray(freeSelectQuery("SELECT " + cols + " FROM " + table + " " + context.getReferences() + "  WHERE " + needle + f + value + g, mpv5.usermanagement.MPSecurityManager.VIEW, null).getData());
        }
    }

    /**
     *
     * @param what column1, column2, column3...
     * @param where
     * @param datecolumn
     * @param zeitraum
     * @return
     */
    public Object[][] select(String what, String[] where, String datecolumn, vTimeframe zeitraum) {
        String dateCriterium = datecolumn + " >= '" + DateConverter.getSQLDateString(zeitraum.getStart()) + "' AND " + datecolumn + " <= '" + DateConverter.getSQLDateString(zeitraum.getEnd()) + "'";
        String query;
        if (where != null) {
            query = "SELECT " + what + " FROM " + table + " WHERE " + eq(where[0], where) + " AND " + dateCriterium;
        } else {
            query = "SELECT " + what + " FROM " + table + "  WHERE " + dateCriterium;
        }
        return freeSelectQuery(query, mpv5.usermanagement.MPSecurityManager.VIEW, null).getData();
    }

    /**
     *
     * @param what column1, column2, column3...
     * @param where
     * @param zeitraum
     * @param additionalCondition
     * @return
     */
    public ArrayList<Double> selectYearlySums(String what, String[] where, vTimeframe zeitraum, String additionalCondition) {

        Date temdate = zeitraum.getStart();
        ArrayList<Double> values = new ArrayList<java.lang.Double>();
        String query;
        do {
            String str = "AND datum BETWEEN '" + DateConverter.getSQLDateString(temdate) + "' AND '" + DateConverter.getSQLDateString(DateConverter.addYear(temdate)) + "'";

            if (where != null) {
                query = "SELECT SUM(" + what + ") FROM " + table + " WHERE " + eq(where[0], where) + " " + "  " + str + " " + additionalCondition;
            } else {
                query = "SELECT SUM(" + what + ") FROM " + table + "  " + str + " " + additionalCondition;
            }

            Object[][] o = freeSelectQuery(query, mpv5.usermanagement.MPSecurityManager.VIEW, null).getData();
            if (o != null && o[0][0] != null && !o[0][0].equals("null")) {
                values.add(Double.valueOf(String.valueOf(o[0][0])));
            } else {
                values.add(0d);
            }
            temdate = DateConverter.addMonth(temdate);
        } while (temdate.before(zeitraum.getEnd()));

        return values;

    }

    /**
     *
     * @param what column1, column2, column3...
     * @param where
     * @param zeitraum
     * @param additionalCondition
     * @return
     */
    public ArrayList<Double> selectMonthlySums(String what, String[] where, vTimeframe zeitraum, String additionalCondition) {

        Date temdate = zeitraum.getStart();
        ArrayList<Double> values = new ArrayList<java.lang.Double>();
        String query;
        do {
            String str = "AND datum BETWEEN '" + DateConverter.getSQLDateString(temdate) + "' AND '" + DateConverter.getSQLDateString(DateConverter.addMonth(temdate)) + "'";

            if (where != null) {
                query = "SELECT SUM(" + what + ") FROM " + table + " WHERE " + eq(where[0], where) + " " + "  " + str + " " + additionalCondition;
            } else {
                query = "SELECT SUM(" + what + ") FROM " + table + "  " + str + " " + additionalCondition;
            }

            Object[][] o = freeSelectQuery(query, mpv5.usermanagement.MPSecurityManager.VIEW, null).getData();
            if (o != null && o[0][0] != null && !o[0][0].equals("null")) {
                Log.Debug(this, "Summe: " + o[0][0]);
                values.add(Double.valueOf(String.valueOf(o[0][0])));
            } else {
                Log.Debug(this, "Summe: " + 0);
                values.add(0d);
            }
            temdate = DateConverter.addMonth(temdate);
        } while (temdate.before(zeitraum.getEnd()));

        return values;

    }

    /**
     *
     * @param what column1, column2, column3...
     * @param where
     * @param leftJoinTable
     * @param leftJoinKey
     * @param order
     * @param like
     * @return
     */
    public Object[][] select(String what, String[] where, String leftJoinTable, String leftJoinKey, String order, Boolean like) {
//        start();
        String query;
        String l1 = "";
        String l2 = "";
        String k = " = ";
        String j = "";

        String wher = "";
        java.util.Date date;

        if (like != null) {
            if (like) {
                if (where != null && where[0].endsWith("datum")) {
                    k = " BETWEEN ";
                    date = DateConverter.getDate(where[1]);
                    where[1] = "'" + DateConverter.getSQLDateString(date) + "'" + " AND " + "'" + DateConverter.getSQLDateString(DateConverter.addMonth(date)) + "'";
                    where[2] = " ";
                } else {
                    l1 = "%";
                    l2 = "%";
                    k = " LIKE ";
                }
            }
        }

        if (where != null) {

            query = "SELECT " + what + " FROM " + table
                    + " LEFT OUTER JOIN " + leftJoinTable + " ON " + table + "." + leftJoinKey + " = " + leftJoinTable + ".ids"
                    + " WHERE " + cond(table + "." + where[0], k, l1, l2, where, false) + " ORDER BY " + table + "." + order;
        } else {
            query = "SELECT " + what + " FROM " + table
                    + " LEFT OUTER JOIN  " + leftJoinTable + " ON "
                    + table + "." + leftJoinKey + " = " + leftJoinTable + ".ids "
                    + "  ORDER BY " + table + "." + order;
        }

        return freeSelectQuery(query, mpv5.usermanagement.MPSecurityManager.VIEW, null).getData();
    }

    /**
     * Count rows in a time frame
     *
     * @param date1
     * @param date2
     * @return
     */
    public int selectCountBetween(java.util.Date date1, java.util.Date date2) throws SQLException {
        return selectCount("dateadded", "BETWEEN '" + DateConverter.getSQLDateString(date1) + "' AND '" + DateConverter.getSQLDateString(date2) + "'");
    }

    /**
     * Set the table for the current connection. Usually only used inside the
     * <code>Clone</code> method of {@link QueryHandler}
     *
     * @param newTable
     */
    protected void setTable(String newTable) {
        this.table = newTable;
        if (DatabaseConnection.getPrefix() != null && DatabaseConnection.getPrefix().equals("null")) {
            this.table = DatabaseConnection.getPrefix() + table;
        }
    }

    /**
     * Sets the table and the context for the current connection. Don't use
     * this.
     *
     * @param newTable
     */
    public void setTable2(String newTable) {
        this.table = newTable;
        if (DatabaseConnection.getPrefix() != null && DatabaseConnection.getPrefix().equals("null")) {
            this.table = DatabaseConnection.getPrefix() + table;
        }
        this.context = Context.getMatchingContext(newTable);
        if (this.context == null) {
            this.context = Context.DEFAULT;
            this.context.setDbIdentity(newTable);
        }
    }

    /**
     * The current table name as specified by the current {@link Context}, or {@link #setTable(java.lang.String)
     * }, {@link #setTable2(java.lang.String) }
     *
     * @return The current table name
     */
    public String getTable() {
        return table;
    }

    /**
     * Set a wait-cursor during database transactions (if not cloned for silent
     * transactions)
     *
     * @param main A frame window
     */
    public static void setWaitCursorFor(JFrame main) {
        comp = main;
    }

    /**
     * Set a progressbar during database transactions
     *
     * @param progressBar
     */
    public static void setProgressbar(JProgressBar progressBar) {
        progressbar = progressBar;
    }

    /**
     * This will flush the table of the current context, be careful! This should
     * never be triggered by a user, the user right will not be checked!
     *
     * @param dbIdentity
     */
    public void truncate(String dbIdentity) {
        freeQuery(table, MPSecurityManager.SYSTEM_RIGHT, "Truncating table: " + table);
    }

    /**
     * Checks the uniqueness of the data
     *
     * @param vals
     * @param uniquecols
     * @return
     */
    public boolean checkUniqueness(QueryData vals, int[] uniquecols) {
        String[] values = vals.getKeys();

        if (uniquecols != null) {
            for (int i = 0; i < uniquecols.length; i++) {
                int j = uniquecols[i];
                //qualify the column, the context may join tables with the same column name (e.g. cnumber)
                String column = values[j].contains(".") ? values[j] : table + "." + values[j];
                Object[][] val = select(column, new String[]{values[j], vals.getValue(values[j]).getRaw(), vals.getValue(values[j]).getWrapper()});
                if (val != null && val.length > 0) {
                    mpv5.YabsViewProxy.instance().addMessage(Messages.VALUE_ALREADY_EXISTS + vals.getValue(values[j]).getRaw(), Color.RED);
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Checks the uniqueness of STRING data
     *
     * @param column
     * @param value
     * @return
     */
    public boolean checkUniqueness(String column, String value) {
        QueryData t = new QueryData();
        t.add(column, value);
        return checkUniqueness(t, new int[]{0});
    }
    private static final java.util.concurrent.atomic.AtomicInteger RUNNING_JOBS = new java.util.concurrent.atomic.AtomicInteger();
    private static Thread JOB_WATCHDOG;

    /**
     * Invoked after running a database query (usually done automatically)
     */
    protected void stop() {
        if (!runInBackground) {
            //10 ms later on the EDT (avoids cursor flickering) - with a timer: the EDT
            //itself slept 10 ms after every query before (seconds of a blocked UI)
            javax.swing.Timer later = new javax.swing.Timer(10, e -> {
                if (RUNNING_JOBS.get() <= 1) {
                    if (comp != null) {
                        comp.setCursor(Cursor.getPredefinedCursor(Cursor.DEFAULT_CURSOR));
                    }
                    progressbar.setValue(0);
                    mpv5.ui.modern.Edt.setIndeterminate(progressbar, false);
                }
                RUNNING_JOBS.decrementAndGet();
            });
            later.setRepeats(false);
            later.start();
        }
    }

    private void start() {
        ensureOpen();
        if (JOB_WATCHDOG == null) {
            JOB_WATCHDOG = new Thread(new Watchdog());
            JOB_WATCHDOG.start();
        }
        if (!runInBackground) {
            int jobs = RUNNING_JOBS.incrementAndGet();
            if (jobs > 5) {
                if (comp != null) {
                    comp.setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
                }
            }
            progressbar.setMaximum(jobs);
        }
    }

    /**
     * Returns exactly one value from a column
     *
     * @param columnName The column where to take the result from
     * @param compareColumn The column to compare
     * @param compareValue The value to compare to
     * @return A value
     * @throws NodataFoundException
     */
    public Object getValue(String columnName, String compareColumn, Object compareValue) throws NodataFoundException {
        String quote = "";
        if (compareValue instanceof String) {
            quote = "'";
        } else if (compareValue instanceof Date) {
            quote = "'";
            compareValue = DateConverter.getSQLDateString((Date) compareValue);
        }
        return selectLast(columnName, new String[]{compareColumn, compareValue.toString(), quote})[0];
    }

    /**
     * Returns map view of the found {@link DatabaseObject} with the given ID in
     * the current {@link Context}
     *
     * @param id
     * @return A HashMap
     * @throws NodataFoundException If no Object with the given ID was found in
     * the current Context
     */
    public Map<String, String> getValuesFor(int id) throws NodataFoundException {
        ReturnValue rv = select(id);
        String[] cols = rv.getColumnnames();
        Object[][] data = rv.getData();
        HashMap<String, String> map = new HashMap<String, String>(data[0].length);
        for (int i = 0; i < data[0].length; i++) {
            map.put(cols[i], String.valueOf(data[0][i]));
        }
        return map;
    }
    /**
     * This string is used to replace backslashes in sql queries (if escaping is
     * enabled)
     */
    public final static String BACKSLASH_REPLACEMENT_STRING = "<removedbackslash>";

    /**
     * @param text read from the database
     * @return the text with the "&lt;removedbackslash&gt;" of older versions as \\
     */
    static String rescapeBackslashes(String text) {
        return text.indexOf('<') < 0 ? text : text.replace(BACKSLASH_REPLACEMENT_STRING, "\\");
    }

    /**
     * Checks if any data which would match the given criteria is existing in
     * the database
     *
     * @param qc
     * @return true if matching data was found
     */
    public boolean checkExistance(QueryCriteria2 qc) {
        return selectCount(qc) > 0;
    }

    /*private byte[] blobToByteArray(final Reader characterStream) throws SQLException, IOException {
    //byte[] is for BLOB data (or char[]?)
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    Writer writer = new OutputStreamWriter(baos, "utf-8");
    char[] buffer = new char[4096];
    for (int count = 0; (count = characterStream.read(buffer)) != -1;) {
    writer.write(buffer, 0, count);
    }
    writer.close();
    return baos.toByteArray();
    }*/
    private static String ivpquery = "INSERT INTO " + Context.getValueProperties().getDbIdentity()
            + "(value, cname, classname, objectids, contextids, intaddedby, dateadded, groupsids )"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?)";
    private static String uvpquery = "UPDATE " + Context.getValueProperties().getDbIdentity() + " SET "
            + "value = ?, "
            + "cname= ?, "
            + "classname= ?, "
            + "objectids= ?, "
            + "contextids= ?, "
            + "intaddedby= ?, "
            + "dateadded= ?, "
            + "groupsids= ? "
            + "WHERE " + Context.getValueProperties().getDbIdentity() + ".ids = ?";

    private void createPs() {
        try {
            ivpps = sqlConn.prepareStatement(ivpquery, DatabaseConnection.generatedKeys(ivpquery));
            uvpps = sqlConn.prepareStatement(uvpquery, DatabaseConnection.generatedKeys(uvpquery));
        } catch (SQLException ex) {
            Log.Debug(this, ex.getMessage());
        }
    }

    class Watchdog implements Runnable {

        @Override
        @SuppressWarnings("SleepWhileInLoop")
        public void run() {
            int oldValue = 0;
            while (true) {
                int jobs = RUNNING_JOBS.get();
                if (jobs != oldValue) {
                    progressbar.setValue(jobs);
                    oldValue = jobs;
                }
                try {
                    Thread.sleep(33);
                } catch (InterruptedException ex) {
                    mpv5.logging.Log.Debug(ex);
                }
            }
        }
    }

    /**
     * Count the rows of the current table
     *
     * @return
     * @throws SQLException
     */
    public Integer getCount() throws SQLException {
        int i = selectCount(null, null);
        i = (i < 0) ? -i : i;
        return i;
    }

    /**
     * Insert values to db
     *
     * @param what : {set, value, "'"} this.insert("name,wert", "'Sprache
     * (Waehrung, z.B. Schweiz: de_CH' ,'de_DE'");
     * @param jobmessage The message to be displayed after a successful run
     * @return id of inserted row
     */
    public int insert(QueryData what, String jobmessage) {
        //a prepared statement with typed values: nothing to escape
        java.util.List<Object> params = new java.util.ArrayList<Object>();
        StringBuilder cols = new StringBuilder();
        StringBuilder vals = new StringBuilder();
        for (String key : what.getKeys()) {
            cols.append(cols.length() == 0 ? "" : ", ").append(key);
            vals.append(vals.length() == 0 ? "" : ", ").append(placeholder(what, key, params));
        }
        String query = "INSERT INTO " + table + " (" + cols + ") VALUES (" + vals + ")";
        ReturnValue r = preparedUpdate(query, params, mpv5.usermanagement.MPSecurityManager.CREATE_OR_DELETE, jobmessage);
        return r == null ? -1 : r.getId();
    }

    /**
     * @param what
     * @param params the values of the "?" so far, the value of this key is
     * added
     * @return "?" or NULL
     */
    private static String placeholder(QueryData what, String key, java.util.List<Object> params) {
        Object v = what.getTyped(key);
        if (v == null) {
            return "NULL";
        }
        params.add(v);
        return "?";
    }

    /**
     * @param what
     * @param params filled with the values
     * @return "a = ?, b = ?"
     */
    private static String setClause(QueryData what, java.util.List<Object> params) {
        StringBuilder c = new StringBuilder();
        for (String key : what.getKeys()) {
            c.append(c.length() == 0 ? "" : ", ").append(key).append(" = ").append(placeholder(what, key, params));
        }
        return c.toString();
    }

    /**
     * Sets a value of a prepared statement with its type
     */
    private static void bind(PreparedStatement ps, int i, Object v) throws SQLException {
        if (v instanceof String) {
            if (ConnectionTypeHandler.getDriverType() != null && ConnectionTypeHandler.getDriverType() == ConnectionTypeHandler.POSTGRES) {
                //like a '...' literal: the server takes it as the type of the column ('5' into a number, a date into a timestamp)
                ps.setObject(i, v, java.sql.Types.OTHER);
            } else {
                ps.setString(i, (String) v);
            }
        } else if (v instanceof Integer) {
            ps.setInt(i, (Integer) v);
        } else if (v instanceof Long) {
            ps.setLong(i, (Long) v);
        } else if (v instanceof Short) {
            ps.setShort(i, (Short) v);
        } else if (v instanceof java.math.BigDecimal) {
            ps.setBigDecimal(i, (java.math.BigDecimal) v);
        } else if (v instanceof Double || v instanceof Float) {
            ps.setDouble(i, ((Number) v).doubleValue());
        } else if (v instanceof Number) {
            ps.setBigDecimal(i, new java.math.BigDecimal(v.toString()));
        } else if (v instanceof java.sql.Timestamp) {
            ps.setTimestamp(i, (java.sql.Timestamp) v);
        } else {
            ps.setString(i, String.valueOf(v));
        }
    }

    /**
     * An INSERT, UPDATE ... with "?" for the values: checks the rights like
     * {@link #freeUpdateQuery(String, int, String)}
     *
     * @param query
     * @param params the values of the "?"
     * @param action
     * @param jobmessage
     * @return the id of an inserted row and the count of changed rows, null on
     * an error
     */
    private ReturnValue preparedUpdate(String query, java.util.List<Object> params, int action, String jobmessage) {
        if (!mpv5.usermanagement.MPSecurityManager.check(context, action)) {
            Log.Debug(this, Messages.SECURITYMANAGER_DENIED
                    + mpv5.usermanagement.MPSecurityManager.getActionName(action) + Messages.CONTEXT + context.getDbIdentity());
            Popup.warn(Messages.SECURITYMANAGER_DENIED
                    + mpv5.usermanagement.MPSecurityManager.getActionName(action) + Messages.CONTEXT + context.getDbIdentity());
            return new ReturnValue(-1, new Object[0][0], new String[0]);
        }
        updateStatistics(query);
        start();
        ReturnValue retval = null;
        int wantKeys = DatabaseConnection.generatedKeys(query);
        try (PreparedStatement ps = sqlConn.prepareStatement(query, wantKeys)) {
            for (int i = 0; i < params.size(); i++) {
                bind(ps, i + 1, params.get(i));
            }
            if (Log.isDebugging()) {
                Log.Debug(this, "preparedUpdate::" + query + " " + params);
            }
            ps.executeUpdate();
            int id = -1;
            if (wantKeys == Statement.RETURN_GENERATED_KEYS) {
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    if (keys != null && keys.next()) {
                        id = keys.getInt(1);
                    }
                } catch (SQLException e) {
                    Log.Debug(e);
                }
            }
            retval = new ReturnValue(id, null, null);
            retval.setUpdateCount(ps.getUpdateCount());
        } catch (SQLException ex) {
            jobmessage = Messages.ERROR_OCCURED.toString();
            Log.Debug(this, "Database Error (preparedUpdate) :" + ex.getMessage() + "\n" + query + " " + params);
        } finally {
            stop();
        }
        if (jobmessage != null && retval != null) {
            mpv5.YabsViewProxy.instance().addMessage(jobmessage);
            retval.setMessage(jobmessage);
        }
        return retval;
    }
    private final Object uvppsLock = new Object();
    private final Object psHistoryLock = new Object();
    private final Object ivppsLock = new Object();

    /**
     * Does an insert
     *
     * @param blobData [columnName, blobData]
     * @param data
     * @param jobmessage
     * @return The id of the inserted row
     */
    public int insertValueProperty(InputStream blobData, QueryData data, String jobmessage) {
        synchronized (ivppsLock) {
            try {
                ensureOpen();
                if (ivpps == null || ivpps.isClosed() || ivpps.getConnection() != sqlConn || !ivpps.getConnection().isValid(333)) {
                    createPs();
                }
            } catch (SQLException ex) {
                Logger.getLogger(QueryHandler.class.getName()).log(Level.SEVERE, null, ex);
                createPs();
            }
            ResultSet keys;
            int id = -1;

            try {
                start();
                //a byte stream, not setBlob: PostgreSQL would use its large object API (needs a transaction, stores an OID)
                ivpps.setBinaryStream(1, blobData);
                ivpps.setString(2, data.getValue("cname").getRaw());
                ivpps.setString(3, data.getValue("classname").getRaw());
                ivpps.setInt(4, Integer.valueOf(data.getValue("objectids").toString()));
                ivpps.setInt(5, Integer.valueOf(data.getValue("contextids").toString()));
                ivpps.setInt(6, mpv5.db.objects.User.getCurrentUser().getID());
                ivpps.setDate(7, new java.sql.Date(new Date().getTime()));
                ivpps.setInt(8, Integer.valueOf(data.getValue("groupsids").toString()));
                ivpps.execute();
                if (!sqlConn.getAutoCommit()) {
                    sqlConn.commit();
                }
                try {
                    keys = ivpps.getGeneratedKeys();
                    if (keys != null && keys.next()) {
                        id = keys.getInt(1);
                    }
                } catch (SQLException sQLException) {
                    Log.Debug(sQLException);
                }

            } catch (Exception ex) {
                Log.Debug(this, "Datenbankfehler: " + ivpquery);
                Log.Debug(this, ex);
                //Popup.error(ex);
                jobmessage = Messages.ERROR_OCCURED.toString();
            } finally {
                stop();
            }
            if (viewToBeNotified != null) {
                viewToBeNotified.refresh();
            }
            if (jobmessage != null) {
                mpv5.YabsViewProxy.instance().addMessage(jobmessage);
            }

            return id;
        }
    }

    /**
     * Does an insert
     *
     * @param ids
     * @param blobData [columnName, blobData]
     * @param data
     * @param jobmessage
     */
    public void updateValueProperty(int ids, InputStream blobData, QueryData data, String jobmessage) {
        synchronized (uvppsLock) {
            try {
                ensureOpen();
                if (uvpps == null || uvpps.isClosed() || uvpps.getConnection() != sqlConn || !uvpps.getConnection().isValid(333)) {
                    createPs();
                }
            } catch (SQLException ex) {
                Logger.getLogger(QueryHandler.class.getName()).log(Level.SEVERE, null, ex);
                createPs();
            }

            try {
                start();
                uvpps.setBinaryStream(1, blobData);
                uvpps.setString(2, data.getValue("cname").getRaw());
                uvpps.setString(3, data.getValue("classname").getRaw());
                uvpps.setInt(4, Integer.valueOf(data.getValue("objectids").toString()));
                uvpps.setInt(5, Integer.valueOf(data.getValue("contextids").toString()));
                uvpps.setInt(6, mpv5.db.objects.User.getCurrentUser().getID());
                uvpps.setDate(7, new java.sql.Date(new Date().getTime()));
                uvpps.setInt(8, Integer.valueOf(data.getValue("groupsids").toString()));
                uvpps.setInt(9, ids);
                uvpps.execute();
                if (!sqlConn.getAutoCommit()) {
                    sqlConn.commit();
                }
            } catch (Exception ex) {
                Log.Debug(this, "Datenbankfehler: " + uvpquery);
                Log.Debug(this, ex);
                //Popup.error(ex);
                jobmessage = Messages.ERROR_OCCURED.toString();
            } finally {
                stop();
            }
            if (viewToBeNotified != null) {
                viewToBeNotified.refresh();
            }
            if (jobmessage != null) {
                mpv5.YabsViewProxy.instance().addMessage(jobmessage);
            }
        }
    }

    /**
     * This is a special insert method for the History feature
     *
     * @param message
     * @param username
     * @param dbidentity
     * @param item
     * @param groupid
     */
    public void insertHistoryItem(String message, String username, String dbidentity, int item, int groupid) {
        synchronized (psHistoryLock) {
            try {
                if (psHistory == null || psHistory.isClosed() || psHistory.getConnection() != sqlConn) {
                    try {
                        String query = "INSERT INTO " + Context.getHistory().getDbIdentity() + " (cname, username, dbidentity, intitem, groupsids, dateadded) VALUES (?, ?, ?, ?, ?, ?)";
                        psHistory = sqlConn.prepareStatement(query, DatabaseConnection.generatedKeys(query));
                    } catch (SQLException ex) {
                        mpv5.logging.Log.Debug(ex);//Logger.getLogger(QueryHandler.class.getName()).log(Level.SEVERE, null, ex);
                    }
                }
                psHistory.setString(1, message);
                psHistory.setString(2, username);
                psHistory.setString(3, dbidentity);
                psHistory.setInt(4, item);
                psHistory.setInt(5, groupid);
                psHistory.setDate(6, new java.sql.Date(new java.util.Date().getTime()));
                psHistory.execute();
            } catch (SQLException ex) {
                mpv5.logging.Log.Debug(ex);//Logger.getLogger(QueryHandler.class.getName()).log(Level.SEVERE, null, ex);
            }
        }
    }
    private static PreparedStatement psHistory;

    private static final String IDENT_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_";

    private static String sanitizeIdentifier(String raw, String fallback) {
        if (raw == null || raw.isEmpty()) {
            return fallback;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            int idx = IDENT_CHARS.indexOf(raw.charAt(i));
            if (idx < 0) {
                return fallback;
            }
            sb.append(IDENT_CHARS.charAt(idx));
        }
        return sb.toString();
    }

    /**
     * @return the configured table prefix, or "" if none is set (null, empty,
     * the text "null") or if it is not a plain SQL identifier (letters,
     * digits, underscore)
     */
    static String validPrefix() {
        String p = DatabaseConnection.getPrefix();
        if (p == null) {
            return "";
        }
        p = p.trim();
        if (p.isEmpty() || p.equalsIgnoreCase("null")) {
            return "";
        }
        return sanitizeIdentifier(p, "");
    }

    /**
     * @return the table of the record locks, with the table prefix
     */
    static String lockTable() {
        String t = sanitizeIdentifier(Context.getLock().getDbIdentity(), Context.IDENTITY_LOCK);
        return validPrefix() + t;
    }

    private static String userTable() {
        String t = sanitizeIdentifier(Context.getUser().getDbIdentity(), Context.IDENTITY_USERS);
        return validPrefix() + t;
    }

    /**
     * @param ex
     * @return true if the exception (or one of its causes) is a unique key
     * violation: SQLState 23505 (PostgreSQL, H2, Derby) or SQLState 23000 with
     * error 1062/1586 (MySQL, MariaDB)
     */
    static boolean isDuplicateKey(SQLException ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof SQLException) {
                SQLException s = (SQLException) t;
                String state = s.getSQLState();
                if ("23505".equals(state)) {
                    return true;
                }
                if ("23000".equals(state) && (s.getErrorCode() == 1062 || s.getErrorCode() == 1586)) {
                    return true;
                }
                if (s.getNextException() != null && s.getNextException() != s && isDuplicateKey(s.getNextException())) {
                    return true;
                }
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    /**
     * Inserts a record lock (one row per record in the lock table, unique by
     * table and id). The lock belongs to one running program (instance, in
     * reserve1); reserve2 holds the time of its last heartbeat. A lock whose
     * heartbeat is older than staleBefore (a program that crashed) is taken
     * over.
     *
     * @param context the table of the record
     * @param id the record
     * @param user the user who gets the lock
     * @param instance the id of this program instance
     * @param now the heartbeat time written
     * @param staleBefore locks with an older heartbeat are abandoned
     * @return true if the record is locked for this instance now (also if it
     * held the lock already), false if the lock could not be written because
     * of a database error (logged; the record is not locked, but not
     * read-only either)
     * @throws UnableToLockException if another instance holds the lock
     */
    protected boolean insertLock(Context context, int id, User user, String instance, long now, long staleBefore) throws UnableToLockException {
        final String table = context.getDbIdentity();
        final int uid = user.__getIDS();
        SQLException last = null;
        boolean tookOver = false;
        //a second try with a new connection: the connection may have been closed
        //by the server (MySQL wait_timeout) or the network; one more after an
        //abandoned lock was removed
        for (int attempt = 0; attempt < 3; attempt++) {
            ensureOpen();
            try {
                try (PreparedStatement ps = sqlConn.prepareStatement(
                        "INSERT INTO " + lockTable() + " (cname, rowid, usersids, reserve1, reserve2) VALUES (?, ?, ?, ?, ?)")) {
                    ps.setString(1, table);
                    ps.setLong(2, id);
                    ps.setLong(3, uid);
                    ps.setString(4, instance);
                    ps.setString(5, beat(now));
                    ps.executeUpdate();
                }
                commitIfNeeded();
                //without the unique key (an old MyISAM table without index) two programs could
                //insert a lock for the same record: the first lock wins
                Object[] first = selectLockRow(table, id);
                if (first != null && !instance.equals(first[1])) {
                    deleteLock(table, id, instance);
                    throw new UnableToLockException(context, id, user);
                }
                return true;
            } catch (SQLException ex) {
                if (isDuplicateKey(ex)) {
                    rollbackIfNeeded();
                    Object[] holder = selectLockRowQuietly(table, id);
                    if (holder != null && instance.equals(holder[1])) {
                        Log.Debug(this, "Already locked by this program: " + table + "@" + id);
                        touchLock(table, id, instance, now);
                        return true;
                    }
                    if (holder != null && !tookOver && isStale((String) holder[2], staleBefore)) {
                        //the program holding the lock does not run any more
                        Log.Debug(this, "Taking over the abandoned lock of " + table + "@" + id);
                        tookOver = true;
                        deleteAbandonedLock(table, id, (String) holder[2]);
                        continue;
                    }
                    throw new UnableToLockException(context, id, user);
                }
                last = ex;
                Log.Debug(this, "Lock of " + table + "@" + id + " failed (" + ex.getSQLState() + "/" + ex.getErrorCode() + "): " + ex.getMessage());
                reconnectAfterError();
            }
        }
        Log.Debug(QueryHandler.class, "Unable to write the lock of " + table + "@" + id + ": " + (last == null ? "" : last.getMessage()));
        return false;
    }

    /**
     * Takes over the lock of a record, whoever holds it
     *
     * @param context
     * @param id
     * @param user the new holder
     * @param instance this program instance
     * @param now the heartbeat time written
     * @return true if the record is locked for this instance now
     */
    protected boolean takeOverLock(Context context, int id, User user, String instance, long now) {
        final String table = context.getDbIdentity();
        for (int attempt = 0; attempt < 2; attempt++) {
            ensureOpen();
            try {
                try (PreparedStatement ps = sqlConn.prepareStatement(
                        "DELETE FROM " + lockTable() + " WHERE cname = ? AND rowid = ?")) {
                    ps.setString(1, table);
                    ps.setLong(2, id);
                    ps.executeUpdate();
                }
                commitIfNeeded();
                return insertLock(context, id, user, instance, now, Long.MIN_VALUE);
            } catch (UnableToLockException ex) {
                //locked again by another program in the meantime
                Log.Debug(this, ex.getMessage());
                return false;
            } catch (SQLException ex) {
                Log.Debug(this, "Take over of " + table + "@" + id + " failed: " + ex.getMessage());
                reconnectAfterError();
            }
        }
        return false;
    }

    /**
     * Removes the lock of this program instance from the record
     *
     * @param context
     * @param id
     * @param instance
     * @return true if the statement ran (also if there was no lock)
     */
    protected boolean removeLock(Context context, int id, String instance) {
        for (int attempt = 0; attempt < 2; attempt++) {
            ensureOpen();
            try {
                deleteLock(context.getDbIdentity(), id, instance);
                return true;
            } catch (SQLException ex) {
                Log.Debug(this, "Unlock of " + context.getDbIdentity() + "@" + id + " failed (" + ex.getSQLState() + "/" + ex.getErrorCode() + "): " + ex.getMessage());
                reconnectAfterError();
            }
        }
        return false;
    }

    /**
     * Removes all locks of the user held by this program instance, and all
     * abandoned locks (of programs that do not run any more)
     *
     * @param user
     * @param instance
     * @param staleBefore locks with an older heartbeat are abandoned
     * @return true if the statement ran
     */
    protected boolean removeLocksOf(User user, String instance, long staleBefore) {
        for (int attempt = 0; attempt < 2; attempt++) {
            ensureOpen();
            try (PreparedStatement ps = sqlConn.prepareStatement("DELETE FROM " + lockTable()
                    + " WHERE (usersids = ? AND reserve1 = ?) OR reserve1 IS NULL OR reserve2 IS NULL OR reserve2 < ?")) {
                ps.setLong(1, user.__getIDS());
                ps.setString(2, instance);
                ps.setString(3, beat(staleBefore));
                ps.executeUpdate();
                commitIfNeeded();
                return true;
            } catch (SQLException ex) {
                Log.Debug(this, "Releasing the locks of " + user + " failed: " + ex.getMessage());
                reconnectAfterError();
            }
        }
        return false;
    }

    /**
     * The heartbeat: notes that this program instance still holds its locks
     *
     * @param instance
     * @param now
     * @return true if the statement ran
     */
    protected boolean touchLocks(String instance, long now) {
        for (int attempt = 0; attempt < 2; attempt++) {
            ensureOpen();
            try (PreparedStatement ps = sqlConn.prepareStatement("UPDATE " + lockTable() + " SET reserve2 = ? WHERE reserve1 = ?")) {
                ps.setString(1, beat(now));
                ps.setString(2, instance);
                ps.executeUpdate();
                commitIfNeeded();
                return true;
            } catch (SQLException ex) {
                Log.Debug(this, "Heartbeat of the locks failed: " + ex.getMessage());
                reconnectAfterError();
            }
        }
        return false;
    }

    /**
     * @return the time of the database server (ms), null if it can not be
     * read; all programs use it for the heartbeat of the locks, so the clocks
     * of the computers do not matter
     */
    protected Long databaseTime() {
        for (int attempt = 0; attempt < 2; attempt++) {
            ensureOpen();
            try (PreparedStatement ps = sqlConn.prepareStatement("SELECT CURRENT_TIMESTAMP FROM " + userTable());
                 ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    java.sql.Timestamp t = rs.getTimestamp(1);
                    return t == null ? null : t.getTime();
                }
                return null;
            } catch (SQLException ex) {
                Log.Debug(this, "Reading the time of the database failed: " + ex.getMessage());
                reconnectAfterError();
            }
        }
        return null;
    }

    /**
     * @param context
     * @param id
     * @return the user id, the user name (may be null), the program instance
     * (may be null) and the heartbeat (may be null) of the lock holder of the
     * record, null if the record is not locked (or the lock table can not be
     * read)
     */
    protected Object[] selectLockHolder(Context context, int id) {
        for (int attempt = 0; attempt < 2; attempt++) {
            ensureOpen();
            try (PreparedStatement ps = sqlConn.prepareStatement(
                    "SELECT l.usersids, u.cname, l.reserve1, l.reserve2 FROM " + lockTable() + " l LEFT JOIN "
                            + userTable() + " u ON u.ids = l.usersids"
                            + " WHERE l.cname = ? AND l.rowid = ? ORDER BY l.ids")) {
                ps.setString(1, context.getDbIdentity());
                ps.setLong(2, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return new Object[]{(int) rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4)};
                    }
                    return null;
                }
            } catch (SQLException ex) {
                Log.Debug(this, "Reading the lock of " + context.getDbIdentity() + "@" + id + " failed: " + ex.getMessage());
                reconnectAfterError();
            }
        }
        return null;
    }

    /**
     * @param time ms
     * @return the heartbeat as text of fixed length (compared as text in SQL)
     */
    static String beat(long time) {
        return String.format("%015d", Math.max(0, time));
    }

    /**
     * @param beat the heartbeat of a lock (may be null)
     * @param staleBefore
     * @return true if the lock is abandoned: no heartbeat (also locks of old
     * versions) or an older one
     */
    static boolean isStale(String beat, long staleBefore) {
        if (beat == null || beat.trim().isEmpty()) {
            return true;
        }
        try {
            return Long.parseLong(beat.trim()) < staleBefore;
        } catch (NumberFormatException ex) {
            return true;
        }
    }

    /**
     * @return user id, instance, heartbeat of the first lock of the record
     */
    private Object[] selectLockRow(String table, int id) throws SQLException {
        try (PreparedStatement ps = sqlConn.prepareStatement(
                "SELECT usersids, reserve1, reserve2 FROM " + lockTable() + " WHERE cname = ? AND rowid = ? ORDER BY ids")) {
            ps.setString(1, table);
            ps.setLong(2, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new Object[]{(int) rs.getLong(1), rs.getString(2), rs.getString(3)} : null;
            }
        }
    }

    private Object[] selectLockRowQuietly(String table, int id) {
        try {
            ensureOpen();
            return selectLockRow(table, id);
        } catch (SQLException ex) {
            Log.Debug(this, ex.getMessage());
            return null;
        }
    }

    private void touchLock(String table, int id, String instance, long now) {
        try (PreparedStatement ps = sqlConn.prepareStatement(
                "UPDATE " + lockTable() + " SET reserve2 = ? WHERE cname = ? AND rowid = ? AND reserve1 = ?")) {
            ps.setString(1, beat(now));
            ps.setString(2, table);
            ps.setLong(3, id);
            ps.setString(4, instance);
            ps.executeUpdate();
            commitIfNeeded();
        } catch (SQLException ex) {
            Log.Debug(this, ex.getMessage());
        }
    }

    /**
     * Removes an abandoned lock, unless its heartbeat changed in the meantime
     */
    private void deleteAbandonedLock(String table, int id, String beat) {
        try (PreparedStatement ps = sqlConn.prepareStatement(
                "DELETE FROM " + lockTable() + " WHERE cname = ? AND rowid = ? AND "
                        + (beat == null ? "reserve2 IS NULL" : "reserve2 = ?"))) {
            ps.setString(1, table);
            ps.setLong(2, id);
            if (beat != null) {
                ps.setString(3, beat);
            }
            ps.executeUpdate();
            commitIfNeeded();
        } catch (SQLException ex) {
            Log.Debug(this, ex.getMessage());
        }
    }

    private void deleteLock(String table, int id, String instance) throws SQLException {
        try (PreparedStatement ps = sqlConn.prepareStatement(
                "DELETE FROM " + lockTable() + " WHERE cname = ? AND rowid = ? AND reserve1 = ?")) {
            ps.setString(1, table);
            ps.setLong(2, id);
            ps.setString(3, instance);
            ps.executeUpdate();
        }
        commitIfNeeded();
    }

    private void commitIfNeeded() throws SQLException {
        if (!sqlConn.getAutoCommit()) {
            sqlConn.commit();
        }
    }

    private void rollbackIfNeeded() {
        try {
            //PostgreSQL: a failed statement aborts the open transaction
            if (!sqlConn.getAutoCommit()) {
                sqlConn.rollback();
            }
        } catch (SQLException ex) {
            Log.Debug(this, ex.getMessage());
        }
    }

    /**
     * After an error: if the connection is closed or broken, use the open
     * (or a new) connection
     */
    private void reconnectAfterError() {
        rollbackIfNeeded();
        try {
            if (sqlConn != null && !sqlConn.isClosed() && sqlConn.isValid(2)) {
                return;
            }
        } catch (SQLException ignore) {
            //not valid
        }
        try {
            synchronized (QueryHandler.class) {
                DatabaseConnection c = DatabaseConnection.getConnector();
                if (c == null || c.getConnection() == null) {
                    return;//shut down on purpose
                }
                Connection fresh = c.getConnection();
                if (fresh == sqlConn || fresh.isClosed() || !fresh.isValid(2)) {
                    Log.Print("Database connection is broken, reconnecting");
                    c.reconnect(false);
                    fresh = c.getConnection();
                }
                conn = c;
                sqlConn = fresh;
                if (instance != null && instance != this) {
                    instance.conn = c;
                    instance.sqlConn = fresh;
                }
            }
        } catch (Exception ex) {
            Log.Debug(QueryHandler.class, "Reconnect failed: " + ex.getMessage());
        }
    }

    /**
     * Updates the given column at the row with the given id
     *
     * @param columnName
     * @param id
     * @param value
     */
    public void update(String columnName, Integer id, Object value) {
        QueryData d = new QueryData();
        d.add(columnName, value);
        update(d, new String[]{"ids", id.toString(), ""}, null);
    }

    /**
     *
     * @param what : {set, values}
     * @param where : {value, comparison, "'"}
     * @param jobmessage
     */
    public void update(QueryData what, String[] where, String jobmessage) {
        java.util.List<Object> params = new java.util.ArrayList<Object>();
        String query = "UPDATE " + table + " SET " + setClause(what, params) + " WHERE " + eq(table + "." + where[0], where);
        preparedUpdate(query, params, mpv5.usermanagement.MPSecurityManager.EDIT, jobmessage);
    }

    /**
     * Will throw an exception if the desired row to update doesnt exist.
     *
     * @param what The data
     * @param criteria
     * @param jobmessage
     * @throws NodataFoundException
     */
    public void update(QueryData what, QueryCriteria2 criteria, String jobmessage) throws NodataFoundException {

        String checkquery = "select ids from " + table + " WHERE " + criteria.getQuery();
        java.util.List<Object> params = new java.util.ArrayList<Object>();
        String query = "UPDATE " + table + " SET " + setClause(what, params) + " WHERE " + criteria.getQuery();
        if (freeSelectQuery(checkquery, mpv5.usermanagement.MPSecurityManager.VIEW, jobmessage).hasData()) {
            preparedUpdate(query, params, mpv5.usermanagement.MPSecurityManager.EDIT, jobmessage);
        } else {
            Log.Debug(this, "No data for : " + checkquery);
            throw new NodataFoundException(context);
        }
    }

    /**
     * Will create the row if the desired row to update doesnt exist.
     *
     * @param what The data
     * @param criteria
     * @param jobmessage
     */
    public void updateOrCreate(QueryData what, QueryCriteria2 criteria, String jobmessage) {
        java.util.List<Object> params = new java.util.ArrayList<Object>();
        String query = "UPDATE " + table + " SET " + setClause(what, params) + " WHERE " + criteria.getQuery();
        ReturnValue r = preparedUpdate(query, params, mpv5.usermanagement.MPSecurityManager.EDIT, jobmessage);
        if (r != null && r.getUpdateCount() > 0) {
        } else {
            Log.Debug(this, "Need to create " + what + " on " + criteria.getQuery());
            what.add(criteria);
            insert(what, jobmessage);
        }
    }

    /**
     *
     * @param q The data
     * @param criteria Only the "ids" criterium will be used
     * @param jobmessage
     */
    public void update(QueryData q, QueryCriteria criteria, String jobmessage) {
        update(q, Integer.valueOf(criteria.getValue("ids").toString()), jobmessage);
    }

    /**
     *
     * @param q The data
     * @param doId The row id
     * @param jobmessage
     */
    public void update(QueryData q, int doId, String jobmessage) {
        update(q, new String[]{"ids", String.valueOf(doId), ""}, jobmessage);
    }

    /**
     *
     * @param what
     * @param where : {value, comparison, "'"}
     * @return last matching result as string array
     * @throws NodataFoundException
     */
    @SuppressWarnings("unchecked")
    public Object[] selectLast(String what, String[] where) throws NodataFoundException {

        Object[][] data = select(what, where, what, false);

        if (data == null || data.length == 0) {
            throw new NodataFoundException();
        } else {
            return data[0];
        }
    }

    /**
     * if "where" is "null", everything is selected (without "where" -clause)
     *
     * @param what
     * @param where : {value, comparison, "'"}
     * @return first matching result as string array
     * @throws NodataFoundException
     */
    @SuppressWarnings("unchecked")
    public Object[] selectFirst(String what, String[] where) throws NodataFoundException {

        Object[][] data = select(what, where, what, false);

        if (data == null || data.length == 0) {
            throw new NodataFoundException();
        } else {
            return data[data.length - 1];
        }
    }

    /**
     * if "where" is "null", everything is selected (without "where" -clause)
     *
     * @param what
     * @param where : {value, comparison, "'"}
     * @param searchFoLike
     * @return first matching result as string array
     * @throws NodataFoundException
     */
    @SuppressWarnings("unchecked")
    public Object[] selectFirst(String what, String[] where, boolean searchFoLike) throws NodataFoundException {

        Object[][] data = select(what, where, what, searchFoLike);

        if (data == null || data.length == 0) {
            throw new NodataFoundException();
        } else {
            return data[data.length - 1];
        }
    }

    /**
     * if "where" is "null", everything is selected (without "where" -clause)
     *
     * @param what
     * @param where : {value, comparison, "'"}
     * @param searchFoLike
     * @return last matching result as string array
     * @throws NodataFoundException
     */
    @SuppressWarnings("unchecked")
    public Object[] selectLast(String what, String[] where, boolean searchFoLike) throws NodataFoundException {

        Object[][] data = select(what, where, what, searchFoLike);

        if (data == null || data.length == 0) {
            throw new NodataFoundException();
        } else {
            return data[0];
        }
    }

    /**
     *
     * @param what
     * @param where
     * @param leftJoinTable
     * @param leftJoinKey
     * @param order
     * @return results as multidimensional string array
     */
    @SuppressWarnings("unchecked")
    public Object[][] select(String what, String[] where, String leftJoinTable, String leftJoinKey, String order) {
        return select(what, where, leftJoinTable, leftJoinKey, order, null);
    }

    /**
     *
     * @param what
     * @param where
     * @param leftJoinTable
     * @param leftJoinKey
     * @return results as multidimensional string array
     */
    @SuppressWarnings({"unchecked", "unchecked"})
    public Object[][] select(String what, String[] where, String leftJoinTable, String leftJoinKey) {
        return select(what, where, leftJoinTable, leftJoinKey, "id", null);
    }

    /**
     *
     * @param what
     * @param where : {value, comparison, "'"}
     * @return results as multidimensional string array <i><b>Omits trashed
     * datasets implicitly</b></i>
     */
    @SuppressWarnings("unchecked")
    public Object[][] select(String what, String[] where) {
//        start();
        String query;
        if (where != null && where[0] != null && where[1] != null) {
            query = "SELECT " + what + " FROM " + table + " " + context.getReferences() + " WHERE " + eq(table + "." + where[0], where) + " AND " + context.getConditions(false).substring(6, context.getConditions(false).length());
        } else {
            query = "SELECT " + what + " FROM " + table + " " + context.getReferences() + " WHERE " + context.getConditions(false).substring(6, context.getConditions(false).length());
        }
        return freeSelectQuery(query, mpv5.usermanagement.MPSecurityManager.VIEW, null).getData();
    }

    /**
     *
     * @param what
     * @param where : {value, comparison, "'"}
     * @param order
     * @param limit
     * @return results as multidimensional string array <i><b>Omits trashed
     * datasets implicitly</b></i>
     */
    @SuppressWarnings("unchecked")
    public Object[][] select(String what, String[] where, String order, int limit) {

        String query;
        if (where != null && where[0] != null && where[1] != null) {
            query = "SELECT " + what + " FROM " + table + " " + context.getReferences() + " WHERE " + eq(table + "." + where[0], where) + " AND " + context.getConditions(false).substring(6, context.getConditions(false).length()) + (order != null ? " ORDER BY " + order : "");
        } else {
            query = "SELECT " + what + " FROM " + table + " " + context.getReferences() + " WHERE " + context.getConditions(false).substring(6, context.getConditions(false).length()) + (order != null ? " ORDER BY " + order : "");
        }
        return freeSelectQuery(query, mpv5.usermanagement.MPSecurityManager.VIEW, null).getData();
    }

    /**
     *
     * @param what
     * @param whereColumns {"column1","column2"}
     * @param haveValues {"value1",value2<any/>}
     * @return <i><b>Omits trashed datasets implicitly</b></i>
     */
    public Object[][] select(String what, String[] whereColumns, Object[] haveValues, boolean withDeleted) {
        String query = "SELECT " + what + " FROM " + table + " " + context.getReferences() + (whereColumns.length > 0 ? " WHERE " : "");
        for (int i = 0; i < haveValues.length; i++) {
            Object object = haveValues[i];
            String column = whereColumns[i];
            query += table + "." + column + "=" + String.valueOf(object);

            if ((i + 1) != haveValues.length) {
                query += " AND ";
            } else {
                query += " AND " + context.getConditions(false).substring(6, context.getConditions(withDeleted).length());
            }
        }
        return freeSelectQuery(query, mpv5.usermanagement.MPSecurityManager.VIEW, null).getData();
    }

    /**
     *
     * @param what
     * @param where : {value, comparison, "'"}
     * @param order
     * @param like - datum will be returned between given and given + 1 month
     * @return results as multidimensional string array <i><b>Omits trashed
     * datasets implicitly</b></i>
     */
    /**
     * @param column
     * @param where {column, value, wrapper}: wrapper "'" for a text
     * @return column = value; a text is escaped (and also finds the old form of
     * a text with ', see {@link SqlText})
     */
    private static String eq(String column, String[] where) {
        if ("'".equals(where[2])) {
            return SqlText.equalsText(column, where[1]);
        }
        return column + " = " + where[2] + where[1] + where[2];
    }

    /**
     * @param column
     * @param condition " = ", " LIKE " or " BETWEEN "
     * @param l1 "%" for LIKE
     * @param l2 "%" for LIKE
     * @param where {column, value, wrapper}
     * @param upper the value in upper case
     * @return the condition, a text escaped
     */
    private static String cond(String column, String condition, String l1, String l2, String[] where, boolean upper) {
        String v = upper ? where[1].toUpperCase() : where[1];
        if ("'".equals(where[2])) {
            if (condition.trim().equals("=")) {
                return SqlText.equalsText(column, v);
            }
            if (condition.trim().equalsIgnoreCase("LIKE")) {
                return column + " LIKE '" + l1 + SqlText.likeText(v) + l2 + "'";
            }
        }
        return column + " " + condition + " " + where[2] + l1 + v + l2 + where[2];
    }

    @SuppressWarnings("unchecked")
    public Object[][] select(String what, String[] where, String order, boolean like) {
//        start();
        String l1 = "";
        String l2 = "";
        String condition = " = ";
        String j = "";

        if (order == null) {
            order = "ids ";
        }

        String ord = " ORDER BY " + table + "." + order;
        String wher = "";
        java.util.Date date;

        if (like) {
            if (where != null && where[0].endsWith("datum")) {
                condition = " BETWEEN ";
                date = DateConverter.getDate(where[1]);
                where[1] = "'" + DateConverter.getSQLDateString(date) + "'" + " AND " + "'" + DateConverter.getSQLDateString(DateConverter.addMonth(date)) + "'";
                where[2] = " ";
            } else {
                l1 = "%";
                l2 = "%";
                condition = " LIKE ";
            }
        }

        if (where == null) {
            wher = "  " + context.getConditions(false);
        } else {
            if (!like) {
                wher = " WHERE " + cond(table + "." + where[0], condition, l1, l2, where, false) + " AND " + context.getConditions(false).substring(6, context.getConditions(false).length()) + " ";
            } else {
                wher = " WHERE " + cond("UPPER(" + table + "." + where[0] + ")", condition, l1, l2, where, true) + " AND " + context.getConditions(false).substring(6, context.getConditions(false).length()) + " ";
            }

        }
        String query = "SELECT " + what + " FROM " + table + " " + context.getReferences() + wher + ord;

        return freeSelectQuery(query, mpv5.usermanagement.MPSecurityManager.VIEW, null).getData();
    }

    /**
     * Creates a {@link PreparedStatement}
     *
     * @param columns
     * @param conditionColumns
     * @param order
     * @param like
     * @return A {@link PreparedStatement}
     * @throws SQLException
     */
    public PreparedStatement buildPreparedSelectStatement(String columns[], String[] conditionColumns, String order, boolean like) throws SQLException {

        String sql = buildQuery(columns, conditionColumns, order, like, "OR");
        return sqlConn.prepareStatement(sql, DatabaseConnection.generatedKeys(sql));
    }

    /**
     * Executes the given statement
     *
     * @param statement
     * @param values Length must match the conditionColumns argument of the
     * build call of the statement
     * @return
     * @throws java.sql.SQLException <i><b>Omits trashed datasets
     * implicitly</b></i>possible not returning the desired results yet
     */
    @SuppressWarnings("unchecked")
    @Deprecated
    public ReturnValue executeStatement(PreparedStatement statement, Object[] values) throws SQLException {

        if (values != null) {
            for (int i = 0; i < values.length; i++) {
                Object object = values[i];
                statement.setObject(i + 1, object);
            }
        }

        ResultSet set = statement.executeQuery();
        ReturnValue val = new ReturnValue();
        ArrayList spalten = new ArrayList();
        ArrayList zeilen = new ArrayList();
        ResultSetMetaData rsmd = set.getMetaData();
        ResultSet keys = statement.getGeneratedKeys();
        int id = 0;
        if (keys != null && keys.next()) {
            id = keys.getInt(1);
        }
        String[] columnnames = new String[rsmd.getColumnCount()];
        for (int i = 1; i <= rsmd.getColumnCount(); i++) {
            columnnames[i - 1] = rsmd.getColumnName(i);
        }

        while (set.next()) {
            spalten = new ArrayList();
            for (int i = 1; i <= rsmd.getColumnCount(); i++) {
                Object o = jdbcValue(set.getObject(i));
                spalten.add(o instanceof String ? rescapeBackslashes((String) o) : o);
            }
            zeilen.add(spalten);
        }
        Object[][] data = new Object[zeilen.size()][spalten.size()];
        ArrayList z;

        for (int h = 0; h < zeilen.size(); h++) {
            z = (ArrayList) zeilen.get(h);
            for (int i = 0; i < spalten.size(); i++) {
                data[h][i] = z.get(i);
            }
        }
        val.setData(data);
        val.setColumnnames(columnnames);
        val.setId(id);
        return val;
    }

    /**
     * Deletes the given data permanently from the database
     *
     * @param where : {value, comparison, "'"} eg new String[]{"ids", "8" , ""}
     * @param jobmessage
     * @return True if the deletion was not terminated by constraints
     */
    public boolean delete(String[] where, String jobmessage) {
        String str = "";
        String query = null;
        ReturnValue retval = null;

        if (where != null) {
            str = str + eq(table + "." + where[0], where);
            query = "DELETE FROM " + table + " WHERE " + str;
            retval = freeQuery(query, mpv5.usermanagement.MPSecurityManager.CREATE_OR_DELETE, jobmessage);
        }

        if (retval == null) {
            return false;
        } else {
            return true;
        }
    }

    /**
     * Deletes the given data permanently from the database
     *
     * @param where : {value, comparison, "'"} eg new String[][]{{"ids", "8" ,
     * ""},{"ids", "9",""}}
     * @param jobmessage
     * @return True if the deletion was not terminated by constraints
     */
    public boolean delete(String[][] where, String jobmessage) {
        boolean ret = true;
        if (where != null) {
            for (int i = 0; i < where.length; i++) {
                try {
                    if (!delete(where[i], jobmessage)) {
                        ret = false;
                    }
                } catch (Exception ex) {
                    Log.Debug(ex);
                    ret = false;
                }
            }
        }
        return ret;
    }

    /**
     * Deletes the given data permanently from the database
     *
     * @param where : {value, comparison, "'"} eg new String[][]{{"ids", "8" ,
     * ""},{"ids", "9",""}}
     * @param jobmessage
     * @return True if the deletion was not terminated by constraints
     */
    public boolean delete(String[][] where) {
        return delete(where, null);
    }

    /**
     * Deletes the given data permanently from the database
     *
     * @param whereColumns
     * @param haveValues
     * @param jobmessage
     * @return
     */
    public boolean delete(String[] whereColumns, Object[] haveValues, String jobmessage) {
        String query = "DELETE FROM " + table + " WHERE ";
//        Log.PrintArray(whereColumns);
//        Log.PrintArray(haveValues);
        for (int i = 0; i < haveValues.length; i++) {
            //    Log.Print(haveValues.length);
            Object object = haveValues[i];
            String column = whereColumns[i];
//            if (object instanceof Number) {
            query += column + "=" + object.toString();
//            } else {
//                query += column + "='" + object.toString() + "'";
//            }

            if ((i + 1) != haveValues.length) {
                query += " AND ";
            }
        }
        ReturnValue retval = freeQuery(query, mpv5.usermanagement.MPSecurityManager.CREATE_OR_DELETE, jobmessage);

        if (retval == null) {
            return false;
        } else {
            return true;
        }
    }

    /**
     * Deletes the given dbo permanently from the database
     *
     * @param dbo
     * @return
     */
    public static boolean delete(DatabaseObject dbo) {
        synchronized (dbo) {
            String query = "DELETE FROM " + dbo.IDENTITY.getKey().getDbIdentity() + " WHERE ids = " + dbo.IDENTITY.getValue();

            ReturnValue retval = instanceOf().clone(dbo.getContext()).freeQuery(query, mpv5.usermanagement.MPSecurityManager.CREATE_OR_DELETE, null);

            if (retval == null) {
                return false;
            } else {
                return true;
            }
        }
    }

    /**
     * Convenience method for delete(where, null);
     *
     * @param where : {value, comparison, "'"}
     * @throws Exception
     */
    public void delete(String[] where) throws Exception {
        delete(where, null);
    }

    /**
     * Deletes the given data permanently from the database
     *
     * @param criterias
     */
    public void delete(QueryCriteria criterias) {
        delete(criterias.getKeys(), criterias.getValues(), null);
    }

    /**
     * Deletes the given data permanently from the database
     *
     * @param criterias
     * @return
     */
    public boolean delete(QueryCriteria2 criterias) {
        String query = "DELETE FROM " + table + " WHERE " + criterias.getQuery();
        ReturnValue retval = instanceOf().freeQuery(query, mpv5.usermanagement.MPSecurityManager.CREATE_OR_DELETE, null);

        if (retval == null) {
            return false;
        } else {
            return true;
        }
    }

    /**
     *
     * @param tablename
     * @return a clone of this ConnectionHandler (with database connection)
     */
    public QueryHandler clone(String tablename) {
        QueryHandler theClone = null;
        this.context = Context.getMatchingContext(tablename);
        if (context == null) {
            context = Context.DEFAULT;
        }
        try {
            theClone = (QueryHandler) this.clone();
            theClone.setTable(tablename);
            theClone.runInBackground = false;
        } catch (CloneNotSupportedException ex) {
            mpv5.logging.Log.Debug(ex);//Logger.getLogger(QueryHandler.class.getName()).log(Level.SEVERE, null, ex);
        }
        return theClone;
    }

    /**
     * Returns a new db connection without any table or Context association.
     *
     * @return A QueryHandler object
     */
    public static QueryHandler getConnection() {
        QueryHandler qh = null;
        try {
            qh = (QueryHandler) QueryHandler.instanceOf().clone();
            qh.setContext(Context.DEFAULT);
            qh.runInBackground = false;
            return qh;
        } catch (CloneNotSupportedException ex) {
            mpv5.logging.Log.Debug(ex);//Logger.getLogger(QueryHandler.class.getName()).log(Level.SEVERE, null, ex);
            return null;
        }
    }

    /**
     *
     * @param context
     * @return clone of this ConnectionHandler (with database connection)
     */
    public QueryHandler clone(Context context) {
        QueryHandler theClone = null;
        this.context = context;
        try {
            theClone = (QueryHandler) this.clone();
            theClone.setTable(context.getDbIdentity());
            theClone.runInBackground = false;
        } catch (CloneNotSupportedException ex) {
            mpv5.logging.Log.Debug(ex);//Logger.getLogger(QueryHandler.class.getName()).log(Level.SEVERE, null, ex);
        }
        return theClone;
    }

    /**
     *
     * @param context
     * @param limit
     * @return
     */
    public QueryHandler clone(Context context, int limit) {
        QueryHandler theClone = null;
        this.context = context;
        try {
            theClone = (QueryHandler) this.clone();
            theClone.setTable(context.getDbIdentity());
            theClone.runInBackground = false;
        } catch (CloneNotSupportedException ex) {
            mpv5.logging.Log.Debug(ex);//Logger.getLogger(QueryHandler.class.getName()).log(Level.SEVERE, null, ex);
        }
        return theClone;
    }

    /**
     *
     * @param context
     * @param limit Set a (temporary) rowlimit
     * @param inBackground If true, the main view is NOT notified about the jobs
     * @return
     */
    public QueryHandler clone(Context context, int limit, boolean inBackground) {
        QueryHandler theClone = null;
        this.context = context;
        try {
            theClone = (QueryHandler) this.clone();
            theClone.setTable(context.getDbIdentity());
            theClone.runInBackground = inBackground;
        } catch (CloneNotSupportedException ex) {
            mpv5.logging.Log.Debug(ex);//Logger.getLogger(QueryHandler.class.getName()).log(Level.SEVERE, null, ex);
        }
        return theClone;
    }

    /**
     *
     * @param c
     * @param viewToBeNotified
     * @return
     */
    public QueryHandler clone(Context c, DataPanel viewToBeNotified) {

        QueryHandler theClone = null;
        this.context = c;
        try {
            theClone = (QueryHandler) this.clone();
            theClone.setTable(context.getDbIdentity());
            theClone.runInBackground = false;
            theClone.viewToBeNotified = viewToBeNotified;
        } catch (CloneNotSupportedException ex) {
            mpv5.logging.Log.Debug(ex);//Logger.getLogger(QueryHandler.class.getName()).log(Level.SEVERE, null, ex);
        }
        return theClone;
    }

    public int selectCount(QueryCriteria2 qc) {
        String query = "SELECT COUNT(*) as rowcount FROM " + table + " WHERE " + qc.getQuery();
        String message = "Database Error (SelectCount:COUNT):";
        Statement stm = null;
        ResultSet resultSet = null;

        Log.Debug(this, query);
        final Connection dbConn = sqlConn;
        try {
            synchronized (dbConn) {
                try {
                    // Select-Anweisung ausführen
                    stm = dbConn.createStatement(ResultSet.TYPE_SCROLL_INSENSITIVE, ResultSet.CONCUR_READ_ONLY);
                    resultSet = stm.executeQuery(query);

                    if (resultSet.first()) {
                        int count = resultSet.getInt("rowcount");
                        Log.Debug(this, "Count " + count);
                        return count;
                    } else {
                        return 0;
                    }
                } finally {
                    // Alle Ressourcen wieder freigeben
                    if (resultSet != null) {
                        try {
                            resultSet.close();
                        } catch (SQLException ex) {
                            Log.Debug(this, message + ex.getMessage());
                        }
                    }
                    if (stm != null) {
                        try {
                            stm.close();
                        } catch (SQLException ex) {
                            Log.Debug(this, message + ex.getMessage());
                        }
                    }
                }
            }
        } catch (SQLException ex) {
            throw new RuntimeException(ex);
        } finally {
            stop();
        }
    }

    /**
     * Returns the count of rows which match the condition. <br/>Example:
     * <br/>selectCount("cname", "LIKE %%")
     *
     * @param what
     * @param condition
     * @return
     * @throws SQLException
     */
    public int selectCount(String what, String condition) throws SQLException {
        String wher = "";
        start();

        if (what != null && condition != null) {
            wher = " WHERE " + what + " " + condition;
        } else if (what == null && condition != null) {
            wher = " WHERE " + condition;
        }
        String query = "SELECT COUNT(1) AS rowcount FROM " + table + " " + wher;
        String message = "Database Error (SelectCount:COUNT):";
        Statement stm = null;
        ResultSet resultSet = null;

        Log.Debug(this, query);
        final Connection dbConn = sqlConn;
        try {
            synchronized (dbConn) {
                try {
                    // Select-Anweisung ausführen
                    stm = dbConn.createStatement(ResultSet.TYPE_SCROLL_INSENSITIVE, ResultSet.CONCUR_READ_ONLY);
                    resultSet = stm.executeQuery(query);

                    if (resultSet.first()) {
                        int count = resultSet.getInt("rowcount");
                        Log.Debug(this, "Count " + count);
                        return count;
                    } else {
                        return 0;
                    }
                } finally {
                    // Alle Ressourcen wieder freigeben
                    if (resultSet != null) {
                        try {
                            resultSet.close();
                        } catch (SQLException ex) {
                            Log.Debug(this, message + ex.getMessage());
                        }
                    }
                    if (stm != null) {
                        try {
                            stm.close();
                        } catch (SQLException ex) {
                            Log.Debug(this, message + ex.getMessage());
                        }
                    }
                }
            }
        } finally {
            stop();
        }
    }

    /**
     * Free SQL Statement!
     *
     * @param string
     * @param action
     * @param jobmessage
     * @return
     */
    @SuppressWarnings("unchecked")
    public ReturnValue freeQuery(String string, int action, String jobmessage) {
        return freeQuery(string, null, action, jobmessage);
    }

    @SuppressWarnings("unchecked")
    public ReturnValue freeQuery(String query, JTextArea log, int action, String jobmessage) {

        if (!mpv5.usermanagement.MPSecurityManager.check(context, action)) {
            Log.Debug(this, Messages.SECURITYMANAGER_DENIED
                    + mpv5.usermanagement.MPSecurityManager.getActionName(action) + Messages.CONTEXT + context.getDbIdentity());
            Popup.warn(Messages.SECURITYMANAGER_DENIED
                    + mpv5.usermanagement.MPSecurityManager.getActionName(action) + Messages.CONTEXT + context.getDbIdentity());
            return new ReturnValue(-1, new Object[0][0], new String[0]);
        }

        //no more "<removedbackslash>" in the database: texts are escaped (SqlText); old ones are still read

        updateStatistics(query);

        start();
        if (table != null) {
            query = query.replace("%%tablename%%", table);
        }
        ReturnValue retval = null;
        String message = "Database Error (freeQuery) :";
        Statement stm = null;
        ResultSet resultSet = null;
        boolean bool;
        ResultSetMetaData rsmd;
        Object[][] data = null;
        ArrayList z;
        int id = -1;
        String[] columnnames = null;
        final Connection dbConn = sqlConn;
        try {
            synchronized (dbConn) {
                try {
                    // Select-Anweisung ausführen
                    stm = dbConn.createStatement();
                    if (0 < this.limit) {
                        stm.setMaxRows(limit);
                    }
                    Log.Debug(this, query);
                    if (log != null) {
                        log.append("\n " + query + "\n\n_________________________________________________________________________________\n");
                    }
                    bool = stm.execute(query);

                    try {
                        ResultSet keys = stm.getGeneratedKeys();
                        if (keys != null && keys.next()) {
                            id = keys.getInt(1);
                        }
                    } catch (SQLException sQLException) {
//                Log.Debug(sQLException);
                    }
                    if (bool) {
                        resultSet = stm.getResultSet();
                        ArrayList spalten = new ArrayList();
                        ArrayList zeilen = new ArrayList();
                        rsmd = resultSet.getMetaData();

                        columnnames = new String[rsmd.getColumnCount()];
                        for (int i = 1; i <= rsmd.getColumnCount(); i++) {
                            columnnames[i - 1] = rsmd.getColumnName(i);
                        }

                        //read once per query, not for every value
                        boolean unescape = true;//older versions stored "<removedbackslash>" (setting dbescape): always read back as \\
                        while (resultSet.next()) {
                            spalten = new ArrayList();
                            for (int i = 1; i <= rsmd.getColumnCount(); i++) {
                                Object object = jdbcValue(resultSet.getObject(i));
                                if (object instanceof String && unescape) {
                                    object = rescapeBackslashes((String) object);
                                } else if (object instanceof java.sql.Clob) {
                                    try {
                                        java.sql.Clob clob = (java.sql.Clob) object;
                                        long len = clob.length();
                                        String text = len == 0 ? "" : clob.getSubString(1, (int) len);
                                        object = unescape ? rescapeBackslashes(text) : text;
                                    } catch (Exception sQLException) {
                                        Log.Debug(sQLException);
                                        object = sQLException;
                                    }
                                }
                                spalten.add(object);
                            }
                            zeilen.add(spalten);
                        }
                        data = new Object[zeilen.size()][spalten.size()];

                        for (int h = 0; h < zeilen.size(); h++) {
                            z = (ArrayList) zeilen.get(h);
                            for (int i = 0; i < spalten.size(); i++) {
                                data[h][i] = z.get(i);
                                if (log != null) {
                                    log.append("| " + data[h][i] + "\t");
                                }
                            }
                            if (log != null) {
                                log.append("\n ");
                            }
                        }
                    }
                    retval = new ReturnValue(id, data, columnnames);
                    if (log != null) {
                        log.append("\n " + stm.getUpdateCount() + " rows affected.");
                    }

                } catch (SQLException ex) {

                    jobmessage = Messages.ERROR_OCCURED.toString();
                    Log.Debug(this, message + ex.getMessage());
//            retval = null;
                    if (log != null) {
                        log.append("\n " + ex.getMessage());
                    }
                } finally {
                    // Alle Ressourcen wieder freigeben
                    if (resultSet != null) {
                        try {
                            resultSet.close();
                        } catch (SQLException ex) {

                            jobmessage = Messages.ERROR_OCCURED.toString();
                            Log.Debug(this, message + ex.getMessage());
                            if (log != null) {
                                log.append(" \n" + ex.getMessage());
                            }
                        }
                    }
                    if (stm != null) {
                        try {
                            stm.close();
                        } catch (SQLException ex) {

                            Log.Debug(this, message + ex.getMessage());
                            if (log != null) {
                                log.append(" \n" + ex.getMessage());
                            }
                        }
                    }

                    stm = null;
                    resultSet = null;
                    rsmd = null;
                }
            }
        } finally {
            stop();
        }

        if (jobmessage != null && retval != null) {
            mpv5.YabsViewProxy.instance().addMessage(jobmessage);
            retval.setMessage(jobmessage);
        }

        return retval;
    }

    /**
     *
     * @param query
     * @param action
     * @param jobmessage
     * @return
     */
    public ReturnValue freeUpdateQuery(String query, int action, String jobmessage) {
        return freeUpdateQuery(query, null, action, jobmessage);
    }

    @SuppressWarnings("unchecked")
    public ReturnValue freeUpdateQuery(String query, JTextArea log, int action, String jobmessage) {

        if (!mpv5.usermanagement.MPSecurityManager.check(context, action)) {
            Log.Debug(this, Messages.SECURITYMANAGER_DENIED
                    + mpv5.usermanagement.MPSecurityManager.getActionName(action) + Messages.CONTEXT + context.getDbIdentity());
            Popup.warn(Messages.SECURITYMANAGER_DENIED
                    + mpv5.usermanagement.MPSecurityManager.getActionName(action) + Messages.CONTEXT + context.getDbIdentity());
            return new ReturnValue(-1, new Object[0][0], new String[0]);
        } else {
//              Log.Debug(this, Messages.SECURITYMANAGER_ALLOWED+
//                    mpv5.usermanagement.MPSecurityManager.getActionName(action) + Messages.CONTEXT + context.getDbIdentity());
        }
        updateStatistics(query);
        start();

        //no more "<removedbackslash>" in the database: texts are escaped (SqlText); old ones are still read

        if (table != null) {
            query = query.replace("%%tablename%%", table);
        }

        ReturnValue retval = null;
        String message = "Database Error (freeQuery) :";
        Statement stm = null;
        ResultSet resultSet = null;
        Integer id = -1;
        ResultSet keys;

        final Connection dbConn = sqlConn;
        try {
            synchronized (dbConn) {
                try {
                    // Select-Anweisung ausführen
                    stm = dbConn.createStatement();
                    Log.Debug(this, "freeUpdateQuery::" + query);
                    if (log != null) {
                        log.append("\n " + query);
                    }
                    int wantKeys = DatabaseConnection.generatedKeys(query);
                    stm.executeUpdate(query, wantKeys);
                    int res = stm.getUpdateCount();
                    if (log != null) {
                        log.append("\n " + res + " rows affected.");
                    }

                    //only for INSERT: Connector/J 8 throws if no keys were requested
                    if (wantKeys == Statement.RETURN_GENERATED_KEYS) try {
                        keys = stm.getGeneratedKeys();

                        if (keys != null && keys.next()) {
                            id = keys.getInt(1);
                        }
                    } catch (SQLException sQLException) {
                        Log.Debug(sQLException);
                    }

                    retval = new ReturnValue(id, null, null);
                    retval.setUpdateCount(stm.getUpdateCount());

                } catch (SQLException ex) {

                    jobmessage = Messages.ERROR_OCCURED.toString();
                    Log.Debug(this, message + ex.getMessage() + "\n" + query);
                    if (log != null) {
                        log.append("\n " + ex.getMessage());
                    }
                } finally {
                    // Alle Ressourcen wieder freigeben
                    if (resultSet != null) {
                        try {
                            resultSet.close();
                        } catch (SQLException ex) {

                            jobmessage = Messages.ERROR_OCCURED.toString();
                            Log.Debug(this, message + ex.getMessage());
                            if (log != null) {
                                log.append(" \n" + ex.getMessage());
                            }
                        }
                    }
                    if (stm != null) {
                        try {
                            stm.close();
                        } catch (SQLException ex) {

                            Log.Debug(this, message + ex.getMessage());
                            if (log != null) {
                                log.append(" \n" + ex.getMessage());
                            }
                        }
                    }
                    stm = null;
                    resultSet = null;
                }
            }
        } finally {
            stop();
        }

        if (jobmessage != null && retval != null) {
            mpv5.YabsViewProxy.instance().addMessage(jobmessage);
            retval.setMessage(jobmessage);
        }
        return retval;

    }

    /**
     * Free SQL Select Statement!
     *
     * @param query
     * @param action
     * @param jobmessage
     * @return Your Data
     */
    @SuppressWarnings({"unchecked"})
    public ReturnValue freeSelectQuery(String query, int action, String jobmessage) {
//        if(query.equals("SELECT * FROM items WHERE items.ids = 897"))Log.Debug(new Exception(query));
        if (table != null) {
            query = query.replace("%%tablename%%", table);
        }

        if (!mpv5.usermanagement.MPSecurityManager.check(context, action)) {
            Log.Debug(this, Messages.SECURITYMANAGER_DENIED
                    + mpv5.usermanagement.MPSecurityManager.getActionName(action) + Messages.CONTEXT + context.getDbIdentity());
            Popup.warn(Messages.SECURITYMANAGER_DENIED
                    + mpv5.usermanagement.MPSecurityManager.getActionName(action) + Messages.CONTEXT + context.getDbIdentity());
            return new ReturnValue(-1, new Object[0][0], new String[0]);
        } else {
//              Log.Debug(this, Messages.SECURITYMANAGER_ALLOWED+
//                    mpv5.usermanagement.MPSecurityManager.getActionName(action) + Messages.CONTEXT + context.getDbIdentity()
//                    );
        }
        updateStatistics(query);
        start();

        //no more "<removedbackslash>" in the database: texts are escaped (SqlText); old ones are still read
        String message = "Database Error (selectFreeQuery) :";

        Statement stm = null;
        ResultSet resultSet = null;
        ResultSetMetaData rsmd;
        Object[][] data = null;
        ArrayList<Object> row;
        int id = -1;
        String[] columnnames = null;
        String[] fullcolnames = null;
        ArrayList<Object> spalten = new ArrayList<Object>();
        ArrayList<Object> zeilen = new ArrayList<Object>();

        final Connection dbConn = sqlConn;
        try {
            synchronized (dbConn) {
                try {
                    stm = dbConn.createStatement(ResultSet.TYPE_SCROLL_SENSITIVE, ResultSet.CONCUR_READ_ONLY);
                    if (0 < this.limit) {
                        stm.setMaxRows(limit);
                    }

                    Log.Debug(this, "freeSelectQuery: limit " + limit + ":" + query);
                    try {
                        resultSet = stm.executeQuery(query);
                    } catch (SQLException sQLException) {
                        Log.Debug(sQLException);
                        throw sQLException;
                    }

                    rsmd = resultSet.getMetaData();
                    try {
                        ResultSet keys = stm.getGeneratedKeys();
                        if (keys != null && keys.next()) {
                            id = keys.getInt(1);
                        }
                    } catch (SQLException sQLException) {
//                Log.Debug(sQLException);
                    }

                    columnnames = new String[rsmd.getColumnCount()];
                    fullcolnames = new String[rsmd.getColumnCount()];
                    for (int i = 1; i <= rsmd.getColumnCount(); i++) {
                        columnnames[i - 1] = rsmd.getColumnName(i);
                        fullcolnames[i - 1] = rsmd.getTableName(i) + "." + rsmd.getColumnName(i);
                    }

                    //read once per query, not for every value
                    boolean unescape = true;//older versions stored "<removedbackslash>" (setting dbescape): always read back as \\
                    while (resultSet.next()) {
                        spalten = new ArrayList<Object>();
                        for (int i = 1; i <= rsmd.getColumnCount(); i++) {
                            Object object = jdbcValue(resultSet.getObject(i));
                            if (object instanceof String && unescape) {
                                object = rescapeBackslashes((String) object);
                            } else if (object instanceof java.sql.Clob) {
                                try {
                                    java.sql.Clob clob = (java.sql.Clob) object;
                                    long len = clob.length();
                                    String text = len == 0 ? "" : clob.getSubString(1, (int) len);
                                    object = unescape ? rescapeBackslashes(text) : text;
                                } catch (Exception sQLException) {
                                    Log.Debug(sQLException);
                                    object = sQLException;
                                }
                            } else if (object instanceof Blob) {
                                try {
                                    object = ((Blob) object).getBytes(1, (int) ((Blob) object).length());
                                } catch (Exception sQLException) {
                                    Log.Debug(sQLException);
                                    object = sQLException;
                                }
                            }
                            spalten.add(object);
                        }
                        zeilen.add(spalten);
                    }
                    data = new Object[zeilen.size()][spalten.size()];

                    for (int h = 0; h < zeilen.size(); h++) {
                        row = (ArrayList<Object>) zeilen.get(h);
                        for (int i = 0; i < spalten.size(); i++) {
                            data[h][i] = row.get(i);
                        }
                    }
                } catch (SQLException ex) {
                    Log.Debug(this, "Datenbankfehler: " + query);
                    Log.Debug(this, message + ex.getMessage());
                    //Popup.error(ex);
                    jobmessage = Messages.ERROR_OCCURED.toString();
                } finally {
                    // Alle Ressourcen wieder freigeben
                    if (resultSet != null) {
                        try {
                            resultSet.close();
                        } catch (SQLException ex) {
                            jobmessage = Messages.ERROR_OCCURED.toString();
                            Log.Debug(this, message + ex.getMessage());
                            //Popup.error(ex);
                        }
                    }
                    if (stm != null) {
                        try {
                            stm.close();
                        } catch (SQLException ex) {
                            Log.Debug(this, message + ex.getMessage());
                            //Popup.error(ex);
                        }
                    }
                    stm = null;
                    resultSet = null;
                    rsmd = null;
                    row = null;
                    spalten = null;
                    zeilen = null;
                }
            }
        } finally {
            stop();
        }

        if (jobmessage != null) {
            mpv5.YabsViewProxy.instance().addMessage(jobmessage);
        }
        ReturnValue p = new ReturnValue(id, data, columnnames, fullcolnames, jobmessage);
        if (Log.LOGLEVEL_DEBUG == Log.getLoglevel()) {
            Log.Debug(this, p);
        }
        return p;
    }

    /**
     * This method inserts a file into a "filename<unique/>, filedata" table
     *
     * @param file
     * @return The UNIQUE name of the inserted file in db
     * @throws java.io.FileNotFoundException
     */
    public String insertFile(final File file) throws FileNotFoundException {
        if (file == null || !file.isFile()) {
            throw new FileNotFoundException(String.valueOf(file));
        }

        String name = null;
        String query = "INSERT INTO " + table + "(cname, data, dateadded, filesize, intaddedby) VALUES (?, ?, ?, ?, ?)";
        String jobmessage = null;
        Log.Debug(this, "Adding file: " + file.getName());

        synchronized (sqlConn) {
            try {
                start();
                int fileLength = (int) file.length();
                String candidate = RandomText.getText(23);
                try (java.io.InputStream fin = new java.io.FileInputStream(file);
                     PreparedStatement ps = sqlConn.prepareStatement(query, DatabaseConnection.generatedKeys(query))) {
                    ps.setString(1, candidate);
                    ps.setBinaryStream(2, fin, fileLength);
                    ps.setDate(3, new java.sql.Date(new Date().getTime()));
                    ps.setLong(4, file.length());
                    ps.setInt(5, mpv5.db.objects.User.getCurrentUser().getID());
                    ps.execute();
                    if (!sqlConn.getAutoCommit()) {
                        sqlConn.commit();
                    }
                    name = candidate;
                    Log.Debug(this, "File added: " + name);
                }
            } catch (FileNotFoundException ex) {
                throw ex;
            } catch (Exception ex) {
                Log.Debug(this, "Datenbankfehler: " + query);
                Log.Debug(this, ex);
                //Popup.error(ex);
                jobmessage = Messages.ERROR_OCCURED.toString();
            } finally {
                stop();
            }
        }
        if (viewToBeNotified != null) {
            viewToBeNotified.refresh();
        }
        if (jobmessage != null) {
            mpv5.YabsViewProxy.instance().addMessage(jobmessage);
        }
        return name;

    }

    /**
     * This method returns a list of files from a "filename, data, filesize"
     * table. blocks all other calls to sqlConn.. FIXME
     *
     * @param filename The unique filename
     * @return A list with temporary files
     * @throws IOException
     */
    public ArrayList<File> retrieveFiles(String filename) throws IOException {
        synchronized (sqlConn) {
            start();
            String query = "SELECT data, filesize FROM " + table + " WHERE cname= '" + filename + "'";
            String jobmessage = null;
            ArrayList<File> list = null;
            Statement stm = null;
            ResultSet resultSet = null;
            try {
                sqlConn.setAutoCommit(false);
                stm = sqlConn.createStatement();
                list = new ArrayList<File>();

                if (0 < this.limit) {
                    stm.setMaxRows(limit);
                }

                ResultSet rs = stm.executeQuery(query);
                Log.Debug(this, query);
                while (rs.next()) {

                    progressbar.setMaximum(rs.getInt(2));
                    byte[] buffer = new byte[1024];
                    File f = FileDirectoryHandler.getTempFile();
                    BufferedInputStream inputStream = new BufferedInputStream(rs.getBinaryStream(1), 1024);
                    FileOutputStream outputStream = new FileOutputStream(f);
                    int readBytes = 0;
                    int read = 0;
                    while (readBytes != -1) {
                        readBytes = inputStream.read(buffer, 0, buffer.length);
                        read += buffer.length;
                        if (readBytes != -1) {
                            outputStream.write(buffer, 0, readBytes);
                        }
                        progressbar.setValue(read);
                    }
                    inputStream.close();
                    outputStream.close();
                    list.add(f);
                    progressbar.setValue(0);
                    mpv5.ui.modern.Edt.setIndeterminate(progressbar, false);
                }
                sqlConn.commit();
            } catch (SQLException ex) {
                Log.Debug(this, ex);
                if (list == null || list.isEmpty()) {
                    // Popup.error(ex);
                }
                jobmessage = Messages.ERROR_OCCURED.toString();
            } finally {
                try {
                    sqlConn.setAutoCommit(true);
                } catch (SQLException ex) {
                    Log.Debug(ex);
                }
                // Alle Ressourcen wieder freigeben
                stop();
                if (resultSet != null) {
                    try {
                        resultSet.close();
                    } catch (SQLException ex) {
                        jobmessage = Messages.ERROR_OCCURED.toString();
                        Log.Debug(this, ex.getMessage());
                        //Popup.error(ex);
                    }
                }
                if (stm != null) {
                    try {
                        stm.close();
                    } catch (SQLException ex) {
                        Log.Debug(this, ex.getMessage());
                        //Popup.error(ex);
                    }
                }
            }
            if (viewToBeNotified != null) {
                viewToBeNotified.refresh();
            }
            if (jobmessage != null) {
                mpv5.YabsViewProxy.instance().addMessage(jobmessage);
            }
            return list;
        }
    }

    /**
     * A convenience method to retrieve one file from db, or null of no file
     * with the specified name is available.
     *
     * @param name
     * @param targetFile
     * @return The target file or NULL
     */
    public synchronized File retrieveFile(String name, File targetFile) {
        ArrayList<File> list;
        try {
            list = retrieveFiles(name);
        } catch (Exception ex) {
            Log.Debug(this, name + " not found in " + table);
            return null;
        }
        if (list.isEmpty()) {
            return null;
        } else {
            URI k;
            try {
                k = FileDirectoryHandler.copyFile(list.get(0), targetFile.getParentFile(), targetFile.getName(), false);
            } catch (IOException ex) {
                Log.Debug(ex);
                return null;
            }
            File f = new File(k);
            return f;
        }
    }

    /**
     * A convenience method to retrieve one file from db, or null of no file
     * with the specified name is available.
     *
     * @param name
     * @return A virtual file or NULL
     */
    public File retrieveFile(String name) {
        ArrayList<File> list;
        try {
            list = retrieveFiles(name);
        } catch (Exception ex) {
            Log.Debug(this, name + " not found in " + table);
            return null;
        }
        if (list.isEmpty()) {
            return null;
        } else {
            return list.get(0);
        }
    }

    /**
     * Remove a file from the db
     *
     * @param fileid
     * @throws java.lang.Exception
     */
    public void removeFile(String fileid) throws Exception {
        delete(new String[]{"cname", fileid, "'"});
    }

    /**
     * This is a convenience method to insert files
     *
     * @param file The file
     * @param dataOwner The owner
     * @param descriptiveText Describe the file
     * @return True if the insert was a success
     */
    public boolean insertFile(File file, DatabaseObject dataOwner, SaveString descriptiveText) {
        return insertFile(file, dataOwner, descriptiveText, null);
    }

    /**
     * This is a convenience method to insert files
     *
     * @param file The file
     * @param dataOwner The owner
     * @param descriptiveText Describe the file
     * @return True if the insert was a success
     */
    public boolean insertFile(File file, DatabaseObject dataOwner, SaveString descriptiveText, FutureCallback t) {
        try {
            Context tc = null;
            if (dataOwner.getContext().equals(Context.getContact())) {
                tc = Context.getFilesToContacts();
            } else if (dataOwner.getContext().equals(Context.getInvoice())
                    || dataOwner.getContext().equals(Context.getOrder())
                    || dataOwner.getContext().equals(Context.getOffer())
                    || dataOwner.getContext().equals(Context.getPartPayment())
                    || dataOwner.getContext().equals(Context.getDeposit())
                    || dataOwner.getContext().equals(Context.getCredit())) {
                tc = Context.getFilesToItems();
            } else if (dataOwner.getContext().equals(Context.getProduct())) {
                tc = Context.getFilesToProducts();
            } else if (dataOwner.getContext().equals(Context.getTemplate())) {
                tc = Context.getTemplate();
            } else {
                throw new UnsupportedOperationException("Not yet implemented for " + dataOwner.getContext());
            }
            new backgroundFileInsert(file, dataOwner, descriptiveText, tc, t).execute();
            return true;
        } catch (Exception e) {
            Log.Debug(e);
            return false;
        }
    }

    /**
     * Inserts the data of a file into the files table now, in this thread
     *
     * @param file
     * @return the stored name ({@code files.cname}), or {@code null} on failure
     */
    public String insertFileNow(File file) {
        return new backgroundFileInsert(file, null, new SaveString("", true), null, null).doInBackground();
    }

    /**
     * Updates the data of a stored file now, in this thread
     *
     * @param file
     * @param cname the stored name (e.g. the filename of a template)
     */
    public void updateFileNow(File file, String cname) {
        new backgroundFileUpdate(file, cname).doInBackground();
    }

    /**
     * Updates an File at the Database (in the background)
     *
     * @param file
     * @param cname
     * @return
     */
    public boolean updateFile(File file, String cname) {
        try {
            new backgroundFileUpdate(file, cname).execute();
            return true;
        } catch (Exception e) {
            Log.Debug(e);
            return false;
        }
    }
    private static Map<String, Integer> stats = new ConcurrentHashMap<String, Integer>(1);

    private void updateStatistics(String query) {
        if (Log.isDebugging()) {
            if (stats.containsKey(query)) {
                int old = stats.get(query);
                stats.put(query, old + 1);
            } else {
                stats.put(query, 1);
            }
        }
    }

    @SuppressWarnings("unchecked")
    public String getStatistics() {
        synchronized (stats) {
            List keys = new LinkedList(stats.keySet());
            Collections.sort(keys, new Comparator() {

                @Override
                @SuppressWarnings("element-type-mismatch")
                public int compare(Object o1, Object o2) {
                    return (stats.get(o1)).compareTo(((Integer) stats.get(o2)));
                }
            });
            Iterator it = keys.iterator();
            Log.Debug(this, "Database statistics:");
            String str = "";
            String s;
            while (it.hasNext()) {
                s = it.next().toString();
                str += "Count: " + stats.get(s) + " for query: " + s + "\n";
            }

            return str;
        }
    }

    class backgroundSqlQuery extends SwingWorker<Void, Void> {

        private final PreparedStatement ps;
        private final java.io.Closeable resource;

        public backgroundSqlQuery(PreparedStatement ps) {
            this(ps, null);
        }

        public backgroundSqlQuery(PreparedStatement ps, java.io.Closeable resource) {
            this.ps = ps;
            this.resource = resource;
            this.addPropertyChangeListener(new changeListener());
        }

        @Override
        protected Void doInBackground() {

            setProgress(0);
            try {
                Object obj = new Object();
                synchronized (obj) {
                    ps.execute();
                    if (!sqlConn.getAutoCommit()) {
                        sqlConn.commit();
                    }
                }
            } catch (SQLException ex) {
                Log.Debug(this, ex);
                //Popup.error(ex);
            } finally {
                try {
                    ps.close();
                } catch (Exception ex) {
                    Log.Debug(this, ex);
                }
                if (resource != null) {
                    try {
                        resource.close();
                    } catch (Exception ex) {
                        Log.Debug(this, ex);
                    }
                }
                progressbar.setValue(0);
                mpv5.ui.modern.Edt.setIndeterminate(progressbar, false);
            }
            return null;
        }

        @Override
        public void done() {
            setProgress(100);
            if (viewToBeNotified != null) {
                Runnable runnable = new Runnable() {

                    @Override
                    public void run() {
                        viewToBeNotified.refresh();
                    }
                };
                SwingUtilities.invokeLater(runnable);
            }
        }

        class changeListener implements PropertyChangeListener {

            /**
             * Invoked when task's progress property changes.
             */
            public void propertyChange(PropertyChangeEvent evt) {
                if ("progress".equals(evt.getPropertyName())) {
                    int progress = (Integer) evt.getNewValue();
                    Log.Debug(this, "Progress changed to: " + progress);
                    if (progress == 0) {
                        mpv5.ui.modern.Edt.setIndeterminate(progressbar, true);
                    } else if (progress == 100) {
                        progressbar.setValue(0);
                        mpv5.ui.modern.Edt.setIndeterminate(progressbar, false);
                    }
                }
            }
        }
    }

    class backgroundFileInsert extends SwingWorker<String, Void> {

        private File file;
        private String name;
        private DatabaseObject dataOwner;
        private String descriptiveText;
        private final Context tcontext;
        private final FutureCallback<DatabaseObject> callback;

        public backgroundFileInsert(File file, DatabaseObject owner, SaveString description, Context tcontext) {
            this(file, owner, description, tcontext, null);
        }

        private backgroundFileInsert(File file, DatabaseObject owner, SaveString description, Context tcontext, FutureCallback<DatabaseObject> t) {
            this.addPropertyChangeListener(new changeListener());
            this.file = file;
            this.dataOwner = owner;
            this.descriptiveText = description.getRaw();
            this.tcontext = tcontext;
            this.callback = t;
        }

        @Override
        protected String doInBackground() {
            synchronized (sqlConn) {

                String query = "INSERT INTO " + table + "(cname, data, dateadded, filesize) VALUES (?, ?, ?, ?)";
                String jobmessage = null;
                Log.Debug(this, "Adding file: " + file.getName());
                mpv5.YabsViewProxy.instance().addMessage(Messages.PROCESSING + file.getName());

                try {
                    sqlConn.setAutoCommit(false);
                    int fileLength = (int) file.length();
                    String generated = RandomText.getText(23);
                    try (java.io.InputStream fin = new java.io.FileInputStream(file);
                         PreparedStatement ps = sqlConn.prepareStatement(query, DatabaseConnection.generatedKeys(query))) {
                        ps.setString(1, generated);
                        ps.setLong(4, file.length());
                        ps.setDate(3, new java.sql.Date(new Date().getTime()));
                        ps.setBinaryStream(2, fin, fileLength);
                        ps.execute();
                    }
                    sqlConn.commit();
                    name = generated;
                } catch (Exception ex) {
                    name = null;
                    progressbar.setValue(0);
                    mpv5.ui.modern.Edt.setIndeterminate(progressbar, false);
                    Log.Debug(this, "Datenbankfehler: " + query);
                    Log.Debug(this, ex);
                    //.error(ex);
                    jobmessage = Messages.ERROR_OCCURED.toString();
                } finally {
                    try {
                        sqlConn.setAutoCommit(true);
                    } catch (SQLException ex) {
                        Log.Debug(ex);
                    }
                }

                if (jobmessage != null) {
                    mpv5.YabsViewProxy.instance().addMessage(jobmessage);
                }
            }

            return name;
        }

        @Override
        public void done() {
            QueryData x;
            DatabaseObject newObject = null;
            try {
                String filename = file.getName();
                String fileextension = (filename.lastIndexOf(".") == -1) ? "" : filename.substring(filename.lastIndexOf(".") + 1, filename.length());

                x = new QueryData();
                x.add("cname", file.getName());
                x.add("filename", String.valueOf(get()));
                x.add("description", descriptiveText);
                x.add("dateadded", DateConverter.getTodayDBDate());
                if (!dataOwner.getContext().equals(Context.getTemplate())) {
                    x.add(dataOwner.getType() + "sids", dataOwner.__getIDS());
                }
                x.add("intaddedby", mpv5.db.objects.User.getCurrentUser().__getIDS());
                x.add("intsize", file.length());
                x.add("mimetype", fileextension);
                int newid = QueryHandler.instanceOf().clone(tcontext).insert(x, Messages.FILE_SAVED + file.getName());
                DatabaseObject.uncacheObject(tcontext, newid);
                newObject = DatabaseObject.getObject(tcontext, newid);
                mpv5.YabsViewProxy.instance().addMessage(Messages.FILE_SAVED + file.getName());
                if (viewToBeNotified != null) {
                    viewToBeNotified.refresh();
                }
            } catch (Exception ex) {
                mpv5.logging.Log.Debug(ex);//Logger.getLogger(QueryHandler.class.getName()).log(Level.SEVERE, null, ex);
            }
            if (callback != null) {
                callback.call(newObject);
            }
        }

        class changeListener implements PropertyChangeListener {

            /**
             * Invoked when task's progress property changes.
             */
            public void propertyChange(PropertyChangeEvent evt) {
//                System.out.println(Thread.currentThread().getName() + evt.getNewValue());
                if ("state".equals(evt.getPropertyName())) {

                    Log.Debug(this, "Progress changed to: " + evt.getNewValue());
                    if (StateValue.STARTED == evt.getNewValue()) {
                        mpv5.ui.modern.Edt.setIndeterminate(progressbar, true);
                    } else if (StateValue.DONE == evt.getNewValue()) {
                        progressbar.setValue(0);
                        mpv5.ui.modern.Edt.setIndeterminate(progressbar, false);
                    }
                }
            }
        }
    }

    class backgroundFileUpdate extends SwingWorker<String, Void> {

        private File file;
        private String name;
        private String cname;

        public backgroundFileUpdate(File file, String cname) {
            this.addPropertyChangeListener(new changeListener());
            this.file = file;
            this.cname = cname;
        }

        @Override
        protected String doInBackground() {

            Object obj = new Object();
            synchronized (obj) {
                String query = "Update " + table + " SET data = ? WHERE cname = ?";
                String jobmessage = null;
                Log.Debug(this, "Updating file: " + file.getName());
                mpv5.YabsViewProxy.instance().addMessage(Messages.PROCESSING + file.getName());

                try {
                    int fileLength = (int) file.length();
                    name = RandomText.getText(23);
                    try (java.io.InputStream fin = new java.io.FileInputStream(file);
                         PreparedStatement ps = sqlConn.prepareStatement(query, DatabaseConnection.generatedKeys(query))) {
                        ps.setBinaryStream(1, fin, fileLength);
                        ps.setString(2, cname);
                        ps.execute();
                    }
                    if (!sqlConn.getAutoCommit()) {
                        sqlConn.commit();
                    }
                } catch (Exception ex) {
                    progressbar.setValue(0);
                    mpv5.ui.modern.Edt.setIndeterminate(progressbar, false);
                    Log.Debug(this, "Datenbankfehler: " + query);
                    Log.Debug(this, ex);
                    //Popup.error(ex);
                    jobmessage = Messages.ERROR_OCCURED.toString();
                }

                if (jobmessage != null) {
                    mpv5.YabsViewProxy.instance().addMessage(jobmessage);
                }
            }

            return name;
        }

        @Override
        public void done() {
            mpv5.YabsViewProxy.instance().addMessage(Messages.FILE_SAVED + file.getName());
            if (viewToBeNotified != null) {
                viewToBeNotified.refresh();
            }
        }

        class changeListener implements PropertyChangeListener {

            /**
             * Invoked when task's progress property changes.
             */
            public void propertyChange(PropertyChangeEvent evt) {
                if ("state".equals(evt.getPropertyName())) {

                    Log.Debug(this, "Progress changed to: " + evt.getNewValue());
                    if (StateValue.STARTED == evt.getNewValue()) {
                        mpv5.ui.modern.Edt.setIndeterminate(progressbar, true);
                    } else if (StateValue.DONE == evt.getNewValue()) {
                        progressbar.setValue(0);
                        mpv5.ui.modern.Edt.setIndeterminate(progressbar, false);
                    }
                }
            }
        }
    }

    /**
     * Before a query: if the connection of this handler was closed (by the
     * database or the driver, e.g. after an error), use the open one again
     * (reconnects if needed); a connection closed on purpose
     * ({@link DatabaseConnection#shutdown()}) stays closed
     */
    private void ensureOpen() {
        if (!DatabaseConnection.isClosed(sqlConn) || DatabaseConnection.getConnector() == null
                || DatabaseConnection.getConnector().getConnection() == null) {
            return;
        }
        try {
            synchronized (QueryHandler.class) {
                conn = DatabaseConnection.instanceOf();
                sqlConn = conn.getConnection();
                if (instance != null && instance != this) {
                    instance.conn = conn;
                    instance.sqlConn = sqlConn;
                }
            }
        } catch (Exception ex) {
            Log.Debug(QueryHandler.class, "Reconnect failed: " + ex.getMessage());
        }
    }

    public boolean reset() {
        try {
            conn = DatabaseConnection.instanceOf();
            sqlConn = conn.getConnection();
            return true;
        } catch (Exception ex) {
            Log.Debug(QueryHandler.class, ex.getLocalizedMessage());
            return false;
        }
    }

    /**
     * Newer JDBC drivers (MySQL Connector/J 8, ...) return java.time values for
     * DATETIME / DATE / TIME columns; YaBS expects java.util.Date everywhere
     * (casts, date renderers of tables). They become the java.sql types older
     * drivers returned (subclasses of java.util.Date).
     *
     * @param o a value of a result set
     * @return o, java.time values as java.sql.Timestamp / Date / Time
     */
    public static Object jdbcValue(Object o) {
        if (o instanceof java.time.LocalDateTime) {
            return java.sql.Timestamp.valueOf((java.time.LocalDateTime) o);
        } else if (o instanceof java.time.LocalDate) {
            return java.sql.Date.valueOf((java.time.LocalDate) o);
        } else if (o instanceof java.time.LocalTime) {
            return java.sql.Time.valueOf((java.time.LocalTime) o);
        } else if (o instanceof java.time.OffsetDateTime) {
            return java.sql.Timestamp.from(((java.time.OffsetDateTime) o).toInstant());
        } else if (o instanceof java.time.ZonedDateTime) {
            return java.sql.Timestamp.from(((java.time.ZonedDateTime) o).toInstant());
        } else if (o instanceof java.time.Instant) {
            return java.sql.Timestamp.from((java.time.Instant) o);
        }
        return o;
    }
}
