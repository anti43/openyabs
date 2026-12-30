/*
 * 
 *  *  This file is part of YaBS.
 *  *  
 *  *      YaBS is free software: you can redistribute it and/or modify
 *  *      it under the terms of the GNU General Public License as published by
 *  *      the Free Software Foundation, either version 3 of the License, or
 *  *      (at your option) any later version.
 *  *  
 *  *      YaBS is distributed in the hope that it will be useful,
 *  *      but WITHOUT ANY WARRANTY; without even the implied warranty of
 * *      MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *  *      GNU General Public License for more details.
 *  *  
 *  *      You should have received a copy of the GNU General Public License
 *  *      along with YaBS.  If not, see <http://www.gnu.org/licenses/>.
 *  
 */
package mpv5.globals;

import java.math.BigDecimal;

/**
 *
 *
 */
public interface Constants {

    /**
     *
     * Full Version number
     */
    public static final String VERSION = "Yabs-" + VersionInfo.number();
    /**
     * The version number only, e.g. 2.0.123 (2.0.&lt;build number&gt;)
     */
    public static final String VERSION_NUMBER = VersionInfo.number();
    /**
     * Name part of the language and template files in resources/extra
     * (DE-Yabs-2.0.properties, DE-Yabs-2.0.odt). ATTENTION: when changing
     * this, rename those files!
     */
    public static final String EXTRA_FILES_VERSION = "Yabs-" + VersionInfo.LINE;

    /**
     * Supported languages build-in
     */
    public static final String[] LANGUAGES = new String[]{"EN", "DE"};
    
    /**
     * The original database version of this release
     */
    public static final Double DATABASE_ORIGINAL_VERSION = 1.0;
    /**
     * The minimal Database Version which is compatible with
     * this release
     */
    public static final Double DATABASE_VERSION = 1.1996;
    /**
     * The max Database Version which is compatible with
     * this release
     */
    public static final Double DATABASE_MAX_VERSION = 2.0;
    /**
     * The highest minimum reader level of a database ({@code yabs_dbminreader})
     * this release can work with. A database with a higher level is refused,
     * see {@link mpv5.db.common.DatabaseCompatibility}.
     */
    public static final int DATABASE_COMPAT_LEVEL = 1;
    /**
     * The minimum reader level this release writes into each database it
     * opens (it is never lowered). Raise it (and
     * {@link #DATABASE_COMPAT_LEVEL} to the same value) when this release
     * stores data older releases would handle wrongly, e.g. a lock or a link
     * they ignore: older releases then refuse the database, also after a
     * downgrade like {@code snap revert}. Releases before 2.0.37 do not know
     * the level and open the database anyway.
     */
    public static final int DATABASE_MIN_READER_LEVEL = 1;
    /**
     * Will be dynamically changed by SVN.
     */
    public static final String REVISION = "$Rev: $";
    /**
     *
     * The Release version
     */
    public static final String RELEASE_VERSION = "0";
    /**
     *
     * Alias
     */
    public static final String TITLE = "YaBS";
    /**
     *
     * Name of the main JAR
     */
    public static final String JAR_NAME = "yabs.jar";
    /**
     *
     * Program name
     */
    public static final String PROG_NAME = "Yabs-" + Constants.VERSION + "";
    /**
     *
     * Running Java Version info
     */
    public static String JAVA_VERSION = "Java Version: " + System.getProperty("java.version");
    /**
     *
     * The class name to be loaded from plugins
     */
    public static String PLUGIN_LOAD_CLASS = "plugin.Main";
    /**
     * Name of databasedir
     */
    public static final String DATABASENAME = "yabs" + Constants.RELEASE_VERSION + "db";
    public static String ICON_NAME_LIN = "yabs.desktop";
    public static String ICON_NAME_WIN = "YaBS.url";
    public static String XML_ROOT = "mpv5";
    public static String SPLASH_IMAGE = "/images/background_f.png";
    public static String ABOUT_IMAGE = "/images/about1.png";
    public static String ICON = "/images/icon.png";
    public static String WEBSITE = "https://github.com/anti43/openyabs/";
    /**
     * The online help (F1)
     */
    public static String WIKI = "https://anti43.github.io/openyabs/wiki/";
    public static final String[] CONTRIBUTORS = new String[]{
        "Andreas Weber",
        "Jan Hahnisch",
        "P.Eser",
        "Christian Gabel",
        "Daniel Lang",
        "Daniel Kulesz",
        "Denny Beyer",
        "Michael Stibane",
        "Sven Lindenhahn",
        "Uwe Schoeler",
        "Uwe Stark",
        "P.Heller",
        "Jean-Christoph von Oertzen"};
    public static String LANGUAGES_DIR = "languages";
    public static String PLUGINS_DIR = "plugins";
    public static String TEMPLATES_DIR = "templates";
    public static String FALLBACK_CACHE_DIR = "Cache";//Go for a relative path
    public static String LIBS_DIR = "lib";
    public static BigDecimal BD100 = new BigDecimal("100");

    public static final int TYPE_INVOICE = 0;
    public static final int TYPE_ORDER = 1;
    public static final int TYPE_OFFER = 2;
    public static final int TYPE_DELIVERY_NOTE = 3;
    public static final int TYPE_ORDER_CONFIRMATION = 4;
    public static final int TYPE_PRODUCT = 5;
    public static final int TYPE_SERVICE = 6;
    public static final int TYPE_REMINDER = 7;
    public static final int TYPE_CONTACT = 8;
    public static final int TYPE_JOURNAL = 9;
    public static final int TYPE_PRODUCT_ORDER = 10;
    public static final int TYPE_CONTRACT = 11;
    public static final int TYPE_CONVERSATION = 12;
    public static final int TYPE_MASSPRINT = 13;
    public static final int TYPE_ACTIVITY = 14;
    public static final int TYPE_CUSTOMER = 15;
    public static final int TYPE_MANUFACTURER = 16;
    public static final int TYPE_SUPPLIER = 17;
    public static final int TYPE_EXPENSE = 18;
    public static final int TYPE_REVENUE = 19;
    public static final int TYPE_CREDIT = 20;
    public static final int TYPE_PART_PAYMENT = 21;
    public static final int TYPE_DEPOSIT = 22;
    /**
     * a payment received on an invoice (journal rows, not a template type)
     */
    public static final int TYPE_PAYMENT = 23;
    /**
     * a cancellation invoice (Stornorechnung): only a kind of number format;
     * the record is a credit note ({@link #TYPE_CREDIT})
     */
    public static final int TYPE_CANCELLATION = 24;
    /**
     * Dedicated report/list template types
     */
    public static final int TYPE_RECEIPT_LIST = 25;
    public static final int TYPE_CONTACT_LIST = 26;
    public static final int TYPE_PRODUCT_LIST_REPORT = 27;
    public static final int TYPE_WAREHOUSE_STOCK = 28;
    public static final int TYPE_WAREHOUSE_MOVES = 29;
    public static final int TYPE_SALES_STATS = 30;
    public static final int TYPE_HISTORY = 31;
}
