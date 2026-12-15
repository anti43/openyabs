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

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import mpv5.logging.Log;

/**
 * The web server of YaBS unterwegs. It only answers on a local port: put a
 * proxy (nginx, Caddy ...) in front of it for HTTPS and the external address.
 * <ul>
 * <li>{@code GET /p/<name>}: a page from the database (no sign-in, pages hold
 * no data)</li>
 * <li>{@code POST /api/me}: the user of the token</li>
 * <li>{@code POST /api/<action>}: runs an action of the database with the
 * values of the form; the token goes in {@code Authorization: Bearer}</li>
 * </ul>
 * Requests are handled one after the other.
 */
public final class UnterwegsServer {

    private static final int MAX_BODY = 64 * 1024;
    private final String host;
    private final int port;
    private HttpServer server;

    public UnterwegsServer(String host, int port) {
        this.host = host == null || host.trim().isEmpty() ? "127.0.0.1" : host.trim();
        this.port = port;
    }

    /**
     * @throws IOException if the port is taken
     */
    public synchronized void start() throws IOException {
        if (server != null) {
            return;
        }
        server = HttpServer.create(new InetSocketAddress(host, port), 0);
        server.createContext("/", this::handle);
        server.setExecutor(Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "unterwegs-server");
            t.setDaemon(true);
            return t;
        }));
        server.start();
    }

    public synchronized void stop() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    public synchronized boolean isRunning() {
        return server != null;
    }

    private void handle(HttpExchange e) throws IOException {
        try {
            String path = e.getRequestURI().getPath();
            if (path.equals("/") || path.equals("/p") || path.equals("/p/")) {
                e.getResponseHeaders().set("Location", path.equals("/p/") ? "index" : "p/index");
                send(e, 302, "text/plain", "");
            } else if (path.startsWith("/p/")) {
                page(e, path.substring(3));
            } else if (path.startsWith("/api/")) {
                api(e, path.substring(5));
            } else {
                send(e, 404, "text/plain", "Not found");
            }
        } catch (Exception ex) {
            Log.Debug(this, ex);
            json(e, 500, error(ex.getMessage()));
        } finally {
            e.close();
        }
    }

    private void page(HttpExchange e, String name) throws Exception {
        String content = UnterwegsStore.validName(name) ? UnterwegsStore.page(UnterwegsStore.connection(), name) : null;
        if (content == null) {
            send(e, 404, "text/plain", "Not found");
            return;
        }
        String type = name.endsWith(".js") ? "text/javascript"
                : name.endsWith(".css") ? "text/css"
                : name.endsWith(".json") ? "application/json" : "text/html";
        send(e, 200, type + "; charset=utf-8", content);
    }

    private void api(HttpExchange e, String action) throws Exception {
        if (!"POST".equalsIgnoreCase(e.getRequestMethod())) {
            json(e, 405, error("POST only"));
            return;
        }
        Connection conn = UnterwegsStore.connection();
        int user = UnterwegsStore.userOf(conn, token(e));
        if (user <= 0) {
            json(e, 401, error("Zugang ungültig oder gesperrt / access invalid or revoked"));
            return;
        }
        if (action.equals("me")) {
            json(e, 200, "{\"user\":" + q(UnterwegsStore.userName(conn, user)) + "}");
            return;
        }
        String sql = UnterwegsStore.validName(action) ? UnterwegsStore.action(conn, action) : null;
        if (sql == null) {
            json(e, 404, error("Unknown action " + action));
            return;
        }
        UnterwegsStore.Result r = UnterwegsStore.run(conn, sql, user, form(e));
        json(e, 200, "{\"rows\":" + json(r.rows) + ",\"updated\":" + r.updated + "}");
    }

    static String token(HttpExchange e) {
        String auth = e.getRequestHeaders().getFirst("Authorization");
        if (auth != null && auth.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return auth.substring(7).trim();
        }
        return e.getRequestHeaders().getFirst("X-Token");
    }

    private static Map<String, String> form(HttpExchange e) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = e.getRequestBody()) {
            byte[] buf = new byte[4096];
            int r;
            while ((r = in.read(buf)) > 0) {
                out.write(buf, 0, r);
                if (out.size() > MAX_BODY) {
                    throw new IOException("Request too large");
                }
            }
        }
        return parseForm(new String(out.toByteArray(), StandardCharsets.UTF_8));
    }

    /**
     * @param body application/x-www-form-urlencoded
     * @return the values
     */
    static Map<String, String> parseForm(String body) {
        Map<String, String> map = new HashMap<String, String>();
        for (String pair : body.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int i = pair.indexOf('=');
            String k = URLDecoder.decode(i < 0 ? pair : pair.substring(0, i), StandardCharsets.UTF_8);
            String v = i < 0 ? "" : URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8);
            map.put(k, v);
        }
        return map;
    }

    // ------------------------------------------------------------ output
    private static void send(HttpExchange e, int status, String type, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        e.getResponseHeaders().set("Content-Type", type);
        e.getResponseHeaders().set("Cache-Control", "no-store");
        e.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        e.sendResponseHeaders(status, b.length == 0 ? -1 : b.length);
        if (b.length > 0) {
            try (OutputStream os = e.getResponseBody()) {
                os.write(b);
            }
        }
    }

    private static void json(HttpExchange e, int status, String body) throws IOException {
        send(e, status, "application/json; charset=utf-8", body);
    }

    private static String error(String message) {
        return "{\"error\":" + q(message == null ? "Error" : message) + "}";
    }

    static String json(List<Map<String, Object>> rows) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            sb.append(i == 0 ? "{" : ",{");
            Iterator<Map.Entry<String, Object>> it = rows.get(i).entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, Object> c = it.next();
                sb.append(q(c.getKey())).append(':');
                Object v = c.getValue();
                if (v == null) {
                    sb.append("null");
                } else if (v instanceof BigDecimal) {
                    sb.append(((BigDecimal) v).stripTrailingZeros().toPlainString());
                } else if (v instanceof Number) {
                    sb.append(v);
                } else {
                    sb.append(q(String.valueOf(v)));
                }
                if (it.hasNext()) {
                    sb.append(',');
                }
            }
            sb.append('}');
        }
        return sb.append(']').toString();
    }

    static String q(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 0x20 || c == '<' || c == '>') {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        return sb.append('"').toString();
    }
}
