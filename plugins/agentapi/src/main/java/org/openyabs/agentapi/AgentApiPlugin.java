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

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.EnumSet;
import java.util.Set;
import mpv5.logging.Log;
import mpv5.plugin.ExtensionManager;
import mpv5.plugin.api.ExtensionContext;
import mpv5.plugin.api.YabsExtension;

/**
 * AI agents: a local interface (HTTP and MCP) that lets the AI programs on this
 * computer (Claude Desktop, Antigravity ...) read and create customers,
 * products, offers, orders and invoices, within fixed limits. Off until the
 * user switches it on.
 */
public final class AgentApiPlugin implements YabsExtension, AgentTools.Policy {

    public static final String ID = "org.openyabs.agentapi";
    static final String I18N_EN = "/org/openyabs/agentapi/i18n/messages_en.properties";
    static final String I18N_DE = "/org/openyabs/agentapi/i18n/messages_de.properties";
    static final String HELP_EN = "https://github.com/anti43/openyabs/wiki/AI-agents-plugin-(EN)";
    static final String HELP_DE = "https://github.com/anti43/openyabs/wiki/KI-Agenten-Plugin";
    static final int DEFAULT_PORT = 8737;
    private static final String S_ENABLED = "enabled";
    private static final String S_PORT = "port";
    private static final String S_KEY = "key";
    private static final String S_READ_ONLY = "readonly";
    private static final String S_CONFIRM_ALL = "confirmall";
    private static final String KEY_FILE = "access.key";

