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
package mpv5;


import java.io.IOException;

import mpv5.db.common.NodataFoundException;
import mpv5.db.common.ReturnValue;
import mpv5.handler.TemplateHandler;
import mpv5.logging.*;
import mpv5.utils.reflection.Java10UrlClassloader;
import org.jdesktop.application.SingleFrameApplication;
import com.l2fprod.common.swing.plaf.LookAndFeelAddons;

import java.awt.Color;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.Window;
import java.io.File;
import java.lang.reflect.Method;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.util.ArrayList;
import java.util.Date;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import javax.swing.ImageIcon;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseBackup;
import mpv5.db.common.DatabaseCompatibility;
import mpv5.db.common.DatabaseConnection;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.DatabaseObjectLock;
import mpv5.db.common.QueryHandler;
import mpv5.db.objects.Template;
import mpv5.globals.Constants;
import mpv5.globals.LocalSettings;
import mpv5.globals.Messages;
import mpv5.pluginhandling.YabsPluginLoader;
import mpv5.ui.dialogs.Popup;
import mpv5.ui.dialogs.ShutdownDialog;
import mpv5.ui.dialogs.SplashScreen;
import mpv5.ui.dialogs.Wizard;

import mpv5.db.objects.User;
import mpv5.db.objects.ValueProperty;
import mpv5.globals.GlobalSettings;
import mpv5.i18n.LanguageManager;
import mpv5.pluginhandling.UserPlugin;
import mpv5.server.MPServer;
import mpv5.ui.dialogs.LoginToInstanceScreen;
import mpv5.ui.dialogs.Notificator;
import mpv5.ui.dialogs.subcomponents.ControlPanel_Fonts;
import mpv5.ui.dialogs.subcomponents.wizard_DBSettings_simple_1;
import mpv5.ui.frames.MPView;
import mpv5.usermanagement.MPSecurityManager;
import mpv5.utils.files.FileDirectoryHandler;
import mpv5.utils.files.FileExecutor;
import mpv5.utils.files.FileMonitor;
import mpv5.utils.files.FileReaderWriter;
import mpv5.utils.print.PrintJob2;
import mpv5.utils.reflection.ClasspathTools;
import mpv5.utils.text.RandomText;
import mpv5.utils.xdocreport.YabsFontFactoryImpl;
import org.jdesktop.application.FrameView;

/**
 * The main class of the application.
 */
public class Main implements Runnable {

    public static SplashScreen splash;
    private static boolean removeplugs = false;
    /**
     * Is true if the application is running, false if in editor
     */
    public static boolean INSTANTIATED = false;
    private static Integer FORCE_INSTALLER;
    public static boolean HEADLESS = false;
    public static String WINDOW_TITLE = Constants.VERSION;
    public static int SINGLE_PORT = 65531;
    public static Java10UrlClassloader classLoader;

    /**
     * Use this method to (re) cache data from the database to avoid unnecessary
     * db queries
     */
    public static void cache() {
        Runnable runnable = new Runnable() {

            @Override
            public void run() {
                Log.Debug(Main.class, Messages.CACHE);
                User.cacheUser();
                Log.Debug(Main.class, Messages.CACHED_OBJECTS + ": " + Context.getUser());
                LanguageManager.getCountriesAsComboBoxModel();
                Log.Debug(Main.class, Messages.CACHED_OBJECTS + ": " + Context.getCountries());
                if (GlobalSettings.getBooleanProperty("org.openyabs.exportproperty.cachefonts", false)) {
                    YabsFontFactoryImpl.cacheFonts();
                    Log.Debug(Main.class, Messages.CACHED_OBJECTS + ": " + Context.getFonts());
                }
            }
        };
        new Thread(runnable).start();
//        Account.cacheAccounts();//pre cache accounts
//        YabsView.addMessage(Messages.CACHED_OBJECTS + ": " + Context.getAccounts());
//        DatabaseObject.cacheObjects();//Is called by User.login() later
    }

    /**
     * Add the processes to close on exit
     *
     * @param application
     */
    public static void addProcessToClose(Process application) {
        oap.add(application);
    }
    private static List<Process> oap = new ArrayList<Process>();

    private static void readLocalSettings() throws Exception {
        splash.nextStep(Messages.LOCAL_SETTINGS.toString());
        if (!CONNECTION_GIVEN) {
            //the database chosen in the connection manager: the one used last or always the same
            try {
                Integer start = mpv5.globals.ConnectionStart.atStart();
                if (start != null && LocalSettings.hasConnectionID(start)) {
                    Log.Debug(Main.class, "Connection at start: " + start);
                    LocalSettings.setConnectionID(start);
                }
            } catch (Exception ex) {
                Log.Debug(Main.class, ex);
            }
        }
        if (!LocalSettings.getLocalFile().exists()) {
            //first start: no settings file yet, the first-start wizard creates it
            Log.Debug(Main.class, "No local settings file yet (first start): " + LocalSettings.getLocalFile());
            return;
        }
        try {
            LocalSettings.read();
            LocalSettings.apply();
            Log.Print("Done with local settings file: " + LocalSettings.getLocalFile());
            mpv5.globals.ConnectionStart.used(LocalSettings.getConnectionID());
        } catch (Exception ex) {
            Log.Print(ex);
            Log.Print("Local settings file not readable: " + LocalSettings.getLocalFile());
        }
    }

    private static void readGlobalSettings() {
        try {
            GlobalSettings.read();
        } catch (Exception ex) {
            Log.Debug(Main.class, ex);
        }
    }

    private static void runStartScripts() {
        if (User.PROPERTIES_OVERRIDE.hasProperty("startupcommand")) {
            try {
                FileExecutor.run(User.PROPERTIES_OVERRIDE.getProperty("startupcommand"));
            } catch (Exception e) {
                Log.Debug(e);
            }
        }
    }

    public static void extStart(Class<YabsApplication> app, Class<MPView> view, String... args) throws Exception {
        APPLICATION_CLASS = app;
        VIEW_CLASS = view;
        main(args);
    }

