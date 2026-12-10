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
package mpv5.ui.modern;

import java.awt.Component;
import java.awt.EventQueue;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.HashSet;
import java.util.Set;
import javax.swing.AbstractButton;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.KeyStroke;
import javax.swing.MenuElement;
import javax.swing.MenuSelectionManager;

/**
 * The drop-down buttons of the modern views ({@code Create ▾},
 * {@code Output ▾}, {@code More ▾} ...) for the keyboard: an Alt+letter
 * shortcut on the button, the first entry selected when the menu is opened
 * from the keyboard (arrows and Enter work right away) and a letter for each
 * entry of the menu.
 */
public final class DropDown {

    private DropDown() {
    }

    /**
     * @param keyCode e.g. {@link KeyEvent#VK_E}
     * @return Alt+key
     */
    public static KeyStroke key(int keyCode) {
        return KeyStroke.getKeyStroke(keyCode, InputEvent.ALT_DOWN_MASK);
    }

    /**
     * Opens the menu with the button: a click, Space when the button has the
     * focus, or Alt+{@code keyCode} anywhere in the view that is showing. The
     * key is underlined in the label (while Alt is held) and named in the
     * tooltip.
     *
     * @param b the drop-down button
     * @param menu its menu
     * @param keyCode e.g. {@link KeyEvent#VK_E}; 0 for none
     */
    public static <T extends AbstractButton> T install(final T b, final JPopupMenu menu, int keyCode) {
        b.putClientProperty(OverflowBar.PROPERTY_POPUP_MENU, menu);
        b.addActionListener(e -> show(menu, b));
        mnemonic(b, keyCode);
        return b;
    }

    /**
     * Alt+key for a button, named in its tooltip
     *
     * @param b
     * @param keyCode 0 for none
     */
    public static void mnemonic(AbstractButton b, int keyCode) {
        if (keyCode == 0) {
            return;
        }
        b.setMnemonic(keyCode);
        String tip = b.getToolTipText();
        String base = tip == null || tip.trim().isEmpty() ? label(b.getText()) : tip;
        b.setToolTipText(base + "  (" + keyText(key(keyCode)) + ")");
    }

    /**
     * Shows the menu below the invoker; opened from the keyboard, the first
     * entry is selected
     *
     * @param menu
     * @param invoker
     */
    public static void show(JPopupMenu menu, Component invoker) {
        mnemonics(menu);
        menu.show(invoker, 0, invoker.getHeight());
        if (EventQueue.getCurrentEvent() instanceof KeyEvent) {
            selectFirst(menu);
        }
    }

    /**
     * Selects the first entry of a showing menu which can be used
     *
     * @param menu
     */
    public static void selectFirst(JPopupMenu menu) {
        for (MenuElement e : menu.getSubElements()) {
            Component c = e.getComponent();
            if (c != null && c.isVisible() && c.isEnabled()) {
                MenuSelectionManager.defaultManager().setSelectedPath(new MenuElement[]{menu, e});
                return;
            }
        }
    }

    /**
     * Gives each entry of the menu without a letter the first free letter of
     * its text (typed while the menu is open, it runs the entry)
     *
     * @param menu
     */
    public static void mnemonics(JPopupMenu menu) {
        Set<Character> used = new HashSet<Character>();
        for (Component c : menu.getComponents()) {
            if (c instanceof JMenuItem && ((JMenuItem) c).getMnemonic() != 0) {
                used.add(Character.toUpperCase((char) ((JMenuItem) c).getMnemonic()));
            }
        }
        for (Component c : menu.getComponents()) {
            if (!(c instanceof JMenuItem) || ((JMenuItem) c).getMnemonic() != 0) {
                continue;
            }
            JMenuItem item = (JMenuItem) c;
            String text = label(item.getText());
            for (int i = 0; i < text.length(); i++) {
                char ch = Character.toUpperCase(text.charAt(i));
                //only A-Z and 0-9: they have a key code of their own
                if (((ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9')) && !used.contains(ch)) {
                    item.setMnemonic(ch);
                    used.add(ch);
                    break;
                }
            }
        }
    }

    /**
     * @param key
     * @return e.g. "Alt+E", localized
     */
    public static String keyText(KeyStroke key) {
        String m = InputEvent.getModifiersExText(key.getModifiers());
        return (m.isEmpty() ? "" : m + "+") + KeyEvent.getKeyText(key.getKeyCode());
    }

    private static String label(String text) {
        if (text == null) {
            return "";
        }
        String t = text.replace("▾", "").trim();
        //no html in the search for a letter
        return t.replaceAll("<[^>]*>", "");
    }
}
