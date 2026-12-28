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

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import mpv5.db.common.Context;
import mpv5.db.common.QueryHandler;
import mpv5.db.objects.User;
import mpv5.logging.Log;
import mpv5.plugin.api.ExtensionContext;

/**
 * Who did what: every call goes to a log file (one JSON object per line; the
 * names of the fields but not their values, so no personal data), every change
 * also to the history of the record in the database
 */
final class AgentLog implements AgentTools.Recorder {

    private static final long MAX_LOG_BYTES = 5L * 1024 * 1024;
    private final ExtensionContext yabs;
    private final File file;

    AgentLog(ExtensionContext yabs, File file) {
        this.yabs = yabs;
        this.file = file;
    }

    @Override
    public void called(AgentTools.Tool tool, JsonNode args, ObjectNode result, String refusal) {
        ObjectNode n = Schemas.JSON.createObjectNode();
        n.put("time", OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString());
        User u = User.getCurrentUser();
        n.put("user", u == null ? "" : u.__getCname());
        n.put("tool", tool.name);
        n.put("outcome", refusal == null ? "ok" : "refused");
        ArrayNode fields = n.putArray("fields");
        args.fieldNames().forEachRemaining(fields::add);
        for (String id : new String[]{"contact_id", "product_id", "document_id"}) {
            JsonNode v = result != null && result.has(id) ? result.get(id) : args.get(id);
            if (v != null && v.isIntegralNumber()) {
                n.set(id, v);
            }
        }
        append(n);
        if (tool.writes && result != null) {
            history(tool, result, u);
        }
    }

    /**
     * Logs a rejected HTTP request (401/403) without recording any credentials
     */
    void rejected(int status, String reason) {
        ObjectNode n = Schemas.JSON.createObjectNode();
        n.put("time", OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString());
        n.put("outcome", "rejected");
        n.put("status", status);
        n.put("reason", reason == null ? "" : reason);
        append(n);
    }

    private synchronized void append(ObjectNode n) {
        try {
            if (file.isFile() && file.length() >= MAX_LOG_BYTES) {
                File rotated = new File(file.getParentFile(), file.getName() + ".1");
                Files.move(file.toPath(), rotated.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            boolean existed = file.exists();
            Files.write(file.toPath(), (n + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            if (!existed) {
                AgentApiPlugin.restrictOwnerOnly(file);
            }
        } catch (IOException e) {
            Log.Debug(AgentLog.class, e);
        }
    }

    private void history(AgentTools.Tool tool, ObjectNode result, User u) {
        Context c = Context.getContact();
        String key = "contact_id";
        if (result.has("document_id")) {
            c = Context.getInvoice();
            key = "document_id";
        } else if (result.has("product_id")) {
            c = Context.getProduct();
            key = "product_id";
        }
        String message = yabs.tr("history.message", tool.name, result.path("number").asText());
        String userName = u == null ? "" : u.__getCname();
        int groupId = u != null && u.__getGroupsids() > 0 ? u.__getGroupsids() : 1;
        QueryHandler.instanceOf().clone(Context.getHistory())
                .insertHistoryItem(message, userName, c.getDbIdentity(), result.path(key).asInt(), groupId);
        yabs.ui(() -> yabs.notify(message));
    }
}
