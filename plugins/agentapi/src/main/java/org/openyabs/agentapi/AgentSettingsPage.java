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
package org.openyabs.agentapi;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.io.File;
import java.io.IOException;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JTextField;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.ModernTheme;
import mpv5.ui.modern.PrimaryButton;
import mpv5.ui.modern.SetupPage;
import mpv5.usermanagement.MPSecurityManager;

/**
 * Settings &gt; Plugins &gt; AI agents
 */
final class AgentSettingsPage {

    private AgentSettingsPage() {
    }

    static JComponent create(ExtensionContext yabs, AgentApiPlugin plugin) {
        JCheckBox enabled = new JCheckBox(yabs.tr("settings.enabled"), plugin.enabled());
        JCheckBox readOnly = new JCheckBox(yabs.tr("settings.readOnly"), plugin.readOnly());
        JCheckBox confirmAll = new JCheckBox(yabs.tr("settings.confirmAll"), plugin.confirmAll());
        JTextField port = new JTextField(String.valueOf(plugin.port()), 8);
        JLabel state = new JLabel();
        Runnable show = () -> {
            boolean blocked = plugin.gdprBlocked();
            enabled.setEnabled(!blocked);
            if (blocked) {
                state.setText(yabs.tr("state.gdprBlocked"));
            } else {
                state.setText(plugin.running() ? yabs.tr("state.running", plugin.url()) : yabs.tr("state.stopped"));
            }
        };
        show.run();

        SetupPage page = new SetupPage(yabs.tr("plugin.name"), yabs.tr("settings.intro"));
        page.card(new Card(yabs.tr("card.access"))
                .addFull(SetupPage.plain(enabled))
                .addFull(SetupPage.plain(readOnly))
                .addFull(SetupPage.plain(confirmAll))
                .row(Card.field(yabs.tr("settings.port"), ModernTheme.roomy(port), 1))
                .addFull(state));

        String connect = yabs.tr("card.connect");
        JButton claude = new PrimaryButton(yabs.tr("btn.claude"), null);
        claude.addActionListener(e -> saveExtension(yabs, plugin, claude));
        page.action(connect, claude, "Claude Desktop", yabs.tr("connect.claude"));
        JButton key = new JButton(yabs.tr("btn.key"));
        key.addActionListener(e -> {
            if (MPSecurityManager.checkAdminAccess()) {
                copy(yabs, plugin.key(), yabs.tr("copied.key"));
            }
        });
        page.action(connect, key, yabs.tr("connect.key.title"), yabs.tr("connect.key"));
        JButton config = new JButton(yabs.tr("btn.config"));
        config.addActionListener(e -> {
            if (MPSecurityManager.checkAdminAccess()) {
                copy(yabs, antigravity(plugin), yabs.tr("copied.config"));
            }
        });
        page.action(connect, config, "Antigravity", yabs.tr("connect.config"));
        JButton renew = new JButton(yabs.tr("btn.newKey"));
        renew.addActionListener(e -> {
            if (MPSecurityManager.checkAdminAccess()
                    && mpv5.ui.dialogs.Popup.Y_N_dialog(yabs.tr("newKey.ask"), yabs.tr("plugin.name"))) {
                plugin.newKey();
                plugin.restart();
                show.run();
            }
        });
        page.action(connect, renew, yabs.tr("connect.newKey.title"), yabs.tr("connect.newKey"));
        JButton log = new JButton(yabs.tr("btn.log"));
        log.addActionListener(e -> {
            if (!MPSecurityManager.checkAdminAccess()) {
                return;
            }
            if (plugin.logFile().isFile()) {
                yabs.openFile(plugin.logFile());
            } else {
                yabs.notify(yabs.tr("log.empty"));
            }
        });
        page.action(connect, log, yabs.tr("connect.log.title"), yabs.tr("connect.log"));
        page.note(yabs.tr("note.limits"));
        page.note(yabs.tr("note.privacy"));

        PrimaryButton save = SetupPage.saveButton(yabs.tr("settings.save"));
        save.addActionListener(e -> {
            if (!MPSecurityManager.checkAdminAccess()) {
                return;
            }
            if (enabled.isSelected() && plugin.gdprBlocked()) {
                yabs.error(yabs.tr("error.gdprBlocked"));
                show.run();
                return;
            }
            int p;
            try {
                p = Integer.parseInt(port.getText().trim());
            } catch (NumberFormatException x) {
                p = 0;
            }
            if (p < 1024 || p > 65535) {
                yabs.error(yabs.tr("error.portNumber"));
                return;
            }
            if (enabled.isSelected() && !readOnly.isSelected() && !confirmAll.isSelected() && plugin.confirmAll()) {
                if (!mpv5.ui.dialogs.Popup.Y_N_dialog(yabs.tr("confirmAll.disable.ask"), yabs.tr("plugin.name"))) {
                    return;
                }
            }
            plugin.configure(enabled.isSelected(), p, readOnly.isSelected(), confirmAll.isSelected());
            if (plugin.restart() == null) {
                yabs.notify(yabs.tr("settings.saved"));
            }
            show.run();
        });
        return page.build(save);
    }

    /**
     * The entry for the mcp_config.json of Antigravity
     */
    static String antigravity(AgentApiPlugin plugin) {
        ObjectNode n = Schemas.JSON.createObjectNode();
        ObjectNode y = n.putObject("mcpServers").putObject("yabs");
        y.put("serverUrl", plugin.url());
        y.putObject("headers").put("Authorization", "Bearer " + plugin.key());
        return n.toPrettyString();
    }

    private static void copy(ExtensionContext yabs, String text, String message) {
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
        yabs.notify(message);
    }

    private static void saveExtension(ExtensionContext yabs, AgentApiPlugin plugin, JComponent parent) {
        JFileChooser fc = new JFileChooser();
        fc.setSelectedFile(new File(fc.getCurrentDirectory(), "yabs.mcpb"));
        if (fc.showSaveDialog(parent) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File f = fc.getSelectedFile();
        if (!f.getName().endsWith(".mcpb")) {
            f = new File(f.getParentFile(), f.getName() + ".mcpb");
        }
        if (f.exists() && !mpv5.ui.dialogs.Popup.Y_N_dialog(yabs.tr("overwrite.ask", f.getName()), yabs.tr("plugin.name"))) {
            return;
        }
        try {
            DesktopExtension.write(f, plugin.tools(), plugin.url(), plugin.version());
            yabs.notify(yabs.tr("claude.saved", f.getPath()));
        } catch (IOException e) {
            Log.Debug(AgentSettingsPage.class, e);
            yabs.error(yabs.tr("error.write", e.getMessage()));
        }
    }
}
