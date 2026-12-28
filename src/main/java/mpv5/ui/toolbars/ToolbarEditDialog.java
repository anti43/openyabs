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
import java.awt.CardLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JMenuBar;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JToolBar;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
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
 * Dialog opened from the "Edit" button on the main toolbar to add custom YaBS
 * action or Groovy script buttons (with optional unused keyboard shortcuts) or
 * remove existing custom buttons.
 */
public final class ToolbarEditDialog extends JDialog {

    private static final long serialVersionUID = 1L;
    private static final String CARD_ACTION = "action";
    private static final String CARD_GROOVY = "groovy";
    private static final Color COLOR_OK = new Color(22, 101, 52);
    private static final Color COLOR_ERR = new Color(185, 28, 28);

    private final MPView view;
    private final JToolBar toolbar;
    private final JMenuBar menuBar;
    private final List<CustomButton> buttons;

    private final DefaultListModel<CustomButton> listModel = new DefaultListModel<CustomButton>();
    private final JList<CustomButton> buttonList = new JList<CustomButton>(listModel);
    private final JButton removeBtn = new JButton(Messages.TOOLBAR_EDIT_REMOVE.toString());

    private final JRadioButton typeAction = new JRadioButton(Messages.TOOLBAR_EDIT_TYPE_ACTION.toString(), true);
    private final JRadioButton typeGroovy = new JRadioButton(Messages.TOOLBAR_EDIT_TYPE_GROOVY.toString());
    private final JTextField labelField = new JTextField();
    private final JComboBox<AvailableAction> actionCombo = new JComboBox<AvailableAction>();
    private final JTextArea scriptArea = new JTextArea(5, 32);
    private final JButton testScriptBtn = new JButton(Messages.TOOLBAR_EDIT_TEST.toString());
    private final JTextField shortcutField = new JTextField();
    private final JButton clearShortcutBtn = new JButton(Messages.TOOLBAR_EDIT_SHORTCUT_CLEAR.toString());
    private final JLabel shortcutStatus = new JLabel(" ");
    private final PrimaryButton addBtn = new PrimaryButton(Messages.TOOLBAR_EDIT_ADD.toString(), "/images/22/edit_add.png");
    private final CardLayout targetCards = new CardLayout();
    private final JPanel targetPanel = new JPanel(targetCards);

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
        this.buttons = new ArrayList<CustomButton>(MainToolbarCustomizer.load());

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        getRootPane().registerKeyboardAction(e -> dispose(),
                KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);

        populateActions();
        reloadList();
        buildUi();
        wireEvents();
        updateShortcutStatus();

