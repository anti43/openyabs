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
package mpv5.ui.dialogs;

import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Image;
import java.awt.Insets;
import java.awt.RenderingHints;
import java.awt.Toolkit;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JProgressBar;
import javax.swing.JRadioButton;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;
import javax.swing.WindowConstants;
import mpv5.Main;
import mpv5.db.common.ConnectionTypeHandler;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseConnection;
import mpv5.db.common.QueryHandler;
import mpv5.db.common.DatabaseInstallation;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.User;
import mpv5.globals.Constants;
import mpv5.globals.LocalSettings;
import mpv5.globals.Messages;
import mpv5.handler.FirstStartSetup;
import mpv5.i18n.LanguageManager;
import mpv5.logging.Log;
import mpv5.logging.YConsole;
import mpv5.ui.dialogs.subcomponents.wizard_DBSettings_1;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import mpv5.utils.models.MPComboBoxModelItem;

/**
 * The first start: one window, the database on this computer is one click
 * away, a database server is possible. The setup (database, countries,
 * languages, template) runs in the background, then YaBS starts with the
 * administrator signed in.
 */
public final class FirstStart extends JFrame {

    private static final long serialVersionUID = 1L;
    private final Integer forConnId;
    private final CardLayout pages = new CardLayout();
    private final JPanel content = new JPanel(pages);
    private final java.util.Locale systemLocale = java.util.Locale.getDefault();
    private boolean germanSelected = LanguageManager.isGermanUser(null);
    private boolean onServer = false;
    private boolean updatingSelectors = false;
    private boolean countryManuallyChanged = false;
    //language & locale (preset from system defaults; switching language updates locale preset & dialog texts)
    private final JComboBox<MPComboBoxModelItem> languageBox = new JComboBox<MPComboBoxModelItem>(new MPComboBoxModelItem[]{
        new MPComboBoxModelItem("de", "Deutsch"),
        new MPComboBoxModelItem("en", "English")});
    private final JComboBox<MPComboBoxModelItem> localeBox = new JComboBox<MPComboBoxModelItem>();
    //where
    private Tile local;
    private Tile server;
    private final JLabel folderLabel = new JLabel();
    /**
     * the H2 database of a new installation: &lt;user home&gt;/.yabs/h2
     */
    private File folder = new File(Main.MPPATH == null ? System.getProperty("user.home") : Main.MPPATH, "h2");
    //server
    private final JComboBox<String> type = new JComboBox<String>();
    private final JTextField address = ModernTheme.roomy(new JTextField("localhost:3306"));
    private final JTextField dbname = ModernTheme.roomy(new JTextField());
    private final JTextField user = ModernTheme.roomy(new JTextField());
    private final JPasswordField password = ModernTheme.roomy(new JPasswordField());
    private final JTextField prefix = ModernTheme.roomy(new JTextField());
    private final JCheckBox shared = new JCheckBox("", true);
    private final JCheckBox existing = new JCheckBox("");
    /**
     * look for new versions at start (on unless switched off here)
     */
    private final JCheckBox updates = new JCheckBox("", true);
    private Card serverCard;
    //progress
    private final Step[] steps = {
        new Step(""),
        new Step(""),
        new Step(""),
        new Step(""),
        new Step(""),
        new Step(""),
        new Step("")};
    /**
     * the step of the import from YaBS 1.3.2 (shown only with an import)
     */
    private static final int IMPORT_STEP = 5;
    /**
     * the old YaBS 1.3.2 database to take over into the new one, null: none
     */
    private File importFrom;
    private final JButton importLink = link("");
    private final JLabel importLabel = new JLabel();
    private final JButton importRemove = link("");
    private mpv5.db.migration.Yabs132Import.Result imported;
    private String[] signedIn;
    private final JProgressBar bar = new JProgressBar();
    private final JTextArea error = text("");
    private final JPanel errorButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(8), 0));
    private final PrimaryButton start = new PrimaryButton("", null);
    //company (companyinfo.*): only for a new database
    private final JTextField cBusiness = ModernTheme.roomy(new JTextField());
    private final JTextField cFirstname = ModernTheme.roomy(new JTextField());
    private final JTextField cName = ModernTheme.roomy(new JTextField());
    private final JTextField cStreet = ModernTheme.roomy(new JTextField());
    private final JTextField cZip = ModernTheme.roomy(new JTextField());
    private final JTextField cCity = ModernTheme.roomy(new JTextField());
    private final JComboBox<String> cCountry = new JComboBox<String>(countries());
    private final JTextField cPhone = ModernTheme.roomy(new JTextField());
    private final JTextField cEmail = ModernTheme.roomy(new JTextField());
    private final JTextField cTaxnumber = ModernTheme.roomy(new JTextField());
    private final JTextField cVatid = ModernTheme.roomy(new JTextField());
    private final JTextField cIban = ModernTheme.roomy(new JTextField());
    private final JTextField cBic = ModernTheme.roomy(new JTextField());
    /**
     * off by default: only for those exempt from VAT, who choose it
     */
    private final JCheckBox smallBusiness = new JCheckBox("", false);
    /**
     * which documents reduce the stock: invoices (default), orders, manually
     */
    private final JComboBox<String> stockReduce = new JComboBox<String>();
    private static final int[] STOCK_REDUCE = {mpv5.globals.Constants.TYPE_INVOICE, mpv5.globals.Constants.TYPE_ORDER,
        mpv5.handler.Warehouse.SALE_MANUAL};
    //folders (local settings of the connection)
    private final JTextField fDocuments = ModernTheme.roomy(new JTextField(defaultDocumentsFolder().getPath()));
    private final JTextField fReceipts = ModernTheme.roomy(new JTextField(mpv5.handler.ExpenseReceipts.DEFAULT_DIR));
    private final JTextField fEinvoice = ModernTheme.roomy(new JTextField());
    private final JCheckBox fEinvoiceAuto = new JCheckBox("", true);
    private final JTextField fBackups = ModernTheme.roomy(new JTextField(mpv5.db.common.DatabaseBackup.DEFAULT_DIR));
    private final JCheckBox fBackupOnExit = new JCheckBox("", true);

    /**
     * Shows the first start
     *
     * @param forConnId the connection to configure, null for the default one
     */
    public static void open(Integer forConnId) {
        if (!(javax.swing.UIManager.getLookAndFeel() instanceof mpv5.ui.modern.YabsLookAndFeel)) {
            Main.setLaF("");
        }
        FirstStart f = new FirstStart(forConnId, null, null);
        f.setVisible(true);
        f.toFront();
    }

    /**
     * Sets up a new database while YaBS runs (connection manager): instead of
     * starting YaBS at the end, done is run; closing before the start runs
     * cancelled instead of exiting
     *
     * @param forConnId the (new) connection
     * @param done after the database was created (connected to it)
     * @param cancelled closed without a database
     */
    public static void open(Integer forConnId, Runnable done, Runnable cancelled) {
        open(forConnId, done, cancelled, false);
    }

    /**
     * @param forConnId the (new) connection
     * @param done after the database was created (connected to it)
     * @param cancelled closed without a database
     * @param import132 true: the data of an old YaBS 1.3.2 database is taken
     * over into the new database (the folder is asked first)
     */
    public static void open(Integer forConnId, Runnable done, Runnable cancelled, boolean import132) {
        FirstStart f = new FirstStart(forConnId, done, cancelled);
        f.setVisible(true);
        f.toFront();
        if (import132) {
            f.chooseImport();
        }
    }

    private final Runnable whenDone;
    private final Runnable whenCancelled;

    private FirstStart(Integer forConnId, Runnable done, Runnable cancelled) {
        super(Constants.TITLE);
        this.forConnId = forConnId;
        this.whenDone = done;
        this.whenCancelled = cancelled;
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override
            public void windowClosing(java.awt.event.WindowEvent e) {
                if (start.isEnabled() || error.isVisible()) {
                    if (whenCancelled != null) {
                        dispose();
                        whenCancelled.run();
                    } else {
                        System.exit(1);
                    }
                }
            }
        });
        try {
            Image icon = Toolkit.getDefaultToolkit().getImage(Main.class.getResource(Constants.ICON));
            setIconImage(icon);
        } catch (Exception e) {
            Log.Debug(this, e);
        }
        String name = Constants.DATABASENAME + (forConnId == null ? "" : String.valueOf(forConnId));
        dbname.setText(name);

        ModernTheme.roomyCombo(languageBox);
        ModernTheme.roomyCombo(localeBox);
        ModernTheme.roomyCombo(cCountry);
        //the list keeps the stored (English) names, it shows them in the chosen language
        final javax.swing.ListCellRenderer<? super String> countryRenderer = cCountry.getRenderer();
        cCountry.setRenderer((list, value, index, selected, focus)
                -> countryRenderer.getListCellRendererComponent(list, countryLabel(value), index, selected, focus));
        selectLanguageItem(germanSelected);
        reloadLocaleChoices(FirstStartSetup.defaultLocaleForLanguage(germanSelected, systemLocale));
        selectCountryForLocale(selectedLocaleId());
        initPersistentListeners();
        refreshLocalizedControls();

        content.setBackground(ModernTheme.background());
        rebuildPages();
        setContentPane(content);
        setMinimumSize(new Dimension(ModernTheme.px(560), ModernTheme.px(460)));
        pack();
        setSize(Math.max(getWidth(), ModernTheme.px(640)), getHeight());
        setLocationRelativeTo(null);
        choose(false);
    }

    private void initPersistentListeners() {
        languageBox.addActionListener(e -> {
            if (updatingSelectors) {
                return;
            }
            boolean nextGerman = isGermanChosen();
            if (nextGerman == germanSelected) {
                return;
            }
            germanSelected = nextGerman;
            reloadLocaleChoices(FirstStartSetup.defaultLocaleForLanguage(germanSelected, systemLocale));
            if (!countryManuallyChanged) {
                selectCountryForLocale(selectedLocaleId());
            }
            refreshLocalizedControls();
            rebuildPages();
        });
        localeBox.addActionListener(e -> {
            if (updatingSelectors) {
                return;
            }
            if (!countryManuallyChanged) {
                selectCountryForLocale(selectedLocaleId());
            }
        });
        cCountry.addActionListener(e -> {
            if (!updatingSelectors) {
                countryManuallyChanged = true;
            }
        });
        type.addActionListener(e -> {
            if (!updatingSelectors) {
                typeChanged();
            }
        });
        importLink.addActionListener(e -> chooseImport());
        importRemove.addActionListener(e -> {
            importFrom = null;
            showImport();
        });
        start.addActionListener(e -> next());
    }

    private void selectLanguageItem(boolean german) {
        updatingSelectors = true;
        try {
            String target = german ? "de" : "en";
            for (int i = 0; i < languageBox.getItemCount(); i++) {
                MPComboBoxModelItem item = languageBox.getItemAt(i);
                if (item != null && target.equals(item.getId())) {
                    languageBox.setSelectedIndex(i);
                    return;
                }
            }
        } finally {
            updatingSelectors = false;
        }
    }

    private boolean isGermanChosen() {
        Object sel = languageBox.getSelectedItem();
        return sel instanceof MPComboBoxModelItem && "de".equals(((MPComboBoxModelItem) sel).getId());
    }

    private String selectedLocaleId() {
        Object sel = localeBox.getSelectedItem();
        if (sel instanceof MPComboBoxModelItem) {
            return ((MPComboBoxModelItem) sel).getId();
        }
        return FirstStartSetup.defaultLocaleForLanguage(germanSelected, systemLocale);
    }

    private void reloadLocaleChoices(String targetLocaleId) {
        updatingSelectors = true;
        try {
            java.util.Locale labelLocale = germanSelected ? java.util.Locale.GERMAN : java.util.Locale.ENGLISH;
            localeBox.setModel(LanguageManager.getLocalesAsComboBoxModel(labelLocale));
            selectLocaleItem(localeBox, targetLocaleId, germanSelected);
        } finally {
            updatingSelectors = false;
        }
    }

    static void selectLocaleItem(JComboBox<MPComboBoxModelItem> box, String localeId, boolean germanFallback) {
        if (box.getItemCount() == 0) {
            return;
        }
        if (localeId != null && !localeId.trim().isEmpty()) {
            String want = localeId.trim();
            for (int i = 0; i < box.getItemCount(); i++) {
                MPComboBoxModelItem item = box.getItemAt(i);
                if (item != null && want.equalsIgnoreCase(item.getId())) {
                    box.setSelectedIndex(i);
                    return;
                }
            }
        }
        String fallback = germanFallback ? "de_DE" : "en_GB";
        for (int i = 0; i < box.getItemCount(); i++) {
            MPComboBoxModelItem item = box.getItemAt(i);
            if (item != null && fallback.equalsIgnoreCase(item.getId())) {
                box.setSelectedIndex(i);
                return;
            }
        }
        box.setSelectedIndex(0);
    }

    static String countryCodeOfLocale(String localeId, java.util.Locale fallbackLocale) {
        if (localeId != null && !localeId.trim().isEmpty()) {
            String[] parts = localeId.trim().replace('-', '_').split("_");
            if (parts.length > 1 && parts[1].length() == 2) {
                return parts[1].toUpperCase(java.util.Locale.ROOT);
            }
        }
        if (fallbackLocale != null && fallbackLocale.getCountry().length() == 2) {
            return fallbackLocale.getCountry().toUpperCase(java.util.Locale.ROOT);
        }
        return "DE";
    }

    private void refreshLocalizedControls() {
        updatingSelectors = true;
        try {
            int selectedType = Math.max(0, type.getSelectedIndex());
            type.setModel(new javax.swing.DefaultComboBoxModel<String>(new String[]{
                t(Messages.FIRSTSTART_TYPE_MYSQL),
                t(Messages.FIRSTSTART_TYPE_POSTGRES),
                t(Messages.FIRSTSTART_TYPE_DERBY),
                t(Messages.FIRSTSTART_TYPE_OTHER)}));
            type.setSelectedIndex(Math.min(selectedType, type.getItemCount() - 1));
        } finally {
            updatingSelectors = false;
        }
        shared.setText(t(Messages.FIRSTSTART_SHARED));
        existing.setText(t(Messages.FIRSTSTART_EXISTING));
        updates.setText("<html>" + t(Messages.FIRSTSTART_UPDATES) + "</html>");
        importLink.setText(t(Messages.FIRSTSTART_IMPORT132));
        importRemove.setText(t(Messages.FIRSTSTART_IMPORT132_REMOVE));
        start.setText(t(Messages.FIRSTSTART_NEXT));
        smallBusiness.setText("<html>" + t(Messages.FIRSTSTART_SMALLBUSINESS) + "</html>");
        fEinvoiceAuto.setText(t(Messages.FIRSTSTART_F_EINVOICE_AUTO));
        fBackupOnExit.setText(t(Messages.FIRSTSTART_F_BACKUP_ON_EXIT));
        Messages[] stepMsgs = {
            Messages.FIRSTSTART_CONNECTING,
            Messages.FIRSTSTART_CREATING,
            Messages.FIRSTSTART_COUNTRIES,
            Messages.FIRSTSTART_LANGUAGES,
            Messages.FIRSTSTART_TEMPLATES,
            Messages.FIRSTSTART_IMPORT132_STEP,
            Messages.FIRSTSTART_LAUNCH};
        for (int i = 0; i < steps.length; i++) {
            steps[i].setText(t(stepMsgs[i]));
        }
    }

    private void rebuildPages() {
        content.removeAll();
        content.add(form(), "form");
        content.add(company(), "company");
        content.add(folders(), "folders");
        content.add(progress(), "progress");
        pages.show(content, "form");
        choose(onServer);
        getRootPane().setDefaultButton(start);
        if (isShowing()) {
            Dimension pref = getPreferredSize();
            if (pref.height > getHeight()) {
                setSize(getWidth(), Math.min(pref.height, ModernTheme.px(760)));
            }
            validate();
            repaint();
        }
    }

    // ---------------------------------------------------------------- form
    private JPanel form() {
        JPanel p = new JPanel(new BorderLayout(0, ModernTheme.px(14)));
        p.setOpaque(false);
        p.setBorder(ModernTheme.padding(26, 30));

        JPanel head = column();
        JLabel title = new JLabel(t(Messages.FIRSTSTART_TITLE));
        title.setFont(ModernTheme.font(11, Font.BOLD));
        head.add(title);
        head.add(Box.createVerticalStrut(ModernTheme.px(6)));
        head.add(text(t(Messages.FIRSTSTART_INTRO)));
        p.add(head, BorderLayout.NORTH);

        JPanel where = column();
        Card langCard = new Card(null) {
            private static final long serialVersionUID = 1L;

            @Override
            public Dimension getMaximumSize() {
                return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
            }
        };
        langCard.flat();
        langCard.row(
                Card.field(t(Messages.USERS_LANGUAGE), languageBox, 1),
                Card.field(t(Messages.USERS_LOCALE), localeBox, 2));
        langCard.setAlignmentX(LEFT_ALIGNMENT);
        where.add(langCard);
        where.add(Box.createVerticalStrut(ModernTheme.px(10)));

        JLabel q = new JLabel(t(Messages.FIRSTSTART_WHERE));
        q.setFont(ModernTheme.font(1, Font.BOLD));
        where.add(q);
        where.add(Box.createVerticalStrut(ModernTheme.px(8)));
        local = new Tile(t(Messages.FIRSTSTART_LOCAL), "");
        server = new Tile(t(Messages.FIRSTSTART_SERVER), t(Messages.FIRSTSTART_SERVER_HINT));
        ButtonGroup g = new ButtonGroup();
        g.add(local.radio);
        g.add(server.radio);

        JButton change = ModernTheme.actionButton(new JButton(t(Messages.FIRSTSTART_CHANGE)), null);
        change.addActionListener(e -> chooseFolder());
        JPanel folderRow = new JPanel(new BorderLayout(ModernTheme.px(8), 0));
        folderRow.setOpaque(false);
        folderLabel.setForeground(ModernTheme.muted());
        folderRow.add(folderLabel, BorderLayout.CENTER);
        folderRow.add(change, BorderLayout.EAST);
        //developer mode: no folder, the database is in memory
        change.setVisible(!mpv5.db.common.ConnectionTypeHandler.DEVMODE);
        local.extra(folderRow);
        showFolder();
        //take over the data of YaBS 1.3.2 (local H2 database only)
        JPanel importRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        importRow.setOpaque(false);
        importLabel.setForeground(ModernTheme.muted());
        importRow.add(importLink);
        importRow.add(importLabel);
        importRow.add(Box.createHorizontalStrut(ModernTheme.px(8)));
        importRow.add(importRemove);
        local.extra(importRow);
        showImport();
        where.add(local);
        where.add(Box.createVerticalStrut(ModernTheme.px(8)));

        serverCard = new Card(null);
        serverCard.flat();
        serverCard.row(Card.field(t(Messages.FIRSTSTART_TYPE), type, 1), Card.field(t(Messages.FIRSTSTART_ADDRESS), address, 2));
        serverCard.row(Card.field(t(Messages.FIRSTSTART_DBNAME), dbname), Card.field(t(Messages.FIRSTSTART_PREFIX), prefix));
        serverCard.row(Card.field(t(Messages.FIRSTSTART_USER), user), Card.field(t(Messages.FIRSTSTART_PASSWORD), password));
        shared.setOpaque(false);
        existing.setOpaque(false);
        serverCard.addFull(shared);
        serverCard.addFull(existing);
        JButton more = link(t(Messages.FIRSTSTART_MORE));
        more.addActionListener(e -> advanced());
        JPanel moreRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        moreRow.setOpaque(false);
        moreRow.add(more);
        serverCard.addFull(moreRow);
        server.extra(serverCard);
        where.add(server);
        where.add(Box.createVerticalStrut(ModernTheme.px(12)));
        updates.setOpaque(false);
        updates.setFont(ModernTheme.font(-1, Font.PLAIN));
        updates.setAlignmentX(java.awt.Component.LEFT_ALIGNMENT);
        where.add(updates);

        local.radio.addActionListener(e -> choose(false));
        server.radio.addActionListener(e -> choose(true));
        p.add(where, BorderLayout.CENTER);

        JPanel foot = new JPanel(new BorderLayout(ModernTheme.px(16), 0));
        foot.setOpaque(false);
        JTextArea auto = text(t(Messages.FIRSTSTART_AUTO));
        auto.setForeground(ModernTheme.muted());
        auto.setFont(ModernTheme.font(-1, Font.PLAIN));
        foot.add(auto, BorderLayout.CENTER);
        JPanel startRow = new JPanel(new GridBagLayout());
        startRow.setOpaque(false);
        startRow.add(start);
        foot.add(startRow, BorderLayout.EAST);
        p.add(foot, BorderLayout.SOUTH);
        getRootPane().setDefaultButton(start);
        return p;
    }

    /**
     * After the choice of the database: the company and the folders for a new
     * database, else straight to the setup
     */
    private void next() {
        if (server.isSelected() && existing.isSelected()) {
            go();
        } else if (!server.isSelected() && importFrom != null) {
            //the old database brings its company info
            show("folders");
        } else {
            show("company");
        }
    }

    private void show(String page) {
        pages.show(content, page);
        if ("form".equals(page)) {
            getRootPane().setDefaultButton(start);
        }
        Dimension pref = getPreferredSize();
        if (pref.height > getHeight()) {
            setSize(getWidth(), Math.min(pref.height, ModernTheme.px(760)));
        }
        validate();
        repaint();
    }

    // ---------------------------------------------------------------- company
    private JPanel company() {
        Card c = new Card(null);
        c.flat();
        smallBusiness.setOpaque(false);
        smallBusiness.setFont(ModernTheme.font(1, Font.BOLD));
        c.addFull(smallBusiness);
        JTextArea hint = text(t(Messages.FIRSTSTART_SMALLBUSINESS_HINT));
        hint.setForeground(ModernTheme.muted());
        hint.setFont(ModernTheme.font(-1, Font.PLAIN));
        c.addFull(hint);
        c.row(Card.field(t(Messages.FIRSTSTART_C_BUSINESS), cBusiness));
        c.row(Card.field(t(Messages.FIRSTSTART_C_FIRSTNAME), cFirstname), Card.field(t(Messages.FIRSTSTART_C_NAME), cName));
        c.row(Card.field(t(Messages.FIRSTSTART_C_STREET), cStreet));
        c.row(Card.field(t(Messages.FIRSTSTART_C_ZIP), cZip, 1), Card.field(t(Messages.FIRSTSTART_C_CITY), cCity, 2),
                Card.field(t(Messages.FIRSTSTART_C_COUNTRY), cCountry, 2));
        c.row(Card.field(t(Messages.FIRSTSTART_C_PHONE), cPhone), Card.field(t(Messages.FIRSTSTART_C_EMAIL), cEmail));
        c.row(Card.field(t(Messages.FIRSTSTART_C_TAXNUMBER), cTaxnumber), Card.field(t(Messages.FIRSTSTART_C_VATID), cVatid));
        c.row(Card.field(t(Messages.FIRSTSTART_C_IBAN), cIban, 2), Card.field(t(Messages.FIRSTSTART_C_BIC), cBic, 1));
        //the warehouse: which documents reduce the stock (changeable later in the warehouse)
        int chosen = Math.max(0, stockReduce.getSelectedIndex());
        stockReduce.setModel(new javax.swing.DefaultComboBoxModel<String>(new String[]{
            t(Messages.WAREHOUSE_SETTINGS_REDUCE_INVOICES), t(Messages.WAREHOUSE_SETTINGS_REDUCE_ORDERS),
            t(Messages.WAREHOUSE_SETTINGS_REDUCE_MANUAL)}));
        stockReduce.setSelectedIndex(chosen);
        ModernTheme.roomyCombo(stockReduce);
        c.row(Card.field(t(Messages.FIRSTSTART_STOCK), stockReduce));
        JTextArea stockHint = text(t(Messages.FIRSTSTART_STOCK_HINT));
        stockHint.setForeground(ModernTheme.muted());
        stockHint.setFont(ModernTheme.font(-1, Font.PLAIN));
        c.addFull(stockHint);
        PrimaryButton next = new PrimaryButton(t(Messages.FIRSTSTART_NEXT), null);
        next.addActionListener(e -> {
            if (bankDetailsValid()) {
                show("folders");
            }
        });
        return page(t(Messages.FIRSTSTART_COMPANY_TITLE), t(Messages.FIRSTSTART_COMPANY_INTRO), c, "form", next);
    }

    /**
     * An IBAN or BIC that is entered must be valid: it becomes the account on
     * invoices, in the payment QR code and in e-invoices
     *
     * @return true if both are empty or valid, else a message is shown
     */
    private boolean bankDetailsValid() {
        StringBuilder problems = new StringBuilder();
        String iban = cIban.getText() == null ? "" : cIban.getText().trim();
        if (!iban.isEmpty() && !mpv5.utils.text.Iban.isValid(iban)) {
            problems.append(t(Messages.ZUGFERD_INVALID_IBAN)).append(": ").append(iban);
        }
        String bic = cBic.getText() == null ? "" : cBic.getText().trim();
        if (!bic.isEmpty() && !mpv5.utils.text.Iban.isValidBic(bic)) {
            if (problems.length() > 0) {
                problems.append("\n");
            }
            problems.append(t(Messages.ZUGFERD_INVALID_BIC)).append(": ").append(bic);
        }
        if (problems.length() == 0) {
            return true;
        }
        javax.swing.JOptionPane.showMessageDialog(this, problems.toString(), t(Messages.FIRSTSTART_COMPANY_TITLE),
                javax.swing.JOptionPane.WARNING_MESSAGE);
        (iban.isEmpty() || mpv5.utils.text.Iban.isValid(iban) ? cBic : cIban).requestFocusInWindow();
        return false;
    }

    /**
     * @return the company info of the page (keys without "companyinfo.")
     */
    private java.util.Map<String, String> companyInfo() {
        java.util.Map<String, String> m = new java.util.LinkedHashMap<String, String>();
        m.put("business", cBusiness.getText());
        m.put("firstname", cFirstname.getText());
        m.put("name", cName.getText());
        m.put("street", cStreet.getText());
        m.put("zip", cZip.getText());
        m.put("city", cCity.getText());
        m.put("country", cCountry.getSelectedItem() == null ? "" : String.valueOf(cCountry.getSelectedItem()));
        m.put("phone", cPhone.getText());
        m.put("email", cEmail.getText());
        m.put("taxnumber", cTaxnumber.getText());
        m.put("account1", cVatid.getText());
        m.put("account", cIban.getText());
        m.put("banknumber", cBic.getText());
        m.put(mpv5.utils.export.SmallBusiness.KEY_ENABLED, String.valueOf(smallBusiness.isSelected()));
        return m;
    }

    /**
     * The country names of the bundled list (as the company info stores them)
     */
    private static String[] countries() {
        java.util.List<String> l = new java.util.ArrayList<String>();
        try (java.io.InputStream in = Main.class.getResourceAsStream("/extra/countries.xml")) {
            if (in != null) {
                String xml = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("<country[^>]*>([^<]+)</country>").matcher(xml);
                while (m.find()) {
                    l.add(m.group(1).trim());
                }
            }
        } catch (Exception e) {
            Log.Debug(FirstStart.class, e);
        }
        if (l.isEmpty()) {
            l.add("Germany");
        }
        return l.toArray(new String[0]);
    }

    /**
     * @param stored a country name of the bundled list (English)
     * @return the name in the language chosen in the wizard
     */
    private String countryLabel(String stored) {
        if (stored == null) {
            return "";
        }
        String code = mpv5.utils.export.ZugpferdFile.toCountryCode(stored);
        if (code == null || code.length() != 2) {
            return stored;
        }
        String shown = new java.util.Locale("", code).getDisplayCountry(germanSelected ? java.util.Locale.GERMAN : java.util.Locale.ENGLISH);
        return shown == null || shown.isEmpty() ? stored : shown;
    }

    /**
     * Selects the country matching the given locale (Germany if unknown)
     */
    private void selectCountryForLocale(String localeId) {
        updatingSelectors = true;
        try {
            String target = countryCodeOfLocale(localeId, systemLocale);
            String fallback = null;
            for (int i = 0; i < cCountry.getItemCount(); i++) {
                String code = mpv5.utils.export.ZugpferdFile.toCountryCode(cCountry.getItemAt(i));
                if (code.equalsIgnoreCase(target)) {
                    cCountry.setSelectedIndex(i);
                    return;
                }
                if ("DE".equals(code)) {
                    fallback = cCountry.getItemAt(i);
                }
            }
            if (fallback != null) {
                cCountry.setSelectedItem(fallback);
            }
        } finally {
            updatingSelectors = false;
        }
    }

    // ---------------------------------------------------------------- folders
    private JPanel folders() {
        Card c = new Card(null);
        c.flat();
        c.row(Card.field(t(Messages.FIRSTSTART_F_DOCUMENTS), pathRow(fDocuments)));
        c.row(Card.field(t(Messages.FIRSTSTART_F_RECEIPTS), pathRow(fReceipts)));
        c.row(Card.field(t(Messages.FIRSTSTART_F_EINVOICE), pathRow(fEinvoice)));
        fEinvoiceAuto.setOpaque(false);
        c.addFull(fEinvoiceAuto);
        c.row(Card.field(t(Messages.FIRSTSTART_F_BACKUPS), pathRow(fBackups)));
        fBackupOnExit.setOpaque(false);
        c.addFull(fBackupOnExit);
        PrimaryButton go = new PrimaryButton(t(Messages.FIRSTSTART_START), null);
        go.addActionListener(e -> go());
        return page(t(Messages.FIRSTSTART_FOLDERS_TITLE), t(Messages.FIRSTSTART_FOLDERS_INTRO), c, null, go);
    }

    private JPanel pathRow(JTextField field) {
        JPanel row = new JPanel(new BorderLayout(ModernTheme.px(6), 0));
        row.setOpaque(false);
        row.add(field, BorderLayout.CENTER);
        JButton browse = ModernTheme.actionButton(new JButton(t(Messages.FIRSTSTART_BROWSE)), null);
        browse.addActionListener(e -> {
            String t = field.getText().trim();
            File start = t.isEmpty() || t.contains("[") ? new File(System.getProperty("user.home")) : new File(t);
            JFileChooser ch = new JFileChooser(start.isDirectory() ? start : start.getParentFile());
            ch.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (ch.showOpenDialog(this) == JFileChooser.APPROVE_OPTION && ch.getSelectedFile() != null) {
                field.setText(ch.getSelectedFile().getAbsolutePath());
            }
        });
        row.add(browse, BorderLayout.EAST);
        return row;
    }

    /**
     * &lt;home&gt;/Documents/Openyabs (Dokumente on German systems), else
     * &lt;home&gt;/Openyabs
     */
    static File defaultDocumentsFolder() {
        File home = new File(System.getProperty("user.home"));
        for (String d : new String[]{"Documents", "Dokumente"}) {
            File f = new File(home, d);
            if (f.isDirectory()) {
                return new File(f, "Openyabs");
            }
        }
        return new File(home, "Openyabs");
    }

    /**
     * The folders of the page into the local settings of the connection
     * (saved with the connection)
     */
    private void applyFolders() {
        String docs = fDocuments.getText().trim();
        LocalSettings.setProperty(LocalSettings.BASE_DIR, docs);
        if (!docs.isEmpty() && !docs.contains("[")) {
            new File(docs).mkdirs();
        }
        String receipts = fReceipts.getText().trim();
        mpv5.handler.ExpenseReceipts.setFolderPattern(receipts.isEmpty() ? mpv5.handler.ExpenseReceipts.DEFAULT_DIR : receipts);
        mpv5.handler.ZugpferdExpenseImport.setFolderPath(fEinvoice.getText().trim());
        mpv5.handler.ZugpferdExpenseImport.setAutoImportEnabled(fEinvoiceAuto.isSelected());
        String zip = fBackups.getText().trim();
        LocalSettings.setProperty(mpv5.db.common.DatabaseBackup.KEY_DIR, zip.isEmpty() ? mpv5.db.common.DatabaseBackup.DEFAULT_DIR : zip);
        LocalSettings.setProperty(mpv5.db.common.DatabaseBackup.KEY_ON_EXIT, String.valueOf(fBackupOnExit.isSelected()));
    }

    /**
     * A page of the first start: title, intro, the content (scrolls), Back
     * and the main button
     *
     * @param back the page Back goes to, null: the previous page by choice
     */
    private JPanel page(String title, String intro, JComponent body, final String back, PrimaryButton main) {
        JPanel p = new JPanel(new BorderLayout(0, ModernTheme.px(14)));
        p.setOpaque(false);
        p.setBorder(ModernTheme.padding(26, 30));
        JPanel head = column();
        JLabel t = new JLabel(title);
        t.setFont(ModernTheme.font(9, Font.BOLD));
        head.add(t);
        head.add(Box.createVerticalStrut(ModernTheme.px(6)));
        head.add(text(intro));
        p.add(head, BorderLayout.NORTH);
        javax.swing.JScrollPane scroll = new javax.swing.JScrollPane(body);
        scroll.setBorder(null);
        scroll.setOpaque(false);
        scroll.getViewport().setOpaque(false);
        scroll.getVerticalScrollBar().setUnitIncrement(ModernTheme.px(16));
        scroll.setHorizontalScrollBarPolicy(javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        p.add(scroll, BorderLayout.CENTER);
        JButton b = ModernTheme.actionButton(new JButton(t(Messages.FIRSTSTART_BACK)), null);
        b.addActionListener(e -> {
            if (back != null) {
                show(back);
            } else {
                //folders: back to the company, or to the start with an import
                show(!server.isSelected() && importFrom != null ? "form" : "company");
            }
        });
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(8), 0));
        buttons.setOpaque(false);
        buttons.add(b);
        buttons.add(main);
        p.add(buttons, BorderLayout.SOUTH);
        p.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override
            public void componentShown(java.awt.event.ComponentEvent e) {
                getRootPane().setDefaultButton(main);
            }
        });
        return p;
    }

    private void choose(boolean onServer) {
        this.onServer = onServer;
        local.setSelected(!onServer);
        server.setSelected(onServer);
        serverCard.setVisible(onServer);
        if (isShowing()) {
            Dimension pref = getPreferredSize();
            if (pref.height > getHeight()) {
                setSize(getWidth(), pref.height);
            }
            validate();
            repaint();
        }
    }

    private void typeChanged() {
        switch (type.getSelectedIndex()) {
            case 0:
                address.setText("localhost:3306");
                shared.setSelected(true);
                break;
            case 1:
                address.setText("localhost:5432");
                shared.setSelected(true);
                break;
            case 2:
                address.setText(folder.getAbsolutePath());
                break;
            default:
                address.setText("jdbc:<driver>://<host>:<port>");
        }
    }

    private void chooseFolder() {
        JFileChooser c = new JFileChooser(folder);
        c.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (c.showOpenDialog(this) == JFileChooser.APPROVE_OPTION && c.getSelectedFile() != null) {
            folder = c.getSelectedFile();
            showFolder();
        }
    }

    private void showFolder() {
        if (mpv5.db.common.ConnectionTypeHandler.DEVMODE) {
            folderLabel.setText("<html>" + t(Messages.FIRSTSTART_DEVMODE));
            folderLabel.setToolTipText(null);
            return;
        }
        folderLabel.setText(String.format(t(Messages.FIRSTSTART_LOCAL_HINT), folder.getAbsolutePath()));
        folderLabel.setToolTipText(folder.getAbsolutePath());
    }

    /**
     * Choose the old YaBS 1.3.2 database whose data the new database gets
     */
    private void chooseImport() {
        File f = mpv5.ui.dialogs.subcomponents.wizard_Yabs132_Import.chooseDatabase(this);
        if (f != null) {
            importFrom = f;
            if (server.isSelected()) {
                choose(false);
            }
        }
        showImport();
    }

    private void showImport() {
        importLink.setVisible(importFrom == null);
        importLabel.setVisible(importFrom != null);
        importRemove.setVisible(importFrom != null);
        if (importFrom != null) {
            importLabel.setText(String.format(t(Messages.FIRSTSTART_IMPORT132_FROM), importFrom.getAbsolutePath()));
            importLabel.setToolTipText(importFrom.getAbsolutePath());
        }
        if (isShowing()) {
            validate();
            repaint();
        }
    }

    private void advanced() {
        //close this window first: the wizard takes the active window as its owner,
        //and disposing an owner disposes the windows it owns too
        dispose();
        Wizard w = new Wizard(true);
        //cancel goes back to this dialog instead of exiting YaBS
        w.setOnCancel(() -> {
            FirstStart f = new FirstStart(forConnId, whenDone, whenCancelled);
            f.setVisible(true);
            f.toFront();
        });
        w.addPanel(new wizard_DBSettings_1(w, forConnId));
        w.showWiz();
    }

    // ---------------------------------------------------------------- progress
    private JPanel progress() {
        JPanel p = new JPanel(new BorderLayout(0, ModernTheme.px(18)));
        p.setOpaque(false);
        p.setBorder(ModernTheme.padding(30, 34));
        JLabel title = new JLabel(t(Messages.FIRSTSTART_WORKING));
        title.setFont(ModernTheme.font(9, Font.BOLD));
        p.add(title, BorderLayout.NORTH);

        JPanel list = column();
        for (Step s : steps) {
            list.add(s);
            list.add(Box.createVerticalStrut(ModernTheme.px(10)));
        }
        list.add(Box.createVerticalStrut(ModernTheme.px(6)));
        bar.setAlignmentX(LEFT_ALIGNMENT);
        bar.setMaximumSize(new Dimension(Integer.MAX_VALUE, ModernTheme.px(8)));
        mpv5.ui.modern.Edt.setIndeterminate(bar, true);
        list.add(bar);
        list.add(Box.createVerticalStrut(ModernTheme.px(14)));
        error.setForeground(new Color(0xC6, 0x28, 0x28));
        error.setVisible(false);
        list.add(error);
        p.add(list, BorderLayout.CENTER);

        errorButtons.removeAll();
        errorButtons.setOpaque(false);
        JButton log = ModernTheme.actionButton(new JButton(t(Messages.FIRSTSTART_LOG)), null);
        log.addActionListener(e -> {
            try {
                Desktop.getDesktop().open(YConsole.getLogfile());
            } catch (Exception ex) {
                Log.Debug(this, ex);
            }
        });
        PrimaryButton back = new PrimaryButton(t(Messages.FIRSTSTART_BACK), null);
        back.addActionListener(e -> {
            pages.show(content, "form");
            start.setEnabled(true);
            getRootPane().setDefaultButton(start);
        });
        errorButtons.add(log);
        errorButtons.add(back);
        errorButtons.setVisible(false);
        p.add(errorButtons, BorderLayout.SOUTH);
        return p;
    }

    // ---------------------------------------------------------------- setup
    private void go() {
        final Settings s = new Settings();
        if (server.isSelected()) {
            //MySQL, PostgreSQL, Derby, other
            s.driver = ConnectionTypeHandler.DRIVERS[new int[]{2, 4, 1, 3}[type.getSelectedIndex()]];
            s.url = address.getText().trim();
            s.user = user.getText().trim();
            s.password = new String(password.getPassword());
            s.dbname = dbname.getText().trim();
            s.prefix = prefix.getText().trim();
            s.network = shared.isSelected();
            s.onlyConnect = existing.isSelected();
        } else {
            s.driver = ConnectionTypeHandler.H2_DRIVER;
            s.url = folder.getAbsolutePath();
            folder.mkdirs();
            s.user = "";
            s.password = "";
            s.dbname = dbname.getText().trim();
            s.prefix = "";
            s.network = false;
            s.onlyConnect = false;
        }
        if (s.url.isEmpty() || s.dbname.isEmpty()) {
            return;
        }
        //the import goes into a local (H2) database only
        final File imp = server.isSelected() ? null : importFrom;
        //company and folders: not when only connecting to an existing database
        final boolean onlyConnect = s.onlyConnect;
        final boolean chosenGerman = germanSelected;
        final String chosenLocale = selectedLocaleId();
        final java.util.Map<String, String> companyInfo = onlyConnect || imp != null ? null : companyInfo();
        final int saleDocument = STOCK_REDUCE[Math.max(0, stockReduce.getSelectedIndex())];
        if (!onlyConnect) {
            applyFolders();
        }
        steps[IMPORT_STEP].setVisible(imp != null);
        start.setEnabled(false);
        for (Step st : steps) {
            st.set(Step.TODO);
        }
        error.setVisible(false);
        errorButtons.setVisible(false);
        mpv5.ui.modern.Edt.setIndeterminate(bar, true);
        bar.setVisible(true);
        pages.show(content, "progress");

        new SwingWorker<Boolean, Object[]>() {
            private String problem;

            void at(int step) {
                publish(new Object[]{step});
            }

            @Override
            protected Boolean doInBackground() {
                try {
                    at(0);
                    DatabaseConnection conn = connect(s);
                    if (conn == null) {
                        problem = t(Messages.CONNECTION_FAILED);
                        return false;
                    }
                    boolean exists;
                    try {
                        exists = conn.runQueries(new String[]{"select * from groups where ids = 1"});
                    } catch (Exception e) {
                        exists = false;
                    }
                    if (s.onlyConnect && !exists) {
                        problem = t(Messages.FIRSTSTART_NO_YABS);
                        return false;
                    }
                    boolean created = false;
                    if (!exists) {
                        at(1);
                        conn.setProgressbar(bar);
                        if (!(conn.runQueries(new DatabaseInstallation().getStructure())
                                && conn.runQueries(new DatabaseInstallation().getInitialData()))) {
                            problem = t(Messages.CREATING_DATABASE_FAILED);
                            return false;
                        }
                        created = true;
                    }
                    cacheDir();
                    //the queries of the setup on this database: the handler of YaBS kept the
                    //connection opened before (connection manager > new database): the admin,
                    //countries, languages and templates went into the database open until then -
                    //or failed at start, where it is closed ("The object is already closed")
                    QueryHandler.restart();
                    if (created) {
                        prepare();
                    }
                    if (imp != null) {
                        at(IMPORT_STEP);
                        takeOver(conn);
                    }
                    at(steps.length - 1);
                    return true;
                } catch (Throwable e) {
                    Log.Debug(FirstStart.class, e);
                    if (problem == null) {
                        problem = t(Messages.CONNECTION_FAILED) + "\n" + e.getMessage();
                    }
                    return false;
                }
            }

            /**
             * The data of YaBS 1.3.2 into the new database; YaBS starts
             * signed in as its administrator
             */
            private void takeOver(DatabaseConnection conn) throws Exception {
                mpv5.db.migration.Yabs132Import i = new mpv5.db.migration.Yabs132Import();
                i.setProgress((m, pct) -> javax.swing.SwingUtilities.invokeLater(() -> {
                    bar.setIndeterminate(false);
                    bar.setStringPainted(true);
                    bar.setValue(pct);
                    bar.setString(m);
                }));
                try (java.sql.Connection c = mysqlQuoted(java.sql.DriverManager.getConnection(
                        conn.getCtype().getConnectionString(false), s.user, s.password))) {
                    imported = i.importInto(imp, c);
                    signedIn = mpv5.db.migration.Yabs132Import.signInUser(c);
                } catch (mpv5.db.migration.Yabs132Import.ImportException e) {
                    problem = e.getMessage();
                    throw e;
                }
                mpv5.ui.dialogs.subcomponents.wizard_Yabs132_Import.clearCaches();
                if (signedIn != null) {
                    LocalSettings.setProperty(LocalSettings.LAST_USER, signedIn[0]);
                    LocalSettings.setProperty(LocalSettings.LAST_USER_PW, signedIn[2]);
                    LocalSettings.save(forConnId);
                }
                File report = mpv5.db.migration.Yabs132Import.saveReport(imported,
                        new File(Main.MPPATH == null ? System.getProperty("user.home") : Main.MPPATH));
                Log.Debug(FirstStart.class, "YaBS 1.3.2 import:\n" + imported.getSummary() + "\nReport: " + report);
            }

            private void prepare() throws Exception {
                User admin = (User) DatabaseObject.getObject(Context.getUser(), "admin");
                User before = User.getCurrentUser();
                User._setUser(admin);
                try {
                    String resolvedLocale = FirstStartSetup.resolveLocale(chosenGerman, chosenLocale, systemLocale);
                    FirstStartSetup.prepare(admin, chosenGerman, resolvedLocale, new FirstStartSetup.Progress() {
                        @Override
                        public void step(FirstStartSetup.Step st) {
                            at(2 + st.ordinal());
                        }
                    }, companyInfo);
                    if (companyInfo != null) {
                        FirstStartSetup.saveSaleDocument(saleDocument);
                    }
                    java.util.Locale.setDefault(mpv5.utils.text.TypeConversion.stringToLocale(resolvedLocale));
                    mpv5.utils.date.DateConverter.applyLocale();
                    //signed in as admin at the start
                    LocalSettings.setProperty(LocalSettings.LAST_USER, String.valueOf(admin.__getIDS()));
                    LocalSettings.setProperty(LocalSettings.LAST_USER_PW, admin.__getPassword());
                    LocalSettings.save(forConnId);
                    System.setProperty("yabs_welcome", "true");
                } finally {
                    User._setUser(before);
                }
            }

            @Override
            protected void process(List<Object[]> chunks) {
                int now = (Integer) chunks.get(chunks.size() - 1)[0];
                for (int i = 0; i < steps.length; i++) {
                    steps[i].set(i < now ? Step.DONE : i == now ? Step.NOW : Step.TODO);
                }
                if (now != 1) {
                    mpv5.ui.modern.Edt.setIndeterminate(bar, true);
                }
            }

            @Override
            protected void done() {
                boolean ok;
                try {
                    ok = get();
                } catch (Exception e) {
                    ok = false;
                }
                if (ok) {
                    for (Step st : steps) {
                        st.set(Step.DONE);
                    }
                    System.clearProperty("yabs_firststart");
                    if (imported != null) {
                        showImported();
                    }
                    dispose();
                    if (whenDone != null) {
                        whenDone.run();
                    } else {
                        //the log level and file of the start options (not NONE: -debug was ignored after the setup)
                        Main.restoreLogging();
                        Main.start();
                    }
                } else {
                    for (Step st : steps) {
                        if (st.state == Step.NOW) {
                            st.set(Step.FAILED);
                        }
                    }
                    bar.setVisible(false);
                    error.setText(t(Messages.FIRSTSTART_FAILED) + "\n" + (problem == null ? t(Messages.CONNECTION_FAILED) : problem));
                    error.setVisible(true);
                    errorButtons.setVisible(true);
                }
            }
        }.execute();
    }

    /**
     * The result of the import from YaBS 1.3.2 and how to sign in
     */
    private void showImported() {
        JTextArea report = new JTextArea(imported.getSummary(), 18, 70);
        report.setEditable(false);
        report.setFont(new Font(Font.MONOSPACED, Font.PLAIN, report.getFont().getSize()));
        report.setCaretPosition(0);
        JPanel p = new JPanel(new BorderLayout(0, ModernTheme.px(10)));
        p.add(text(String.format(t(Messages.FIRSTSTART_IMPORT132_DONE), signedIn == null ? "admin" : signedIn[1])), BorderLayout.NORTH);
        p.add(new javax.swing.JScrollPane(report), BorderLayout.CENTER);
        javax.swing.JOptionPane.showMessageDialog(this, p, t(Messages.Y132_TITLE), javax.swing.JOptionPane.INFORMATION_MESSAGE);
    }

    /**
     * @return the connection, null if it failed
     */
    private DatabaseConnection connect(Settings s) throws Exception {
        LocalSettings.setProperty(LocalSettings.DBPATH, s.url);
        LocalSettings.setProperty(LocalSettings.DBDRIVER, s.driver);
        LocalSettings.setProperty(LocalSettings.DBUSER, s.user);
        LocalSettings.setProperty(LocalSettings.DBPASSWORD, s.password);
        LocalSettings.setProperty(LocalSettings.DBNAME, s.dbname);
        LocalSettings.setProperty(LocalSettings.DBPREFIX, s.prefix);
        LocalSettings.setProperty(LocalSettings.OFFICE_USE, "false");
        LocalSettings.setProperty(LocalSettings.OFFICE_ALT, "true");
        LocalSettings.setProperty(LocalSettings.DBTYPE, s.network ? "network" : "single");
        //several workplaces: records are locked while they are open (applied by LocalSettings.apply())
        LocalSettings.setProperty(LocalSettings.DBAUTOLOCK, mpv5.utils.text.TypeConversion.booleanToString(s.network));
        LocalSettings.setProperty(LocalSettings.SUPPRESS_UPDATE_CHECK, String.valueOf(!updates.isSelected()));
        DatabaseConnection.shutdown();
        DatabaseConnection conn = new DatabaseConnection();
        if (!conn.connect(s.driver, s.user, s.password, s.url, s.dbname, s.prefix, !s.onlyConnect)) {
            return null;
        }
        LocalSettings.save(forConnId);
        LocalSettings.apply();
        return conn;
    }

    private void cacheDir() {
        LocalSettings.setProperty(LocalSettings.CACHE_DIR, Main.MPPATH + File.separator + "Cache");
        LocalSettings.save(forConnId);
        new File(LocalSettings.getProperty(LocalSettings.CACHE_DIR)).mkdirs();
    }

    private static final class Settings {

        String driver, url, user, password, dbname, prefix;
        boolean network, onlyConnect;
    }

    // ---------------------------------------------------------------- texts
    private static java.util.Properties german;

    private String t(Messages m) {
        return tr(m, germanSelected);
    }

    /**
     * Before there is a database (and a user) the texts come from the bundled
     * German language file on German systems, else from the default
     *
     * @param m
     * @return the text
     */
    static String tr(Messages m) {
        return tr(m, LanguageManager.isGermanUser(null));
    }

    static String tr(Messages m, boolean useGerman) {
        if (useGerman) {
            synchronized (FirstStart.class) {
                if (german == null) {
                    german = new java.util.Properties();
                    try (java.io.InputStream in = Main.class.getResourceAsStream(
                            "/extra/DE-" + Constants.EXTRA_FILES_VERSION + ".properties")) {
                        if (in != null) {
                            german.load(in);
                        }
                    } catch (Exception e) {
                        Log.Debug(FirstStart.class, e);
                    }
                }
            }
            String s = german.getProperty(m.name());
            if (s != null && !s.isEmpty()) {
                return s;
            }
        }
        return m.rawMessage();
    }

    // ---------------------------------------------------------------- parts
    private static JPanel column() {
        JPanel p = new JPanel();
        p.setOpaque(false);
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        return p;
    }

    private static JTextArea text(String s) {
        JTextArea t = new JTextArea(s);
        t.setLineWrap(true);
        t.setWrapStyleWord(true);
        t.setEditable(false);
        t.setFocusable(false);
        t.setOpaque(false);
        t.setBorder(null);
        t.setFont(ModernTheme.baseFont());
        t.setAlignmentX(LEFT_ALIGNMENT);
        return t;
    }

    private static JButton link(String s) {
        JButton b = new JButton(s);
        b.setBorderPainted(false);
        b.setContentAreaFilled(false);
        b.setFocusPainted(false);
        b.setMargin(new Insets(0, 0, 0, 0));
        b.setForeground(ModernTheme.accent());
        b.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        return b;
    }

    /**
     * A choice drawn as a card; a click anywhere selects it
     */
    private static final class Tile extends JPanel {

        private static final long serialVersionUID = 1L;
        final JRadioButton radio = new JRadioButton();
        private final JPanel body = column();
        private boolean selected;

        Tile(String title, String hint) {
            super(new BorderLayout(ModernTheme.px(6), 0));
            setOpaque(false);
            setAlignmentX(LEFT_ALIGNMENT);
            setBorder(ModernTheme.padding(12, 14));
            radio.setOpaque(false);
            radio.setVerticalAlignment(SwingConstants.TOP);
            add(radio, BorderLayout.WEST);
            JLabel t = new JLabel(title);
            t.setFont(ModernTheme.font(1, Font.BOLD));
            t.setAlignmentX(LEFT_ALIGNMENT);
            body.add(t);
            if (!hint.isEmpty()) {
                body.add(Box.createVerticalStrut(ModernTheme.px(2)));
                JLabel h = new JLabel(hint);
                h.setForeground(ModernTheme.muted());
                h.setAlignmentX(LEFT_ALIGNMENT);
                body.add(h);
            }
            add(body, BorderLayout.CENTER);
            MouseAdapter click = new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    if (!radio.isSelected()) {
                        radio.doClick();
                    }
                }
            };
            addMouseListener(click);
            t.addMouseListener(click);
        }

        void extra(JComponent c) {
            if (c instanceof JPanel) {
                ((JPanel) c).setAlignmentX(LEFT_ALIGNMENT);
            }
            body.add(Box.createVerticalStrut(ModernTheme.px(6)));
            body.add(c);
        }

        void setSelected(boolean s) {
            selected = s;
            radio.setSelected(s);
            repaint();
        }

        boolean isSelected() {
            return selected;
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int arc = ModernTheme.px(12);
            g2.setColor(selected ? ModernTheme.blend(ModernTheme.cardBackground(), ModernTheme.accent(), 0.06f) : ModernTheme.cardBackground());
            g2.fillRoundRect(1, 1, getWidth() - 3, getHeight() - 3, arc, arc);
            g2.setColor(selected ? ModernTheme.accent() : ModernTheme.border());
            g2.setStroke(new BasicStroke(selected ? 2f : 1f));
            g2.drawRoundRect(1, 1, getWidth() - 3, getHeight() - 3, arc, arc);
            g2.dispose();
            super.paintComponent(g);
        }
    }

    /**
     * One line of the progress
     */
    private static final class Step extends JPanel {

        private static final long serialVersionUID = 1L;
        static final int TODO = 0, NOW = 1, DONE = 2, FAILED = 3;
        private final JLabel mark = new JLabel();
        private final JLabel label;
        int state = -1;

        Step(String text) {
            super(new BorderLayout(ModernTheme.px(10), 0));
            setOpaque(false);
            setAlignmentX(LEFT_ALIGNMENT);
            mark.setHorizontalAlignment(SwingConstants.CENTER);
            mark.setPreferredSize(new Dimension(ModernTheme.px(18), ModernTheme.px(18)));
            mark.setFont(ModernTheme.font(2, Font.BOLD));
            label = new JLabel(text);
            label.setFont(ModernTheme.font(1, Font.PLAIN));
            add(mark, BorderLayout.WEST);
            add(label, BorderLayout.CENTER);
            set(TODO);
        }

        void setText(String text) {
            label.setText(text);
        }

        void set(int s) {
            if (s == state) {
                return;
            }
            state = s;
            switch (s) {
                case DONE:
                    mark.setText("✓");
                    mark.setForeground(new Color(0x2E, 0x7D, 0x32));
                    label.setForeground(ModernTheme.foreground());
                    label.setFont(ModernTheme.font(1, Font.PLAIN));
                    break;
                case NOW:
                    mark.setText("›");
                    mark.setForeground(ModernTheme.accent());
                    label.setForeground(ModernTheme.foreground());
                    label.setFont(ModernTheme.font(1, Font.BOLD));
                    break;
                case FAILED:
                    mark.setText("✕");
                    mark.setForeground(new Color(0xC6, 0x28, 0x28));
                    label.setForeground(new Color(0xC6, 0x28, 0x28));
                    break;
                default:
                    mark.setText("•");
                    mark.setForeground(ModernTheme.muted());
                    label.setForeground(ModernTheme.muted());
                    label.setFont(ModernTheme.font(1, Font.PLAIN));
            }
        }

        @Override
        public Dimension getMaximumSize() {
            return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
        }
    }

    /**
     * @param c
     * @return on MySQL the connection which quotes reserved table names
     */
    private static java.sql.Connection mysqlQuoted(java.sql.Connection c) {
        return mpv5.db.common.ConnectionTypeHandler.getDriverType() == mpv5.db.common.ConnectionTypeHandler.MYSQL
                ? mpv5.db.common.MySqlIdentifiers.wrap(c) : c;
    }
}