    /**
     * Launch the application
     */
    public static void start() {
        splash.setVisible(true);
//        splash.nextStep(Messages.LAUNCH.toString());
        splash.nextStep(Messages.DBCONN_UPDATE_BEPATIENT.toString());
        Log.Debug(Main.class, "Trying to launch application now..");

        try {
            File f = new File(FileDirectoryHandler.getTempDir(), Constants.VERSION + ".start");
            if (!f.exists()) {
                System.setProperty("yabsFirstStartVersion", Constants.VERSION);
                FileDirectoryHandler.writeTo(f, System.currentTimeMillis());
            }
            Log.Debug(Main.class, "CACHE_DIR: " + f.getCanonicalPath());
        } catch (Exception exception) {
            Log.Debug(exception);
        }
        Runnable runnable = new Runnable() {

            @Override
            @SuppressWarnings("unchecked")
            public void run() {
                try {
                    SingleFrameApplication.launch(APPLICATION_CLASS, new String[]{});
                } catch (Exception e) {
                    Log.Debug(e);
                }
            }
        };
        SwingUtilities.invokeLater(runnable);
    }
    /**
     * Indicates whether this is the first start of the application
     */
    public static boolean firstStart;
    /**
     * Sometimes it is nice to have a good goodbye message at hand ;-)
     *
     *
     * <b>"So Long, and Thanks for All the Fish."</b>
     */
    public static final String GOODBYE_MESSAGE = "So Long, and Thanks for All the Fish.";
    /**
     * Indicates whether the server component shall start
     */
    public static boolean START_SERVER = false;
    /**
     * Indicates whether lib check shall be skipped
     */
    public static boolean SKIP_LIBCHECK = false;
    /**
     * Indicates whether template check shall be skipped
     */
    public static boolean SKIP_TPLCHECK = false;
    /**
     * The Yabs Application (JSAF)
     */
    public static Class<YabsApplication> APPLICATION_CLASS;
    /**
     * The Yabs View (JSAF FrameView)
     */
    public static Class<MPView> VIEW_CLASS;

    /**
     * At startup create and show the main frame of the application.
     */
    public void startup() {

        checkLibs();
        checkSingleInstance();

        Log.Debug(this, "Startup procedure... ");
        //a relative cache dir (default "Cache", before the first-start wizard) is in the
        //user's YaBS folder, not in the working dir (read-only for installed packages)
        File cache = new File(LocalSettings.getProperty(LocalSettings.CACHE_DIR));
        if (!cache.isAbsolute() && MPPATH != null) {
            cache = new File(MPPATH, cache.getPath());
        }
        getApplication().getContext().getLocalStorage().setDirectory(cache);

        splash.nextStep(Messages.FIRST_INSTANCE.toString());
        splash.nextStep(Messages.DB_CHECK.toString());

        mpv5.ui.modern.Zoom.applyStoredFont();
        if (FORCE_INSTALLER == null) {
            Log.Debug(this, "Probing database connection... ");
            if (probeDatabaseConnection()) {

                splash.nextStep(Messages.DBCONN_UPDATE_BEPATIENT.toString());
                try {
                    QueryHandler.instanceOf();
                } catch (DatabaseCompatibility.IncompatibleDatabaseException ex) {
                    //a newer YaBS locked this database for older releases (e.g. after snap revert)
                    Log.Print(ex.getMessage());
                    if (splash != null) {
                        splash.setVisible(false);
                    }
                    try {
                        DatabaseConnection.shutdown();
                    } catch (Exception e) {
                        Log.Debug(e);
                    }
                    if (!HEADLESS && !java.awt.GraphicsEnvironment.isHeadless()) {
                        Popup.error(null, ex.getMessage());
                    }
                    System.exit(1);
                }

                readGlobalSettings();
                Log.Debug(this, "Loading Yabs... ");

                Main.splash.nextStep(Messages.INIT_LOGIN.toString());
                try {
                    login();
                } catch (NodataFoundException nodataFoundException) {
                    Log.Debug(nodataFoundException);
                }
                Main.splash.nextStep(Messages.INIT_GUI.toString());
                if (!HEADLESS) {
                    try {
                        @SuppressWarnings("unchecked")
                        FrameView view = (FrameView) VIEW_CLASS.getDeclaredConstructor(SingleFrameApplication.class).newInstance(getApplication());

                        enableOSXFullscreen(view.getFrame());

                        getApplication().setMainView(view);
                        //no splash over the new window (Linux leaves its area grey)
                        splash.setVisible(false);
                        getApplication().show(view);

                        requestToggleFullScreen(view.getFrame());

//                        Log.Print(Arrays.asList(getApplication().getMainView().getClass().getInterfaces()));
                    } catch (Exception ex) {
                        Log.Debug(ex);
                        System.exit(1);
                    }
                    YabsViewProxy.instance().register((YabsView) getApplication().getMainView());
                }
                go(false);

            } else {
                //no database yet: the first start (an existing database is never overwritten)
                Log.Debug(this, "Loading the first start...");
                splash.setVisible(false);
                showDbWiz(null);
            }
        } else {
            Log.Debug(this, "Forced to start the database config wiz... ");
            showDbWiz(FORCE_INSTALLER);
        }
    }

    public void shutdown() {
        if (Log.isDebugging()) {
            Log.Print(Messages.getMissing());
        }

        Window owner = null;
        if (!HEADLESS) {
            try {
                owner = getApplication().getMainFrame();
                if (owner != null) {
                    owner.setCursor(new Cursor(Cursor.WAIT_CURSOR));
                }
            } catch (Exception ex) {
                Log.Debug(ex);
            }
            ShutdownDialog.runWithProgress(owner, this::runShutdown);
        } else {
            runShutdown(ShutdownDialog.Progress.NOOP);
        }
    }

    void runShutdown(ShutdownDialog.Progress progress) {
        ShutdownDialog.Progress p = progress != null ? progress : ShutdownDialog.Progress.NOOP;

        p.step(10, Messages.SHUTDOWN_STEP_SETTINGS.toString());
        try {
            DatabaseObjectLock.releaseAllObjectsFor(mpv5.db.objects.User.getCurrentUser());
        } catch (Exception e) {
            Log.Debug(e);
        }
        try {
            GlobalSettings.save();
            LocalSettings.save();

            if (!mpv5.db.objects.User.getCurrentUser().isDefault()) {
                p.step(25, Messages.SHUTDOWN_STEP_LOGOUT.toString());
                try {
                    ValueProperty.addOrUpdateProperty("layoutinfo", User.getCurrentUser().getLayoutProperties(), User.getCurrentUser());
                } catch (Exception ex) {
                    Log.Debug(ex);
                }

                try {
                    if (User.getCurrentUser().getProperties().hasProperty("shutdowncommand")) {
                        String commands = User.getCurrentUser().getProperties().getProperty("shutdowncommand");
                        FileExecutor.run(commands);
                    }
                } catch (Exception ex) {
                    Log.Debug(ex);
                }
                mpv5.db.objects.User.getCurrentUser().logout();
            }

            //zip backup of the local database, if switched on (closes the connection)
            if (DatabaseBackup.onExit() && DatabaseBackup.isPossible()) {
                final String backupDetail = String.format(Messages.SHUTDOWN_BACKUP_DETAIL.toString(),
                        DatabaseBackup.folder().getAbsolutePath());
                p.step(35, Messages.SHUTDOWN_STEP_DB_CLOSE.toString(), backupDetail);
                DatabaseBackup.backupOnExit((written, total) -> {
                    if (total > 0) {
                        int pct = (int) Math.min(100L, (written * 100L) / total);
                        int bar = 35 + (pct * 50) / 100;
                        String status = String.format(Messages.SHUTDOWN_STEP_BACKUP_PROGRESS.toString(),
                                pct, DatabaseBackup.formatBytes(written), DatabaseBackup.formatBytes(total));
                        p.step(bar, status, backupDetail);
                    } else {
                        p.step(60, Messages.SHUTDOWN_STEP_BACKUP.toString(), backupDetail);
                    }
                });
            } else {
                p.step(60, Messages.SHUTDOWN_STEP_DB_CLOSE.toString());
                DatabaseBackup.backupOnExit();
            }

            if (!oap.isEmpty()) {
                p.step(90, Messages.SHUTDOWN_STEP_PROCESSES.toString());
                for (int i = 0; i < oap.size(); i++) {
                    Process proc = oap.get(i);
                    try {
                        Log.Debug(this, "Killing process: " + proc);
                        proc.destroy();
                        proc.waitFor();
                    } catch (Exception n) {
                        Log.Debug(this, n);
                    }
                }
            }
        } catch (Exception e) {
            Log.Debug(e);
        }

        if (Log.getLoglevel() == Log.LOGLEVEL_DEBUG) {
//            Log.Debug(Main.class, QueryHandler.instanceOf().getStatistics());
        }
        Log.Print(GOODBYE_MESSAGE);

        p.step(95, Messages.SHUTDOWN_STEP_CLEANUP.toString());
        try {
            //Cleanup
            FileDirectoryHandler.deleteDirectoryContent2(new File(FileDirectoryHandler.getTempDir2()), ".properties", ".xml", ".start");
        } catch (IOException ex) {
        }
        p.step(100, Messages.SHUTDOWN_STEP_DONE.toString());
    }

