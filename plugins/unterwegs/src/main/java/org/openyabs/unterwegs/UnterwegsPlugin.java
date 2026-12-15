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
package org.openyabs.unterwegs;

import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;
import mpv5.plugin.api.PluginSettings;
import mpv5.plugin.api.YabsExtension;

/**
 * YaBS unterwegs: access to YaBS from the phone. A small web server serves
 * pages from the database and runs the actions defined in the database (no
 * other SQL) for users who signed in by scanning a QR code with their access
 * token. A proxy (nginx ...) in front of it provides HTTPS and the external
 * address.
 */
public final class UnterwegsPlugin implements YabsExtension {

    public static final String ID = "org.openyabs.unterwegs";
    static final String HOST = "host";
    static final String PORT = "port";
    static final String URL = "url";
    static final String AUTOSTART = "autostart";
    private ExtensionContext ctx;
    private UnterwegsServer server;

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return ctx != null ? ctx.tr("plugin.name") : "YaBS unterwegs";
    }

    @Override
    public String description() {
        return ctx != null ? ctx.tr("plugin.description")
                : "Zugriff vom Handy: Seiten aus der Datenbank, Anmeldung per QR-Code, hinter nginx.";
    }

    @Override
    public String version() {
        return YabsExtension.jarVersionOr(getClass(), "1.0.0");
    }

    @Override
    public String author() {
        return "OpenYaBS Community";
    }

    @Override
    public void start(final ExtensionContext yabs) throws Exception {
        this.ctx = yabs;
        ClassLoader cl = UnterwegsPlugin.class.getClassLoader();
        yabs.addTranslationBundle("en", "/org/openyabs/unterwegs/i18n/messages_en.properties", cl);
        yabs.addTranslationBundle("de", "/org/openyabs/unterwegs/i18n/messages_de.properties", cl);
        if (UnterwegsStore.hasDatabase()) {
            UnterwegsStore.initSchema(UnterwegsStore.connection());
            UnterwegsStore.install(UnterwegsStore.connection(), false);
        }
        yabs.addSetup(yabs.tr("cmd.setup"), yabs.tr("tab.title"), yabs.tr("cmd.setup.desc"), () -> new UnterwegsUi(yabs, this));
        if (yabs.settings().getBoolean(AUTOSTART, false)) {
            try {
                startServer();
            } catch (Exception e) {
                Log.Debug(this, e);
                yabs.error(yabs.tr("err.start", e.getMessage()));
            }
        }
    }

    @Override
    public void stop() {
        stopServer();
    }

    synchronized void startServer() throws Exception {
        stopServer();
        PluginSettings s = ctx.settings();
        //actions of plugins started after this one
        UnterwegsStore.install(UnterwegsStore.connection(), false);
        server = new UnterwegsServer(s.get(HOST, "127.0.0.1"), Integer.parseInt(s.get(PORT, "8090").trim()));
        server.start();
    }

    synchronized void stopServer() {
        if (server != null) {
            server.stop();
            server = null;
        }
    }

    synchronized boolean running() {
        return server != null && server.isRunning();
    }
}
