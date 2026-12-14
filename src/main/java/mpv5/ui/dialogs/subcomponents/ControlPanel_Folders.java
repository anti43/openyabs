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
package mpv5.ui.dialogs.subcomponents;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Desktop;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.io.File;
import java.util.Date;
import java.util.Map;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import mpv5.Main;
import mpv5.data.PropertyStore;
import mpv5.db.common.DatabaseBackup;
import mpv5.globals.LocalSettings;
import mpv5.globals.Messages;
import mpv5.handler.ExpenseReceipts;
import mpv5.handler.LocalFiles;
import mpv5.handler.ZugpferdExpenseImport;
import mpv5.ui.dialogs.ControlApplet;
import mpv5.ui.dialogs.DialogForFile;
import mpv5.ui.dialogs.Popup;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import mpv5.utils.files.FileDirectoryHandler;
import mpv5.utils.files.LastDirectory;
import mpv5.utils.images.MPIcon;

/**
 * Central Control Panel applet unifying all path and folder configurations
 * across YaBS:
 * <ul>
 *   <li>Base save directory for exported documents (PDF, ODT, e-invoices)</li>
 *   <li>Expense receipts archive directory (with year structure and SHA256 verification)</li>
 *   <li>Incoming e-invoices (ZUGFeRD / Factur-X / XRechnung) folder with automatic import</li>
 *   <li>Database ZIP backups directory</li>
 *   <li>Temporary files and cache directory with safe cleanup</li>
 *   <li>Legacy database backup directory</li>
 * </ul>
 */
public class ControlPanel_Folders extends JPanel implements ControlApplet {

    private static final long serialVersionUID = 1L;
    public static final String UNAME = "folders";

    private final JTextField baseField = new JTextField();
    private final Result baseHint = new Result();

    private final JTextField receiptsField = new JTextField();
    private final Result receiptsHint = new Result();

    private final JTextField einvoiceField = new JTextField();
    private final Result einvoiceHint = new Result();
    private final JCheckBox autoImportEinvoice = new JCheckBox(Messages.ZUGFERD_IMPORT_AUTO.toString());
    private final JButton importEinvoiceNow = new JButton(Messages.ZUGFERD_IMPORT_NOW.toString());

    private final JTextField zipBackupField = new JTextField();
    private final Result zipBackupHint = new Result();

    private final JTextField cacheField = new JTextField();
    private final Result cacheHint = new Result();
    private final JButton wipeCacheBtn = Applets.danger(new JButton());

    private final JTextField legacyBackupField = new JTextField();
    private final Result legacyBackupHint = new Result();

    private final JPanel actions;
    private final Timer hintDebounceTimer;
    /**
     * folder and name of exported files below the base folder (a user
     * setting, formerly in the user settings)
     */
    private final FilenamePattern filenamePattern;

