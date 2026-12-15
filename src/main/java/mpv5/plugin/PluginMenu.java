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
package mpv5.plugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import mpv5.globals.Messages;
import mpv5.ui.panels.MPControlPanel;

/**
 * The menu "Plugins": one submenu per plugin with its commands, its setup and
 * settings pages, a 1-click toggle for built-in system plugins and a link to
 * its details in the plugin manager; at the end the plugin manager
 */
public final class PluginMenu {

    private static JMenu menu;

    private PluginMenu() {
    }

    /**
     * Adds the menu to the menu bar (before the last menu, help)
     *
     * @param bar
     */
    public static void install(JMenuBar bar) {
        if (menu != null || bar == null) {
            return;
        }
        menu = new JMenu(Messages.PLUGINS_MENU.toString());
        menu.setName("pluginsMenu");
        int at = Math.max(0, bar.getMenuCount() - 1);
        bar.add(menu, at);
        refresh();
        bar.revalidate();
    }

    /**
     * Builds the menu again (on the Swing thread)
     */
    static void refresh() {
        if (menu == null) {
            return;
        }
        populate(menu, ExtensionManager.instance());
    }

    static void populate(JMenu target, ExtensionManager manager) {
        if (target == null || manager == null) {
            return;
        }
        target.removeAll();
        List<ExtensionManager.Installed> plugins = new ArrayList<ExtensionManager.Installed>(manager.list());
        Collections.sort(plugins, (a, b) -> ExtensionManager.name(a).compareToIgnoreCase(ExtensionManager.name(b)));
        int shown = 0;
        for (ExtensionManager.Installed inst : plugins) {
            JMenu sub = pluginMenu(inst, manager);
            if (sub != null) {
                target.add(sub);
                shown++;
            }
        }
        if (shown == 0) {
            JMenuItem none = new JMenuItem(Messages.PLUGINS_NO_COMMANDS.toString());
            none.setEnabled(false);
            target.add(none);
        }
        target.addSeparator();
        JMenuItem manage = new JMenuItem(Messages.PLUGINS_MANAGE.toString() + " …");
        manage.setName("managePlugins");
        manage.addActionListener(e -> openManager());
        target.add(manage);
    }

    /**
     * @param inst
     * @param manager
     * @return the submenu of the plugin: commands, setup and settings, enable
     * toggle (system plugins) and details
     */
    static JMenu pluginMenu(final ExtensionManager.Installed inst, final ExtensionManager manager) {
        final String name = ExtensionManager.name(inst);
        boolean running = inst.getState() == ExtensionManager.State.RUNNING;
        JMenu sub = new JMenu(name);
        sub.setName("plugin:" + inst.id());
        String tip = description(inst);
        if (inst.getState() == ExtensionManager.State.FAILED && inst.getError() != null) {
            tip = tip.isEmpty() ? inst.getError() : tip + " (" + inst.getError() + ")";
        }
        if (!tip.isEmpty()) {
            sub.setToolTipText(tip);
        }
        if (!running) {
            sub.setForeground(javax.swing.UIManager.getColor("MenuItem.disabledForeground"));
        }

        //the commands of the plugin
        boolean any = false;
        List<ExtensionManager.Command> setups = new ArrayList<ExtensionManager.Command>();
        for (final ExtensionManager.Command c : manager.commands()) {
            if (!c.owner.equals(inst.id())) {
                continue;
            }
            if (c.setup) {
                setups.add(c);
                continue;
            }
            sub.add(item(shortTitle(c.title, name), c.description, "command:" + c.title, c.action));
            any = true;
        }

        //the setup and the settings pages of the plugin
        boolean settings = false;
        for (final ExtensionManager.Command c : setups) {
            if (any && !settings) {
                sub.addSeparator();
            }
            String t = shortTitle(c.title, name);
            if (t.equalsIgnoreCase("setup") || t.equalsIgnoreCase(Messages.PLUGINS_SETUP.toString())) {
                t = Messages.PLUGINS_SETUP.toString();
            }
            sub.add(item(t + " …", c.description, "setup:" + inst.id(), c.action));
            settings = true;
        }
        for (final ExtensionManager.Page p : manager.pages()) {
            if (!p.owner.equals(inst.id()) || p.setup) {
                continue;
            }
            if (any && !settings) {
                sub.addSeparator();
            }
            sub.add(item(String.format(Messages.PLUGINS_SETTINGS_PAGE.toString(), p.title) + " …", p.description,
                    "settings:" + p.title, () -> openPage(p.title)));
            settings = true;
        }
        if (any || settings) {
            sub.addSeparator();
        }

        //1 click on/off for the plugins built into YaBS
        if (inst.isBuiltIn()) {
            final JCheckBoxMenuItem toggle = new JCheckBoxMenuItem(Messages.PLUGINS_ENABLED_TOGGLE.toString(), running);
            toggle.setName("systemPlugin:" + inst.id());
            toggle.addActionListener(e -> manager.setEnabled(inst, toggle.isSelected()));
            sub.add(toggle);
        }
        JMenuItem details = item(Messages.PLUGINS_DETAILS.toString() + " …", null, "details:" + inst.id(),
                () -> openManager(inst.id()));
        sub.add(details);
        return sub;
    }

    private static JMenuItem item(String text, String tip, String name, Runnable action) {
        JMenuItem i = new JMenuItem(text);
        i.setName(name);
        if (tip != null && !tip.isEmpty()) {
            i.setToolTipText(tip);
        }
        i.addActionListener(e -> action.run());
        return i;
    }

    /**
     * @param title a command title like "DATEV: Export"
     * @param plugin the name of the plugin
     * @return the title without the repeated plugin name ("Export")
     */
    public static String shortTitle(String title, String plugin) {
        if (title == null) {
            return "";
        }
        String t = title.trim();
        if (plugin == null || plugin.isEmpty()) {
            return t;
        }
        String lower = t.toLowerCase(Locale.ROOT);
        String p = plugin.trim().toLowerCase(Locale.ROOT);
        for (String sep : new String[]{":", " -", " –", " ›", " >"}) {
            if (lower.startsWith(p + sep)) {
                String rest = t.substring(p.length() + sep.length()).replaceFirst("^[\\s\\-–:›>]+", "").trim();
                if (!rest.isEmpty()) {
                    return Character.toUpperCase(rest.charAt(0)) + rest.substring(1);
                }
            }
        }
        return t;
    }

    private static String description(ExtensionManager.Installed inst) {
        try {
            String d = inst.extension.description();
            return d == null ? "" : d.trim();
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * Opens the plugin manager in the settings
     */
    public static void openManager() {
        openManager(null);
    }

    /**
     * Opens the plugin manager in the settings with the plugin selected
     *
     * @param pluginId the plugin to show, null: none
     */
    public static void openManager(String pluginId) {
        mpv5.ui.dialogs.subcomponents.ControlPanel_Plugins.requestSelection(pluginId);
        for (MPControlPanel.Entry e : MPControlPanel.entries()) {
            if (e.isPanel(mpv5.ui.dialogs.subcomponents.ControlPanel_Plugins.class)) {
                MPControlPanel.show(e);
                return;
            }
        }
    }

    /**
     * Opens a settings page of a plugin (Settings › Plugins)
     *
     * @param title
     */
    static void openPage(String title) {
        for (MPControlPanel.Entry e : MPControlPanel.entries()) {
            if (e.isPanel(MPControlPanel.PluginPage.class) && title.equals(e.title)) {
                MPControlPanel.show(e);
                return;
            }
        }
    }
}
