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
import java.awt.Font;
import java.awt.GridLayout;
import java.awt.Rectangle;
import java.awt.datatransfer.DataFlavor;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextField;
import javax.swing.JToggleButton;
import javax.swing.ListCellRenderer;
import javax.swing.ListSelectionModel;
import javax.swing.Scrollable;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.TransferHandler;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import mpv5.data.PropertyStore;
import mpv5.globals.Messages;
import mpv5.handler.PluginUpdateCheck;
import mpv5.handler.PluginUpdateCheck.Available;
import mpv5.handler.PluginUpdateCheck.Catalog;
import mpv5.handler.UpdateCheck;
import mpv5.logging.Log;
import mpv5.plugin.ExtensionManager;
import mpv5.plugin.ExtensionManager.Installed;
import mpv5.plugin.ExtensionManager.State;
import mpv5.plugin.builtin.UpdateManager;
import mpv5.ui.dialogs.ControlApplet;
import mpv5.ui.dialogs.PluginUpdateNotice;
import mpv5.ui.dialogs.Popup;
import mpv5.ui.misc.RichList;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.ModernTheme;

/**
 * The plugin manager, laid out like the plugin manager of an IDE: at the top
 * the tabs "Installed" and "Available" (the catalog of the latest release) and
 * a menu to add a plugin; on the left a search field, a filter and the list of
 * plugins; on the right the details of the selected plugin with its actions
 * (enable, disable, reload, update, edit, remove), its setup and settings and
 * its commands. The classic plugins of the database are an entry of the list.
 * A jar or .groovy file dropped on the page is installed.
 */
public final class ControlPanel_Plugins extends JPanel implements ControlApplet {

    private static final long serialVersionUID = 1L;
    private static final String CLASSIC_KEY = "classic";
    private static volatile String pendingSelection;
    private static ControlPanel_Plugins live;
    public final String UNAME = "plugins";

    /**
     * The filters of the installed plugins
     */
    enum Filter {
        ALL(Messages.PLUGINS_FILTER_ALL),
        ENABLED(Messages.PLUGINS_FILTER_ENABLED),
        DISABLED(Messages.PLUGINS_FILTER_DISABLED),
        BUILTIN(Messages.PLUGINS_FILTER_BUILTIN),
        EXTERNAL(Messages.PLUGINS_FILTER_EXTERNAL),
        FAILED(Messages.PLUGINS_FILTER_FAILED),
        UPDATES(Messages.PLUGINS_FILTER_UPDATES);

        private final Messages label;

        Filter(Messages label) {
            this.label = label;
        }

        boolean accepts(Installed i) {
            switch (this) {
                case ENABLED:
                    return i.getState() != State.DISABLED;
                case DISABLED:
                    return i.getState() == State.DISABLED;
                case BUILTIN:
                    return i.isBuiltIn();
                case EXTERNAL:
                    return !i.isBuiltIn();
                case FAILED:
                    return i.getState() == State.FAILED;
                case UPDATES:
                    return PluginUpdateCheck.lastFor(i.id()) != null;
                default:
                    return true;
            }
        }

        @Override
        public String toString() {
            return label.toString();
        }
    }

    /**
     * An entry of the list: an installed plugin, a plugin of the catalog or
     * the classic plugins
     */
    static final class Item {

        final Installed installed;
        final Available available;
        final boolean classic;

        Item(Installed installed, Available available, boolean classic) {
            this.installed = installed;
            this.available = available;
            this.classic = classic;
        }

        String key() {
            if (classic) {
                return CLASSIC_KEY;
            }
            return installed != null && available == null ? "i:" + installed.id() : "a:" + available.id;
        }
    }

    /**
     * A heading or a message in the list (not selectable)
     */
    static final class Heading {

        final String text;
        final boolean message;
        final Color color;

        Heading(String text, boolean message, Color color) {
            this.text = text;
            this.message = message;
            this.color = color;
        }
    }

    private final ExtensionManager manager = ExtensionManager.instance();
    private final Runnable refresh = () -> SwingUtilities.invokeLater(this::refresh);
    private final JToggleButton installedTab = new JToggleButton();
    private final JToggleButton availableTab = new JToggleButton(Messages.PLUGINS_TAB_AVAILABLE.toString());
    private final JTextField search = ModernTheme.roomy(new JTextField());
    private final JComboBox<Filter> filter = new JComboBox<Filter>(Filter.values());
    private final DefaultListModel<Object> model = new DefaultListModel<Object>();
    private final JList<Object> list = new JList<Object>(model) {
        private static final long serialVersionUID = 1L;

        @Override
        public boolean getScrollableTracksViewportWidth() {
            //long descriptions are cut, the list does not scroll sideways
            return true;
        }
    };
    private final Details details = new Details();
    private final JScrollPane detailsScroll = new JScrollPane(details);
    private final JLabel availableSource = new JLabel();
    private final JButton refreshCatalog = new JButton(Messages.PLUGINS_AVAILABLE_LOAD.toString());
    private final JButton updatesButton;
    private final JPanel actions;
    private Component classicPage;
    private boolean classicFailed;
    private String selectedKey;
    private boolean updating;
    private boolean wasUpdatePluginActive;

    public ControlPanel_Plugins() {
        super(new BorderLayout(0, ModernTheme.px(8)));
        setOpaque(false);
        setBorder(ModernTheme.padding(12, 14));
        manager.discover();

        add(toolbar(), BorderLayout.NORTH);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, side(), detailsPane());
        split.setBorder(BorderFactory.createLineBorder(ModernTheme.border()));
        split.setDividerSize(ModernTheme.px(5));
        split.setDividerLocation(ModernTheme.px(290));
        split.setResizeWeight(0);
        split.setContinuousLayout(true);
        split.setOpaque(false);
        split.setPreferredSize(new Dimension(ModernTheme.px(820), ModernTheme.px(540)));
        split.setMinimumSize(new Dimension(ModernTheme.px(480), ModernTheme.px(320)));
        add(split, BorderLayout.CENTER);

