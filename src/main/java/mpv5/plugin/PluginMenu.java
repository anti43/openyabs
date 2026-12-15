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
import java.util.List;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JMenu;
import javax.swing.JMenuBar;
import javax.swing.JMenuItem;
import mpv5.globals.Messages;
import mpv5.ui.panels.MPControlPanel;

/**
 * The menu "Plugins": the commands of the running plugins, 1-click toggles for
 * built-in system plugins, and the plugin manager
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
        String plugin = null;
        for (ExtensionManager.Command c : manager.commands()) {
            if (!c.plugin.equals(plugin)) {
                if (plugin != null) {
                    target.addSeparator();
                }
                plugin = c.plugin;
                JMenuItem h = new JMenuItem(c.plugin);
                h.setEnabled(false);
                target.add(h);
            }
            JMenuItem i = new JMenuItem("   " + c.title);
            if (!c.description.isEmpty()) {
                i.setToolTipText(c.description);
            }
            i.addActionListener(e -> c.action.run());
            target.add(i);
        }
        List<ExtensionManager.Installed> builtIn = new ArrayList<ExtensionManager.Installed>();
        for (ExtensionManager.Installed inst : manager.list()) {
            if (inst.isBuiltIn()) {
                builtIn.add(inst);
            }
        }
        if (plugin == null && builtIn.isEmpty()) {
            JMenuItem none = new JMenuItem(Messages.PLUGINS_NO_COMMANDS.toString());
            none.setEnabled(false);
            target.add(none);
        }
        if (!builtIn.isEmpty()) {
            if (plugin != null) {
                target.addSeparator();
            }
            JMenuItem header = new JMenuItem(Messages.PLUGINS_SYSTEM.toString());
            header.setEnabled(false);
            target.add(header);
            for (final ExtensionManager.Installed inst : builtIn) {
                boolean running = inst.getState() == ExtensionManager.State.RUNNING;
                final JCheckBoxMenuItem toggle = new JCheckBoxMenuItem(ExtensionManager.name(inst), running);
                toggle.setName("systemPlugin:" + inst.id());
                String tip = "";
                try {
                    String desc = inst.extension.description();
                    if (desc != null) {
                        tip = desc.trim();
                    }
                } catch (Throwable ignored) {
                }
                if (inst.getState() == ExtensionManager.State.FAILED && inst.getError() != null) {
                    tip = tip.isEmpty() ? inst.getError() : tip + " (" + inst.getError() + ")";
                }
                if (!tip.isEmpty()) {
                    toggle.setToolTipText(tip);
                }
                toggle.addActionListener(e -> manager.setEnabled(inst, toggle.isSelected()));
                target.add(toggle);
            }
        }
        target.addSeparator();
        JMenuItem manage = new JMenuItem(Messages.PLUGINS_MANAGE.toString() + " \u2026");
        manage.addActionListener(e -> openManager());
        target.add(manage);
    }

    /**
     * Opens the plugin manager in the settings
     */
    public static void openManager() {
        for (MPControlPanel.Entry e : MPControlPanel.entries()) {
            if (e.isPanel(mpv5.ui.dialogs.subcomponents.ControlPanel_Plugins.class)) {
                MPControlPanel.show(e);
                return;
            }
        }
    }
}
