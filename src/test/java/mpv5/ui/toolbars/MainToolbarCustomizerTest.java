package mpv5.ui.toolbars;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import javax.swing.JButton;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import javax.swing.JToolBar;
import javax.swing.KeyStroke;
import mpv5.ui.toolbars.MainToolbarCustomizer.AvailableAction;
import mpv5.ui.toolbars.MainToolbarCustomizer.CustomButton;
import mpv5.ui.toolbars.MainToolbarCustomizer.Kind;
import org.junit.jupiter.api.Test;

class MainToolbarCustomizerTest {

    @Test
    void encodeDecodeRoundTripHandlesActionsAndMultilineGroovy() {
        KeyStroke ks = KeyStroke.getKeyStroke(KeyEvent.VK_G, InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK);
        CustomButton action = new CustomButton(Kind.ACTION, "Open\tMenu", "menu:File  \u203A  Open", ks.toString());
        CustomButton groovy = new CustomButton(Kind.GROOVY, "Gr\u00fc\u00df Gott",
                "import mpv5.ui.dialogs.*\n// line 2\tindented\nPopup.notice(\"Hi\")", "");

        String encoded = MainToolbarCustomizer.encode(Arrays.asList(action, groovy));
        List<CustomButton> decoded = MainToolbarCustomizer.decode(encoded);

        assertEquals(2, decoded.size());
        assertEquals(action, decoded.get(0));
        assertEquals(groovy, decoded.get(1));
        assertEquals(ks, decoded.get(0).getKeyStroke());
        assertNull(decoded.get(1).getKeyStroke());
    }

    @Test
    void decodeHandlesNullEmptyAndMalformedLines() {
        assertTrue(MainToolbarCustomizer.decode(null).isEmpty());
        assertTrue(MainToolbarCustomizer.decode("").isEmpty());
        assertTrue(MainToolbarCustomizer.decode("NOT_A_VALID_LINE\nUNKNOWN\tYQ==\tYg==\t").isEmpty());
    }

    @Test
    @SuppressWarnings("deprecation")
    void normalizeMatchesLegacyAndExtendedModifierMasks() {
        KeyStroke legacy = KeyStroke.getKeyStroke(KeyEvent.VK_K, InputEvent.CTRL_MASK | InputEvent.SHIFT_MASK);
        KeyStroke modern = KeyStroke.getKeyStroke(KeyEvent.VK_K, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK);
        assertEquals(MainToolbarCustomizer.normalize(legacy), MainToolbarCustomizer.normalize(modern));
    }

    @Test
    void usedShortcutsDetectsMenuCommandBarGeneralAndCustomConflicts() {
        JMenuBar bar = new JMenuBar();
        JMenu file = new JMenu("File");
        JMenuItem special = new JMenuItem("Special");
        KeyStroke menuKs = KeyStroke.getKeyStroke(KeyEvent.VK_F8, InputEvent.ALT_DOWN_MASK);
        special.setAccelerator(menuKs);
        file.add(special);
        bar.add(file);

        KeyStroke customKs = KeyStroke.getKeyStroke(KeyEvent.VK_G, InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK);
        CustomButton custom = new CustomButton(Kind.GROOVY, "My Script", "1 + 1", customKs.toString());

        Map<KeyStroke, String> used = MainToolbarCustomizer.usedShortcuts(bar, Collections.singletonList(custom));

        assertNotNull(MainToolbarCustomizer.findConflict(menuKs, used));
        assertNotNull(MainToolbarCustomizer.findConflict(ModernCommandBar.SAVE, used));
        assertNotNull(MainToolbarCustomizer.findConflict(
                KeyStroke.getKeyStroke(KeyEvent.VK_LEFT, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), used));
        assertEquals("My Script", MainToolbarCustomizer.findConflict(customKs, used));

        KeyStroke unused = KeyStroke.getKeyStroke(KeyEvent.VK_F12, InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK);
        assertNull(MainToolbarCustomizer.findConflict(unused, used));
    }

    @Test
    void availableActionsIncludesMenuItemsAndCommandBarActions() {
        JMenuBar bar = new JMenuBar();
        JMenu view = new JMenu("View");
        JMenuItem item = new JMenuItem("Dashboard");
        item.setAccelerator(KeyStroke.getKeyStroke(KeyEvent.VK_D, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK));
        view.add(item);
        bar.add(view);

        List<AvailableAction> actions = MainToolbarCustomizer.availableActions(bar);
        assertTrue(actions.stream().anyMatch(a -> a.getId().equals(MainToolbarCustomizer.ACTION_FLOW_BACK)));
        assertTrue(actions.stream().anyMatch(a -> a.getId().startsWith(MainToolbarCustomizer.ACTION_CMD_PREFIX)));
        assertTrue(actions.stream().anyMatch(a -> a.getId().startsWith(MainToolbarCustomizer.ACTION_MENU_PREFIX)
                && a.getLabel().contains("Dashboard")));
    }

    @Test
    void applyInsertsAndReplacesCustomButtonsBeforeEditButton() {
        JToolBar toolbar = new JToolBar();
        toolbar.add(new JButton("Back"));
        JButton edit = new JButton("Edit");
        edit.setName(MainToolbarCustomizer.EDIT_BUTTON_NAME);
        toolbar.add(edit);

        KeyStroke ks = KeyStroke.getKeyStroke(KeyEvent.VK_F12, InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK);
        CustomButton b1 = new CustomButton(Kind.GROOVY, "Run 1", "1+1", ks.toString());
        CustomButton b2 = new CustomButton(Kind.ACTION, "Back", MainToolbarCustomizer.ACTION_FLOW_BACK, "");

        MainToolbarCustomizer.apply(null, toolbar, new JMenuBar(), Arrays.asList(b1, b2));
        assertEquals(4, toolbar.getComponentCount());
        assertEquals("Run 1", ((JButton) toolbar.getComponent(1)).getText());
        assertEquals("Back", ((JButton) toolbar.getComponent(2)).getText());
        assertEquals(MainToolbarCustomizer.EDIT_BUTTON_NAME, toolbar.getComponent(3).getName());
        assertEquals(1, MainToolbarCustomizer.customShortcuts().size());

        MainToolbarCustomizer.apply(null, toolbar, new JMenuBar(), Collections.emptyList());
        assertEquals(2, toolbar.getComponentCount());
        assertTrue(MainToolbarCustomizer.customShortcuts().isEmpty());
    }
}