    public ControlPanel_Folders() {
        super(new BorderLayout());
        setOpaque(false);

        hintDebounceTimer = new Timer(250, e -> updateHints());
        hintDebounceTimer.setRepeats(false);

        DocumentListener dl = new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                scheduleHintsUpdate();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                scheduleHintsUpdate();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                scheduleHintsUpdate();
            }
        };

        baseField.getDocument().addDocumentListener(dl);
        receiptsField.getDocument().addDocumentListener(dl);
        einvoiceField.getDocument().addDocumentListener(dl);
        zipBackupField.getDocument().addDocumentListener(dl);
        cacheField.getDocument().addDocumentListener(dl);
        legacyBackupField.getDocument().addDocumentListener(dl);

        // Card 1: Supported Path Variables (top)
        Card varsCard = new Card(Messages.FOLDERS_VARS_TITLE.toString())
                .addFull(Applets.hint(Messages.FOLDERS_VARS_HINT.toString()))
                .addFull(variablesTable());

        // Card 2: Documents & Exports, with the file name defaults: the whole path in one place
        filenamePattern = new FilenamePattern(this::resolvedBaseDir);
        baseField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                filenamePattern.updatePreview();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                filenamePattern.updatePreview();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                filenamePattern.updatePreview();
            }
        });
        Card baseCard = new Card(Messages.FOLDERS_CARD_BASE.toString())
                .addFull(Applets.hint(Messages.FILENAME_INFO.toString().split("\n\n")[0]))
                .row(Card.field(Messages.FOLDERS_BASE_FOLDER.toString(),
                        createPathRow(baseField, () -> browseFolder(baseField), () -> openFolder(resolvedBaseDir()))))
                .addFull(baseHint)
                .addFull(filenamePattern);

        // Card 3: Expense Receipts Archive
        Card receiptsCard = new Card(Messages.FOLDERS_CARD_RECEIPTS.toString())
                .addFull(Applets.hint(Messages.FOLDERS_RECEIPTS_HINT.toString()))
                .row(Card.field(Messages.FOLDERS_CARD_RECEIPTS.toString(),
                        createPathRow(receiptsField, () -> browseFolder(receiptsField), () -> openFolder(resolvedReceiptsDir()))))
                .addFull(receiptsHint);

        // Card 4: Incoming E-Invoices (ZUGFeRD / Factur-X / XRechnung)
        autoImportEinvoice.setOpaque(false);
        importEinvoiceNow.addActionListener(e -> importEinvoiceNow());
        JPanel einvoiceBtnRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        einvoiceBtnRow.setOpaque(false);
        einvoiceBtnRow.add(importEinvoiceNow);

        Card einvoiceCard = new Card(Messages.FOLDERS_CARD_EINVOICE.toString())
                .addFull(Applets.hint(Messages.ZUGFERD_IMPORT_HINT.toString()))
                .row(Card.field(Messages.ZUGFERD_IMPORT_FOLDER.toString(),
                        createPathRow(einvoiceField, () -> browseFolder(einvoiceField), () -> openFolder(resolvedEinvoiceDir()))))
                .addFull(autoImportEinvoice)
                .addFull(einvoiceHint)
                .addFull(einvoiceBtnRow);

        // Card 5: Database Backups (ZIP)
        Card zipCard = new Card(Messages.FOLDERS_CARD_ZIPBACKUP.toString())
                .addFull(Applets.hint(Messages.ZIPBACKUP_DESC.toString()))
                .row(Card.field(Messages.FOLDERS_CARD_ZIPBACKUP.toString(),
                        createPathRow(zipBackupField, () -> browseFolder(zipBackupField), () -> openFolder(resolvedZipBackupDir()))))
                .addFull(zipBackupHint);

        // Card 6: Temporary Files & Cache
        wipeCacheBtn.setText(Messages.LOCALFILES_DELETE.toString());
        wipeCacheBtn.addActionListener(e -> wipeCache());
        JPanel cacheBtnRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        cacheBtnRow.setOpaque(false);
        cacheBtnRow.add(wipeCacheBtn);

        Card cacheCard = new Card(Messages.FOLDERS_CARD_CACHE.toString())
                .addFull(Applets.hint(Messages.LOCALFILES_HINT.toString()))
                .row(Card.field(Messages.FOLDERS_CARD_CACHE.toString(),
                        createPathRow(cacheField, () -> browseFolder(cacheField), () -> openFolder(resolvedCacheDir()))))
                .addFull(cacheHint)
                .addFull(cacheBtnRow);

        // Card 7: Legacy Database Backups
        Card legacyCard = new Card(Messages.FOLDERS_CARD_LEGACY_BACKUP.toString())
                .addFull(Applets.hint(Messages.FOLDER_BACKUP_SET.toString()))
                .row(Card.field(Messages.FOLDERS_CARD_LEGACY_BACKUP.toString(),
                        createPathRow(legacyBackupField, () -> browseFolder(legacyBackupField), () -> openFolder(resolvedLegacyBackupDir()))))
                .addFull(legacyBackupHint);

        //the variables over the full width, above the grid of the folders
        JPanel page = Applets.page(Messages.FOLDERS_DESC.toString(), 420,
                baseCard, receiptsCard, einvoiceCard, zipCard, cacheCard, legacyCard);
        BorderLayout pageLayout = (BorderLayout) page.getLayout();
        Component grid = pageLayout.getLayoutComponent(BorderLayout.CENTER);
        JPanel content = new JPanel(new BorderLayout(0, ModernTheme.px(10)));
        content.setOpaque(false);
        content.add(varsCard, BorderLayout.NORTH);
        content.add(grid, BorderLayout.CENTER);
        page.add(content, BorderLayout.CENTER);
        add(page, BorderLayout.CENTER);

        // Action bar
        JButton appDirBtn = new JButton(Main.MPPATH == null ? ".yabs" : new File(Main.MPPATH).getName());
        appDirBtn.setToolTipText(Main.MPPATH);
        appDirBtn.setIcon(new MPIcon("/images/22/folder_home.png").getIcon(16));
        appDirBtn.addActionListener(e -> openFolder(new File(Main.MPPATH != null ? Main.MPPATH : System.getProperty("user.home"))));

        JButton resetBtn = new JButton(Messages.USERS_RESET.toString());
        resetBtn.addActionListener(e -> reset());

        PrimaryButton saveBtn = new PrimaryButton(Messages.ZIPBACKUP_SAVE.toString(), "/images/16/filesave.png");
        saveBtn.addActionListener(e -> save());

        actions = Applets.actionBar(new javax.swing.JComponent[]{appDirBtn}, new javax.swing.JComponent[]{resetBtn, saveBtn});

        reset();
    }

    /**
     * The path variables with their meaning and current value, and example
     * folders resolved for today
     */
    private static JLabel variablesTable() {
        String dbname = LocalSettings.getProperty(LocalSettings.DBNAME);
        Date now = new Date();
        String[][] vars = {
            {"[APPDIR]", Messages.FOLDERS_VARS_APPDIR.toString()},
            {"[HOME]", Messages.FOLDERS_VARS_HOME.toString()},
            {"[DBNAME]", Messages.FOLDERS_VARS_DBNAME.toString()},
            {"[YEAR]", Messages.FOLDERS_VARS_YEAR.toString()},
            {"[MONTH]", Messages.FOLDERS_VARS_MONTH.toString()},
            {"[DAY]", Messages.FOLDERS_VARS_DAY.toString()}
        };
        String[][] examples = {
            {ExpenseReceipts.DEFAULT_DIR, Messages.FOLDERS_VARS_EX_RECEIPTS.toString()},
            {DatabaseBackup.DEFAULT_DIR, Messages.FOLDERS_VARS_EX_BACKUPS.toString()},
            {"[HOME]/Documents/Openyabs/[DBNAME]/[YEAR]", Messages.FOLDERS_VARS_EX_DOCUMENTS.toString()},
            {"[HOME]/Backups/[DBNAME]/[YEAR]-[MONTH]", Messages.FOLDERS_VARS_EX_MONTHLY.toString()},
            {"[HOME]/Nextcloud/Openyabs/[YEAR]/[MONTH]", Messages.FOLDERS_VARS_EX_CLOUD.toString()},
            {"/mnt/nas/yabs/[DBNAME]/[YEAR]/[MONTH]/[DAY]", Messages.FOLDERS_VARS_EX_NAS.toString()}
        };
        StringBuilder h = new StringBuilder("<html><table cellpadding='2' cellspacing='0'>");
        h.append("<tr><th align='left'>").append(esc(Messages.FOLDERS_VARS_COL_VAR.toString()))
                .append("</th><th align='left'>").append(esc(Messages.FOLDERS_VARS_COL_MEANING.toString()))
                .append("</th><th align='left'>").append(esc(Messages.FOLDERS_VARS_COL_NOW.toString())).append("</th></tr>");
        for (String[] v : vars) {
            h.append("<tr><td><tt>").append(v[0]).append("</tt></td><td>").append(esc(v[1]))
                    .append("</td><td><b>").append(esc(ExpenseReceipts.resolve(v[0], dbname, now).getPath()))
                    .append("</b></td></tr>");
        }
        h.append("</table><br><b>").append(esc(Messages.FOLDERS_VARS_EXAMPLES.toString())).append("</b>");
        h.append("<table cellpadding='2' cellspacing='0'>");
        for (String[] e : examples) {
            h.append("<tr><td><tt>").append(esc(e[0])).append("</tt> &nbsp; <font color='")
                    .append(hex(ModernTheme.muted())).append("'>").append(esc(e[1])).append("</font><br>&rarr; <b>")
                    .append(esc(ExpenseReceipts.resolve(e[0], dbname, now).getPath())).append("</b></td></tr>");
        }
        h.append("</table></html>");
        return resultLabel(new JLabel(h.toString()));
    }

    private static JLabel resultLabel(JLabel l) {
        l.setFont(ModernTheme.font(1, java.awt.Font.PLAIN));
        return l;
    }

    /**
     * The folder as it is resolved now, under a card: an optional note in
     * small text and the path in larger, bold text; both wrap
     */
    static final class Result extends JPanel {

        private static final long serialVersionUID = 1L;
        private final javax.swing.JTextArea note = area(ModernTheme.font(-1, java.awt.Font.PLAIN), ModernTheme.muted());
        private final javax.swing.JTextArea path = area(ModernTheme.font(2, java.awt.Font.BOLD), ModernTheme.foreground());
        private final javax.swing.JTextArea after = area(ModernTheme.font(-1, java.awt.Font.PLAIN), ModernTheme.muted());

        Result() {
            super(new java.awt.GridBagLayout());
            setOpaque(false);
            java.awt.GridBagConstraints c = new java.awt.GridBagConstraints();
            c.gridx = 0;
            c.weightx = 1;
            c.fill = java.awt.GridBagConstraints.HORIZONTAL;
            c.anchor = java.awt.GridBagConstraints.NORTHWEST;
            add(note, c);
            c.insets = new java.awt.Insets(ModernTheme.px(2), 0, ModernTheme.px(2), 0);
            add(path, c);
            c.insets = new java.awt.Insets(0, 0, 0, 0);
            add(after, c);
        }

        private static javax.swing.JTextArea area(java.awt.Font font, Color color) {
            javax.swing.JTextArea t = new javax.swing.JTextArea();
            t.setLineWrap(true);
            t.setWrapStyleWord(true);
            t.setEditable(false);
            t.setOpaque(false);
            t.setBorder(null);
            t.setFont(font);
            t.setForeground(color);
            t.setColumns(10);
            return t;
        }

        /**
         * @param noteText may be null
         * @param pathText may be null
         * @param afterText may be null
         */
        void set(String noteText, String pathText, String afterText) {
            show(note, noteText);
            show(path, pathText);
            show(after, afterText);
            revalidate();
        }

        private static void show(javax.swing.JTextArea t, String text) {
            t.setText(text == null ? "" : text.trim());
            t.setVisible(text != null && !text.trim().isEmpty());
        }
    }

    private static String hex(Color c) {
        return String.format("#%02x%02x%02x", c.getRed(), c.getGreen(), c.getBlue());
    }

    private void scheduleHintsUpdate() {
        if (hintDebounceTimer.isRunning()) {
            hintDebounceTimer.restart();
        } else {
            hintDebounceTimer.start();
        }
    }

    private JPanel createPathRow(JTextField field, Runnable onBrowse, Runnable onOpen) {
        JPanel panel = new JPanel(new BorderLayout(ModernTheme.px(6), 0));
        panel.setOpaque(false);
        panel.add(field, BorderLayout.CENTER);

        JPanel btns = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(4), 0));
        btns.setOpaque(false);

        JButton browseBtn = new JButton("...");
        browseBtn.setToolTipText(Messages.FOLDERS_CHOOSE.toString());
        browseBtn.setPreferredSize(new Dimension(ModernTheme.px(32), field.getPreferredSize().height));
        browseBtn.addActionListener(e -> onBrowse.run());
        btns.add(browseBtn);

        JButton openBtn = new JButton(Messages.FOLDERS_OPEN.toString());
        openBtn.setIcon(new MPIcon("/images/22/folder_open.png").getIcon(16));
        openBtn.addActionListener(e -> onOpen.run());
        btns.add(openBtn);

        panel.add(btns, BorderLayout.EAST);
        return panel;
    }

    private void browseFolder(JTextField target) {
        DialogForFile dialog = new DialogForFile(DialogForFile.DIRECTORIES_ONLY);
        dialog.setModalityParent(this);
        if (dialog.chooseFile()) {
            File f = dialog.getFile();
            if (f != null) {
                target.setText(f.getAbsolutePath());
            }
        }
    }

    private static void openFolder(File dir) {
        if (dir == null) {
            return;
        }
        dir.mkdirs();
        try {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().open(dir);
            } else {
                Popup.notice(dir.getPath());
            }
        } catch (Exception ex) {
            Popup.notice(dir.getPath());
        }
    }

    private File resolvedBaseDir() {
        String base = baseField.getText().trim();
        if (base.isEmpty()) {
            return LastDirectory.configuredBaseDir() != null ? LastDirectory.configuredBaseDir()
                    : new File(System.getProperty("user.home"));
        }
        return new File(base);
    }

    private File resolvedReceiptsDir() {
        String dbname = LocalSettings.getProperty(LocalSettings.DBNAME);
        return ExpenseReceipts.resolve(receiptsField.getText(), dbname, new Date());
    }

    private File resolvedEinvoiceDir() {
        String p = einvoiceField.getText().trim();
        if (p.isEmpty()) {
            return null;
        }
        if (p.contains("[")) {
            return ExpenseReceipts.resolve(p, LocalSettings.getProperty(LocalSettings.DBNAME), new Date());
        }
        return new File(p);
    }

    private File resolvedZipBackupDir() {
        String dbname = LocalSettings.getProperty(LocalSettings.DBNAME);
        return DatabaseBackup.resolve(zipBackupField.getText(), dbname, new Date());
    }

    private File resolvedCacheDir() {
        String cache = cacheField.getText().trim();
        if (cache.isEmpty()) {
            return FileDirectoryHandler.getTempDirAsFile();
        }
        return new File(cache);
    }

    private File resolvedLegacyBackupDir() {
        String leg = legacyBackupField.getText().trim();
        if (leg.isEmpty()) {
            return LastDirectory.get();
        }
        return new File(leg);
    }

    /**
     * @param message a message ending with "%s" (the path)
     * @return the message without the path
     */
    private static String note(Messages message) {
        return String.format(message.toString(), "").trim();
    }

    private void updateHints() {
        // Base dir
        String base = baseField.getText().trim();
        baseHint.set(base.isEmpty() ? note(Messages.FOLDER_BASE_EMPTY) : Messages.FOLDER_BASE_SET.toString(),
                resolvedBaseDir().getPath(), null);

        // Receipts
        receiptsHint.set(note(Messages.ZIPBACKUP_FOLDER_HINT), resolvedReceiptsDir().getPath(), null);

        // E-invoices
        File eDir = resolvedEinvoiceDir();
        if (eDir != null) {
            einvoiceHint.set(note(Messages.ZIPBACKUP_FOLDER_HINT), eDir.getPath(), null);
        } else {
            einvoiceHint.set(Messages.ZUGFERD_IMPORT_FOLDER_NOT_SET.toString(), null, null);
        }

        // Zip backups
        zipBackupHint.set(note(Messages.ZIPBACKUP_FOLDER_HINT), resolvedZipBackupDir().getPath(), null);

        // Legacy backups
        String leg = legacyBackupField.getText().trim();
        legacyBackupHint.set(leg.isEmpty() ? note(Messages.FOLDER_BACKUP_EMPTY) : Messages.FOLDER_BACKUP_SET.toString(),
                resolvedLegacyBackupDir().getPath(), null);

        // Cache: the summary computed asynchronously so typing does not stutter
        final File cDir = resolvedCacheDir();
        cacheHint.set(null, cDir.getPath(), null);
        new Thread(() -> {
            LocalFiles.Summary s = LocalFiles.summarize(cDir);
            SwingUtilities.invokeLater(() -> cacheHint.set(null, cDir.getPath(),
                    String.format(Messages.LOCALFILES_COUNT.toString(), s.files, LocalFiles.size(s.bytes))));
        }, "Folders-Cache-Scan").start();
    }

    private void importEinvoiceNow() {
        File dir = resolvedEinvoiceDir();
        if (dir == null || !dir.isDirectory()) {
            Popup.notice(this, Messages.ZUGFERD_IMPORT_FOLDER_NOT_SET.toString());
            return;
        }
        ZugpferdExpenseImport.setFolderPath(einvoiceField.getText().trim());
        ZugpferdExpenseImport.Result res = ZugpferdExpenseImport.importFromFolder(dir);
        mpv5.ui.panels.ModernExpensePanel.refreshIfOpen();
        mpv5.ui.panels.ModernRevenuePanel.refreshIfOpen();
        Popup.notice(this, res.summary());
    }

    private boolean isProtectedDir(File dir) {
        if (dir == null) {
            return true;
        }
        try {
            File canon = dir.getCanonicalFile();
            for (File root : File.listRoots()) {
                if (canon.equals(root.getCanonicalFile())) {
                    return true;
                }
            }
            File home = new File(System.getProperty("user.home")).getCanonicalFile();
            if (canon.equals(home)) {
                return true;
            }
            if (Main.MPPATH != null && canon.equals(new File(Main.MPPATH).getCanonicalFile())) {
                return true;
            }
            File base = resolvedBaseDir().getCanonicalFile();
            if (canon.equals(base)) {
                return true;
            }
            File receipts = resolvedReceiptsDir().getCanonicalFile();
            if (canon.equals(receipts)) {
                return true;
            }
            File backups = resolvedZipBackupDir().getCanonicalFile();
            if (canon.equals(backups)) {
                return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private void wipeCache() {
        File dir = resolvedCacheDir();
        if (isProtectedDir(dir)) {
            Popup.notice(Messages.FOLDERS_SAFE_WIPE_DENIED.toString());
            return;
        }
        LocalFiles.Summary s = LocalFiles.summarize(dir);
        if (s.files == 0) {
            Popup.notice(Messages.LOCALFILES_EMPTY.toString());
            return;
        }
        StringBuilder kinds = new StringBuilder();
        for (Map.Entry<String, Integer> k : s.kinds.entrySet()) {
            kinds.append("\n   ").append(k.getValue()).append(" \u00d7 ").append(k.getKey());
        }
        String text = String.format(Messages.LOCALFILES_CONFIRM.toString(), dir.getAbsolutePath(),
                s.files, LocalFiles.size(s.bytes)) + kinds + "\n\n" + Messages.LOCALFILES_STAYS;
        if (Popup.Y_N_dialog(text, Messages.LOCALFILES_DELETE.toString())) {
            int left = LocalFiles.wipe(dir);
            mpv5.YabsViewProxy.instance().addMessage(left == 0 ? Messages.LOCALFILES_DONE.toString()
                    : String.format(Messages.LOCALFILES_LEFT.toString(), left));
            updateHints();
        }
    }

    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    public void save() {
        LocalSettings.setProperty(LocalSettings.BASE_DIR, baseField.getText().trim());
        filenamePattern.save();
        String receipts = receiptsField.getText().trim();
        ExpenseReceipts.setFolderPattern(receipts.isEmpty() ? ExpenseReceipts.DEFAULT_DIR : receipts);
        ZugpferdExpenseImport.setFolderPath(einvoiceField.getText().trim());
        ZugpferdExpenseImport.setAutoImportEnabled(autoImportEinvoice.isSelected());
        String zip = zipBackupField.getText().trim();
        LocalSettings.setProperty(DatabaseBackup.KEY_DIR, zip.isEmpty() ? DatabaseBackup.DEFAULT_DIR : zip);
        LocalSettings.setProperty(LocalSettings.CACHE_DIR, cacheField.getText().trim());
        LocalSettings.setProperty(LocalSettings.BACKUP_DIR, legacyBackupField.getText().trim());
        LocalSettings.apply();
        LocalSettings.save();
        ZugpferdExpenseImport.startAutoImport();
        mpv5.YabsViewProxy.instance().addMessage(Messages.FOLDERS_SAVED.toString(), Color.GREEN);
        updateHints();
    }

    @Override
    public final void reset() {
        baseField.setText(LocalSettings.getProperty(LocalSettings.BASE_DIR));
        filenamePattern.load();
        receiptsField.setText(ExpenseReceipts.folderPattern());
        einvoiceField.setText(ZugpferdExpenseImport.folderPath());
        autoImportEinvoice.setSelected(ZugpferdExpenseImport.isAutoImportEnabled());
        zipBackupField.setText(DatabaseBackup.folderPattern());
        cacheField.setText(LocalSettings.hasProperty(LocalSettings.CACHE_DIR)
                ? LocalSettings.getProperty(LocalSettings.CACHE_DIR)
                : "");
        legacyBackupField.setText(LocalSettings.getProperty(LocalSettings.BACKUP_DIR));
        updateHints();
    }

    @Override
    public Component getAndRemoveActionPanel() {
        return actions;
    }

    @Override
    public void setValues(PropertyStore values) {
        reset();
    }

    @Override
    public String getUname() {
        return UNAME;
    }
}
