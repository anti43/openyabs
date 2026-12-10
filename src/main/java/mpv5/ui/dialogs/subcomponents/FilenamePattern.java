package mpv5.ui.dialogs.subcomponents;

import mpv5.db.objects.User;
import mpv5.globals.Messages;
import mpv5.logging.Log;

/**
 * The file name defaults (user property "saveformat"): folder and name of
 * exported files below the base folder, with a preview of the whole path,
 * examples and the variables as buttons. Part of "Folders &amp; file paths".
 */
public class FilenamePattern extends javax.swing.JPanel {

    private static final long serialVersionUID = 1L;
    /**
     * the user property
     */
    public static final String KEY = "saveformat";
    private final java.util.function.Supplier<java.io.File> baseDir;
    private final javax.swing.JTextField field = new javax.swing.JTextField();
    private final javax.swing.JLabel preview = new javax.swing.JLabel(" ");
    private Runnable update;

    /**
     * The variables offered for the file name format, with the sample values of the preview
     */
    private static String[][] filenameVars() {
        String year = mpv5.utils.date.DateConverter.getYear();
        return new String[][]{
            {"[cname]", "RE-00042"},
            {"[type]", Messages.TYPE_INVOICE.toString()},
            {"[contact.cname]", "Smith"},
            {"[contact.prename]", "John"},
            {"[contact.company]", "Example Ltd"},
            {"[contact.cnumber]", "K-00007"},
            {"[contact.country]", "DE"},
            {"[YEAR]", year},
            {"[YEAR_SHORT]", year.substring(2)},
            {"[MONTH]", mpv5.utils.date.DateConverter.getMonth()},
            {"[MONTH_NAME]", mpv5.utils.date.DateConverter.getMonthName()},
            {"[DAY]", mpv5.utils.date.DateConverter.getDayOfMonth()},
            {"[QUARTER]", String.valueOf(mpv5.utils.date.DateConverter.getQuarter())},
            {"[DATENUMERIC]", mpv5.utils.date.DateConverter.getDateNumeric()},
            {"[OBJECT_YEAR]", year},
            {"[OBJECT_MONTH]", mpv5.utils.date.DateConverter.getMonthName()},
            {"[GROUP_NAME]", "All"},
            {"[CURRENT_USER]", User.getCurrentUser().getName()},
            {"[CREATE_USER]", User.getCurrentUser().getName()}};
    }