    /**
     * Main method launching the application.
     *
     * @param args
     * @throws Exception
     */
    public static void main(String[] args) throws Exception {
        if (wslRelaunch(args)) {
            return;
        }
        linuxPaintFix();
        //uncaught exceptions (also of the Swing thread): printed as before and in the
        //history (category "Errors")
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, e) -> {
            mpv5.logging.ErrorHistory.record(thread.getName(), e);
            if (previous != null) {
                previous.uncaughtException(thread, e);
            } else {
                System.err.print("Exception in thread \"" + thread.getName() + "\" ");
                e.printStackTrace();
            }
        });

        //-license: print and exit before anything graphical (works on a console without display)
        for (String a : args) {
            if ("-license".equals(a) || "-li".equals(a) || "--license".equals(a)) {
                System.out.println(Messages.START_MESSAGE.rawMessage());
                System.out.println();
                System.out.print(mpv5.ui.panels.StartPage.licenseText());
                System.out.flush();
                System.exit(0);
            }
        }

        classLoader = new Java10UrlClassloader(new URL[0], Main.class.getClassLoader());

        INSTANTIATED = true;
        if (APPLICATION_CLASS == null) {//fallback
            APPLICATION_CLASS = YabsApplication.class;
        }
        if (VIEW_CLASS == null) {//fallback
            VIEW_CLASS = MPView.class;
        }

        try {
            applyEarlyLanguageArg(args);
            getOS();
            setEnv(null);
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());

            splash = new SplashScreen(new ImageIcon(Main.class.getResource(mpv5.globals.Constants.SPLASH_IMAGE)));
            splash.init(12);
            Log.Print(Messages.START_MESSAGE);
            splash.nextStep(Messages.INIT.toString());

            parseArgs(args);
            runStartScripts();
            readLocalSettings();
            LanguageManager.preLoadCachedLanguage();

            setDerbyLog();
            start();
        } catch (Exception e) {
            Popup.error(null, e);
            System.exit(1);
        }
    }
    /**
     * The path for db, cache, session files
     */
    public static String MPPATH = null;
    /**
     * The local settings file
     */
    public static String SETTINGS_FILE = null;
    /**
     * true if the connection was given as argument (-connectionInstance)
     */
    private static boolean CONNECTION_GIVEN = false;
    /**
     * The user home directory
     */
    public static String USER_HOME = null;
    /**
     * A shortcut to the user desktop
     */
    public static String DESKTOP = null;
    private static boolean nolf = false;
    /**
     * True if MacOS X has been detected
     */
    public static boolean osIsMacOsX = false;
    /**
     * True if a Windows version has been detected
     */
    public static boolean osIsWindows = false;
    /**
     * True if a Linux distribution has been detected
     */
    public static boolean osIsLinux = false;
    /**
     * True if a Solaris distribution has been detected
     */
    public static boolean osIsSolaris = false;

    /**
     * "Open favourites at start" (Favourites menu): once the application is
     * ready, the favourite records and views (dashboard, journal, lists ...)
     * are opened in tabs; the dashboard also if a recurring invoice is due
     */
    private static void openFavouritesAtStart() {
        Thread t = new Thread(() -> {
            //wait for the application without burning a CPU core
            while (!YabsApplication.getApplication().isReady()) {
                try {
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            if (mpv5.YabsViewProxy.instance().getIdentifierView() instanceof MPView) {
                final MPView view = (MPView) mpv5.YabsViewProxy.instance().getIdentifierView();
                javax.swing.SwingUtilities.invokeLater(view::openFavouritesAtStart);
            }
            //recurring invoices are created on the dashboard only: if one is due, the
            //dashboard is opened (in front), also when it is no favourite
            try {
                if (mpv5.handler.Scheduler.hasDueBills()) {
                    javax.swing.SwingUtilities.invokeLater(() -> mpv5.handler.Scheduler.openHomeScreen(true));
                }
            } catch (Exception e) {
                Log.Debug(Main.class, e);
            }
        }, "Favourites at start");
        t.setDaemon(true);
        t.start();
    }

    private static void getOS() {
        String os = System.getProperties().getProperty("os.name").toLowerCase();
        osIsMacOsX = "mac os x".equals(os);
        osIsWindows = os != null && os.contains("windows");
        osIsLinux = os != null && os.contains("linux");
        osIsSolaris = os != null && os.contains("solaris");
    }

    /**
     * Set the dirs
     *
     * @param rootDir The root dir or null, defaults to: USER_HOME +
     * File.separator + ".yabs"
     */
    public static void setEnv(String rootDir) {

        if (osIsMacOsX) {
            System.setProperty("apple.laf.useScreenMenuBar", "true");
            System.setProperty("com.apple.mrj.application.apple.menu.about.name", Constants.TITLE);
            System.setProperty("com.apple.mrj.application.growbox.intrudes", "false");
            System.setProperty("apple.awt.application.name", Constants.TITLE);
//            Application app = Application.getApplication();
//
//            app.setAboutHandler(new AboutHandler() {
//                @Override
//                public void handleAbout(AboutEvent ae) {
//                    new About(new ImageIcon(About.class.getResource(mpv5.globals.Constants.ABOUT_IMAGE)));
//                }
//            });
//
////	app.setPreferencesHandler(new PreferencesHandler() {
////                @Override
////		public void handlePreferences(PreferencesEvent pe) {}
////	});
//            app.setQuitHandler(new QuitHandler() {
//                @Override
//                public void handleQuitRequestWith(QuitEvent event, QuitResponse response) {
//                    ((YabsApplication) YabsApplication.getInstance()).shutdown();
//                }
//            });
        }

        if (osIsWindows) {
            USER_HOME = System.getenv("USERPROFILE");
        } else {
            USER_HOME = System.getProperty("user.home");
        }

        DESKTOP = USER_HOME + File.separator + "Desktop";
        if (rootDir == null) {
            MPPATH = USER_HOME + File.separator + ".yabs";
        } else {
            MPPATH = rootDir;
        }
        SETTINGS_FILE = Main.MPPATH + File.separator + "settings" + Constants.RELEASE_VERSION + ".yabs";
    }

    private static final java.util.Map<String, String> DEFAULT_COUNTRIES = java.util.Map.ofEntries(
            java.util.Map.entry("en", "GB"),
            java.util.Map.entry("da", "DK"),
            java.util.Map.entry("sv", "SE"),
            java.util.Map.entry("cs", "CZ"),
            java.util.Map.entry("el", "GR"),
            java.util.Map.entry("ja", "JP"),
            java.util.Map.entry("ko", "KR"),
            java.util.Map.entry("zh", "CN"),
            java.util.Map.entry("uk", "UA"),
            java.util.Map.entry("nb", "NO"),
            java.util.Map.entry("nn", "NO"),
            java.util.Map.entry("sl", "SI"),
            java.util.Map.entry("et", "EE"),
            java.util.Map.entry("sq", "AL"),
            java.util.Map.entry("ca", "ES"));

    /**
     * Resolves a sensible 2-letter ISO country code for a language when no
     * country was given (e.g. {@code de -> DE}, {@code en -> GB}, {@code fr -> FR}),
     * so currency/number formats and new-user locales stay valid.
     */
    public static String defaultCountryFor(String lang) {
        if (lang == null || lang.isEmpty()) {
            return "";
        }
        String lower = lang.toLowerCase(Locale.ROOT);
        String explicit = DEFAULT_COUNTRIES.get(lower);
        if (explicit != null) {
            return explicit;
        }
        String same = lower.toUpperCase(Locale.ROOT);
        String first = null;
        for (Locale avail : Locale.getAvailableLocales()) {
            if (!lower.equals(avail.getLanguage())) {
                continue;
            }
            String c = avail.getCountry();
            if (c.length() != 2 || !avail.getVariant().isEmpty() || !avail.getScript().isEmpty()) {
                continue;
            }
            if (same.equals(c)) {
                return c;
            }
            if (first == null || c.compareTo(first) < 0) {
                first = c;
            }
        }
        return first != null ? first : "";
    }

    static Locale parseLanguageTag(String tag) {
        if (tag == null || tag.trim().isEmpty()) {
            return null;
        }
        String[] parts = tag.trim().replace('-', '_').split("_");
        String lang = parts[0].toLowerCase(Locale.ROOT);
        if (!lang.matches("[a-z]{2,3}")) {
            Log.Print("Ignoring invalid language tag: " + tag);
            return null;
        }
        String country;
        if (parts.length > 1 && !parts[1].isEmpty()) {
            country = parts[1].toUpperCase(Locale.ROOT);
            if ("UK".equals(country)) {
                country = "GB";
            }
            if (!country.matches("[A-Z]{2}|\\d{3}")) {
                Log.Print("Ignoring invalid language tag: " + tag);
                return null;
            }
        } else {
            country = defaultCountryFor(lang);
        }
        try {
            Locale.Builder builder = new Locale.Builder().setLanguage(lang);
            if (!country.isEmpty()) {
                builder.setRegion(country);
            }
            return builder.build();
        } catch (java.util.IllformedLocaleException ex) {
            Log.Print("Ignoring invalid language tag: " + tag);
            return null;
        }
    }

    /**
     * Applies a {@code -lang} / {@code -language} argument before Swing L&amp;F,
     * the splash screen, {@link Messages}, or {@link User#DEFAULT} initialize
     * with the OS locale.
     */
    static void applyEarlyLanguageArg(String[] args) {
        if (args == null) {
            return;
        }
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            if ("-lang".equals(a) || "-language".equals(a)) {
                if (i + 1 < args.length) {
                    enforceSystemLanguage(args[i + 1]);
                    return;
                }
            } else if (a != null && (a.startsWith("-lang=") || a.startsWith("-language="))) {
                enforceSystemLanguage(a.substring(a.indexOf('=') + 1));
                return;
            }
        }
    }

    /**
     * Overrides the language of the system (as if Java had been started with
     * {@code -Duser.language}/{@code -Duser.country}): the setup assistant,
     * the help and the defaults for new users follow it.
     *
     * @param tag a language code, optionally with country: de, en, de_DE, de-DE
     */
    static void enforceSystemLanguage(String tag) {
        Locale l = parseLanguageTag(tag);
        if (l == null) {
            return;
        }
        Locale.setDefault(l);
        System.setProperty("user.language", l.getLanguage());
        if (l.getCountry().isEmpty()) {
            System.clearProperty("user.country");
        } else {
            System.setProperty("user.country", l.getCountry());
        }
        User.DEFAULT.setLocale(User.defaultLocaleString(l));
        mpv5.utils.date.DateConverter.applyLocale();
        Log.Print("System language enforced: " + l);
    }

    static void parseArgs(String[] args) {

        org.apache.commons.cli2.builder.DefaultOptionBuilder obuilder = new org.apache.commons.cli2.builder.DefaultOptionBuilder();
        org.apache.commons.cli2.builder.ArgumentBuilder abuilder = new org.apache.commons.cli2.builder.ArgumentBuilder();
        org.apache.commons.cli2.builder.GroupBuilder gbuilder = new org.apache.commons.cli2.builder.GroupBuilder();

        org.apache.commons.cli2.Argument option = abuilder.withName("option").withMinimum(1).withMaximum(1).create();
        org.apache.commons.cli2.Argument filearg = abuilder.withName("=file").withMinimum(1).withMaximum(1).create();
        org.apache.commons.cli2.Argument dirarg = abuilder.withName("directory").withMinimum(1).withMaximum(1).create();
        org.apache.commons.cli2.Argument number = abuilder.withName("number").withMinimum(1).withMaximum(1).create();

        org.apache.commons.cli2.Option server = obuilder.withShortName("server").withShortName("serv").withDescription("start built-in server component").create();
        org.apache.commons.cli2.Option ignoreLibs = obuilder.withShortName("ignorelibs").withShortName("il").withDescription("ignore Libs checking").create();
        org.apache.commons.cli2.Option ignoreTpls = obuilder.withShortName("ignoretpls").withShortName("it").withDescription("ignore Templateupdate checking").create();
        org.apache.commons.cli2.Option showenv = obuilder.withShortName("showenv").withShortName("se").withDescription("show environmental variables").create();
        org.apache.commons.cli2.Option help = obuilder.withShortName("help").withShortName("h").withDescription("print this message").create();
        org.apache.commons.cli2.Option license = obuilder.withShortName("license").withShortName("li").withDescription("print license").create();
        org.apache.commons.cli2.Option version = obuilder.withShortName("version").withDescription("print the version information and exit").create();
        org.apache.commons.cli2.Option verbose = obuilder.withShortName("verbose").withDescription("be extra verbose").create();
        org.apache.commons.cli2.Option nolfs = obuilder.withShortName("nolf").withDescription("use java native metal L&F").create();
        org.apache.commons.cli2.Option debug = obuilder.withShortName("debug").withDescription("enable debug logging").create();
        org.apache.commons.cli2.Option removeplugins = obuilder.withShortName("removeplugins").withDescription("remove all plugins which would be loaded").create();
        org.apache.commons.cli2.Option removelangs = obuilder.withShortName("noi18n").withDescription("remove all languages which would be loaded").create();
        org.apache.commons.cli2.Option forceinstall = obuilder.withShortName("finstall").withDescription("force-install").create();
        org.apache.commons.cli2.Option logfile = obuilder.withShortName("logfile").withShortName("l").withDescription("use file for log").withArgument(filearg).create();
        org.apache.commons.cli2.Option mpdir = obuilder.withShortName("appdir").withShortName("dir").withShortName("path").withDescription("set the application main dir (used for caching, settings, temp files)").withArgument(dirarg).create();
        org.apache.commons.cli2.Option connectionInstance = obuilder.withShortName("connectionInstance").withShortName("conn").withDescription("use stored connection with this ID").withArgument(number).create();
        org.apache.commons.cli2.Option windowlog = obuilder.withShortName("windowlog").withDescription("enables logging to the MP Log Console").create();
        org.apache.commons.cli2.Option consolelog = obuilder.withShortName("consolelog").withDescription("enables logging to STDOUT").create();
        org.apache.commons.cli2.Option printtest = obuilder.withShortName("printtest").withDescription("test PDF printing").create();
        org.apache.commons.cli2.Option checkResources = obuilder.withShortName("checkRes").withDescription("checks the base resource file").create();
        org.apache.commons.cli2.Option devmode = obuilder.withShortName("devmode").withDescription("developer mode: H2 database in memory only, settings in a temporary folder").create();
        org.apache.commons.cli2.Option language = obuilder.withShortName("lang").withShortName("language").withDescription("enforce the system language, e.g. de, en or de_DE (installer, help, defaults for new users)").withArgument(option).create();
        org.apache.commons.cli2.Option params = obuilder.withShortName("params").withDescription("optional parameters \"param1:value1;param2:value2..\"").withArgument(option).create();

        org.apache.commons.cli2.Group options = gbuilder.withName("options").
                withOption(help).
                withOption(version).
                withOption(verbose).
                withOption(debug).
                withOption(license).
                withOption(nolfs).
                withOption(showenv).
                withOption(removeplugins).
                withOption(removelangs).
                withOption(connectionInstance).
                withOption(logfile).
                withOption(server).
                withOption(windowlog).
                withOption(consolelog).
                withOption(mpdir).
                withOption(printtest).
                withOption(params).
                withOption(language).
                withOption(forceinstall).
                withOption(ignoreLibs).
                withOption(ignoreTpls).
                withOption(checkResources).
                withOption(devmode).
                create();

        org.apache.commons.cli2.util.HelpFormatter hf = new org.apache.commons.cli2.util.HelpFormatter();
        org.apache.commons.cli2.commandline.Parser p = new org.apache.commons.cli2.commandline.Parser();
        p.setGroup(options);
        p.setHelpFormatter(hf);

        org.apache.commons.cli2.CommandLine cl = p.parseAndHelp(args);

        if (cl == null) {
            Log.Print("Cannot parse arguments");
        } else {
            if (cl.hasOption(language)) {
                enforceSystemLanguage(String.valueOf(cl.getValue(language)));
            }

            if (cl.hasOption(mpdir)) {
                setEnv(cl.getValue(mpdir).toString());
            }

            if (cl.hasOption(devmode) || mpv5.db.common.ConnectionTypeHandler.DEVMODE) {
                //nothing is kept: H2 in memory, settings in a temporary folder (unless -appdir is given)
                mpv5.db.common.ConnectionTypeHandler.DEVMODE = true;
                if (!cl.hasOption(mpdir)) {
                    try {
                        File tmp = java.nio.file.Files.createTempDirectory("yabs-dev").toFile();
                        tmp.deleteOnExit();
                        setEnv(tmp.getPath());
                    } catch (java.io.IOException ex) {
                        Log.Debug(ex);
                    }
                }
                Log.Print("Developer mode: H2 in memory, application folder " + MPPATH);
            }

            if (cl.hasOption(connectionInstance)) {
                try {
                    if (!LocalSettings.hasConnectionID(Integer.valueOf(String.valueOf(cl.getValue(connectionInstance))))) {
                        FORCE_INSTALLER = Integer.valueOf(String.valueOf(cl.getValue(connectionInstance)));
                    }
                    Log.Debug(Main.class, "Switching connection id to: " + Integer.valueOf(String.valueOf(cl.getValue(connectionInstance))));
                    CONNECTION_GIVEN = true;
                    LocalSettings.setConnectionID(Integer.valueOf(String.valueOf(cl.getValue(connectionInstance))));
                } catch (Exception ex) {
                    Log.Debug(ex);
                }
            }

            if (cl.hasOption(forceinstall)) {
                FORCE_INSTALLER = RandomText.getInteger();
            }

            if (cl.hasOption(help)) {
                hf.print();
                System.exit(0);
            }

            if (cl.hasOption(license)) {
                //normally handled at the very start of main (before the splash screen)
                System.out.print(mpv5.ui.panels.StartPage.licenseText());
                System.out.flush();
                System.exit(0);
            }

            if (cl.hasOption(version)) {
                System.out.println("YABS Version: " + Constants.VERSION);
            }

            if (cl.hasOption(verbose)) {
                Log.setLogLevel(Log.LOGLEVEL_NORMAL);

            }

            if (cl.hasOption(debug)) {
                Log.setLogLevel(Log.LOGLEVEL_DEBUG);
            }

            if (cl.hasOption(logfile)) {
                if (String.valueOf(cl.getValue(logfile)).split("=").length != 2) {
                    Log.Debug(Main.class, "logfile must be specified (-logfile=file.log)!");
                } else {
                    try {
                        YConsole.setLogFile(((String) cl.getValue(logfile)).split("=")[1]);
                    } catch (Exception e) {
                        Log.Debug(Main.class, "Error while writing to: " + e.getMessage());
                    }
                }
            }

            if (cl.hasOption(nolfs)) {
                Main.nolf = true;
            }

            if (cl.hasOption(removeplugins)) {
                removeplugs = true;
            }

            if (cl.hasOption(removelangs)) {
                LanguageManager.disableLanguages();
            }

            if (cl.hasOption(showenv)) {
                printEnv();
            }

            if (cl.hasOption(server)) {
                START_SERVER = true;
            }

            if (cl.hasOption(ignoreLibs)) {
                SKIP_LIBCHECK = true;
            }

            if (cl.hasOption(ignoreTpls)) {
                SKIP_TPLCHECK = true;
            }

            YConsole.setLogStreams(cl.hasOption(logfile), cl.hasOption(consolelog), cl.hasOption(windowlog));

            if (cl.hasOption(params)) {
                try {
                    String[] parameters = String.valueOf(cl.getValue(params)).replace("\"", "").split(";");

                    for (int i = 0; i < parameters.length; i++) {
                        String[] opt = parameters[i].split(":");
                        String key = opt[0];
                        String val = opt[1];
                        User.PROPERTIES_OVERRIDE.addProperty(key, val);
                    }
                } catch (Exception exception) {
                    Log.Debug(exception);
                }
            }

            if (cl.hasOption(printtest)) {
                try {
                    PrintJob2 printJob2 = new PrintJob2(new File("printer_test.pdf"), "pdf");
                    System.exit(0);
                } catch (Exception ex) {
                    Log.Debug(ex);
                    System.exit(0);
                }
            }

            if (cl.hasOption(checkResources)) {
                LanguageManager.checkBundle(null, true);
            }
        }

        if (cl != null) {
            Log.Print("\nOptions used:");

            for (int idx = 0; idx
                    < cl.getOptions().size(); idx++) {
                Log.Print(cl.getOptions().get(idx));
            }
            Log.Print("\n");
        }
    }

    /**
     * Restarts YaBS: the same program (java with its arguments, or the
     * launcher of an installed package) is started again when this one has
     * shut down (database closed, settings saved)
     */
    public static void restart() {
        try {
            java.util.List<String> cmd = new java.util.ArrayList<String>();
            String launcher = System.getProperty("jpackage.app-path");
            if (launcher != null && launcher.length() > 0) {
                //installed package: its launcher sets the Java options itself
                cmd.add(launcher);
            } else {
                //java [JVM options] (-jar openyabs.jar | -cp <class path> <main class>) [arguments]
                cmd.add(System.getProperty("java.home") + File.separator + "bin" + File.separator + "java");
                cmd.addAll(java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments());
                String[] command = System.getProperty("sun.java.command", Main.class.getName()).trim().split("\\s+");
                if (command[0].endsWith(".jar")) {
                    cmd.add("-jar");
                } else {
                    cmd.add("-cp");
                    cmd.add(System.getProperty("java.class.path"));
                }
                cmd.addAll(java.util.Arrays.asList(command));
            }
            final ProcessBuilder pb = new ProcessBuilder(cmd).directory(new File(System.getProperty("user.dir"))).inheritIO();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    pb.start();
                } catch (Exception e) {
                    System.err.println("Restart failed: " + e);
                }
            }));
            getApplication().exit();
        } catch (Exception e) {
            Log.Debug(Main.class, e);
        }
    }

    /**
     * Redirect derby log file
     */
    public static void setDerbyLog() {
        Properties p = System.getProperties();
        try {
            File d = FileDirectoryHandler.getTempFile("derby");
            d.createNewFile();
            Log.Debug(Main.class, "Setting derby log to " + d.getPath());
            p.put("derby.stream.error.file", d.getPath());
//            p.setProperty("derby.drda.startNetworkServer", "true");

        } catch (Exception ex) {
            Log.Debug(ex);
        }
    }

    /**
     * The user explicitly chose the look and feel of the system (View &gt;
     * Layout &gt; System)
     */
    public static final String SYSTEM_LAF = "system";

    /**
     * The look and feel to use: the user's choice; if the user did not choose
     * one (or only the default of the platform), the modern look and feel when
     * the modern views are enabled. {@link #SYSTEM_LAF} always means the look
     * and feel of the system.
     *
     * @param lafname the user's look and feel (class name), may be empty
     * @return the class name of the look and feel to use, or null for the
     * system look and feel
     */
    public static String effectiveLaF(String lafname) {
        if (SYSTEM_LAF.equals(lafname)) {
            return null;
        }
        //no choice (or only the default of the platform): the modern look; it does not depend on
        //the modern views (a user setting of its own)
        if (lafname == null || lafname.trim().length() == 0
                || lafname.equals(UIManager.getSystemLookAndFeelClassName())
                || lafname.equals(UIManager.getCrossPlatformLookAndFeelClassName())) {
            return mpv5.ui.modern.YabsLookAndFeel.class.getName();
        }
        return lafname;
    }

    /**
     *
     * @param lafname0
     */
    public static void setLaF(final String lafname0) {
        if (!Main.nolf && !HEADLESS) {
            mpv5.ui.modern.YabsLookAndFeel.register();
            final String lafname = effectiveLaF(lafname0);
            try {
                if (lafname != null && lafname.trim().length() > 0) {
                    try {
                        Class.forName(lafname);
                    } catch (ClassNotFoundException ex) {
                        Log.Debug(Main.class, "Laf not valid here: " + lafname);
                        return;
                    }
                    UIManager.setLookAndFeel(lafname);

//                    BasicLookAndFeel darcula = new DarculaLaf();
//                    UIManager.setLookAndFeel(darcula);
                } else {
                    UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
                }
                LookAndFeelAddons.setAddon(LookAndFeelAddons.getBestMatchAddonClassName());
                mpv5.ui.modern.WheelScroll.install();
                if (mpv5.ui.modern.YabsLookAndFeel.isActive()) {
                    mpv5.ui.modern.ClassicPolish.hookWindows();
                }

            } catch (Exception exe) {
                try {
                    UIManager.setLookAndFeel(UIManager.getCrossPlatformLookAndFeelClassName());

                } catch (Exception ex) {
                    Log.Debug(Main.class, ex);
                }
                Log.Debug(Main.class, exe);
            }
            try {
                if (getApplication().isReady() && getApplication().getMainView().getFrame() != null && (getApplication().getMainView()).getFrame().isShowing()) {
                    SwingUtilities.updateComponentTreeUI((getApplication().getMainView()).getFrame());
                    ((YabsView) getApplication().getMainView()).getIdentifierFrame().validate();
                }
            } catch (Exception e) {
                Log.Debug(Main.class, e.getMessage());
            }
        }
    }

    /**
     *
     */
    public static void printEnv() {
        Properties sysprops = System.getProperties();
        Enumeration propnames = sysprops.propertyNames();

        while (propnames.hasMoreElements()) {
            String propname = (String) propnames.nextElement();
            Log.Debug(Main.class, "System env: " + propname.toUpperCase() + " : " + System.getProperty(propname));
        }
    }

    /**
     *
     * @param firststart
     */
    public void go(boolean firststart) {

        splash.nextStep(Messages.CACHE.toString());
        cache();

        Main.splash.nextStep(Messages.INIT_PLUGINS.toString());

        Runnable runnable = new Runnable() {

            @Override
            public void run() {
                try {
                    loadPlugins();
                } catch (Exception e) {
                    Popup.error(e);
                }
            }
        };
        new Thread(runnable).start();
        if (!HEADLESS && !removeplugs) {
            //the plugins (YabsExtension) of YaBS and of the plugins folder: loaded in the
            //background, the window is usable meanwhile (progress in the status bar)
            try {
                mpv5.plugin.ExtensionManager.instance().startAllInBackground();
            } catch (Throwable t) {
                Log.Debug(Main.class, t);
            }
            //the warehouse as a tab, if the user wants it (scan and book right away)
            try {
                if (mpv5.ui.panels.WarehousePanel.openOnStart() && mpv5.handler.Warehouse.available()) {
                    javax.swing.SwingUtilities.invokeLater(mpv5.ui.panels.WarehousePanel::open);
                }
            } catch (Throwable t) {
                Log.Debug(Main.class, t);
            }
        }
        splash.dispose();
        if (!HEADLESS) {
            repaintMainFrame();
        }

        if (!HEADLESS) {
//            if (START_SERVER) {
//                MPServer.runServer();
//            }
        }

        if (!HEADLESS) {
            openFavouritesAtStart();
            try {
                mpv5.handler.ZugpferdExpenseImport.startAutoImport();
            } catch (Exception e) {
                Log.Debug(e);
            }
        }

        //YaBS and plugin update checks (and plugin catalog) run via the built-in
        //UpdateManager plugin (mpv5.plugin.builtin.UpdateManager), so users can
        //disable them in Settings > Plugins.

    }

    /**
     * Linux (X11/XWayland): the area of the closed splash screen and the
     * frame shown while the event queue was busy stay grey until the next
     * input. Paint the main window again once the start is done.
     */
    /**
     * Linux (X11/XWayland): with one back buffer per window ("swing.bufferPerWindow"),
     * the first frame can stay grey until the window is resized. Without it Swing
     * paints straight into the window. Set before any AWT class is loaded; a value
     * given on the command line (-Dswing.bufferPerWindow=...) wins.
     */
    /**
     * WSL (WSLg): Java does not detect WSLg's window manager as non-reparenting,
     * so the main window stays grey until it is resized or moved. The only cure
     * is the environment variable _JAVA_AWT_WM_NONREPARENTING=1, which must be
     * set before the JVM starts: start the same command again with it set.
     *
     * @param args the arguments of the program
     * @return true if YaBS ran in a restarted JVM (and has ended there)
     */
    private static boolean wslRelaunch(String[] args) {
        try {
            if (!System.getProperty("os.name", "").toLowerCase().contains("linux")
                    || System.getenv("_JAVA_AWT_WM_NONREPARENTING") != null
                    || java.awt.GraphicsEnvironment.isHeadless()) {
                return false;
            }
            boolean wsl = System.getenv("WSL_DISTRO_NAME") != null;
            if (!wsl) {
                java.nio.file.Path rel = java.nio.file.Paths.get("/proc/sys/kernel/osrelease");
                wsl = java.nio.file.Files.exists(rel)
                        && new String(java.nio.file.Files.readAllBytes(rel)).toLowerCase().contains("microsoft");
            }
            String cmd = ProcessHandle.current().info().command().orElse(null);
            if (!wsl || cmd == null) {
                return false;
            }
            java.util.List<String> command = new java.util.ArrayList<String>();
            command.add(cmd);
            if (new File(cmd).getName().startsWith("java")) {
                //plain java: same JVM options, class path and main class
                command.addAll(java.lang.management.ManagementFactory.getRuntimeMXBean().getInputArguments());
                command.add("-cp");
                command.add(System.getProperty("java.class.path"));
                command.add(Main.class.getName());
            } //else a native launcher (jpackage): it adds its own options
            command.addAll(java.util.Arrays.asList(args));
            ProcessBuilder pb = new ProcessBuilder(command).inheritIO();
            pb.environment().put("_JAVA_AWT_WM_NONREPARENTING", "1");
            System.exit(pb.start().waitFor());
            return true;
        } catch (Exception e) {
            //start normally
            return false;
        }
    }

    private static void linuxPaintFix() {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("linux") && System.getProperty("swing.bufferPerWindow") == null) {
            System.setProperty("swing.bufferPerWindow", "false");
        }
    }

    private void repaintMainFrame() {
        final java.awt.Frame f;
        try {
            f = getApplication().getMainFrame();
        } catch (Exception e) {
            return;
        }
        Runnable paint = () -> {
            if (f.isShowing()) {
                if (f instanceof javax.swing.JFrame) {
                    ((javax.swing.JFrame) f).getRootPane().revalidate();
                }
                f.validate();
                f.repaint();
            }
        };
        //what helps by hand: a resize. Once, when the window is mapped (not when maximized)
        Runnable nudge = () -> {
            if (f.isShowing() && (f.getExtendedState() & java.awt.Frame.MAXIMIZED_BOTH) == 0) {
                java.awt.Dimension d = f.getSize();
                f.setSize(d.width, d.height + 1);
                f.setSize(d);
            }
            paint.run();
            java.awt.Toolkit.getDefaultToolkit().sync();
        };
        //no toFront(): FrameView's frame answers it with setVisible(true), which calls toFront() again
        SwingUtilities.invokeLater(paint);
        //once more when the window manager has mapped the window
        for (int ms : new int[]{300, 1200}) {
            javax.swing.Timer t = new javax.swing.Timer(ms, e -> (ms == 300 ? nudge : paint).run());
            t.setRepeats(false);
            t.start();
        }
        f.addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowActivated(java.awt.event.WindowEvent e) {
                paint.run();
                f.removeWindowListener(this);
            }
        });
    }

    private void loadPlugins() {
        if (!HEADLESS) {
            if (!removeplugs) {
                try {
                    YabsPluginLoader.queuePlugins();
                    YabsPluginLoader.loadPlugins();
                } catch (Throwable e) {
                    Log.Debug(e);
                    Popup.notice("Plugin ERROR " + e);
                }
            } else {
                try {
                    List data = DatabaseObject.getReferencedObjects(mpv5.db.objects.User.getCurrentUser(), Context.getPluginsToUsers());
                    for (int i = 0; i < data.size(); i++) {
                        try {
                            ((UserPlugin) data.get(i)).delete();
                        } catch (Exception e) {
                            Log.Debug(e);
                        }
                    }
                } catch (NodataFoundException ex) {
                    Log.Debug(Main.class, ex.getMessage());
                }
            }
        }
    }

    private void login() throws NodataFoundException {
        if (!LocalSettings.getProperty("lastuser").equals("INSTANCE")) {
            User usern1 = new User();
            Log.Debug(this, "Checking for auto login.. ");

            try {
                if (usern1.fetchDataOf(Integer.valueOf(LocalSettings.getProperty("lastuser")))) {
                    Log.Debug(this, "Trying to login user: " + usern1);
                    User user = mpv5.usermanagement.MPSecurityManager.checkAuthInternal(usern1, LocalSettings.getProperty("lastuserpw"));
                    Log.Debug(this, "Found user: " + user);
                    if (user != null) {
                        user.login();
                    } else {
                        doLoginToInstanceScreen();
                    }
                }
            } catch (Exception nodataFoundException) {
                doLoginToInstanceScreen();
            }
        } else {
            doLoginToInstanceScreen();
        }
    }

    private boolean probeDatabaseConnection() {
        String driver = LocalSettings.getProperty(LocalSettings.DBDRIVER);
        if (driver == null || driver.equalsIgnoreCase("null") || driver.isBlank()) {
            //first start: no database configured yet
            Log.Debug(this, "No database configured yet.");
            return false;
        }
        try {
            DatabaseConnection.instanceOf();
            Log.Debug(this, "Connected to database: " + DatabaseConnection.instanceOf().getCtype().getURL());
            return true;
        } catch (Exception ex) {
            Log.Debug(this, "Could not connect to database: " + ex);
            return false;
        }
    }

    private boolean firstInstance() {
        return true;
    }

    private static Integer logLevelBeforeSetup;
    private static File logFileBeforeSetup;

    /**
     * After the database setup: the log level and log file of the start
     * options again (-debug, -verbose, -logfile), the setup logs everything to
     * install.log
     */
    public static void restoreLogging() {
        if (logLevelBeforeSetup != null) {
            Log.setLogLevel(logLevelBeforeSetup);
            try {
                YConsole.setLogFile(logFileBeforeSetup == null ? null : logFileBeforeSetup.getPath());
            } catch (Exception e) {
                Log.Debug(Main.class, e);
            }
            logLevelBeforeSetup = null;
        }
    }

    private void showDbWiz(Integer forConnId) {
        try {
            if (logLevelBeforeSetup == null) {
                logLevelBeforeSetup = Log.getLoglevel();
                logFileBeforeSetup = YConsole.getLogfile();
            }
            Log.setLogLevel(Log.LOGLEVEL_DEBUG);
            YConsole.setLogFile("install.log");
            Log.Debug(this, new Date());
            System.setProperty("yabs_firststart", "true");
        } catch (Exception ex) {
            mpv5.logging.Log.Debug(ex);//Logger.getLogger(Main.class.getName()).log(Level.SEVERE, null, ex);
        }
        try {
            User u = User.DEFAULT;
            u.setInthighestright(MPSecurityManager.RIGHT_TO_CREATE_OR_DELETE);
            User._setUser(User.DEFAULT);
        } catch (Exception e) {
            Log.Debug(e);
        }

        mpv5.ui.dialogs.FirstStart.open(forConnId);
    }

    @SuppressWarnings("unchecked")
    public static SingleFrameApplication getApplication() {
        return (SingleFrameApplication) SingleFrameApplication.getInstance(APPLICATION_CLASS);
    }

    private void checkSingleInstance() {
        if (LocalSettings.hasProperty(LocalSettings.DBTYPE)
                && LocalSettings.getProperty(LocalSettings.DBTYPE).equals("single")) {
            try {
                Socket test = new Socket("localhost", Main.SINGLE_PORT);
                Log.Print("*** Already running!");
                System.exit(1);
            } catch (Exception e) {
                Log.Print("*** First instance.. running!");
                new Thread(this).start();
            }
        }
    }

    @Override
    public void run() {
        Socket clientSocket;
        try {
            // Create the server socket
            ServerSocket serverSocket = new ServerSocket(Main.SINGLE_PORT, 10);
            while (true) {
                // Wait for a connection
                clientSocket = serverSocket.accept();
                java.awt.EventQueue.invokeLater(new Runnable() {

                    @Override
                    public void run() {
                        getApplication().getMainFrame().setVisible(true);
                        getApplication().getMainFrame().requestFocus();
                    }
                });

                clientSocket.close();
            }
        } catch (IOException ioe) {
            Log.Debug(ioe);
        }
    }

    @SuppressWarnings("unchecked")
    private void checkLibs() {
        splash.nextStep(Messages.CHECK_LIBS.toString());
        if (!SKIP_LIBCHECK) {
            final String[] libs;
            try {
                libs = ClasspathTools.findLibsFromManifest(Main.class);
                if (libs != null) {
                    Runnable runnable1 = new Runnable() {

                        @Override
                        public void run() {
                            File libdir = new File(Constants.LIBS_DIR);
                            if (!libdir.exists()) {
                                Log.Debug(Main.class,
                                        "Libcheck failed in " + Constants.LIBS_DIR);
                                return;
                            }

                            boolean failed = false;
                            for (int i = 0; i < libs.length; i++) {
                                Log.Debug(Main.class, "Checking: " + libs[i]);
                                File lib = new File(libs[i]);
                                failed = !lib.canRead();
                                if (failed) {
                                    Notificator.raiseNotification("Missing: " + libs[i], false);
                                }
                            }
                            if (failed == true) {
                                Notificator.raiseNotification(Messages.MISSING_LIBS.toString(), false);
                                //YabsApplication.getInstance().exit();
                            }
                        }
                    };

                    new Thread(runnable1).start();
                }
            } catch (Exception e) {
                Log.Debug(e);
            }
        }
    }

    private void doLoginToInstanceScreen() {
        DatabaseConnection.shutdown();
        mpv5.ui.dialogs.ConnectionManager.open(true);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void enableOSXFullscreen(Window window) {
        if (!Main.osIsMacOsX) {
            return;
        }
        try {
            Class util = Class.forName("com.apple.eawt.FullScreenUtilities");
            Class params[] = new Class[]{Window.class, Boolean.TYPE};
            Method method = util.getMethod("setWindowCanFullScreen", params);
            method.invoke(util, window, true);
        } catch (Exception e) {
            System.out.println(e.getMessage());
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void requestToggleFullScreen(Window window) {
        if (!Main.osIsMacOsX || !User.getCurrentUser().getProperties().getProperty("org.openyabs.macproperty", "fullscreen")) {
            return;
        }
        try {
            Class appClass = Class.forName("com.apple.eawt.Application");
            Class params[] = new Class[]{};

            Method getApplication = appClass.getMethod("getApplication", params);
            Object application = getApplication.invoke(appClass);
            Method requestToggleFulLScreen = application.getClass().getMethod("requestToggleFullScreen", Window.class);

            requestToggleFulLScreen.invoke(application, window);
        } catch (Exception e) {
            System.out.println("An exception occurred while trying to toggle full screen mode");
        }
    }
}
