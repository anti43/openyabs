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

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Writes the extension for Claude Desktop (yabs.mcpb, MCP Bundle): Claude
 * Desktop starts local MCP servers as programs, so the bundle holds a small
 * bridge that passes the messages on to the server in YaBS. It runs with the
 * Node.js of Claude Desktop. The access key is not in the file, Claude Desktop
 * asks for it when the extension is installed.
 */
final class DesktopExtension {

    private DesktopExtension() {
    }

    static void write(File target, AgentTools tools, String url, String version) throws IOException {
        //the bridge answers with these while YaBS is not running
        AgentServer describing = new AgentServer(tools, "0".repeat(32), 0, version);
        ObjectNode offline = Schemas.JSON.createObjectNode();
        offline.set("initialize", describing.initialize(""));
        offline.set("tools", describing.toolList());
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(target.toPath()), StandardCharsets.UTF_8)) {
            entry(z, "manifest.json", Schemas.JSON.writerWithDefaultPrettyPrinter()
                    .writeValueAsBytes(manifest(tools, url, version)));
            try (InputStream in = DesktopExtension.class.getResourceAsStream("/org/openyabs/agentapi/bridge/index.js")) {
                if (in == null) {
                    throw new IOException("bridge/index.js is missing in the plugin");
                }
                entry(z, "server/index.js", in.readAllBytes());
            }
            entry(z, "server/offline.json", Schemas.JSON.writeValueAsBytes(offline));
        }
    }

    private static void entry(ZipOutputStream z, String name, byte[] b) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(b);
        z.closeEntry();
    }

    private static ObjectNode manifest(AgentTools tools, String url, String version) {
        ObjectNode m = Schemas.JSON.createObjectNode();
        m.put("manifest_version", "0.3");
        m.put("name", "yabs");
        m.put("display_name", "YaBS");
        m.put("version", version.matches("\\d+\\.\\d+\\.\\d+") ? version : "1.0.0");
        m.put("description", "Customers, products, offers, orders and invoices in the YaBS running on this computer");
        m.putObject("author").put("name", "openyabs").put("url", "https://github.com/anti43/openyabs");
        m.put("documentation", AgentApiPlugin.HELP_EN);
        m.put("license", "GPL-3.0");
        ObjectNode server = m.putObject("server");
        server.put("type", "node");
        server.put("entry_point", "server/index.js");
        ObjectNode c = server.putObject("mcp_config");
        c.put("command", "node");
        c.putArray("args").add("${__dirname}/server/index.js");
        c.putObject("env").put("YABS_API_URL", "${user_config.url}").put("YABS_API_KEY", "${user_config.key}");
        ObjectNode u = m.putObject("user_config");
        u.putObject("key").put("type", "string").put("title", "Access key / Zugangsschl\u00fcssel")
                .put("description", "YaBS: Settings > Plugins > AI agents (Einstellungen > Plugins > KI-Agenten)")
                .put("sensitive", true).put("required", true);
        u.putObject("url").put("type", "string").put("title", "Address / Adresse")
                .put("description", "Only change it if the port was changed in YaBS")
                .put("default", url).put("required", true);
        ArrayNode l = m.putArray("tools");
        for (AgentTools.Tool t : tools.available()) {
            l.addObject().put("name", t.name).put("description", t.title);
        }
        return m;
    }
}