        JLabel folder = new JLabel(String.format(Messages.PLUGINS_FOLDER.toString(), manager.folder().getAbsolutePath()));
        folder.setForeground(ModernTheme.muted());
        folder.setFont(ModernTheme.font(-1, Font.PLAIN));
        availableSource.setForeground(ModernTheme.muted());
        availableSource.setFont(ModernTheme.font(-1, Font.PLAIN));
        JPanel south = new JPanel(new BorderLayout());
        south.setOpaque(false);
        south.add(folder, BorderLayout.WEST);
        south.add(availableSource, BorderLayout.EAST);
        add(south, BorderLayout.SOUTH);

        //drop a jar or a .groovy file to install it
        setTransferHandler(new TransferHandler() {
            private static final long serialVersionUID = 1L;

            @Override
            public boolean canImport(TransferSupport s) {
                return s.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
            }

            @Override
            @SuppressWarnings("unchecked")
            public boolean importData(TransferSupport s) {
                try {
                    for (File f : (List<File>) s.getTransferable().getTransferData(DataFlavor.javaFileListFlavor)) {
                        install(f);
                    }
                    return true;
                } catch (Exception e) {
                    Log.Debug(this, e);
                    return false;
                }
            }
        });

        JButton openFolder = new JButton(Messages.PLUGINS_OPEN_FOLDER.toString());
        openFolder.addActionListener(e -> open(manager.folder()));
        updatesButton = new JButton(Messages.PLUGIN_UPDATE_CHECK_NOW.toString());
        updatesButton.setToolTipText(Messages.PLUGIN_UPDATE_HINT.toString());
        updatesButton.addActionListener(e -> PluginUpdateNotice.checkNow(this));
        actions = Applets.actionBar(new JComponent[]{openFolder}, new JComponent[]{updatesButton});

