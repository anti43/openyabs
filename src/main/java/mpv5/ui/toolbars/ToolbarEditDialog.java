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
package mpv5.ui.toolbars;

import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.Window;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JMenuBar;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JToolBar;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.RowFilter;
import javax.swing.SwingConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableRowSorter;
import mpv5.globals.Messages;
import mpv5.ui.dialogs.Notificator;
import mpv5.ui.frames.MPView;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import mpv5.ui.toolbars.MainToolbarCustomizer.AvailableAction;
import mpv5.ui.toolbars.MainToolbarCustomizer.CustomButton;
import mpv5.ui.toolbars.MainToolbarCustomizer.Kind;

/**
 * Dialog opened from {@code View › Edit toolbar} to add custom YaBS action or
 * Groovy script buttons (with optional unused keyboard shortcuts), reorder
 * them, or remove them.
 */
public final class ToolbarEditDialog extends JDialog {

    private static final long serialVersionUID = 2L;
    private static final int TAB_ACTION = 0;
    private static final int TAB_GROOVY = 1;
    private static final Color COLOR_OK = new Color(22, 101, 52);
    private static final Color COLOR_ERR = new Color(185, 28, 28);

    private final MPView view;
    private final JToolBar toolbar;
    private final JMenuBar menuBar;
    private final List<CustomButton> buttons = new ArrayList<CustomButton>();
    private final List<AvailableAction> actions = new ArrayList<AvailableAction>();

    private final CustomButtonsTableModel buttonsModel = new CustomButtonsTableModel();
    private final JTable buttonsTable = new JTable(buttonsModel);
    private final JButton moveUpBtn = new JButton(Messages.TOOLBAR_EDIT_UP.toString());
    private final JButton moveDownBtn = new JButton(Messages.TOOLBAR_EDIT_DOWN.toString());
    private final JButton removeBtn = new JButton(Messages.TOOLBAR_EDIT_REMOVE.toString());

    private final JTabbedPane sourceTabs = new JTabbedPane();
    private final JTextField filterField = new JTextField();
    private final ActionsTableModel actionsModel = new ActionsTableModel();
    private final JTable actionsTable = new JTable(actionsModel);
    private final TableRowSorter<ActionsTableModel> actionsSorter = new TableRowSorter<ActionsTableModel>(actionsModel);

    private final JTextArea scriptArea = new JTextArea(6, 40);
    private final JButton testScriptBtn = new JButton(Messages.TOOLBAR_EDIT_TEST.toString());

    private final JTextField labelField = new JTextField();
    private final JTextField shortcutField = new JTextField();
    private final JButton clearShortcutBtn = new JButton(Messages.TOOLBAR_EDIT_SHORTCUT_CLEAR.toString());
    private final JLabel shortcutStatus = new JLabel(" ");
    private final PrimaryButton addBtn = new PrimaryButton(Messages.TOOLBAR_EDIT_ADD.toString(), "/images/22/edit_add.png");

    private KeyStroke capturedShortcut;
    private boolean autoLabel = true;

    public static void show(MPView view, JToolBar toolbar, JMenuBar menuBar) {
        Window owner = view == null ? null : view.getFrame();
        ToolbarEditDialog d = new ToolbarEditDialog(owner, view, toolbar, menuBar);
        d.setVisible(true);
    }

    private ToolbarEditDialog(Window owner, MPView view, JToolBar toolbar, JMenuBar menuBar) {
        super(owner, Messages.TOOLBAR_EDIT_TITLE.toString(), ModalityType.APPLICATION_MODAL);
        this.view = view;
        this.toolbar = toolbar;
        this.menuBar = menuBar;
        this.buttons.addAll(MainToolbarCustomizer.load());
        this.actions.addAll(MainToolbarCustomizer.availableActions(menuBar));
        this.buttonsModel.fireTableDataChanged();
        this.actionsModel.fireTableDataChanged();

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        buildUi();
        wireEvents();
        refreshButtonsTable(-1);
        if (!actions.isEmpty()) {
            actionsTable.setRowSelectionInterval(0, 0);
            labelField.setText(shortLabel(actions.get(0).getLabel()));
        }
        updateShortcutStatus();

        Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
        int prefW = Math.min(ModernTheme.px(940), screen.width * 90 / 100);
        int prefH = Math.min(ModernTheme.px(780), screen.height * 90 / 100);
        int minW = Math.min(ModernTheme.px(760), prefW);
        int minH = Math.min(ModernTheme.px(620), prefH);
        setMinimumSize(new Dimension(minW, minH));
        setSize(prefW, prefH);
        validate();
        setLocationRelativeTo(owner);
    }

