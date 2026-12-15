package mpv5.plugin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Component;
import java.io.File;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JMenu;
import javax.swing.JMenuItem;
import mpv5.globals.Messages;
import mpv5.plugin.api.ExtensionContext;
import mpv5.plugin.api.YabsExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PluginMenuTest {

    @TempDir
    Path dir;

    private static YabsExtension sysExt(String id, String name, String cmdTitle, boolean defaultOn) {
        return new YabsExtension() {
            @Override public String id() { return id; }
            @Override public String name() { return name; }
            @Override public String description() { return "Desc " + name; }
            @Override public boolean enabledByDefault() { return defaultOn; }
            @Override public void start(ExtensionContext ctx) {
                ctx.addCommand(cmdTitle, "", () -> {});
            }
        };
    }

    private static Map<String, JCheckBoxMenuItem> systemToggles(JMenu menu) {
        Map<String, JCheckBoxMenuItem> out = new LinkedHashMap<String, JCheckBoxMenuItem>();
        for (Component c : menu.getMenuComponents()) {
            if (c instanceof JCheckBoxMenuItem && c.getName() != null && c.getName().startsWith("systemPlugin:")) {
                out.put(c.getName().substring("systemPlugin:".length()), (JCheckBoxMenuItem) c);
            }
        }
        return out;
    }

    private static boolean hasMenuItemText(JMenu menu, String text) {
        for (Component c : menu.getMenuComponents()) {
            if (c instanceof JMenuItem && text.equals(((JMenuItem) c).getText())) {
                return true;
            }
        }
        return false;
    }

    @Test
    void systemPluginsAreToggleableWithOneClickAndExternalPluginsAreExcluded() throws Exception {
        ExtensionManager manager = new ExtensionManager(dir.resolve("plugins").toFile(), new ExtensionManagerTest.TestHost());
        manager.register(sysExt("sys.journal", "Journal", "Open journal", true));
        manager.register(sysExt("sys.updates", "Updates", "Check updates", true));
        manager.register(sysExt("sys.gobd", "GoBD", "GoBD overview", false));
        manager.register(sysExt("sys.kasse", "Kasse", "Open kasse", false));

        File jar = ExtensionManagerTest.buildPluginJar(dir.resolve("ext-build").toFile(), "External cmd");
        manager.install(jar);
        manager.startAll();

        JMenu menu = new JMenu("Plugins");
        PluginMenu.populate(menu, manager);

        Map<String, JCheckBoxMenuItem> toggles = systemToggles(menu);
        assertEquals(4, toggles.size());
        assertFalse(toggles.containsKey("test.jarplugin"), "External JAR plugins must not appear as system plugin toggles");
        assertTrue(toggles.get("sys.journal").isSelected());
        assertTrue(toggles.get("sys.updates").isSelected());
        assertFalse(toggles.get("sys.gobd").isSelected());
        assertFalse(toggles.get("sys.kasse").isSelected());
        assertTrue(hasMenuItemText(menu, Messages.PLUGINS_SYSTEM.toString()));
        assertTrue(hasMenuItemText(menu, "   External cmd"));
        assertTrue(hasMenuItemText(menu, "   Open journal"));
        assertTrue(hasMenuItemText(menu, "   Check updates"));
        assertFalse(hasMenuItemText(menu, "   Open kasse"));
        assertTrue(hasMenuItemText(menu, Messages.PLUGINS_MANAGE.toString() + " \u2026"));

        // 1 click activates default-off system plugin
        toggles.get("sys.kasse").doClick(0);
        ExtensionManager.Installed kasse = manager.find("sys.kasse");
        assertNotNull(kasse);
        assertEquals(ExtensionManager.State.RUNNING, kasse.getState());

        PluginMenu.populate(menu, manager);
        toggles = systemToggles(menu);
        assertTrue(toggles.get("sys.kasse").isSelected());
        assertTrue(hasMenuItemText(menu, "   Open kasse"));

        // 1 click deactivates running system plugin
        toggles.get("sys.updates").doClick(0);
        ExtensionManager.Installed updates = manager.find("sys.updates");
        assertNotNull(updates);
        assertEquals(ExtensionManager.State.DISABLED, updates.getState());

        PluginMenu.populate(menu, manager);
        toggles = systemToggles(menu);
        assertFalse(toggles.get("sys.updates").isSelected());
        assertFalse(hasMenuItemText(menu, "   Check updates"));
    }
}