    private ExtensionContext ctx;
    private AgentTools tools;
    private AgentLog log;
    private AgentServer server;
    private final Runnable onPluginsChanged = this::enforceGdprGuard;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return ctx != null ? ctx.tr("plugin.name") : "KI-Agenten / AI agents";
    }

    @Override
    public String description() {
        return ctx != null ? ctx.tr("plugin.description")
                : "Lokale Schnittstelle (HTTP und MCP) f\u00fcr KI-Programme auf diesem Computer, z. B. Claude Desktop oder Antigravity: "
                + "Kunden, Artikel, Angebote, Auftr\u00e4ge und Rechnungen anlegen, innerhalb fester Grenzen.";
    }

    @Override
    public String version() {
        return YabsExtension.jarVersionOr(getClass(), "1.0.0");
    }

    @Override
    public String minYabsVersion() {
        return "2.0.45";
    }

    @Override
    public String author() {
        return "openyabs";
    }

    @Override
    public String license() {
        return GPL_3;
    }

    @Override
    public void start(ExtensionContext yabs) {
        ctx = yabs;
        ClassLoader cl = getClass().getClassLoader();
        yabs.addTranslationBundle("en", I18N_EN, cl);
        yabs.addTranslationBundle("de", I18N_DE, cl);
        log = new AgentLog(yabs, logFile());
        tools = new AgentTools(this, new ApprovalDialog(yabs), log, yabs::refreshView);
        yabs.addSetup(yabs.tr("cmd.setup"), yabs.tr("plugin.name"), yabs.tr("settings.description"),
                () -> AgentSettingsPage.create(yabs, this));
        ExtensionManager.instance().addChangeListener(onPluginsChanged);
        restart();
    }

    @Override
    public void stop() {
        ExtensionManager em = ExtensionManager.instanceOrNull();
        if (em != null) {
            em.removeChangeListener(onPluginsChanged);
        }
        stopServer();
    }

    private void stopServer() {
        if (server != null) {
            server.stop();
            server = null;
        }
    }

    /**
     * @return {@code true} if any installed, non-disabled plugin declares
     * {@link YabsExtension#isGdprSensitive()}
     */
    boolean gdprBlocked() {
        ExtensionManager em = ExtensionManager.instanceOrNull();
        return em != null && em.hasGdprSensitivePlugin();
    }

    private void enforceGdprGuard() {
        if (gdprBlocked() && running()) {
            stopServer();
            if (ctx != null) {
                ctx.notify(ctx.tr("error.gdprBlocked"));
            }
        }
    }

    /**
     * Starts the server with the current settings, or stops it
     *
     * @return null, or why it does not run although it should
     */
    String restart() {
        stopServer();
        if (!enabled()) {
            return null;
        }
        if (gdprBlocked()) {
            String m = ctx.tr("error.gdprBlocked");
            ctx.notify(m);
            return m;
        }
        AgentServer s = new AgentServer(tools, key(), port(), version(),
                (status, reason) -> {
                    if (log != null) {
                        log.rejected(status, reason);
                    }
                });
        try {
            s.start();
            server = s;
            return null;
        } catch (IOException e) {
            Log.Debug(AgentApiPlugin.class, e);
            String m = ctx.tr("error.port", String.valueOf(port()));
            ctx.notify(m);
            return m;
        }
    }

    boolean running() {
        return server != null && server.isRunning();
    }

    AgentTools tools() {
        return tools;
    }

    File logFile() {
        return new File(ctx.dataFolder(), "agent-api.log");
    }

    String url() {
        return "http://127.0.0.1:" + port() + "/mcp";
    }

    // ------------------------------------------------------------------ settings
    boolean enabled() {
        return ctx.settings().getBoolean(S_ENABLED, false);
    }

    int port() {
        try {
            int p = Integer.parseInt(ctx.settings().get(S_PORT, String.valueOf(DEFAULT_PORT)).trim());
            return p >= 1024 && p <= 65535 ? p : DEFAULT_PORT;
        } catch (NumberFormatException e) {
            return DEFAULT_PORT;
        }
    }

    /**
     * @return the access key, stored in an owner-only file and created on first use
     */
    String key() {
        File kf = keyFile();
        if (kf.isFile()) {
            try {
                String k = Files.readString(kf.toPath(), StandardCharsets.UTF_8).trim();
                if (k.length() >= 32) {
                    return k;
                }
            } catch (IOException e) {
                Log.Debug(AgentApiPlugin.class, e);
            }
        }
        // Migrate legacy key from properties file if present
        String legacy = ctx.settings().get(S_KEY, "");
        if (legacy != null && legacy.trim().length() >= 32) {
            String k = legacy.trim();
            storeKey(kf, k);
            ctx.settings().set(S_KEY, null);
            return k;
        }
        return newKey();
    }

    /**
     * Makes a new key; the old one is worthless after {@link #restart()}
     */
    String newKey() {
        byte[] b = new byte[32];
        new SecureRandom().nextBytes(b);
        String k = Base64.getUrlEncoder().withoutPadding().encodeToString(b);
        storeKey(keyFile(), k);
        ctx.settings().set(S_KEY, null);
        return k;
    }

    private File keyFile() {
        return new File(ctx.dataFolder(), KEY_FILE);
    }

    private static void storeKey(File kf, String key) {
        try {
            File parent = kf.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            Path p = kf.toPath();
            Files.writeString(p, key + "\n", StandardCharsets.UTF_8);
            restrictOwnerOnly(kf);
        } catch (IOException e) {
            Log.Debug(AgentApiPlugin.class, e);
        }
    }

    static void restrictOwnerOnly(File f) {
        try {
            Set<PosixFilePermission> perms = EnumSet.of(
                    PosixFilePermission.OWNER_READ,
                    PosixFilePermission.OWNER_WRITE);
            Files.setPosixFilePermissions(f.toPath(), perms);
        } catch (UnsupportedOperationException | IOException ignored) {
            // Non-POSIX filesystem (e.g. Windows): best-effort owner-only flags
            f.setReadable(false, false);
            f.setReadable(true, true);
            f.setWritable(false, false);
            f.setWritable(true, true);
        }
    }

    @Override
    public boolean readOnly() {
        return ctx.settings().getBoolean(S_READ_ONLY, false);
    }

    @Override
    public boolean confirmAll() {
        // Safe by default: confirm every write in YaBS unless explicitly disabled
        return ctx.settings().getBoolean(S_CONFIRM_ALL, true);
    }

    void configure(boolean enabled, int port, boolean readOnly, boolean confirmAll) {
        ctx.settings().setBoolean(S_ENABLED, enabled);
        ctx.settings().set(S_PORT, String.valueOf(port));
        ctx.settings().setBoolean(S_READ_ONLY, readOnly);
        ctx.settings().setBoolean(S_CONFIRM_ALL, confirmAll);
    }
}
