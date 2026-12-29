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

import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.KeyboardFocusManager;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.swing.AbstractAction;
import javax.swing.AbstractButton;
import javax.swing.Action;
import javax.swing.ActionMap;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.ImageIcon;
import javax.swing.InputMap;
import javax.swing.JButton;
import javax.swing.border.Border;
import javax.swing.JComponent;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JRootPane;
import javax.swing.JToolBar;
import javax.swing.KeyStroke;
import javax.swing.SwingConstants;
import mpv5.db.objects.User;
import mpv5.globals.Messages;
import mpv5.logging.Log;
import mpv5.ui.dialogs.Notificator;
import mpv5.ui.frames.MPView;
import mpv5.ui.modern.ModernTheme;

/**
 * Manages user-defined buttons on the main window toolbar (back, forward,
 * logout, print) with an "Edit" button so mouse-oriented users can pin YaBS
 * actions (from keyboard shortcuts) or Groovy scripts, assign unused custom
 * keyboard shortcuts, or remove custom buttons again.
 * <p>
 * Buttons are stored per user via {@link User#setPropertyAndSave} and applied
 * immediately without requiring a restart.
 */
public final class MainToolbarCustomizer {

    public static final String PROPERTY_KEY = "org.openyabs.toolbar$customButtons";
    public static final String EDIT_BUTTON_NAME = "editMainToolbarButton";
    private static final String CUSTOM_BUTTON_MARKER = "openyabs.customToolbarButton";
    private static final String SHORTCUT_PREFIX = "openyabs.customToolbar.";

    public static final String ACTION_MENU_PREFIX = "menu:";
    public static final String ACTION_CMD_PREFIX = "cmd:";
    public static final String ACTION_FLOW_BACK = "general:flow_back";
    public static final String ACTION_FLOW_FORWARD = "general:flow_forward";

    private static final List<KeyStroke> REGISTERED_SHORTCUTS = new ArrayList<KeyStroke>();
    private static List<CustomButton> activeButtons = Collections.emptyList();

    private MainToolbarCustomizer() {
    }

    public enum Kind {
        ACTION,
        GROOVY
    }

    /**
     * One user-defined toolbar button.
     */
    public static final class CustomButton {

        private final Kind kind;
        private final String label;
        private final String target;
        private final String shortcut;

        public CustomButton(Kind kind, String label, String target, String shortcut) {
            this.kind = kind == null ? Kind.ACTION : kind;
            this.label = label == null ? "" : label.trim();
            this.target = target == null ? "" : target;
            this.shortcut = shortcut == null ? "" : shortcut.trim();
        }

        public Kind getKind() {
            return kind;
        }

        public String getLabel() {
            return label;
        }

        public String getTarget() {
            return target;
        }

        /**
         * @return {@link KeyStroke#toString()} format, or empty string if none
         */
        public String getShortcut() {
            return shortcut;
        }

        public KeyStroke getKeyStroke() {
            if (shortcut.isEmpty()) {
                return null;
            }
            return normalize(KeyStroke.getKeyStroke(shortcut));
        }

        public String shortcutDisplayText() {
            KeyStroke ks = getKeyStroke();
            return ks == null ? "" : ModernCommandBar.keyText(ks);
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) {
                return true;
            }
            if (!(o instanceof CustomButton)) {
                return false;
            }
            CustomButton that = (CustomButton) o;
            return kind == that.kind
                    && Objects.equals(label, that.label)
                    && Objects.equals(target, that.target)
                    && Objects.equals(shortcut, that.shortcut);
        }