    private static String shortLabel(String full) {
        if (full == null) {
            return "";
        }
        int idx = full.lastIndexOf('\u203A');
        return idx >= 0 ? full.substring(idx + 1).trim() : full.trim();
    }

    private void buildUi() {
        getContentPane().setLayout(new BorderLayout());
        getContentPane().setBackground(ModernTheme.background());

        // Header banner
        JPanel header = new JPanel();
        header.setLayout(new BoxLayout(header, BoxLayout.Y_AXIS));
        header.setBackground(ModernTheme.cardBackground());
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, ModernTheme.border()),
                ModernTheme.padding(12, 16)));
        JLabel title = new JLabel(Messages.TOOLBAR_EDIT_TITLE.toString());
        title.setFont(ModernTheme.font(3, Font.BOLD));
        title.setForeground(ModernTheme.foreground());
        JLabel subtitle = new JLabel(Messages.TOOLBAR_EDIT_INFO.toString());
        subtitle.setFont(ModernTheme.font(0, Font.PLAIN));
        subtitle.setForeground(ModernTheme.muted());
        header.add(title);
        header.add(Box.createVerticalStrut(ModernTheme.px(3)));
        header.add(subtitle);
        getContentPane().add(header, BorderLayout.NORTH);

        // Resizable vertical split so both tables expand generously with the window
        JPanel topWrap = new JPanel(new BorderLayout());
        topWrap.setBackground(ModernTheme.background());
        topWrap.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(12), ModernTheme.px(16), ModernTheme.px(6), ModernTheme.px(16)));
        topWrap.add(buildCurrentButtonsCard(), BorderLayout.CENTER);

        JPanel bottomWrap = new JPanel(new BorderLayout());
        bottomWrap.setBackground(ModernTheme.background());
        bottomWrap.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(6), ModernTheme.px(16), ModernTheme.px(12), ModernTheme.px(16)));
        bottomWrap.add(buildAddCard(), BorderLayout.CENTER);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, topWrap, bottomWrap);
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setBackground(ModernTheme.background());
        split.setResizeWeight(0.32);
        split.setContinuousLayout(true);
        split.setOneTouchExpandable(false);
        split.setDividerSize(ModernTheme.px(8));
        split.setDividerLocation(ModernTheme.px(230));
        getContentPane().add(split, BorderLayout.CENTER);

        // Footer
        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(10), ModernTheme.px(8)));
        footer.setBackground(ModernTheme.cardBackground());
        footer.setBorder(BorderFactory.createMatteBorder(1, 0, 0, 0, ModernTheme.border()));
        JButton closeBtn = new JButton(Messages.PLACEHOLDERS_CLOSE.toString());
        closeBtn.addActionListener(e -> dispose());
        footer.add(closeBtn);
        getContentPane().add(footer, BorderLayout.SOUTH);
    }

    private Component buildCurrentButtonsCard() {
        ModernTheme.style(buttonsTable);
        buttonsTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        buttonsTable.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        buttonsTable.getColumnModel().getColumn(0).setPreferredWidth(ModernTheme.px(150));
        buttonsTable.getColumnModel().getColumn(1).setPreferredWidth(ModernTheme.px(110));
        buttonsTable.getColumnModel().getColumn(2).setPreferredWidth(ModernTheme.px(250));
        buttonsTable.getColumnModel().getColumn(3).setPreferredWidth(ModernTheme.px(130));
        buttonsTable.getColumnModel().getColumn(0).setCellRenderer(new BoldLabelRenderer());
        buttonsTable.getColumnModel().getColumn(3).setCellRenderer(new KeyBadgeRenderer());

        JScrollPane scroll = new JScrollPane(buttonsTable);
        scroll.setBorder(BorderFactory.createLineBorder(ModernTheme.border(), 1));
        scroll.setPreferredSize(new Dimension(ModernTheme.px(700), ModernTheme.px(155)));

        JPanel controls = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(6), 0));
        controls.setOpaque(false);
        controls.add(moveUpBtn);
        controls.add(moveDownBtn);
        controls.add(Box.createHorizontalStrut(ModernTheme.px(6)));
        controls.add(removeBtn);

        JPanel panel = new JPanel(new BorderLayout(0, ModernTheme.px(8)));
        panel.setOpaque(false);
        panel.add(scroll, BorderLayout.CENTER);
        panel.add(controls, BorderLayout.SOUTH);

        Card card = new Card(Messages.TOOLBAR_EDIT_BUTTONS.toString()).addFull(panel, 1.0);
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        return card;
    }

    private Component buildAddCard() {
        // Tab 1: YaBS actions table with live filter
        ModernTheme.roomy(filterField);
        filterField.setToolTipText(Messages.TOOLBAR_EDIT_FILTER.toString());
        JPanel filterRow = new JPanel(new BorderLayout(ModernTheme.px(8), 0));
        filterRow.setOpaque(false);
        JLabel filterLabel = new JLabel(Messages.TOOLBAR_EDIT_FILTER.toString());
        filterLabel.setFont(ModernTheme.font(0, Font.PLAIN));
        filterLabel.setForeground(ModernTheme.muted());
        filterRow.add(filterLabel, BorderLayout.WEST);
        filterRow.add(filterField, BorderLayout.CENTER);

        ModernTheme.style(actionsTable);
        actionsTable.setRowSorter(actionsSorter);
        actionsTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        actionsTable.getColumnModel().getColumn(0).setPreferredWidth(ModernTheme.px(490));
        actionsTable.getColumnModel().getColumn(1).setPreferredWidth(ModernTheme.px(160));
        actionsTable.getColumnModel().getColumn(1).setCellRenderer(new KeyBadgeRenderer());

        JScrollPane actionsScroll = new JScrollPane(actionsTable);
        actionsScroll.setBorder(BorderFactory.createLineBorder(ModernTheme.border(), 1));
        actionsScroll.setPreferredSize(new Dimension(ModernTheme.px(700), ModernTheme.px(195)));

        JPanel actionsTab = new JPanel(new BorderLayout(0, ModernTheme.px(8)));
        actionsTab.setOpaque(false);
        actionsTab.setBorder(ModernTheme.padding(8, 8));
        actionsTab.add(filterRow, BorderLayout.NORTH);
        actionsTab.add(actionsScroll, BorderLayout.CENTER);

        // Tab 2: Groovy script editor
        scriptArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, Math.max(12, ModernTheme.font(0, Font.PLAIN).getSize())));
        scriptArea.setText("import mpv5.ui.dialogs.*\n\nPopup.notice(\"Hello from toolbar!\")");
        scriptArea.setBorder(ModernTheme.padding(6, 8));
        JScrollPane scriptScroll = new JScrollPane(scriptArea);
        scriptScroll.setBorder(BorderFactory.createLineBorder(ModernTheme.border(), 1));
        scriptScroll.setPreferredSize(new Dimension(ModernTheme.px(700), ModernTheme.px(180)));

        JPanel testRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        testRow.setOpaque(false);
        testRow.add(testScriptBtn);

        JPanel groovyTab = new JPanel(new BorderLayout(0, ModernTheme.px(8)));
        groovyTab.setOpaque(false);
        groovyTab.setBorder(ModernTheme.padding(8, 8));
        groovyTab.add(scriptScroll, BorderLayout.CENTER);
        groovyTab.add(testRow, BorderLayout.SOUTH);

        sourceTabs.addTab(Messages.TOOLBAR_EDIT_TYPE_ACTION.toString(), actionsTab);
        sourceTabs.addTab(Messages.TOOLBAR_EDIT_TYPE_GROOVY.toString(), groovyTab);
        sourceTabs.setFont(ModernTheme.font(0, Font.BOLD));

        // Form fields beneath the tabs
        ModernTheme.roomy(labelField);
        ModernTheme.roomy(shortcutField);
        shortcutField.setEditable(false);
        shortcutField.setBackground(ModernTheme.cardBackground());
        shortcutField.setToolTipText(Messages.TOOLBAR_EDIT_SHORTCUT_HINT.toString());
        shortcutField.setText(Messages.TOOLBAR_EDIT_SHORTCUT_HINT.toString());
        shortcutField.setForeground(ModernTheme.muted());

        JPanel shortcutRow = new JPanel(new BorderLayout(ModernTheme.px(6), 0));
        shortcutRow.setOpaque(false);
        shortcutRow.add(shortcutField, BorderLayout.CENTER);
        shortcutRow.add(clearShortcutBtn, BorderLayout.EAST);

        shortcutStatus.setFont(ModernTheme.font(-1, Font.BOLD));

        JPanel fields = new JPanel(new GridBagLayout());
        fields.setOpaque(false);
        fields.setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(10), 0, 0, 0));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(ModernTheme.px(4), 0, ModernTheme.px(4), ModernTheme.px(10));
        c.anchor = GridBagConstraints.WEST;

        // Label
        c.gridx = 0;
        c.gridy = 0;
        c.weightx = 0;
        c.fill = GridBagConstraints.NONE;
        fields.add(ModernTheme.fieldLabel(Messages.TOOLBAR_EDIT_LABEL.toString()), c);
        c.gridx = 1;
        c.weightx = 0.45;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(ModernTheme.px(4), 0, ModernTheme.px(4), ModernTheme.px(18));
        fields.add(labelField, c);

        // Shortcut
        c.gridx = 2;
        c.weightx = 0;
        c.fill = GridBagConstraints.NONE;
        c.insets = new Insets(ModernTheme.px(4), 0, ModernTheme.px(4), ModernTheme.px(10));
        fields.add(ModernTheme.fieldLabel(Messages.TOOLBAR_EDIT_SHORTCUT.toString()), c);
        c.gridx = 3;
        c.weightx = 0.55;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(ModernTheme.px(4), 0, ModernTheme.px(4), 0);
        fields.add(shortcutRow, c);

        // Status + Add button row
        c.gridx = 0;
        c.gridy = 1;
        c.gridwidth = 3;
        c.weightx = 1;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(ModernTheme.px(6), 0, 0, ModernTheme.px(10));
        fields.add(shortcutStatus, c);

        JPanel addRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        addRow.setOpaque(false);
        addRow.add(addBtn);
        c.gridx = 3;
        c.gridwidth = 1;
        c.weightx = 0;
        c.insets = new Insets(ModernTheme.px(6), 0, 0, 0);
        fields.add(addRow, c);

        JPanel wrap = new JPanel(new BorderLayout(0, ModernTheme.px(4)));
        wrap.setOpaque(false);
        wrap.add(sourceTabs, BorderLayout.CENTER);
        wrap.add(fields, BorderLayout.SOUTH);

        Card card = new Card(Messages.TOOLBAR_EDIT_ADD_SECTION.toString()).addFull(wrap, 1.0);
        card.setAlignmentX(Component.LEFT_ALIGNMENT);
        return card;
    }

    private void wireEvents() {
        buttonsTable.getSelectionModel().addListSelectionListener(e -> updateButtonsToolbar());
        moveUpBtn.addActionListener(e -> moveSelected(-1));
        moveDownBtn.addActionListener(e -> moveSelected(1));
        removeBtn.addActionListener(e -> onRemove());
        addBtn.addActionListener(e -> onAdd());
        testScriptBtn.addActionListener(e -> onTestScript());

        filterField.getDocument().addDocumentListener(new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                applyFilter();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                applyFilter();
            }
        });

        actionsTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting() && autoLabel && sourceTabs.getSelectedIndex() == TAB_ACTION) {
                AvailableAction sel = getSelectedAction();
                if (sel != null) {
                    labelField.setText(shortLabel(sel.getLabel()));
                }
            }
        });

        labelField.addKeyListener(new KeyAdapter() {
            @Override
            public void keyTyped(KeyEvent e) {
                autoLabel = false;
            }
        });

        clearShortcutBtn.addActionListener(e -> resetShortcut());

        shortcutField.addKeyListener(new KeyAdapter() {
            @Override
            public void keyPressed(KeyEvent e) {
                int code = e.getKeyCode();
                if (code == KeyEvent.VK_ESCAPE) {
                    return;
                }
                if (code == KeyEvent.VK_SHIFT || code == KeyEvent.VK_CONTROL
                        || code == KeyEvent.VK_ALT || code == KeyEvent.VK_META
                        || code == KeyEvent.VK_ALT_GRAPH || code == KeyEvent.VK_UNDEFINED) {
                    return;
                }
                if (code == KeyEvent.VK_BACK_SPACE && e.getModifiersEx() == 0) {
                    resetShortcut();
                } else {
                    capturedShortcut = MainToolbarCustomizer.normalize(KeyStroke.getKeyStrokeForEvent(e));
                    shortcutField.setText(ModernCommandBar.keyText(capturedShortcut));
                    shortcutField.setForeground(ModernTheme.foreground());
                    updateShortcutStatus();
                }
                e.consume();
            }
        });
    }

    private void applyFilter() {
        String text = filterField.getText().trim();
        if (text.isEmpty()) {
            actionsSorter.setRowFilter(null);
        } else {
            actionsSorter.setRowFilter(RowFilter.regexFilter("(?i)" + Pattern.quote(text)));
        }
    }

    private AvailableAction getSelectedAction() {
        int viewRow = actionsTable.getSelectedRow();
        if (viewRow < 0) {
            return null;
        }
        int modelRow = actionsTable.convertRowIndexToModel(viewRow);
        if (modelRow < 0 || modelRow >= actions.size()) {
            return null;
        }
        return actions.get(modelRow);
    }

    private void resetShortcut() {
        capturedShortcut = null;
        shortcutField.setText(Messages.TOOLBAR_EDIT_SHORTCUT_HINT.toString());
        shortcutField.setForeground(ModernTheme.muted());
        updateShortcutStatus();
    }

    private void updateButtonsToolbar() {
        int row = buttonsTable.getSelectedRow();
        boolean selected = row >= 0 && row < buttons.size();
        removeBtn.setEnabled(selected);
        moveUpBtn.setEnabled(selected && row > 0);
        moveDownBtn.setEnabled(selected && row < buttons.size() - 1);
    }

    private void refreshButtonsTable(int selectRow) {
        buttonsModel.fireTableDataChanged();
        if (selectRow >= 0 && selectRow < buttons.size()) {
            buttonsTable.setRowSelectionInterval(selectRow, selectRow);
        } else {
            buttonsTable.clearSelection();
        }
        updateButtonsToolbar();
    }

    private void moveSelected(int delta) {
        int row = buttonsTable.getSelectedRow();
        int target = row + delta;
        if (row < 0 || target < 0 || target >= buttons.size()) {
            return;
        }
        Collections.swap(buttons, row, target);
        persistAndApply(target);
    }

    private void updateShortcutStatus() {
        if (capturedShortcut == null) {
            shortcutStatus.setText(" ");
            addBtn.setEnabled(true);
            return;
        }
        Map<KeyStroke, String> used = MainToolbarCustomizer.usedShortcuts(menuBar, buttons);
        String conflict = MainToolbarCustomizer.findConflict(capturedShortcut, used);
        if (conflict != null) {
            shortcutStatus.setForeground(COLOR_ERR);
            shortcutStatus.setText(String.format(Messages.TOOLBAR_EDIT_SHORTCUT_USED.toString(), conflict));
            addBtn.setEnabled(false);
        } else {
            shortcutStatus.setForeground(COLOR_OK);
            shortcutStatus.setText(Messages.TOOLBAR_EDIT_SHORTCUT_FREE.toString());
            addBtn.setEnabled(true);
        }
    }

    private void onAdd() {
        String label = labelField.getText().trim();
        if (label.isEmpty()) {
            Notificator.raiseNotification(Messages.TOOLBAR_EDIT_LABEL_REQUIRED.toString(), true);
            labelField.requestFocusInWindow();
            return;
        }
        Kind kind;
        String target;
        if (sourceTabs.getSelectedIndex() == TAB_GROOVY) {
            kind = Kind.GROOVY;
            target = scriptArea.getText();
            if (target == null || target.trim().isEmpty()) {
                Notificator.raiseNotification(Messages.TOOLBAR_EDIT_SCRIPT_REQUIRED.toString(), true);
                scriptArea.requestFocusInWindow();
                return;
            }
        } else {
            kind = Kind.ACTION;
            AvailableAction sel = getSelectedAction();
            if (sel == null) {
                return;
            }
            target = sel.getId();
        }
        if (capturedShortcut != null) {
            Map<KeyStroke, String> used = MainToolbarCustomizer.usedShortcuts(menuBar, buttons);
            if (MainToolbarCustomizer.findConflict(capturedShortcut, used) != null) {
                updateShortcutStatus();
                return;
            }
        }
        String shortcutStr = capturedShortcut == null ? "" : capturedShortcut.toString();
        buttons.add(new CustomButton(kind, label, target, shortcutStr));
        persistAndApply(buttons.size() - 1);

        resetShortcut();
        autoLabel = true;
        labelField.setText("");
    }

    private void onRemove() {
        int row = buttonsTable.getSelectedRow();
        if (row < 0 || row >= buttons.size()) {
            return;
        }
        buttons.remove(row);
        int next = Math.min(row, buttons.size() - 1);
        persistAndApply(next);
        updateShortcutStatus();
    }

    private void onTestScript() {
        if (view == null) {
            return;
        }
        try {
            view.evaluateGroovy(scriptArea.getText());
        } catch (Exception ex) {
            Notificator.raiseNotification(ex, true);
        }
    }

    private void persistAndApply(int selectRow) {
        MainToolbarCustomizer.save(buttons);
        MainToolbarCustomizer.apply(view, toolbar, menuBar, buttons);
        refreshButtonsTable(selectRow);
    }

    private static String scriptPreview(String script) {
        if (script == null) {
            return "";
        }
        String single = script.replaceAll("\\s+", " ").trim();
        return single.length() > 60 ? single.substring(0, 57) + "\u2026" : single;
    }

    private final class CustomButtonsTableModel extends AbstractTableModel {

        private static final long serialVersionUID = 1L;
        private final String[] cols = {
            Messages.TOOLBAR_EDIT_LABEL.toString(),
            Messages.TOOLBAR_EDIT_TYPE.toString(),
            Messages.TOOLBAR_EDIT_COL_TARGET.toString(),
            Messages.TOOLBAR_EDIT_SHORTCUT.toString()
        };

        @Override
        public int getRowCount() {
            return buttons.size();
        }

        @Override
        public int getColumnCount() {
            return cols.length;
        }

        @Override
        public String getColumnName(int column) {
            return cols[column];
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            CustomButton b = buttons.get(rowIndex);
            switch (columnIndex) {
                case 0:
                    return b.getLabel();
                case 1:
                    return b.getKind() == Kind.GROOVY
                            ? Messages.TOOLBAR_EDIT_TYPE_GROOVY.toString()
                            : Messages.TOOLBAR_EDIT_TYPE_ACTION.toString();
                case 2:
                    return b.getKind() == Kind.GROOVY
                            ? scriptPreview(b.getTarget())
                            : MainToolbarCustomizer.actionDisplayLabel(b.getTarget());
                case 3:
                    return b.shortcutDisplayText();
                default:
                    return "";
            }
        }
    }

    private final class ActionsTableModel extends AbstractTableModel {

        private static final long serialVersionUID = 1L;
        private final String[] cols = {
            Messages.TOOLBAR_EDIT_ACTION.toString(),
            Messages.TOOLBAR_EDIT_SHORTCUT.toString()
        };

        @Override
        public int getRowCount() {
            return actions.size();
        }

        @Override
        public int getColumnCount() {
            return cols.length;
        }

        @Override
        public String getColumnName(int column) {
            return cols[column];
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            AvailableAction a = actions.get(rowIndex);
            if (columnIndex == 0) {
                return a.getLabel();
            }
            return a.getShortcut() == null ? "" : ModernCommandBar.keyText(a.getShortcut());
        }
    }

    private static final class BoldLabelRenderer extends DefaultTableCellRenderer {

        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value,
                boolean isSelected, boolean hasFocus, int row, int column) {
            super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            setFont(getFont().deriveFont(Font.BOLD));
            setBorder(BorderFactory.createEmptyBorder(0, ModernTheme.px(6), 0, ModernTheme.px(6)));
            return this;
        }
    }

    private static final class KeyBadgeRenderer extends DefaultTableCellRenderer {

        private static final long serialVersionUID = 1L;

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value,
                boolean isSelected, boolean hasFocus, int row, int column) {
            JPanel cell = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(4), ModernTheme.px(2)));
            cell.setOpaque(true);
            cell.setBackground(isSelected ? table.getSelectionBackground() : table.getBackground());
            String text = value == null ? "" : value.toString().trim();
            if (!text.isEmpty()) {
                JLabel badge = new JLabel(text, SwingConstants.CENTER);
                badge.setFont(ModernTheme.font(-1, Font.BOLD));
                badge.setForeground(isSelected ? table.getSelectionForeground() : ModernTheme.foreground());
                badge.setOpaque(!isSelected);
                badge.setBackground(ModernTheme.background());
                badge.setBorder(BorderFactory.createCompoundBorder(
                        BorderFactory.createLineBorder(
                                isSelected ? table.getSelectionForeground() : ModernTheme.border(), 1, true),
                        BorderFactory.createEmptyBorder(ModernTheme.px(1), ModernTheme.px(6),
                                ModernTheme.px(1), ModernTheme.px(6))));
                cell.add(badge);
            }
            return cell;
        }
    }
}