        refresh();
    }

    // ------------------------------------------------------------------ layout
    private JComponent toolbar() {
        ButtonGroup g = new ButtonGroup();
        g.add(installedTab);
        g.add(availableTab);
        installedTab.setSelected(true);
        installedTab.setName("installedTab");
        availableTab.setName("availableTab");
        installedTab.putClientProperty("JButton.buttonType", "segmented");
        availableTab.putClientProperty("JButton.buttonType", "segmented");
        installedTab.putClientProperty("JButton.segmentPosition", "first");
        availableTab.putClientProperty("JButton.segmentPosition", "last");
        installedTab.addActionListener(e -> {
            selectedKey = null;
            refresh();
        });
        availableTab.addActionListener(e -> {
            selectedKey = null;
            maybeAutoLoadCatalog();
            refresh();
        });
        JPanel tabs = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        tabs.setOpaque(false);
        tabs.add(installedTab);
        tabs.add(availableTab);

        refreshCatalog.setToolTipText(Messages.PLUGINS_AVAILABLE_HINT.toString());
        refreshCatalog.addActionListener(e -> PluginUpdateNotice.loadCatalog(this, true));

        final JPopupMenu addMenu = new JPopupMenu();
        addMenu.add(menuItem(Messages.PLUGINS_NEW_GROOVY.toString(), this::newGroovy));
        addMenu.add(menuItem(Messages.PLUGINS_IMPORT_GROOVY.toString(),
                () -> chooseAndInstall(Messages.PLUGINS_GROOVY_FILES.toString(), "groovy")));
        addMenu.add(menuItem(Messages.PLUGINS_IMPORT_JAR.toString(),
                () -> chooseAndInstall(Messages.PLUGINS_JAR_FILES.toString(), "jar")));
        addMenu.addSeparator();
        addMenu.add(menuItem(Messages.PLUGINS_OPEN_FOLDER.toString(), () -> open(manager.folder())));
        final JButton add = new JButton(Messages.PLUGINS_ADD.toString() + " ▾");
        add.setName("addPlugin");
        add.setToolTipText(Messages.PLUGINS_HINT.toString());
        add.addActionListener(e -> addMenu.show(add, 0, add.getHeight()));

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(6), 0));
        right.setOpaque(false);
        right.add(refreshCatalog);
        right.add(add);

        JPanel bar = new JPanel(new BorderLayout());
        bar.setOpaque(false);
        bar.add(tabs, BorderLayout.WEST);
        bar.add(right, BorderLayout.EAST);
        return bar;
    }

    private static JMenuItem menuItem(String text, Runnable r) {
        JMenuItem i = new JMenuItem(text);
        i.addActionListener(e -> r.run());
        return i;
    }

    private JComponent side() {
        JPanel side = new JPanel(new BorderLayout(0, ModernTheme.px(6)));
        side.setBackground(ModernTheme.cardBackground());
        side.setBorder(ModernTheme.padding(8, 8));
        search.setName("pluginSearch");
        search.putClientProperty("JTextField.placeholderText", Messages.PLUGINS_SEARCH.toString());
        search.putClientProperty("JTextField.showClearButton", Boolean.TRUE);
        search.setToolTipText(Messages.PLUGINS_SEARCH.toString());
        search.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                if (!updating) {
                    refresh();
                }
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                if (!updating) {
                    refresh();
                }
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                if (!updating) {
                    refresh();
                }
            }
        });
        filter.setName("pluginFilter");
        filter.addActionListener(e -> {
            if (!updating) {
                refresh();
            }
        });
        JPanel top = new JPanel(new BorderLayout(0, ModernTheme.px(6)));
        top.setOpaque(false);
        top.add(search, BorderLayout.NORTH);
        top.add(filter, BorderLayout.SOUTH);
        side.add(top, BorderLayout.NORTH);

        list.setName("pluginList");
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer(new Renderer());
        list.setOpaque(false);
        list.addListSelectionListener(e -> {
            if (e.getValueIsAdjusting() || updating) {
                return;
            }
            Object o = list.getSelectedValue();
            if (o instanceof Item) {
                selectedKey = ((Item) o).key();
                showDetails((Item) o);
            } else if (o != null) {
                //a heading: back to the selected plugin
                restoreSelection();
            }
        });
        JScrollPane ls = new JScrollPane(list);
        ls.setHorizontalScrollBarPolicy(JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        ls.setBorder(BorderFactory.createEmptyBorder());
        ls.setOpaque(false);
        ls.getViewport().setOpaque(false);
        ls.setMinimumSize(new Dimension(ModernTheme.px(200), ModernTheme.px(100)));
        side.add(ls, BorderLayout.CENTER);
        side.setMinimumSize(new Dimension(ModernTheme.px(220), ModernTheme.px(100)));
        return side;
    }

    private JComponent detailsPane() {
        detailsScroll.setBorder(BorderFactory.createEmptyBorder());
        detailsScroll.getViewport().setBackground(ModernTheme.background());
        detailsScroll.getVerticalScrollBar().setUnitIncrement(ModernTheme.px(16));
        detailsScroll.setMinimumSize(new Dimension(ModernTheme.px(260), ModernTheme.px(100)));
        return detailsScroll;
    }

    // ------------------------------------------------------------------ selection from outside
    /**
     * Selects the plugin the next time the manager is shown (or now, if it is
     * shown)
     *
     * @param pluginId the id of the plugin, null: none
     */
    public static void requestSelection(String pluginId) {
        pendingSelection = pluginId;
        final ControlPanel_Plugins p = live;
        if (p != null && pluginId != null) {
            SwingUtilities.invokeLater(p::refresh);
        }
    }

    @Override
    public void addNotify() {
        super.addNotify();
        live = this;
        manager.addChangeListener(refresh);
        PluginUpdateNotice.addListener(refresh);
        maybeAutoLoadCatalog();
        refresh();
    }

    @Override
    public void removeNotify() {
        if (live == this) {
            live = null;
        }
        manager.removeChangeListener(refresh);
        PluginUpdateNotice.removeListener(refresh);
        super.removeNotify();
    }

    private void maybeAutoLoadCatalog() {
        if (UpdateManager.isActive()
                && PluginUpdateCheck.lastCatalog() == null
                && UpdateCheck.isSwitchedOn()
                && !PluginUpdateNotice.isCatalogLoading()
                && !PluginUpdateNotice.isCatalogFailed()) {
            PluginUpdateNotice.loadCatalog(this, false);
        }
    }

    // ------------------------------------------------------------------ the list
    private void refresh() {
        String wanted = pendingSelection;
        if (wanted != null) {
            pendingSelection = null;
            installedTab.setSelected(true);
            updating = true;
            try {
                search.setText("");
                filter.setSelectedItem(Filter.ALL);
            } finally {
                updating = false;
            }
            selectedKey = "i:" + wanted;
        }

        boolean active = UpdateManager.isActive();
        availableTab.setVisible(active);
        updatesButton.setVisible(active);
        if (!active) {
            wasUpdatePluginActive = false;
            if (availableTab.isSelected()) {
                installedTab.setSelected(true);
                selectedKey = null;
            }
        } else {
            if (!wasUpdatePluginActive && isDisplayable()) {
                maybeAutoLoadCatalog();
            }
            wasUpdatePluginActive = true;
        }
        boolean available = availableTab.isSelected();
        filter.setVisible(!available);
        refreshCatalog.setVisible(available);

        List<Installed> all = manager.list();
        installedTab.setText(String.format(Messages.PLUGINS_TAB_INSTALLED.toString(), all.size()));
        String needle = search.getText() == null ? "" : search.getText().trim().toLowerCase(Locale.ROOT);

        List<Object> rows = available ? availableRows(all, needle) : installedRows(all, needle);

        updating = true;
        Item selected = null;
        try {
            model.clear();
            for (Object o : rows) {
                model.addElement(o);
                if (o instanceof Item && ((Item) o).key().equals(selectedKey)) {
                    selected = (Item) o;
                }
            }
            if (selected != null) {
                list.setSelectedValue(selected, true);
            } else {
                list.clearSelection();
            }
        } finally {
            updating = false;
        }
        showDetails(selected);
        revalidate();
        repaint();
    }

    private List<Object> installedRows(List<Installed> all, String needle) {
        Filter f = (Filter) filter.getSelectedItem();
        if (f == null) {
            f = Filter.ALL;
        }
        List<Installed> sorted = new ArrayList<Installed>(all);
        Collections.sort(sorted, (a, b) -> ExtensionManager.name(a).compareToIgnoreCase(ExtensionManager.name(b)));
        List<Object> builtIn = new ArrayList<Object>();
        List<Object> external = new ArrayList<Object>();
        for (Installed i : sorted) {
            if (!f.accepts(i) || !matches(needle, ExtensionManager.name(i), safe(() -> i.extension.description()),
                    i.id(), safe(() -> i.extension.author()), i.jar == null ? "" : i.jar.getName())) {
                continue;
            }
            (i.isBuiltIn() ? builtIn : external).add(new Item(i, null, false));
        }
        List<Object> rows = new ArrayList<Object>();
        if (!builtIn.isEmpty()) {
            rows.add(new Heading(Messages.PLUGINS_SYSTEM.toString(), false, null));
            rows.addAll(builtIn);
        }
        if (!external.isEmpty()) {
            rows.add(new Heading(Messages.PLUGINS_SECTION_EXTERNAL.toString(), false, null));
            rows.addAll(external);
        }
        if (f == Filter.ALL && matches(needle, Messages.PLUGINS_CLASSIC.toString(), Messages.PLUGINS_CLASSIC_HINT.toString())) {
            rows.add(new Heading(Messages.PLUGINS_CLASSIC.toString(), false, null));
            rows.add(new Item(null, null, true));
        }
        if (all.isEmpty()) {
            rows.add(0, new Heading(Messages.PLUGINS_NONE.toString(), true, null));
        } else if (builtIn.isEmpty() && external.isEmpty()) {
            rows.add(0, new Heading(Messages.PLUGINS_NO_MATCH.toString(), true, null));
        }
        return rows;
    }

    private List<Object> availableRows(List<Installed> all, String needle) {
        Map<String, Installed> installedById = new HashMap<String, Installed>();
        for (Installed i : all) {
            installedById.put(i.id(), i);
        }
        List<Object> rows = new ArrayList<Object>();
        Catalog catalog = PluginUpdateCheck.lastCatalog();
        boolean loading = PluginUpdateNotice.isCatalogLoading();
        refreshCatalog.setEnabled(!loading);
        refreshCatalog.setText(loading ? Messages.PLUGINS_AVAILABLE_LOADING.toString()
                : catalog == null ? Messages.PLUGINS_AVAILABLE_LOAD.toString()
                : Messages.PLUGINS_AVAILABLE_REFRESH.toString());
        availableSource.setVisible(catalog != null);
        if (catalog != null) {
            availableSource.setText(String.format(Messages.PLUGINS_AVAILABLE_SOURCE.toString(), catalog.yabsVersion));
        }
        if (loading && catalog == null) {
            rows.add(new Heading(Messages.PLUGINS_AVAILABLE_LOADING.toString(), true, null));
        } else if (catalog == null) {
            rows.add(PluginUpdateNotice.isCatalogFailed()
                    ? new Heading(Messages.UPDATE_CHECK_FAILED.toString(), true, RichList.RED)
                    : new Heading(Messages.PLUGINS_AVAILABLE_HINT.toString(), true, null));
        } else {
            int listed = 0;
            for (Available a : catalog.plugins) {
                Installed inst = installedById.get(a.id);
                if (inst != null && inst.isBuiltIn()) {
                    continue;
                }
                listed++;
                if (matches(needle, a.name, a.description, a.id, a.author, a.jar)) {
                    rows.add(new Item(inst, a, false));
                }
            }
            if (listed == 0) {
                rows.add(new Heading(Messages.PLUGINS_AVAILABLE_NONE.toString(), true, null));
            } else if (rows.isEmpty()) {
                rows.add(new Heading(Messages.PLUGINS_NO_MATCH.toString(), true, null));
            }
        }
        return rows;
    }

    static boolean matches(String needle, String... texts) {
        if (needle == null || needle.isEmpty()) {
            return true;
        }
        StringBuilder b = new StringBuilder();
        for (String t : texts) {
            if (t != null) {
                b.append(t.toLowerCase(Locale.ROOT)).append(' ');
            }
        }
        String hay = b.toString();
        for (String part : needle.split("\\s+")) {
            if (!hay.contains(part)) {
                return false;
            }
        }
        return true;
    }

    private void restoreSelection() {
        updating = true;
        try {
            list.clearSelection();
            for (int i = 0; i < model.size(); i++) {
                Object o = model.get(i);
                if (o instanceof Item && ((Item) o).key().equals(selectedKey)) {
                    list.setSelectedIndex(i);
                    break;
                }
            }
        } finally {
            updating = false;
        }
    }

    // ------------------------------------------------------------------ the details
    private void showDetails(Item item) {
        details.clear();
        if (item == null) {
            emptyDetails();
        } else if (item.classic) {
            classicDetails();
        } else if (item.available != null) {
            availableDetails(item.available, item.installed);
        } else {
            installedDetails(item.installed);
        }
        details.revalidate();
        details.repaint();
        SwingUtilities.invokeLater(() -> detailsScroll.getViewport().setViewPosition(new java.awt.Point(0, 0)));
    }

    private void emptyDetails() {
        details.line(ModernTheme.heading(Messages.PLUGINS_ADD.toString()));
        details.gap(4);
        details.line(Applets.hint(Messages.PLUGINS_HINT.toString()));
        details.gap(10);
        JPanel add = new JPanel(new GridLayout(0, 1, 0, ModernTheme.px(8)));
        add.setOpaque(false);
        add.add(tile(Messages.PLUGINS_NEW_GROOVY.toString(), Messages.PLUGINS_NEW_GROOVY_HINT.toString(), RichList.GREEN, "G", this::newGroovy));
        add.add(tile(Messages.PLUGINS_IMPORT_GROOVY.toString(), Messages.PLUGINS_IMPORT_GROOVY_HINT.toString(), RichList.GREEN, "G",
                () -> chooseAndInstall(Messages.PLUGINS_GROOVY_FILES.toString(), "groovy")));
        add.add(tile(Messages.PLUGINS_IMPORT_JAR.toString(), Messages.PLUGINS_IMPORT_JAR_HINT.toString(), RichList.PURPLE, "J",
                () -> chooseAndInstall(Messages.PLUGINS_JAR_FILES.toString(), "jar")));
        details.line(add);
        details.gap(12);
        details.line(Applets.hint(Messages.PLUGINS_SELECT_HINT.toString()));
    }

    private void classicDetails() {
        details.line(title(new RichList.Badge("C", ModernTheme.muted(), ModernTheme.px(44)), Messages.PLUGINS_CLASSIC.toString(), null));
        details.gap(8);
        details.line(Applets.hint(Messages.PLUGINS_CLASSIC_HINT.toString()));
        details.gap(10);
        if (classicPage == null && !classicFailed) {
            try {
                ControlPanel_ClassicPlugins old = new ControlPanel_ClassicPlugins();
                JPanel page = new JPanel(new BorderLayout());
                page.setOpaque(false);
                page.add(old, BorderLayout.CENTER);
                Component oldActions = old.getAndRemoveActionPanel();
                if (oldActions != null) {
                    page.add(oldActions, BorderLayout.SOUTH);
                }
                classicPage = page;
            } catch (Throwable t) {
                Log.Debug(this, t);
                classicFailed = true;
            }
        }
        if (classicPage != null) {
            details.line((JComponent) classicPage);
        } else {
            details.line(Applets.hint(Messages.NOT_POSSIBLE.toString()));
        }
    }

    private void installedDetails(final Installed i) {
        boolean groovy = i.jar != null && i.jar.getName().endsWith(".groovy");
        String version = safe(() -> i.extension.version());
        String author = safe(() -> i.extension.author());
        String source = i.isBuiltIn() ? Messages.PLUGINS_BUILTIN.toString() : i.jar.getName();
        String sub = join(version.isEmpty() ? "" : String.format(Messages.PLUGINS_VERSION.toString(), version), author, source);
        details.line(title(badge(i, ModernTheme.px(44)), ExtensionManager.name(i), sub));
        details.gap(6);

        JLabel state = new JLabel(stateText(i.getState()));
        state.setName("pluginState");
        state.setForeground(stateColor(i.getState()));
        state.setFont(ModernTheme.font(-1, Font.BOLD));
        details.line(state);
        details.gap(4);
        details.line(license(safe(() -> i.extension.license())));
        details.gap(8);

        //the actions
        JPanel buttons = flow();
        JButton on = new JButton(i.getState() == State.DISABLED ? Messages.PLUGINS_ENABLE.toString() : Messages.PLUGINS_DISABLE.toString());
        on.setName("toggle");
        on.addActionListener(e -> manager.setEnabled(i, i.getState() == State.DISABLED));
        buttons.add(on);
        if (i.getState() != State.DISABLED) {
            JButton reload = new JButton(Messages.PLUGINS_RELOAD.toString());
            reload.addActionListener(e -> manager.reload(i));
            buttons.add(reload);
        }
        final PluginUpdateCheck.Update update = PluginUpdateCheck.lastFor(i.id());
        if (update != null && update.installable()) {
            boolean busy = PluginUpdateNotice.isInstalling(i.id());
            JButton install = new JButton(busy ? Messages.PLUGINS_INSTALLING.toString() : Messages.PLUGIN_UPDATE_BUTTON.toString());
            install.setEnabled(!busy);
            install.setToolTipText(String.format(Messages.PLUGIN_UPDATE_LINE.toString(), update.name, update.version, update.installedVersion));
            install.addActionListener(e -> {
                install.setEnabled(false);
                PluginUpdateNotice.install(this, Collections.singletonList(update));
            });
            buttons.add(install);
        }
        if (groovy) {
            JButton edit = new JButton(Messages.PLUGINS_EDIT.toString());
            edit.addActionListener(e -> edit(i.jar));
            buttons.add(edit);
        }
        if (!i.isBuiltIn()) {
            JButton remove = Applets.danger(new JButton(Messages.PLUGINS_REMOVE.toString()));
            remove.addActionListener(e -> {
                if (Popup.Y_N_dialog(String.format(Messages.PLUGINS_REALLY_REMOVE.toString(), i.jar.getName()))) {
                    manager.uninstall(i);
                }
            });
            buttons.add(remove);
        }
        details.line(buttons);

        if (update != null) {
            details.gap(6);
            JLabel up = new JLabel(String.format(Messages.PLUGIN_UPDATE_AVAILABLE.toString(), update.version));
            up.setForeground(ModernTheme.accent());
            up.setFont(ModernTheme.font(-1, Font.BOLD));
            details.line(up);
        }
        if (i.getState() == State.FAILED && i.getError() != null) {
            details.gap(6);
            JComponent err = Applets.plainHint(i.getError());
            err.setForeground(RichList.RED);
            details.line(err);
        }

        String desc = safe(() -> i.extension.description());
        if (!desc.isEmpty()) {
            details.gap(12);
            details.line(text(desc));
        }
        screenshots("i:" + i.id(), ExtensionManager.screenshots(i));

        //setup and settings
        List<JComponent> setup = new ArrayList<JComponent>();
        for (final ExtensionManager.Command c : manager.commands()) {
            if (c.owner.equals(i.id()) && c.setup) {
                setup.add(link(Messages.PLUGINS_SETUP.toString() + " …", c.description, c.action));
            }
        }
        for (final ExtensionManager.Page p : manager.pages()) {
            if (p.owner.equals(i.id()) && !p.setup) {
                setup.add(link(String.format(Messages.PLUGINS_SETTINGS_PAGE.toString(), p.title) + " …", p.description,
                        () -> openSettingsPage(p.title)));
            }
        }
        if (!setup.isEmpty()) {
            details.gap(14);
            details.line(section(Messages.PLUGINS_SETTINGS.toString()));
            JPanel row = flow();
            for (JComponent c : setup) {
                row.add(c);
            }
            details.line(row);
        }

        //the commands
        List<ExtensionManager.Command> cmds = new ArrayList<ExtensionManager.Command>();
        for (ExtensionManager.Command c : manager.commands()) {
            if (c.owner.equals(i.id()) && !c.setup) {
                cmds.add(c);
            }
        }
        if (!cmds.isEmpty()) {
            details.gap(14);
            details.line(section(Messages.PLUGINS_COMMANDS.toString()));
            for (final ExtensionManager.Command c : cmds) {
                JPanel row = new JPanel(new BorderLayout(ModernTheme.px(8), 0));
                row.setOpaque(false);
                row.add(link(mpv5.plugin.PluginMenu.shortTitle(c.title, ExtensionManager.name(i)), c.description, c.action), BorderLayout.WEST);
                if (!c.description.isEmpty()) {
                    JLabel d = new JLabel(c.description);
                    d.setForeground(ModernTheme.muted());
                    d.setFont(ModernTheme.font(-1, Font.PLAIN));
                    d.setMinimumSize(new Dimension(0, 0));
                    row.add(d, BorderLayout.CENTER);
                }
                details.line(row);
                details.gap(2);
            }
        }

        //where it comes from
        details.gap(14);
        String meta = i.id() + (i.jar == null ? "" : "  ·  " + i.jar.getAbsolutePath())
                + (i.getState() == State.RUNNING ? "  ·  " + String.format(Messages.PLUGINS_CONTRIBUTIONS.toString(), manager.contributions(i.id())) : "");
        details.line(Applets.plainHint(meta));
    }

    private void availableDetails(final Available a, final Installed installed) {
        String sub = join(String.format(Messages.PLUGINS_VERSION.toString(), a.version), a.author, a.jar);
        details.line(title(new RichList.Badge("J", RichList.PURPLE, ModernTheme.px(44)), a.name, sub));
        details.gap(6);
        details.line(license(a.license));
        details.gap(8);

        JPanel buttons = flow();
        if (PluginUpdateNotice.isInstalling(a.id)) {
            JButton busy = new JButton(Messages.PLUGINS_INSTALLING.toString());
            busy.setEnabled(false);
            buttons.add(busy);
        } else if (installed != null) {
            JLabel state = new JLabel(Messages.PLUGINS_ALREADY_INSTALLED.toString());
            state.setForeground(RichList.GREEN);
            state.setFont(ModernTheme.font(-1, Font.BOLD));
            buttons.add(state);
            String installedVersion = safe(() -> installed.extension.version());
            if (!installed.isBuiltIn() && installed.jar != null
                    && UpdateCheck.isNewer(a.version, installedVersion) && a.installable()) {
                JButton update = new JButton(Messages.PLUGIN_UPDATE_BUTTON.toString());
                update.setToolTipText(String.format(Messages.PLUGIN_UPDATE_LINE.toString(), a.name, a.version, installedVersion));
                update.addActionListener(e -> {
                    update.setEnabled(false);
                    PluginUpdateCheck.Update u = new PluginUpdateCheck.Update(
                            a.id, a.name, installedVersion, a.version, a.page,
                            a.download, a.jar, a.sums, a.assetName, a.minYabsVersion, installed.jar);
                    PluginUpdateNotice.install(this, Collections.singletonList(u));
                });
                buttons.add(update);
            }
            JButton show = new JButton(Messages.PLUGINS_DETAILS.toString());
            show.addActionListener(e -> {
                installedTab.setSelected(true);
                selectedKey = "i:" + installed.id();
                refresh();
            });
            buttons.add(show);
        } else if (a.installable()) {
            JButton install = new JButton(Messages.PLUGINS_INSTALL.toString());
            install.addActionListener(e -> {
                install.setEnabled(false);
                PluginUpdateNotice.installAvailable(this, a);
            });
            buttons.add(install);
        } else if (a.download == null) {
            JLabel noDl = new JLabel(Messages.PLUGIN_UPDATE_NO_DOWNLOAD.toString());
            noDl.setForeground(ModernTheme.muted());
            buttons.add(noDl);
        } else {
            JButton install = new JButton(Messages.PLUGINS_INSTALL.toString());
            install.setEnabled(false);
            if (a.minYabsVersion != null) {
                install.setToolTipText(String.format(Messages.PLUGIN_UPDATE_NEEDS_YABS.toString(), a.minYabsVersion));
            }
            buttons.add(install);
        }
        details.line(buttons);
        if (!a.isCompatible() && a.minYabsVersion != null) {
            details.gap(6);
            details.line(Applets.plainHint(String.format(Messages.PLUGIN_UPDATE_NEEDS_YABS.toString(), a.minYabsVersion)));
        }
        if (!a.description.isEmpty()) {
            details.gap(12);
            details.line(text(a.description));
        }
        List<java.net.URL> shots = new ArrayList<java.net.URL>();
        for (String s : a.screenshots) {
            java.net.URL u = ExtensionManager.screenshotUrl(s, null);
            if (u != null) {
                shots.add(u);
            }
        }
        screenshots("a:" + a.id, shots);
        details.gap(14);
        details.line(Applets.plainHint(a.id));
    }

    // ------------------------------------------------------------------ helpers
    private static JComponent title(javax.swing.Icon icon, String name, String sub) {
        JPanel p = new JPanel(new BorderLayout(ModernTheme.px(12), 0));
        p.setOpaque(false);
        p.add(new JLabel(icon), BorderLayout.WEST);
        JPanel t = new JPanel();
        t.setOpaque(false);
        t.setLayout(new BoxLayout(t, BoxLayout.Y_AXIS));
        JLabel n = new JLabel(name);
        n.setName("pluginName");
        n.setFont(ModernTheme.font(5, Font.BOLD));
        n.setForeground(ModernTheme.foreground());
        t.add(n);
        if (sub != null && !sub.isEmpty()) {
            JLabel s = new JLabel(sub);
            s.setForeground(ModernTheme.muted());
            s.setFont(ModernTheme.font(-1, Font.PLAIN));
            t.add(s);
        }
        p.add(t, BorderLayout.CENTER);
        return p;
    }

    private void screenshots(String key, List<java.net.URL> urls) {
        JComponent view = PluginScreenshots.view(key, urls);
        if (view != null) {
            details.gap(14);
            details.line(section(Messages.PLUGINS_SCREENSHOTS.toString()));
            details.gap(6);
            details.line(view);
        }
    }

    /**
     * @param license an SPDX identifier or a text
     * @return "License: ...", a link to the license text for an SPDX
     * identifier
     */
    static JComponent license(String license) {
        final String l = license == null ? "" : license.trim();
        JLabel lab = new JLabel(l.isEmpty() ? Messages.PLUGINS_LICENSE_NONE.toString()
                : String.format(Messages.PLUGINS_LICENSE.toString(), l));
        lab.setName("pluginLicense");
        lab.setFont(ModernTheme.font(-1, Font.PLAIN));
        lab.setForeground(ModernTheme.muted());
        final String url = licenseUrl(l);
        if (url != null) {
            lab.setText("<html>" + String.format(Messages.PLUGINS_LICENSE.toString(),
                    "<a href=''>" + l.replace("&", "&amp;").replace("<", "&lt;") + "</a>") + "</html>");
            lab.setToolTipText(url);
            lab.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
            lab.addMouseListener(new java.awt.event.MouseAdapter() {
                @Override
                public void mouseClicked(java.awt.event.MouseEvent e) {
                    try {
                        Desktop.getDesktop().browse(new java.net.URI(url));
                    } catch (Exception ex) {
                        Log.Debug(ControlPanel_Plugins.class, ex);
                        Popup.notice(url);
                    }
                }
            });
        }
        return lab;
    }

    /**
     * @param license
     * @return the page of the license, null if it is no SPDX identifier
     */
    static String licenseUrl(String license) {
        if (license == null || !license.matches("[A-Za-z0-9.+-]+")) {
            return null;
        }
        if (license.startsWith("GPL-3.0")) {
            return "https://www.gnu.org/licenses/gpl-3.0.html";
        }
        return "https://spdx.org/licenses/" + license + ".html";
    }

    private static JLabel section(String text) {
        JLabel l = ModernTheme.heading(text);
        l.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, ModernTheme.border()),
                BorderFactory.createEmptyBorder(0, 0, ModernTheme.px(4), 0)));
        return l;
    }

    private static JComponent text(String s) {
        JComponent t = Applets.plainHint(s);
        t.setForeground(ModernTheme.foreground());
        t.setFont(ModernTheme.font(0, Font.PLAIN));
        return t;
    }

    /**
     * @return a row of buttons, flush left, with a gap between them
     */
    private static JPanel flow() {
        JPanel p = new JPanel() {
            private static final long serialVersionUID = 1L;

            @Override
            protected void addImpl(Component comp, Object constraints, int index) {
                if (getComponentCount() > 0 && !(comp instanceof Box.Filler)) {
                    super.addImpl(Box.createHorizontalStrut(ModernTheme.px(6)), null, -1);
                }
                super.addImpl(comp, constraints, index);
            }
        };
        p.setLayout(new BoxLayout(p, BoxLayout.X_AXIS));
        p.setOpaque(false);
        return p;
    }

    private static JButton link(String text, String tip, Runnable action) {
        JButton b = new JButton(text);
        if (tip != null && !tip.isEmpty()) {
            b.setToolTipText(tip);
        }
        b.addActionListener(e -> action.run());
        return b;
    }

    private static String join(String... parts) {
        StringBuilder b = new StringBuilder();
        for (String p : parts) {
            if (p != null && !p.trim().isEmpty()) {
                if (b.length() > 0) {
                    b.append("  ·  ");
                }
                b.append(p.trim());
            }
        }
        return b.toString();
    }

    static RichList.Badge badge(Installed i, int size) {
        boolean groovy = i.jar != null && i.jar.getName().endsWith(".groovy");
        String kind = i.isBuiltIn() ? "Y" : groovy ? "G" : "J";
        Color kc = i.isBuiltIn() ? ModernTheme.accent() : groovy ? RichList.GREEN : RichList.PURPLE;
        if (i.getState() == State.DISABLED) {
            kc = ModernTheme.blend(kc, ModernTheme.cardBackground(), 0.55f);
        }
        return new RichList.Badge(kind, kc, size);
    }

    private static Color stateColor(State s) {
        return s == State.RUNNING ? RichList.GREEN : s == State.FAILED ? RichList.RED : ModernTheme.muted();
    }

    private static void openSettingsPage(String title) {
        for (mpv5.ui.panels.MPControlPanel.Entry e : mpv5.ui.panels.MPControlPanel.entries()) {
            if (e.isPanel(mpv5.ui.panels.MPControlPanel.PluginPage.class) && title.equals(e.title)) {
                mpv5.ui.panels.MPControlPanel.show(e);
                return;
            }
        }
    }

    /**
     * The details: a column as wide as the visible area
     */
    private static final class Details extends JPanel implements Scrollable {

        private static final long serialVersionUID = 1L;
        //the lines at the top, each as high as it needs
        private final JPanel column = new JPanel();

        Details() {
            super(new BorderLayout());
            setBackground(ModernTheme.background());
            setBorder(ModernTheme.padding(14, 18));
            column.setLayout(new BoxLayout(column, BoxLayout.Y_AXIS));
            column.setOpaque(false);
            add(column, BorderLayout.NORTH);
        }

        void clear() {
            column.removeAll();
        }

        void line(JComponent c) {
            c.setAlignmentX(LEFT_ALIGNMENT);
            if (!(c instanceof javax.swing.JTextArea)) {
                c.setMaximumSize(new Dimension(Integer.MAX_VALUE, c.getPreferredSize().height));
            }
            column.add(c);
        }

        void gap(int px) {
            column.add(Box.createVerticalStrut(ModernTheme.px(px)));
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle r, int o, int d) {
            return ModernTheme.px(16);
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle r, int o, int d) {
            return o == SwingConstants.VERTICAL ? r.height : r.width;
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return getParent() != null && getParent().getHeight() >= getPreferredSize().height;
        }
    }

    /**
     * Renders the plugins (badge, name and version, a line of description or
     * the state) and the headings of the list
     */
    private static final class Renderer implements ListCellRenderer<Object> {

        private final JPanel row = new JPanel(new BorderLayout(ModernTheme.px(10), 0));
        private final JLabel badge = new JLabel();
        private final JLabel name = new JLabel();
        private final JLabel line = new JLabel();
        private final JLabel tag = new JLabel();
        private final JLabel heading = new JLabel();

        Renderer() {
            JPanel text = new JPanel(new GridLayout(2, 1));
            text.setOpaque(false);
            text.add(name);
            text.add(line);
            name.setFont(ModernTheme.font(0, Font.BOLD));
            line.setFont(ModernTheme.font(-1, Font.PLAIN));
            tag.setFont(ModernTheme.font(-2, Font.BOLD));
            row.add(badge, BorderLayout.WEST);
            row.add(text, BorderLayout.CENTER);
            row.add(tag, BorderLayout.EAST);
            row.setBorder(ModernTheme.padding(6, 8));
            heading.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(10), ModernTheme.px(8), ModernTheme.px(4), ModernTheme.px(8)));
        }

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean selected, boolean focus) {
            if (value instanceof Heading) {
                Heading h = (Heading) value;
                heading.setText(h.message ? "<html>" + escape(h.text) + "</html>" : h.text.toUpperCase(Locale.getDefault()));
                heading.setFont(h.message ? ModernTheme.font(-1, Font.PLAIN) : ModernTheme.font(-2, Font.BOLD));
                heading.setForeground(h.color != null ? h.color : ModernTheme.muted());
                return heading;
            }
            Item item = (Item) value;
            String tagText = "";
            Color tagColor = ModernTheme.muted();
            if (item.classic) {
                badge.setIcon(new RichList.Badge("C", ModernTheme.muted(), ModernTheme.px(28)));
                name.setText(Messages.PLUGINS_CLASSIC.toString());
                line.setText(Messages.PLUGINS_CLASSIC_HINT.toString());
            } else if (item.available != null) {
                Available a = item.available;
                badge.setIcon(new RichList.Badge("J", RichList.PURPLE, ModernTheme.px(28)));
                name.setText(a.name + "  " + a.version);
                line.setText(a.description.isEmpty() ? a.author : a.description);
                if (item.installed != null) {
                    tagText = Messages.PLUGINS_ALREADY_INSTALLED.toString();
                    tagColor = RichList.GREEN;
                }
            } else {
                Installed i = item.installed;
                badge.setIcon(badge(i, ModernTheme.px(28)));
                String v = safe(() -> i.extension.version());
                name.setText(ExtensionManager.name(i) + (v.isEmpty() ? "" : "  " + v));
                String d = safe(() -> i.extension.description());
                line.setText(i.getState() == State.FAILED && i.getError() != null ? i.getError() : d);
                if (PluginUpdateCheck.lastFor(i.id()) != null) {
                    tagText = Messages.PLUGIN_UPDATE_BUTTON.toString();
                    tagColor = ModernTheme.accent();
                } else if (i.getState() != State.RUNNING) {
                    tagText = stateText(i.getState());
                    tagColor = stateColor(i.getState());
                }
            }
            tag.setText(tagText);
            tag.setForeground(tagColor);
            Color bg = selected ? list.getSelectionBackground() : list.getBackground();
            Color fg = selected ? list.getSelectionForeground() : ModernTheme.foreground();
            row.setOpaque(selected);
            row.setBackground(bg);
            name.setForeground(fg);
            line.setForeground(selected ? fg : ModernTheme.muted());
            if (selected) {
                tag.setForeground(fg);
            }
            row.setToolTipText(line.getText());
            return row;
        }

        private static String escape(String s) {
            return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }
    }

    private static String stateText(State s) {
        switch (s) {
            case RUNNING:
                return Messages.PLUGINS_RUNNING.toString();
            case FAILED:
                return Messages.PLUGINS_STATE_FAILED.toString();
            case DISABLED:
                return Messages.PLUGINS_DISABLED.toString();
            default:
                return Messages.PLUGINS_STOPPED.toString();
        }
    }

    private static String safe(java.util.function.Supplier<String> s) {
        try {
            String v = s.get();
            return v == null ? "" : v;
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * A button with a title, a line of explanation and a badge; the three of
     * them (new Groovy plugin, import Groovy, import jar) have the same size
     */
    private static JButton tile(String title, String hint, Color color, String badge, Runnable action) {
        JButton b = new JButton();
        b.setLayout(new BorderLayout(ModernTheme.px(10), 0));
        b.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(ModernTheme.border()), ModernTheme.padding(10, 12)));
        b.setHorizontalAlignment(JButton.LEFT);
        b.add(new JLabel(new RichList.Badge(badge, color, ModernTheme.px(28))), BorderLayout.WEST);
        JPanel text = new JPanel();
        text.setOpaque(false);
        text.setLayout(new BoxLayout(text, BoxLayout.Y_AXIS));
        JLabel t = new JLabel(title.replaceAll("\\.\\.\\.$", ""));
        t.setFont(ModernTheme.font(1, Font.BOLD));
        text.add(t);
        //a fixed width, so the hint wraps and the tiles stay of the same size
        JLabel h = new JLabel("<html><body style='width:" + ModernTheme.px(170) + "px'>" + hint.replace("&", "&amp;").replace("<", "&lt;") + "</html>");
        h.setForeground(ModernTheme.muted());
        h.setFont(ModernTheme.font(-1, Font.PLAIN));
        text.add(h);
        b.add(text, BorderLayout.CENTER);
        b.setToolTipText(title);
        b.getAccessibleContext().setAccessibleName(title);
        b.addActionListener(e -> action.run());
        return b;
    }

    private void chooseAndInstall(String description, String extension) {
        JFileChooser c = new JFileChooser();
        c.setFileFilter(new FileNameExtensionFilter(description, extension));
        if (c.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            install(c.getSelectedFile());
        }
    }

    private void install(File f) {
        try {
            List<Installed> l = manager.install(f);
            mpv5.YabsViewProxy.instance().addMessage(String.format(Messages.PLUGINS_INSTALLED.toString(), l.size(), f.getName()));
        } catch (Exception e) {
            Log.Debug(this, e);
            Popup.notice(Messages.NOT_POSSIBLE + ": " + e.getMessage());
        }
    }

    private void newGroovy() {
        String name = Popup.Enter_Value(Messages.PLUGINS_NEW_GROOVY_NAME.toString());
        if (name == null || name.trim().isEmpty()) {
            return;
        }
        String base = name.trim().replaceAll("[^A-Za-z0-9_-]", "_");
        File f = new File(manager.folder(), base + ".groovy");
        if (f.exists()) {
            Popup.notice(Messages.NOT_POSSIBLE + ": " + f.getName());
            return;
        }
        try {
            manager.folder().mkdirs();
            Files.write(f.toPath(), template(name.trim()).getBytes(StandardCharsets.UTF_8));
            install(f);
            edit(f);
        } catch (Exception e) {
            Log.Debug(this, e);
            Popup.error(e);
        }
    }

    /**
     * @param name
     * @return a working Groovy plugin to start from
     */
    static String template(String name) {
        return mpv5.plugin.GroovyPluginEditor.skeleton(name);
    }

    private void edit(File f) {
        //the editor inside YaBS (it can also open another editor)
        mpv5.plugin.GroovyPluginEditor.open(this, f);
    }

    private void open(File dir) {
        try {
            dir.mkdirs();
            Desktop.getDesktop().open(dir);
        } catch (Exception e) {
            Log.Debug(this, e);
            Popup.notice(dir.getAbsolutePath());
        }
    }

    @Override
    public Component getAndRemoveActionPanel() {
        return actions;
    }

    @Override
    public void setValues(PropertyStore values) {
    }

    @Override
    public String getUname() {
        return UNAME;
    }

    @Override
    public void reset() {
        refresh();
    }

}