        setSize(ModernTheme.px(660), ModernTheme.px(640));
        setMinimumSize(new Dimension(ModernTheme.px(560), ModernTheme.px(520)));
        setLocationRelativeTo(owner);
    }

    private void populateActions() {
        List<AvailableAction> actions = MainToolbarCustomizer.availableActions(menuBar);
        for (AvailableAction a : actions) {
            actionCombo.addItem(a);
        }
        if (!actions.isEmpty()) {
            labelField.setText(shortLabel(actions.get(0).getLabel()));
        }
    }

    private static String shortLabel(String full) {
        if (full == null) {
            return "";
        }
        int idx = full.lastIndexOf('\u203A');
        return idx >= 0 ? full.substring(idx + 1).trim() : full.trim();
    }

    private void reloadList() {
        listModel.clear();
        for (CustomButton b : buttons) {
            listModel.addElement(b);
        }
        removeBtn.setEnabled(buttonList.getSelectedIndex() >= 0);
    }

    private void buildUi() {
        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBackground(ModernTheme.background());
        content.setBorder(ModernTheme.padding(12, 12));

        JTextArea info = new JTextArea(Messages.TOOLBAR_EDIT_INFO.toString());
        info.setLineWrap(true);
        info.setWrapStyleWord(true);
        info.setEditable(false);
        info.setOpaque(false);
        info.setFocusable(false);
        info.setForeground(ModernTheme.muted());
        info.setFont(ModernTheme.font(0, Font.PLAIN));
        info.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(info);
        content.add(Box.createVerticalStrut(ModernTheme.px(10)));

        // Current custom buttons card
        buttonList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        buttonList.setCellRenderer(new CustomButtonRenderer());
        JScrollPane listScroll = new JScrollPane(buttonList);
        listScroll.setPreferredSize(new Dimension(ModernTheme.px(580), ModernTheme.px(140)));
        JPanel listPanel = new JPanel(new BorderLayout(ModernTheme.px(8), ModernTheme.px(8)));
        listPanel.setOpaque(false);
        listPanel.add(listScroll, BorderLayout.CENTER);
        JPanel listButtons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        listButtons.setOpaque(false);
        listButtons.add(removeBtn);
        listPanel.add(listButtons, BorderLayout.SOUTH);

        Card listCard = new Card(Messages.TOOLBAR_EDIT_BUTTONS.toString()).addFull(listPanel);
        listCard.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(listCard);
        content.add(Box.createVerticalStrut(ModernTheme.px(12)));

        // Add new button card
        ButtonGroup group = new ButtonGroup();
        group.add(typeAction);
        group.add(typeGroovy);
        typeAction.setOpaque(false);
        typeGroovy.setOpaque(false);
        JPanel typePanel = new JPanel(new FlowLayout(FlowLayout.LEFT, ModernTheme.px(12), 0));
        typePanel.setOpaque(false);
        typePanel.add(typeAction);
        typePanel.add(typeGroovy);

        // Action target card
        JPanel actionCardPanel = new JPanel(new BorderLayout());
        actionCardPanel.setOpaque(false);
        actionCardPanel.add(actionCombo, BorderLayout.NORTH);

        // Groovy target card
        scriptArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, Math.max(12, ModernTheme.font(0, Font.PLAIN).getSize())));
        scriptArea.setText("import mpv5.ui.dialogs.*\n\nPopup.notice(\"Hello from toolbar!\")");
        JScrollPane scriptScroll = new JScrollPane(scriptArea);
        scriptScroll.setPreferredSize(new Dimension(ModernTheme.px(440), ModernTheme.px(110)));
        JPanel groovyCardPanel = new JPanel(new BorderLayout(ModernTheme.px(6), ModernTheme.px(6)));
        groovyCardPanel.setOpaque(false);
        groovyCardPanel.add(scriptScroll, BorderLayout.CENTER);
        JPanel testRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        testRow.setOpaque(false);
        testRow.add(testScriptBtn);
        groovyCardPanel.add(testRow, BorderLayout.SOUTH);

        targetPanel.setOpaque(false);
        targetPanel.add(actionCardPanel, CARD_ACTION);
        targetPanel.add(groovyCardPanel, CARD_GROOVY);

        shortcutField.setEditable(false);
        shortcutField.setBackground(ModernTheme.cardBackground());
        shortcutField.setToolTipText(Messages.TOOLBAR_EDIT_SHORTCUT_HINT.toString());
        shortcutField.setText(Messages.TOOLBAR_EDIT_SHORTCUT_HINT.toString());
        shortcutField.setForeground(ModernTheme.muted());
        JPanel shortcutRow = new JPanel(new BorderLayout(ModernTheme.px(6), 0));
        shortcutRow.setOpaque(false);
        shortcutRow.add(shortcutField, BorderLayout.CENTER);
        shortcutRow.add(clearShortcutBtn, BorderLayout.EAST);

        shortcutStatus.setFont(ModernTheme.font(-1, Font.PLAIN));

        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(ModernTheme.px(4), 0, ModernTheme.px(4), ModernTheme.px(10));
        c.anchor = GridBagConstraints.NORTHWEST;

        int row = 0;
        addRow(form, c, row++, Messages.TOOLBAR_EDIT_TYPE.toString(), typePanel, false);
        addRow(form, c, row++, Messages.TOOLBAR_EDIT_ACTION.toString(), targetPanel, true);
        addRow(form, c, row++, Messages.TOOLBAR_EDIT_LABEL.toString(), labelField, false);
        addRow(form, c, row++, Messages.TOOLBAR_EDIT_SHORTCUT.toString(), shortcutRow, false);

        c.gridx = 1;
        c.gridy = row++;
        c.weightx = 1;
        c.weighty = 0;
        c.fill = GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(0, 0, ModernTheme.px(6), 0);
        form.add(shortcutStatus, c);

        JPanel addRow = new JPanel(new FlowLayout(FlowLayout.RIGHT, 0, 0));
        addRow.setOpaque(false);
        addRow.add(addBtn);
        c.gridx = 1;
        c.gridy = row;
        c.fill = GridBagConstraints.HORIZONTAL;
        form.add(addRow, c);

        Card addCard = new Card(Messages.TOOLBAR_EDIT_ADD_SECTION.toString()).addFull(form);
        addCard.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(addCard);

        JScrollPane scroll = new JScrollPane(content);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(ModernTheme.px(16));

        JPanel footer = new JPanel(new FlowLayout(FlowLayout.RIGHT, ModernTheme.px(8), ModernTheme.px(8)));
        footer.setBackground(ModernTheme.background());
        JButton closeBtn = new JButton(Messages.PLACEHOLDERS_CLOSE.toString());
        closeBtn.addActionListener(e -> dispose());
        footer.add(closeBtn);

        getContentPane().setLayout(new BorderLayout());
        getContentPane().add(scroll, BorderLayout.CENTER);
        getContentPane().add(footer, BorderLayout.SOUTH);
    }

    private void addRow(JPanel form, GridBagConstraints c, int row, String label, Component field, boolean growY) {
        JLabel l = new JLabel(label);
        l.setFont(ModernTheme.font(0, Font.BOLD));
        c.gridx = 0;
        c.gridy = row;
        c.weightx = 0;
        c.weighty = 0;
        c.fill = GridBagConstraints.NONE;
        c.insets = new Insets(ModernTheme.px(6), 0, ModernTheme.px(4), ModernTheme.px(12));
        form.add(l, c);

        c.gridx = 1;
        c.weightx = 1;
        c.weighty = growY ? 1 : 0;
        c.fill = growY ? GridBagConstraints.BOTH : GridBagConstraints.HORIZONTAL;
        c.insets = new Insets(ModernTheme.px(4), 0, ModernTheme.px(4), 0);
        form.add(field, c);
    }

    private void wireEvents() {
        buttonList.addListSelectionListener(e -> removeBtn.setEnabled(buttonList.getSelectedIndex() >= 0));
        removeBtn.addActionListener(e -> onRemove());
        addBtn.addActionListener(e -> onAdd());
        testScriptBtn.addActionListener(e -> onTestScript());

        typeAction.addActionListener(e -> targetCards.show(targetPanel, CARD_ACTION));
        typeGroovy.addActionListener(e -> targetCards.show(targetPanel, CARD_GROOVY));

        labelField.addKeyListener(new KeyAdapter() {
            @Override
            public void keyTyped(KeyEvent e) {
                autoLabel = false;
            }
        });
        actionCombo.addActionListener(e -> {
            if (autoLabel && typeAction.isSelected()) {
                AvailableAction sel = (AvailableAction) actionCombo.getSelectedItem();
                if (sel != null) {
                    labelField.setText(shortLabel(sel.getLabel()));
                }
            }
        });

        clearShortcutBtn.addActionListener(e -> {
            capturedShortcut = null;
            shortcutField.setText(Messages.TOOLBAR_EDIT_SHORTCUT_HINT.toString());
            shortcutField.setForeground(ModernTheme.muted());
            updateShortcutStatus();
        });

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
                    capturedShortcut = null;
                    shortcutField.setText(Messages.TOOLBAR_EDIT_SHORTCUT_HINT.toString());
                    shortcutField.setForeground(ModernTheme.muted());
                } else {
                    capturedShortcut = MainToolbarCustomizer.normalize(KeyStroke.getKeyStrokeForEvent(e));
                    shortcutField.setText(ModernCommandBar.keyText(capturedShortcut));
                    shortcutField.setForeground(ModernTheme.foreground());
                }
                e.consume();
                updateShortcutStatus();
            }
        });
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
        if (typeGroovy.isSelected()) {
            kind = Kind.GROOVY;
            target = scriptArea.getText();
            if (target == null || target.trim().isEmpty()) {
                Notificator.raiseNotification(Messages.TOOLBAR_EDIT_SCRIPT_REQUIRED.toString(), true);
                scriptArea.requestFocusInWindow();
                return;
            }
        } else {
            kind = Kind.ACTION;
            AvailableAction sel = (AvailableAction) actionCombo.getSelectedItem();
            if (sel == null) {
                return;
            }
            target = sel.getId();
        }
        if (capturedShortcut != null) {
            Map<KeyStroke, String> used = MainToolbarCustomizer.usedShortcuts(menuBar, buttons);
            String conflict = MainToolbarCustomizer.findConflict(capturedShortcut, used);
            if (conflict != null) {
                updateShortcutStatus();
                return;
            }
        }
        String shortcutStr = capturedShortcut == null ? "" : capturedShortcut.toString();
        buttons.add(new CustomButton(kind, label, target, shortcutStr));
        persistAndApply();

        // Reset form for the next entry
        capturedShortcut = null;
        shortcutField.setText(Messages.TOOLBAR_EDIT_SHORTCUT_HINT.toString());
        shortcutField.setForeground(ModernTheme.muted());
        autoLabel = true;
        labelField.setText("");
        updateShortcutStatus();
    }

    private void onRemove() {
        int idx = buttonList.getSelectedIndex();
        if (idx < 0 || idx >= buttons.size()) {
            return;
        }
        buttons.remove(idx);
        persistAndApply();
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

    private void persistAndApply() {
        MainToolbarCustomizer.save(buttons);
        MainToolbarCustomizer.apply(view, toolbar, menuBar, buttons);
        reloadList();
    }

    private static final class CustomButtonRenderer extends DefaultListCellRenderer {

        private static final long serialVersionUID = 1L;

        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                boolean isSelected, boolean cellHasFocus) {
            super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value instanceof CustomButton) {
                CustomButton b = (CustomButton) value;
                String kind = b.getKind() == Kind.GROOVY
                        ? Messages.TOOLBAR_EDIT_TYPE_GROOVY.toString()
                        : Messages.TOOLBAR_EDIT_TYPE_ACTION.toString();
                String key = b.shortcutDisplayText();
                String text = b.getLabel() + "   [" + kind + "]" + (key.isEmpty() ? "" : "   \u2014   " + key);
                setText(text);
                setBorder(BorderFactory.createEmptyBorder(ModernTheme.px(4), ModernTheme.px(6),
                        ModernTheme.px(4), ModernTheme.px(6)));
            }
            return this;
        }
    }
}