        @Override
        public int hashCode() {
            return Objects.hash(kind, label, target, shortcut);
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /**
     * Describes a YaBS action that can be pinned to the main toolbar.
     */
    public static final class AvailableAction {

        private final String id;
        private final String label;
        private final KeyStroke shortcut;

        public AvailableAction(String id, String label, KeyStroke shortcut) {
            this.id = id;
            this.label = label;
            this.shortcut = normalize(shortcut);
        }

        public String getId() {
            return id;
        }

        public String getLabel() {
            return label;
        }

        public KeyStroke getShortcut() {
            return shortcut;
        }

        @Override
        public String toString() {
            if (shortcut != null) {
                return label + "  (" + ModernCommandBar.keyText(shortcut) + ")";
            }
            return label;
        }
    }

    /**
     * Loads and applies saved custom buttons onto the main toolbar. The editor
     * entry itself lives in the main menu ({@link #createMenuItem}).
     */
    public static void install(final MPView view, final JToolBar toolbar, final JMenuBar menuBar) {
        if (view == null || toolbar == null) {
            return;
        }
        List<CustomButton> loaded = load();
        apply(view, toolbar, menuBar, loaded);
    }

    /**
     * Creates the menu item for the main navigation/menu bar that opens the
     * toolbar editor dialog.
     */
    public static JMenuItem createMenuItem(final MPView view, final JToolBar toolbar, final JMenuBar menuBar) {
        JMenuItem item = new JMenuItem(Messages.TOOLBAR_EDIT_MENU.toString());
        item.setName("editMainToolbarMenuItem");
        ImageIcon icon = loadIcon("/images/16/configure_shortcuts.png");
        if (icon != null) {
            item.setIcon(icon);
        }
        item.setToolTipText(Messages.TOOLBAR_EDIT_TIP.toString());
        item.addActionListener(e -> ToolbarEditDialog.show(view, toolbar, menuBar));
        return item;
    }

    private static ImageIcon loadIcon(String path) {
        java.net.URL url = MainToolbarCustomizer.class.getResource(path);
        return url == null ? null : new ImageIcon(url);
    }

    /**
     * Replaces the custom buttons on {@code toolbar} and refreshes their
     * window-wide keyboard shortcuts.
     */
    public static void apply(final MPView view, final JToolBar toolbar, final JMenuBar menuBar,
            List<CustomButton> buttons) {
        List<CustomButton> safe = buttons == null ? Collections.emptyList() : new ArrayList<CustomButton>(buttons);
        activeButtons = Collections.unmodifiableList(safe);

        if (toolbar != null) {
            for (Component c : toolbar.getComponents()) {
                if (c instanceof JComponent
                        && Boolean.TRUE.equals(((JComponent) c).getClientProperty(CUSTOM_BUTTON_MARKER))) {
                    toolbar.remove(c);
                }
            }
            if (!safe.isEmpty()) {
                JToolBar.Separator sep = new JToolBar.Separator();
                sep.setName("customToolbarSeparator");
                sep.putClientProperty(CUSTOM_BUTTON_MARKER, Boolean.TRUE);
                toolbar.add(sep);

                int refHeight = referenceButtonHeight(toolbar);
                int gap = ModernTheme.px(5);
                for (int i = 0; i < safe.size(); i++) {
                    final CustomButton b = safe.get(i);
                    if (i > 0) {
                        Component spacer = Box.createHorizontalStrut(gap);
                        ((JComponent) spacer).putClientProperty(CUSTOM_BUTTON_MARKER, Boolean.TRUE);
                        toolbar.add(spacer);
                    }
                    JButton btn = createStyledButton(view, menuBar, b, refHeight);
                    toolbar.add(btn);
                }
            }
            toolbar.revalidate();
            toolbar.repaint();
        }

        registerShortcuts(view, menuBar, safe);
    }

    public static final int MAX_BUTTON_WIDTH = 180;

    static int referenceButtonHeight(JToolBar toolbar) {
        if (toolbar != null) {
            // Prefer the logout button ("closeButton") so custom buttons match it exactly
            for (Component c : toolbar.getComponents()) {
                if ("closeButton".equals(c.getName()) && c instanceof AbstractButton) {
                    int h = c.getHeight() > 0 ? c.getHeight() : c.getPreferredSize().height;
                    if (h > 0) {
                        return h;
                    }
                }
            }
            // Fallback to any non-custom toolbar button
            int max = 0;
            for (Component c : toolbar.getComponents()) {
                if (c instanceof AbstractButton
                        && !Boolean.TRUE.equals(((JComponent) c).getClientProperty(CUSTOM_BUTTON_MARKER))) {
                    int h = c.getHeight() > 0 ? c.getHeight() : c.getPreferredSize().height;
                    if (h > max) {
                        max = h;
                    }
                }
            }
            if (max > 0) {
                return max;
            }
        }
        return ModernTheme.px(32);
    }

    private static JButton createStyledButton(final MPView view, final JMenuBar menuBar,
            final CustomButton b, int targetHeight) {
        JButton btn = new JButton(b.getLabel());
        btn.setFocusable(false);
        btn.setFocusPainted(false);
        btn.setOpaque(true);
        btn.setContentAreaFilled(true);
        btn.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        btn.setFont(ModernTheme.font(0, Font.PLAIN));
        btn.setVerticalAlignment(SwingConstants.CENTER);
        btn.setHorizontalAlignment(SwingConstants.CENTER);
        btn.setAlignmentY(Component.CENTER_ALIGNMENT);
        btn.putClientProperty(CUSTOM_BUTTON_MARKER, Boolean.TRUE);
        btn.setName("customToolbarBtn_" + b.getLabel());

        final Color normalBg = ModernTheme.blend(ModernTheme.cardBackground(), ModernTheme.background(), 0.25f);
        final Color hoverBg = ModernTheme.accentSoft();
        final Color normalBorderColor = ModernTheme.border();
        final Color hoverBorderColor = ModernTheme.accent();
        final int py = ModernTheme.px(2);
        final int px = ModernTheme.px(10);
        final Border normalBorder = BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(normalBorderColor, 1, true),
                BorderFactory.createEmptyBorder(py, px, py, px));
        final Border hoverBorder = BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(hoverBorderColor, 1, true),
                BorderFactory.createEmptyBorder(py, px, py, px));