    /**
     * File name defaults: the field with a preview of the resulting path,
     * examples to start from and the variables as buttons, by group
     */
    public FilenamePattern(java.util.function.Supplier<java.io.File> baseDir) {
        super(new java.awt.GridBagLayout());
        setOpaque(false);
        this.baseDir = baseDir;
        final String[][] vars = filenameVars();
        field.setToolTipText("<html>" + Messages.FILENAME_INFO.toString().replace("&", "&amp;").replace("<", "&lt;").replace("\n", "<br>") + "</html>");
        update = () -> {
            java.io.File dir = baseDir.get();
            String basedir = dir == null ? System.getProperty("user.home") : dir.getPath();
            basedir = basedir.replace("\\", "/").replaceAll("/+$", "");
            String t = field.getText().replace("\\", "/");
            if (t.trim().isEmpty()) {
                preview.setText(Messages.FILENAME_PREVIEW + ": " + Messages.FILENAME_NO_FORMAT);
                return;
            }
            for (String[] v : vars) {
                t = t.replaceAll("(?i)" + java.util.regex.Pattern.quote(v[0]), java.util.regex.Matcher.quoteReplacement(v[1]));
            }
            preview.setText(Messages.FILENAME_PREVIEW + ": " + basedir + "/" + t.replaceAll("^/+", "") + ".pdf");
        };
        update.run();
        field.getDocument().addDocumentListener(new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent e) {
                update.run();
            }

            public void removeUpdate(javax.swing.event.DocumentEvent e) {
                update.run();
            }

            public void changedUpdate(javax.swing.event.DocumentEvent e) {
                update.run();
            }
        });

        //the preview in a colored box
        preview.setOpaque(true);
        preview.setBackground(mpv5.ui.modern.ModernTheme.accentSoft());
        preview.setForeground(mpv5.ui.modern.ModernTheme.foreground());
        preview.setBorder(javax.swing.BorderFactory.createCompoundBorder(
                javax.swing.BorderFactory.createLineBorder(mpv5.ui.modern.ModernTheme.accent()),
                javax.swing.BorderFactory.createEmptyBorder(6, 8, 6, 8)));
        //full width, natural height (the bean's text field has a fixed height of 20px)
        field.setPreferredSize(null);

        //link to the documentation
        javax.swing.JLabel wiki = new javax.swing.JLabel("<html><a href=''>" + Messages.FILENAME_WIKI + "</a></html>");
        wiki.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
        wiki.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                try {
                    java.awt.Desktop.getDesktop().browse(new java.net.URI(WIKI_FILENAMES));
                } catch (Exception ex) {
                    Log.Debug(FilenamePattern.class, ex);
                }
            }
        });
        wiki.setToolTipText(WIKI_FILENAMES);

        java.awt.GridBagConstraints gc = new java.awt.GridBagConstraints();
        gc.gridx = 0;
        gc.gridy = 0;
        gc.gridwidth = 2;
        gc.weightx = 1;
        gc.fill = java.awt.GridBagConstraints.HORIZONTAL;
        gc.anchor = java.awt.GridBagConstraints.NORTHWEST;
        gc.insets = new java.awt.Insets(0, 0, mpv5.ui.modern.ModernTheme.px(6), 0);
        add(mpv5.ui.modern.Applets.plainHint(Messages.FILENAME_SHORT.toString()), gc);
        //the field itself, with the labels of the rows below in one column
        mpv5.ui.modern.ModernTheme.roomy(field);
        filenameRow(gc, Messages.FILENAME_NAME.toString(), field);
        gc.gridy++;
        gc.gridx = 0;
        gc.insets = new java.awt.Insets(mpv5.ui.modern.ModernTheme.px(6), 0, mpv5.ui.modern.ModernTheme.px(10), 0);
        add(preview, gc);

        //examples: replace the format
        String[] examples = {"[YEAR]/[type]/[cname]", "[type]/[cname]_[contact.cname]", "[contact.cname]/[YEAR]/[cname]", "[cname]"};
        javax.swing.JPanel ex = chips();
        for (final String e : examples) {
            javax.swing.JButton b = chip(e);
            b.addActionListener(x -> {
                field.setText(e);
                field.requestFocusInWindow();
            });
            ex.add(b);
        }
        filenameRow(gc, Messages.FILENAME_EXAMPLES.toString(), ex);

        //the variables, by group: inserted at the cursor
        Object[][] groups = {
            {Messages.FILENAME_G_DOCUMENT, 0, 2},
            {Messages.FILENAME_G_CONTACT, 2, 7},
            {Messages.FILENAME_G_TODAY, 7, 14},
            {Messages.FILENAME_G_DOCDATE, 14, 16},
            {Messages.FILENAME_G_OTHER, 16, vars.length}};
        gc.gridy++;
        javax.swing.JLabel insertLabel = new javax.swing.JLabel(Messages.FILENAME_INSERT.toString());
        insertLabel.setFont(mpv5.ui.modern.ModernTheme.font(0, java.awt.Font.BOLD));
        gc.gridx = 0;
        gc.gridwidth = 2;
        gc.insets = new java.awt.Insets(mpv5.ui.modern.ModernTheme.px(4), 0, mpv5.ui.modern.ModernTheme.px(4), 0);
        add(insertLabel, gc);
        for (Object[] g : groups) {
            javax.swing.JPanel row = chips();
            if (g[0] == Messages.FILENAME_G_DOCUMENT) {
                javax.swing.JButton slash = chip(Messages.FILENAME_FOLDER.toString());
                slash.addActionListener(x -> insert(field, "/"));
                row.add(slash);
            }
            for (int i = (Integer) g[1]; i < (Integer) g[2] && i < vars.length; i++) {
                final String token = vars[i][0];
                javax.swing.JButton b = chip(token);
                b.setToolTipText(vars[i][1]);
                b.addActionListener(x -> insert(field, token));
                row.add(b);
            }
            filenameRow(gc, g[0].toString(), row);
        }
        gc.gridy++;
        gc.gridx = 0;
        gc.gridwidth = 2;
        gc.insets = new java.awt.Insets(mpv5.ui.modern.ModernTheme.px(6), 0, 0, 0);
        add(wiki, gc);
    }

    private void filenameRow(java.awt.GridBagConstraints gc, String label, javax.swing.JComponent row) {
        gc.gridy++;
        gc.gridx = 0;
        gc.gridwidth = 1;
        gc.weightx = 0;
        gc.insets = new java.awt.Insets(mpv5.ui.modern.ModernTheme.px(3), 0, 0, mpv5.ui.modern.ModernTheme.px(8));
        javax.swing.JLabel l = new javax.swing.JLabel(label);
        l.setForeground(mpv5.ui.modern.ModernTheme.muted());
        add(l, gc);
        gc.gridx = 1;
        gc.weightx = 1;
        gc.insets = new java.awt.Insets(0, 0, 0, 0);
        add(row, gc);
        gc.gridwidth = 2;
    }

    private static javax.swing.JPanel chips() {
        javax.swing.JPanel p = new javax.swing.JPanel(new mpv5.ui.modern.WrapLayout(java.awt.FlowLayout.LEFT, mpv5.ui.modern.ModernTheme.px(4), mpv5.ui.modern.ModernTheme.px(2)));
        p.setOpaque(false);
        return p;
    }

    private static javax.swing.JButton chip(String text) {
        javax.swing.JButton b = new javax.swing.JButton(text);
        b.setFont(mpv5.ui.modern.ModernTheme.font(-1, java.awt.Font.PLAIN));
        b.setMargin(new java.awt.Insets(mpv5.ui.modern.ModernTheme.px(1), mpv5.ui.modern.ModernTheme.px(6), mpv5.ui.modern.ModernTheme.px(1), mpv5.ui.modern.ModernTheme.px(6)));
        b.setFocusable(false);
        return b;
    }

    private static void insert(javax.swing.JTextField field, String text) {
        field.replaceSelection(text);
        field.requestFocusInWindow();
    }

    private static final String WIKI_FILENAMES = "https://github.com/anti43/openyabs/wiki/File-name-defaults-(EN)";

    /**
     * Shows the preview again (e.g. after the base folder changed)
     */
    public void updatePreview() {
        update.run();
    }

    /**
     * @return the pattern in the field
     */
    public String getPattern() {
        return field.getText();
    }

    /**
     * Loads the pattern of the current user
     */
    public void load() {
        String s = User.getCurrentUser().getProperties().getProperty(KEY);
        field.setText(s == null ? "" : s);
    }

    /**
     * Saves the pattern for the current user
     */
    public void save() {
        User.getCurrentUser().getProperties().changeProperty(KEY, field.getText().replace("\\", "/"));
        User.getCurrentUser().saveProperties();
    }
}
