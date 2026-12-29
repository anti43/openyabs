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

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import mpv5.plugin.api.YabsExtension;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The server for AI agents without a database: who gets in, the MCP messages,
 * the extension for Claude Desktop
 */
class AgentServerTest {

    private static final String KEY = "k".repeat(43);
    @TempDir
    Path tmp;
    private boolean readOnly;
    private AgentTools tools;
    private AgentServer server;

    @BeforeEach
    void startServer() throws Exception {
        tools = new AgentTools(new AgentTools.Policy() {
            @Override
            public boolean readOnly() {
                return readOnly;
            }
        }, s -> false, (t, a, r, x) -> { });
        server = new AgentServer(tools, KEY, 0, "1.2.3");
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop();
    }

    /**
     * @return status line and body; raw, to send any Host header
     */
    private String[] send(String method, String path, String headers, String body) throws Exception {
        try (Socket s = new Socket(InetAddress.getByName("127.0.0.1"), server.port())) {
            s.setSoTimeout(20000);
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            OutputStream o = s.getOutputStream();
            o.write((method + " " + path + " HTTP/1.1\r\n" + headers + "Content-Length: " + b.length + "\r\nConnection: close\r\n\r\n")
                    .getBytes(StandardCharsets.UTF_8));
            o.write(b);
            o.flush();
            String all = new String(s.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            int i = all.indexOf("\r\n\r\n");
            return new String[]{all.substring(9, 12), all.substring(i + 4), all.substring(0, i)};
        }
    }

    private static final String JSON = "Content-Type: application/json\r\n";

    private String good() {
        return "Host: 127.0.0.1:" + server.port() + "\r\nAuthorization: Bearer " + KEY + "\r\n";
    }

    private JsonNode rpc(String body) throws Exception {
        String[] r = send("POST", "/mcp", good() + JSON, body);
        assertEquals("200", r[0], r[1]);
        return Schemas.JSON.readTree(r[1]);
    }

    @Test
    void pluginIsListedAsService() {
        boolean found = false;
        for (YabsExtension e : ServiceLoader.load(YabsExtension.class)) {
            found |= AgentApiPlugin.ID.equals(e.id());
        }
        assertTrue(found);
    }

    @Test
    void onlyWithTheKeyAndNotFromWebPages() throws Exception {
        String host = "Host: 127.0.0.1:" + server.port() + "\r\n";
        assertEquals("401", send("GET", "/api/v1/tools", host, "")[0], "no key");
        assertEquals("401", send("GET", "/api/v1/tools", host + "Authorization: Bearer " + KEY + "x\r\n", "")[0], "wrong key");
        assertEquals("403", send("GET", "/api/v1/tools", good().replace("127.0.0.1", "evil.example"), "")[0], "DNS rebinding");
        assertEquals("403", send("GET", "/api/v1/tools", good() + "Origin: https://evil.example\r\n", "")[0], "web page");
        assertEquals("403", send("GET", "/api/v1/tools", good() + "Origin: http://127.0.0.1:3000\r\n", "")[0], "other local port");
        assertEquals("403", send("GET", "/api/v1/tools", good() + "Origin: null\r\n", "")[0], "sandboxed page");
        String[] ok = send("GET", "/api/v1/tools", good(), "");
        assertEquals("200", ok[0]);
        assertFalse(ok[2].toLowerCase().contains("access-control-allow"), "no CORS");
        assertEquals("415", send("POST", "/mcp", good() + "Content-Type: text/plain\r\n", "{}")[0]);
        assertEquals("400", send("POST", "/mcp", good() + JSON, "{nonsense")[0]);
        assertEquals("405", send("GET", "/mcp", good(), "")[0]);
        assertEquals("404", send("GET", "/", good(), "")[0]);
    }

    @Test
    void mcpMessages() throws Exception {
        JsonNode i = rpc("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}");
        assertEquals("2025-06-18", i.at("/result/protocolVersion").asText());
        assertEquals("yabs", i.at("/result/serverInfo/name").asText());
        assertEquals("202", send("POST", "/mcp", good() + JSON, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}")[0]);
        assertEquals(-32601, rpc("{\"jsonrpc\":\"2.0\",\"id\":\"a\",\"method\":\"resources/list\"}").at("/error/code").asInt());
        JsonNode l = rpc("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}");
        Set<String> names = new TreeSet<String>();
        for (JsonNode t : l.at("/result/tools")) {
            names.add(t.path("name").asText());
            assertEquals("object", t.at("/inputSchema/type").asText());
        }
        assertTrue(names.contains("create_document"), names.toString());
        for (String n : names) {
            assertFalse(n.matches(".*(delete|cancel|finalize|send|sql|print|setting).*"), "not for agents: " + n);
        }
        JsonNode c = rpc("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"delete_everything\"}}");
        assertTrue(c.at("/result/isError").asBoolean());
        // oversized JSON-RPC batch is rejected
        StringBuilder batch = new StringBuilder("[");
        for (int k = 0; k <= AgentServer.MAX_BATCH; k++) {
            if (k > 0) {
                batch.append(',');
            }
            batch.append("{\"jsonrpc\":\"2.0\",\"id\":").append(k).append(",\"method\":\"ping\"}");
        }
        batch.append(']');
        assertEquals("400", send("POST", "/mcp", good() + JSON, batch.toString())[0], "batch limit");
    }

    @Test
    void readOnlyHidesAndRefusesWriting() throws Exception {
        readOnly = true;
        for (JsonNode t : rpc("{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}").at("/result/tools")) {
            assertTrue(t.at("/annotations/readOnlyHint").asBoolean(), t.path("name").asText());
        }
        assertEquals("403", send("POST", "/api/v1/tools/create_contact", good() + JSON, "{\"last_name\":\"X\"}")[0]);
    }

    @Test
    void extensionForClaudeDesktop() throws Exception {
        File f = tmp.resolve("yabs.mcpb").toFile();
        DesktopExtension.write(f, tools, "http://127.0.0.1:" + server.port() + "/mcp", "1.2.3");
        Path dir = tmp.resolve("bundle");
        try (ZipFile z = new ZipFile(f)) {
            for (ZipEntry e : java.util.Collections.list(z.entries())) {
                Path p = dir.resolve(e.getName());
                Files.createDirectories(p.getParent());
                byte[] b = z.getInputStream(e).readAllBytes();
                assertFalse(new String(b, StandardCharsets.UTF_8).contains(KEY), "the key is not in " + e.getName());
                Files.write(p, b);
            }
        }
        JsonNode m = Schemas.JSON.readTree(dir.resolve("manifest.json").toFile());
        assertEquals("server/index.js", m.at("/server/entry_point").asText());
        assertTrue(m.at("/user_config/key/sensitive").asBoolean());

        org.junit.jupiter.api.Assumptions.assumeTrue(hasNode(), "needs node");
        String url = "http://127.0.0.1:" + server.port() + "/mcp";
        String ping = "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"ping\"}";
        String list = "{\"jsonrpc\":\"2.0\",\"id\":8,\"method\":\"tools/list\"}";
        String call = "{\"jsonrpc\":\"2.0\",\"id\":9,\"method\":\"tools/call\",\"params\":{\"name\":\"nothing\"}}";
        assertTrue(bridge(dir, url, KEY, ping).path("result").isObject());
        assertTrue(bridge(dir, url, KEY, call).at("/result/content/0/text").asText().contains("no tool"));
        assertTrue(bridge(dir, url, "wrong", call).at("/result/content/0/text").asText().contains("access key"));
        //YaBS is closed: the tools stay listed, a call says what to do
        server.stop();
        assertTrue(bridge(dir, url, KEY, list).at("/result/tools").size() > 5);
        assertTrue(bridge(dir, url, KEY, call).at("/result/content/0/text").asText().contains("not running"));
    }

    @Test
    void textsInBothLanguages() throws Exception {
        java.util.Properties en = texts(AgentApiPlugin.I18N_EN);
        java.util.Properties de = texts(AgentApiPlugin.I18N_DE);
        assertEquals(new TreeSet<Object>(en.keySet()), new TreeSet<Object>(de.keySet()));
        //the user confirms changes: each field an agent can set has a name
        for (AgentTools.Tool t : tools.available()) {
            if (t.writes) {
                t.schema.path("properties").fieldNames().forEachRemaining(f -> {
                    if (!Set.of("contact_id", "product_id", "document_id", "type", "from_type", "to_type", "positions",
                            "amount", "date", "allow_duplicate").contains(f)) {
                        assertTrue(en.containsKey("field." + f), t.name + " " + f);
                    }
                });
            }
        }
        for (String k : AgentService.READ_TYPES) {
            assertTrue(en.containsKey("type." + k), k);
        }
    }

    @Test
    void journalRetainsThreeDaysAndTracksRollback() throws Exception {
        Path dir = tmp.resolve("journal");
        Files.createDirectories(dir);
        java.time.LocalDate today = java.time.LocalDate.now();
        File keep0 = dir.resolve("agent-tx-" + today + ".jsonl").toFile();
        File keep1 = dir.resolve("agent-tx-" + today.minusDays(1) + ".jsonl").toFile();
        File keep2 = dir.resolve("agent-tx-" + today.minusDays(2) + ".jsonl").toFile();
        File old3 = dir.resolve("agent-tx-" + today.minusDays(3) + ".jsonl").toFile();
        Files.writeString(keep0.toPath(), "", StandardCharsets.UTF_8);
        Files.writeString(keep1.toPath(), "", StandardCharsets.UTF_8);
        Files.writeString(keep2.toPath(), "", StandardCharsets.UTF_8);
        Files.writeString(old3.toPath(), "", StandardCharsets.UTF_8);

        AgentJournal j = new AgentJournal(dir.toFile());
        assertTrue(keep0.exists());
        assertTrue(keep1.exists());
        assertTrue(keep2.exists());
        assertFalse(old3.exists(), "files older than 3 calendar days must be purged");

        var before = Schemas.JSON.createObjectNode().put("city", "Berlin").put("name", "Muster");
        var after = Schemas.JSON.createObjectNode().put("city", "Bonn").put("name", "Muster");
        AgentJournal.Entry e = j.record("update_contact", "Change city", "contact", "", 42, "KD-42", before, after);
        assertTrue(e.rollbackable);
        assertEquals(1, e.diff.size());
        assertEquals("city", e.diff.get(0).path("field").asText());
        assertEquals("Berlin", e.diff.get(0).path("before").asText());
        assertEquals("Bonn", e.diff.get(0).path("after").asText());

        AgentJournal.Entry pay = j.record("record_payment", "Payment", "document", "invoice", 7, "RE-7", before, after);
        assertFalse(pay.rollbackable, "payments must never be auto-rollbackable");

        j.markRolledBack(e.txId, "Restored contact KD-42.");
        var loaded = j.listRecent();
        assertEquals(2, loaded.size());
        AgentJournal.Entry loadedContact = loaded.stream().filter(x -> e.txId.equals(x.txId)).findFirst().orElseThrow();
        assertTrue(loadedContact.rolledBack);
        assertEquals("Restored contact KD-42.", loadedContact.rollbackNote);
        assertTrue(AgentJournal.formatDetails(loadedContact).contains("city: Berlin -> Bonn"));
    }

    @Test
    void productImageValidation() throws Exception {
        // 1x1 transparent PNG
        String pngB64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=";
        var okArgs = new Args(Schemas.JSON.createObjectNode()
                .put("image_base64", "data:image/png;base64," + pngB64)
                .put("image_name", "../../weird name/photo.exe"), "");
        var img = AgentService.decodeImage(okArgs);
        assertNotNull(img);
        assertEquals("image/png", img.mime);
        assertEquals(".png", img.ext);
        assertEquals("photo.png", img.name);
        assertTrue(img.bytes.length > 0);

        // JPEG magic bytes
        String jpgB64 = java.util.Base64.getEncoder().encodeToString(new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x00});
        var jpg = AgentService.decodeImage(new Args(Schemas.JSON.createObjectNode().put("image_base64", jpgB64), ""));
        assertEquals("image/jpeg", jpg.mime);
        assertEquals("product.jpg", jpg.name);

        // GIF magic bytes
        String gifB64 = java.util.Base64.getEncoder().encodeToString("GIF89a0000".getBytes(StandardCharsets.US_ASCII));
        var gif = AgentService.decodeImage(new Args(Schemas.JSON.createObjectNode().put("image_base64", gifB64), ""));
        assertEquals("image/gif", gif.mime);
        assertEquals("product.gif", gif.name);

        // Rejected: SVG / non-image
        String svgB64 = java.util.Base64.getEncoder().encodeToString("<svg></svg>".getBytes(StandardCharsets.UTF_8));
        assertThrows(ToolException.class, () -> AgentService.decodeImage(
                new Args(Schemas.JSON.createObjectNode().put("image_base64", svgB64), "")));

        // Rejected: invalid base64
        assertThrows(ToolException.class, () -> AgentService.decodeImage(
                new Args(Schemas.JSON.createObjectNode().put("image_base64", "%%%not-base64%%%"), "")));

        // Rejected: image_name without image_base64
        assertThrows(ToolException.class, () -> AgentService.decodeImage(
                new Args(Schemas.JSON.createObjectNode().put("image_name", "a.png"), "")));
    }

    private static java.util.Properties texts(String path) throws Exception {
        java.util.Properties p = new java.util.Properties();
        try (InputStreamReader r = new InputStreamReader(AgentServerTest.class.getResourceAsStream(path), StandardCharsets.UTF_8)) {
            p.load(r);
        }
        return p;
    }

    private static boolean hasNode() {
        try {
            return new ProcessBuilder("node", "--version").start().waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static JsonNode bridge(Path dir, String url, String key, String line) throws Exception {
        ProcessBuilder b = new ProcessBuilder("node", dir.resolve("server/index.js").toString());
        b.environment().put("YABS_API_URL", url);
        b.environment().put("YABS_API_KEY", key);
        b.redirectError(ProcessBuilder.Redirect.INHERIT);
        Process p = b.start();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            p.getOutputStream().write((line + "\n").getBytes(StandardCharsets.UTF_8));
            p.getOutputStream().close();
            String answer = r.readLine();
            assertNotNull(answer, "an answer to " + line);
            assertTrue(p.waitFor(20, TimeUnit.SECONDS), "ends with its input");
            return Schemas.JSON.readTree(answer);
        } finally {
            p.destroyForcibly();
        }
    }
}