        btn.setBackground(normalBg);
        btn.setForeground(ModernTheme.foreground());
        btn.setBorder(normalBorder);
        btn.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseEntered(MouseEvent e) {
                btn.setBackground(hoverBg);
                btn.setBorder(hoverBorder);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                btn.setBackground(normalBg);
                btn.setBorder(normalBorder);
            }
        });

        if (b.getKind() == Kind.GROOVY) {
            ImageIcon runIcon = loadIcon("/images/22/run.png");
            if (runIcon != null) {
                btn.setIcon(new ImageIcon(runIcon.getImage().getScaledInstance(
                        ModernTheme.px(16), ModernTheme.px(16), java.awt.Image.SCALE_SMOOTH)));
                btn.setIconTextGap(ModernTheme.px(5));
            }
        }
        btn.setToolTipText(buildTooltip(b));
        btn.addActionListener(e -> execute(view, menuBar, b));

        int maxW = ModernTheme.px(MAX_BUTTON_WIDTH);
        int h = Math.max(targetHeight, btn.getFontMetrics(btn.getFont()).getHeight() + ModernTheme.px(6));
        if (targetHeight > 0) {
            h = targetHeight;
        }
        Dimension pref = btn.getPreferredSize();
        int w = Math.min(pref.width, maxW);
        btn.setPreferredSize(new Dimension(w, h));
        btn.setMinimumSize(new Dimension(Math.min(w, ModernTheme.px(60)), h));
        btn.setMaximumSize(new Dimension(maxW, h));
        return btn;
    }

    private static String buildTooltip(CustomButton b) {
        String base = b.getKind() == Kind.GROOVY
                ? Messages.TOOLBAR_EDIT_TYPE_GROOVY.toString() + ": " + b.getLabel()
                : actionDisplayLabel(b.getTarget());
        String key = b.shortcutDisplayText();
        return key.isEmpty() ? base : base + " (" + key + ")";
    }

    public static String actionDisplayLabel(String target) {
        if (target == null) {
            return "";
        }
        if (target.startsWith(ACTION_MENU_PREFIX)) {
            return target.substring(ACTION_MENU_PREFIX.length());
        }
        if (target.startsWith(ACTION_CMD_PREFIX)) {
            return target.substring(ACTION_CMD_PREFIX.length());
        }
        if (ACTION_FLOW_BACK.equals(target)) {
            return Messages.SHORTCUT_FLOW_BACK.toString();
        }
        if (ACTION_FLOW_FORWARD.equals(target)) {
            return Messages.SHORTCUT_FLOW_FORWARD.toString();
        }
        return target;
    }

    private static void registerShortcuts(final MPView view, final JMenuBar menuBar, List<CustomButton> buttons) {
        if (view == null || view.getFrame() == null) {
            return;
        }
        JRootPane root = view.getFrame().getRootPane();
        InputMap im = root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap am = root.getActionMap();
        for (KeyStroke old : REGISTERED_SHORTCUTS) {
            Object key = im.get(old);
            if (key instanceof String && ((String) key).startsWith(SHORTCUT_PREFIX)) {
                im.remove(old);
                am.remove(key);
            }
        }
        REGISTERED_SHORTCUTS.clear();

        int idx = 0;
        for (final CustomButton b : buttons) {
            KeyStroke ks = b.getKeyStroke();
            if (ks == null) {
                continue;
            }
            String actionKey = SHORTCUT_PREFIX + (idx++) + "." + b.getLabel();
            im.put(ks, actionKey);
            am.put(actionKey, new AbstractAction(b.getLabel()) {
                private static final long serialVersionUID = 1L;

                @Override
                public void actionPerformed(ActionEvent e) {
                    execute(view, menuBar, b);
                }
            });
            REGISTERED_SHORTCUTS.add(ks);
        }
    }

    /**
     * Returns custom toolbar shortcuts as {@code {KeyStroke, description}} rows
     * for {@link mpv5.ui.dialogs.ShortcutsDialog}.
     */
    public static List<Object[]> customShortcuts() {
        List<Object[]> rows = new ArrayList<Object[]>();
        for (CustomButton b : activeButtons) {
            KeyStroke ks = b.getKeyStroke();
            if (ks != null) {
                rows.add(new Object[]{ks, b.getLabel()});
            }
        }
        return rows;
    }

    /**
     * Executes a custom toolbar button (either a YaBS action or a Groovy
     * script).
     */
    public static void execute(MPView view, JMenuBar menuBar, CustomButton b) {
        if (b == null) {
            return;
        }
        try {
            if (b.getKind() == Kind.GROOVY) {
                if (view != null) {
                    view.evaluateGroovy(b.getTarget());
                }
                return;
            }
            String target = b.getTarget();
            if (ACTION_FLOW_BACK.equals(target)) {
                if (view != null) {
                    view.showPreviousDatabaseObject();
                }
            } else if (ACTION_FLOW_FORWARD.equals(target)) {
                if (view != null) {
                    view.showNextDatabaseObject();
                }
            } else if (target.startsWith(ACTION_MENU_PREFIX)) {
                String path = target.substring(ACTION_MENU_PREFIX.length());
                JMenuItem item = findMenuItem(menuBar, path);
                if (item != null && item.isEnabled()) {
                    item.doClick();
                }
            } else if (target.startsWith(ACTION_CMD_PREFIX)) {
                String ksText = target.substring(ACTION_CMD_PREFIX.length());
                KeyStroke ks = normalize(KeyStroke.getKeyStroke(ksText));
                if (ks != null && view != null) {
                    invokeKeyStrokeInActiveTab(view, ks);
                }
            }
        } catch (Exception ex) {
            Log.Debug(ex);
            Notificator.raiseNotification(ex, true);
        }
    }

    private static JMenuItem findMenuItem(JMenuBar bar, String targetPath) {
        if (bar == null || targetPath == null) {
            return null;
        }
        for (int i = 0; i < bar.getMenuCount(); i++) {
            JMenu m = bar.getMenu(i);
            if (m != null) {
                JMenuItem found = findMenuItem(m, m.getText(), targetPath);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static JMenuItem findMenuItem(JMenu menu, String path, String targetPath) {
        for (int i = 0; i < menu.getItemCount(); i++) {
            JMenuItem item = menu.getItem(i);
            if (item == null) {
                continue;
            }
            String p = path + "  \u203A  " + item.getText();
            if (item instanceof JMenu) {
                JMenuItem found = findMenuItem((JMenu) item, p, targetPath);
                if (found != null) {
                    return found;
                }
            } else if (p.equals(targetPath)) {
                return item;
            }
        }
        return null;
    }

    private static void invokeKeyStrokeInActiveTab(MPView view, KeyStroke ks) {
        Component focus = KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner();
        if (focus instanceof JComponent && triggerKeyStroke((JComponent) focus, ks)) {
            return;
        }
        Component selected = view.getTabPane() == null ? null : view.getTabPane().getSelectedComponent();
        if (selected != null) {
            triggerKeyStrokeRecursive(selected, ks);
        }
        if (view.getFrame() != null) {
            triggerKeyStroke(view.getFrame().getRootPane(), ks);
        }
    }

    private static boolean triggerKeyStrokeRecursive(Component c, KeyStroke ks) {
        if (c instanceof JComponent && triggerKeyStroke((JComponent) c, ks)) {
            return true;
        }
        if (c instanceof Container) {
            for (Component child : ((Container) c).getComponents()) {
                if (triggerKeyStrokeRecursive(child, ks)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean triggerKeyStroke(JComponent c, KeyStroke ks) {
        int[] conditions = {JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT, JComponent.WHEN_FOCUSED,
            JComponent.WHEN_IN_FOCUSED_WINDOW};
        for (int cond : conditions) {
            InputMap im = c.getInputMap(cond);
            if (im == null) {
                continue;
            }
            Object key = im.get(ks);
            if (key != null) {
                Action a = c.getActionMap().get(key);
                if (a != null && a.isEnabled()) {
                    a.actionPerformed(new ActionEvent(c, ActionEvent.ACTION_PERFORMED, String.valueOf(key)));
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Collects all YaBS actions that have keyboard shortcuts and can be added
     * as toolbar buttons.
     */
    public static List<AvailableAction> availableActions(JMenuBar menuBar) {
        List<AvailableAction> list = new ArrayList<AvailableAction>();
        int ctrlShift = InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK;
        list.add(new AvailableAction(ACTION_FLOW_BACK, Messages.SHORTCUT_FLOW_BACK.toString(),
                KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, ctrlShift)));
        list.add(new AvailableAction(ACTION_FLOW_FORWARD, Messages.SHORTCUT_FLOW_FORWARD.toString(),
                KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, ctrlShift)));

        for (Object[] row : ModernCommandBar.shortcuts()) {
            KeyStroke ks = normalize((KeyStroke) row[0]);
            String desc = String.valueOf(row[1]);
            if (ks != null) {
                list.add(new AvailableAction(ACTION_CMD_PREFIX + ks.toString(), desc, ks));
            }
        }

        if (menuBar != null) {
            for (int i = 0; i < menuBar.getMenuCount(); i++) {
                JMenu m = menuBar.getMenu(i);
                if (m != null) {
                    collectMenuActions(m, m.getText(), list);
                }
            }
        }
        return list;
    }

    private static void collectMenuActions(JMenu menu, String path, List<AvailableAction> list) {
        for (int i = 0; i < menu.getItemCount(); i++) {
            JMenuItem item = menu.getItem(i);
            if (item == null) {
                continue;
            }
            String p = path + "  \u203A  " + item.getText();
            if (item instanceof JMenu) {
                collectMenuActions((JMenu) item, p, list);
            } else if (item.getAccelerator() != null) {
                list.add(new AvailableAction(ACTION_MENU_PREFIX + p, p, item.getAccelerator()));
            }
        }
    }

    /**
     * Collects all currently assigned keyboard shortcuts (general, command bar,
     * text/table, menu items, and existing custom toolbar buttons) mapped to a
     * human-readable label for conflict reporting.
     */
    public static Map<KeyStroke, String> usedShortcuts(JMenuBar menuBar, List<CustomButton> customButtons) {
        Map<KeyStroke, String> used = new LinkedHashMap<KeyStroke, String>();
        int ctrl = InputEvent.CTRL_DOWN_MASK;
        int ctrlShift = ctrl | InputEvent.SHIFT_DOWN_MASK;

        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_PLUS, ctrl), Messages.ZOOM_IN.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_EQUALS, ctrl), Messages.ZOOM_IN.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_ADD, ctrl), Messages.ZOOM_IN.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_MINUS, ctrl), Messages.ZOOM_OUT.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_SUBTRACT, ctrl), Messages.ZOOM_OUT.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_0, ctrl), Messages.ZOOM_RESET.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_NUMPAD0, ctrl), Messages.ZOOM_RESET.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), Messages.SHORTCUT_ESCAPE.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, ctrlShift), Messages.SHORTCUT_FLOW_BACK.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_RIGHT, ctrlShift), Messages.SHORTCUT_FLOW_FORWARD.toString());

        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_F, ctrl), Messages.SHORTCUT_POSITIONS_FIND.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_TAB, 0), Messages.SHORTCUT_TEXT_FIELDS.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_TAB, InputEvent.SHIFT_DOWN_MASK), Messages.SHORTCUT_TEXT_FIELDS.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), Messages.SHORTCUT_POSITIONS_EDIT.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_C, ctrl), Messages.SHORTCUT_TEXT_COPY.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_X, ctrl), Messages.SHORTCUT_TEXT_COPY.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_V, ctrl), Messages.SHORTCUT_TEXT_COPY.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_A, ctrl), Messages.SHORTCUT_TEXT_ALL.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_BACK_SPACE, ctrl), Messages.SHORTCUT_TEXT_WORD.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_DELETE, ctrl), Messages.SHORTCUT_TEXT_WORD.toString());
        putIfAbsent(used, KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0), Messages.SHORTCUT_TEXT_SEARCH.toString());

        for (Object[] row : ModernCommandBar.shortcuts()) {
            putIfAbsent(used, (KeyStroke) row[0], String.valueOf(row[1]));
        }

        if (menuBar != null) {
            for (int i = 0; i < menuBar.getMenuCount(); i++) {
                JMenu m = menuBar.getMenu(i);
                if (m != null) {
                    collectUsedMenuShortcuts(m, m.getText(), used);
                }
            }
        }

        if (customButtons != null) {
            for (CustomButton b : customButtons) {
                putIfAbsent(used, b.getKeyStroke(), b.getLabel());
            }
        }
        return used;
    }

    private static void collectUsedMenuShortcuts(JMenu menu, String path, Map<KeyStroke, String> used) {
        for (int i = 0; i < menu.getItemCount(); i++) {
            JMenuItem item = menu.getItem(i);
            if (item == null) {
                continue;
            }
            String p = path + "  \u203A  " + item.getText();
            if (item instanceof JMenu) {
                collectUsedMenuShortcuts((JMenu) item, p, used);
            } else if (item.getAccelerator() != null) {
                putIfAbsent(used, item.getAccelerator(), p);
            }
        }
    }

    private static void putIfAbsent(Map<KeyStroke, String> map, KeyStroke ks, String label) {
        KeyStroke norm = normalize(ks);
        if (norm != null && !map.containsKey(norm)) {
            map.put(norm, label);
        }
    }

    /**
     * Normalizes legacy AWT modifier masks to {@code *_DOWN_MASK} so
     * {@link KeyStroke} equality checks are consistent.
     */
    @SuppressWarnings("deprecation")
    public static KeyStroke normalize(KeyStroke ks) {
        if (ks == null) {
            return null;
        }
        int mods = ks.getModifiers();
        int norm = 0;
        if ((mods & InputEvent.SHIFT_DOWN_MASK) != 0 || (mods & InputEvent.SHIFT_MASK) != 0) {
            norm |= InputEvent.SHIFT_DOWN_MASK;
        }
        if ((mods & InputEvent.CTRL_DOWN_MASK) != 0 || (mods & InputEvent.CTRL_MASK) != 0) {
            norm |= InputEvent.CTRL_DOWN_MASK;
        }
        if ((mods & InputEvent.ALT_DOWN_MASK) != 0 || (mods & InputEvent.ALT_MASK) != 0) {
            norm |= InputEvent.ALT_DOWN_MASK;
        }
        if ((mods & InputEvent.META_DOWN_MASK) != 0 || (mods & InputEvent.META_MASK) != 0) {
            norm |= InputEvent.META_DOWN_MASK;
        }
        return KeyStroke.getKeyStroke(ks.getKeyCode(), norm, false);
    }

    /**
     * Returns the conflicting action label if {@code candidate} is already in
     * use, or {@code null} if the shortcut is free (or empty/null).
     */
    public static String findConflict(KeyStroke candidate, Map<KeyStroke, String> used) {
        if (candidate == null || used == null) {
            return null;
        }
        return used.get(normalize(candidate));
    }

    /**
     * Loads the current user's custom toolbar buttons.
     */
    public static List<CustomButton> load() {
        try {
            User u = User.getCurrentUser();
            if (u == null || u.getProperties() == null) {
                return new ArrayList<CustomButton>();
            }
            return decode(u.getProperties().getProperty(PROPERTY_KEY));
        } catch (Exception e) {
            Log.Debug(MainToolbarCustomizer.class, e);
            return new ArrayList<CustomButton>();
        }
    }

    /**
     * Persists the current user's custom toolbar buttons.
     */
    public static void save(List<CustomButton> buttons) {
        try {
            User u = User.getCurrentUser();
            if (u == null) {
                return;
            }
            u.setPropertyAndSave(PROPERTY_KEY, encode(buttons));
        } catch (Exception e) {
            Log.Debug(MainToolbarCustomizer.class, e);
        }
    }

    /**
     * Serializes buttons to a compact, newline-safe, Base64-encoded string.
     */
    public static String encode(List<CustomButton> buttons) {
        if (buttons == null || buttons.isEmpty()) {
            return "";
        }
        Base64.Encoder enc = Base64.getEncoder();
        StringBuilder sb = new StringBuilder();
        for (CustomButton b : buttons) {
            if (b == null) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(b.getKind().name()).append('\t')
                    .append(enc.encodeToString(b.getLabel().getBytes(StandardCharsets.UTF_8))).append('\t')
                    .append(enc.encodeToString(b.getTarget().getBytes(StandardCharsets.UTF_8))).append('\t')
                    .append(b.getShortcut());
        }
        return sb.toString();
    }

    /**
     * Deserializes buttons produced by {@link #encode(List)}.
     */
    public static List<CustomButton> decode(String raw) {
        List<CustomButton> list = new ArrayList<CustomButton>();
        if (raw == null || raw.trim().isEmpty()) {
            return list;
        }
        Base64.Decoder dec = Base64.getDecoder();
        for (String line : raw.split("\n")) {
            if (line.trim().isEmpty()) {
                continue;
            }
            String[] parts = line.split("\t", -1);
            if (parts.length < 3) {
                continue;
            }
            try {
                Kind kind = Kind.valueOf(parts[0].trim());
                String label = new String(dec.decode(parts[1]), StandardCharsets.UTF_8);
                String target = new String(dec.decode(parts[2]), StandardCharsets.UTF_8);
                String shortcut = parts.length >= 4 ? parts[3].trim() : "";
                if (!label.trim().isEmpty()) {
                    list.add(new CustomButton(kind, label, target, shortcut));
                }
            } catch (Exception e) {
                Log.Debug(MainToolbarCustomizer.class, "Skipping invalid custom toolbar entry: " + e.getMessage());
            }
        }
        return list;
    }
}
