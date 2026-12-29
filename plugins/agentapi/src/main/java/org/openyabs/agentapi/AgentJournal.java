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
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import mpv5.db.objects.User;
import mpv5.logging.Log;

/**
 * Persistent 3-day transaction journal of AI agent writes, with before/after
 * snapshots and field-level diffs so recent changes can be audited and safely
 * rolled back. Stored as owner-only daily files ({@code agent-tx-YYYY-MM-DD.jsonl})
 * in the plugin data folder; files older than {@link #RETENTION_DAYS} calendar
 * days are deleted automatically.
 */
final class AgentJournal {

    static final int RETENTION_DAYS = 3;
    private static final String PREFIX = "agent-tx-";
    private static final String SUFFIX = ".jsonl";
    private static final Set<String> IGNORED_DIFF_FIELDS = Set.of(
            "editable", "not_editable_because", "warnings", "next_step");

    /**
     * One grouped AI write transaction.
     */
    static final class Entry {

        final String txId;
        final String time;
        final LocalDate date;
        final String user;
        final String tool;
        final String summary;
        final String targetType;
        final String documentType;
        final int targetId;
        final String targetNumber;
        final ObjectNode before;
        final ObjectNode after;
        final ArrayNode diff;
        final boolean rollbackable;
        boolean rolledBack;
        String rollbackTime;
        String rollbackUser;
        String rollbackNote;

        Entry(String txId, String time, LocalDate date, String user, String tool, String summary,
                String targetType, String documentType, int targetId, String targetNumber,
                ObjectNode before, ObjectNode after, ArrayNode diff, boolean rollbackable) {
            this.txId = txId;
            this.time = time;
            this.date = date;
            this.user = user;
            this.tool = tool;
            this.summary = summary == null ? "" : summary;
            this.targetType = targetType == null ? "" : targetType;
            this.documentType = documentType == null ? "" : documentType;
            this.targetId = targetId;
            this.targetNumber = targetNumber == null ? "" : targetNumber;
            this.before = before;
            this.after = after;
            this.diff = diff != null ? diff : Schemas.JSON.createArrayNode();
            this.rollbackable = rollbackable;
        }
    }

    private final File folder;

    AgentJournal(File folder) {
        this.folder = folder;
        purgeOld(LocalDate.now());
    }

    /**
     * Records one committed write transaction in today's journal file.
     */
    synchronized Entry record(String tool, String summary, String targetType, String documentType,
            int targetId, String targetNumber, ObjectNode before, ObjectNode after) {
        LocalDate today = LocalDate.now();
        purgeOld(today);
        String txId = UUID.randomUUID().toString().substring(0, 8);
        String time = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString();
        User u = User.getCurrentUser();
        String user = u == null ? "" : u.__getCname();
        ArrayNode diff = computeDiff(before, after);
        boolean rollbackable = !"record_payment".equals(tool);
        Entry e = new Entry(txId, time, today, user, tool, summary,
                targetType, documentType, targetId, targetNumber, before, after, diff, rollbackable);

        ObjectNode n = Schemas.JSON.createObjectNode();
        n.put("event", "tx");
        n.put("tx_id", e.txId);
        n.put("time", e.time);
        n.put("date", e.date.toString());
        n.put("user", e.user);
        n.put("tool", e.tool);
        n.put("summary", e.summary);
        n.put("target_type", e.targetType);
        n.put("document_type", e.documentType);
        n.put("target_id", e.targetId);
        n.put("target_number", e.targetNumber);
        n.put("rollbackable", e.rollbackable);
        if (e.before != null) {
            n.set("before", e.before);
        }
        if (e.after != null) {
            n.set("after", e.after);
        }
        n.set("diff", e.diff);
        append(fileFor(today), n);
        return e;
    }

    /**
     * Appends a rollback event for an existing transaction.
     */
    synchronized void markRolledBack(String txId, String note) {
        LocalDate today = LocalDate.now();
        purgeOld(today);
        User u = User.getCurrentUser();
        ObjectNode n = Schemas.JSON.createObjectNode();
        n.put("event", "rollback");
        n.put("tx_id", txId);
        n.put("time", OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString());
        n.put("user", u == null ? "" : u.__getCname());
        n.put("note", note == null ? "" : note);
        append(fileFor(today), n);
    }

    /**
     * Lists all transactions kept within the 3-day window, newest first.
     */
    synchronized List<Entry> listRecent() {
        LocalDate today = LocalDate.now();
        purgeOld(today);
        Map<String, Entry> byId = new LinkedHashMap<String, Entry>();
        File[] files = folder.listFiles((d, name) -> isJournalFile(name));
        if (files != null) {
            java.util.Arrays.sort(files, Comparator.comparing(File::getName));
            for (File f : files) {
                readFile(f, byId);
            }
        }
        List<Entry> out = new ArrayList<Entry>(byId.values());
        out.sort((a, b) -> b.time.compareTo(a.time));
        return out;
    }

    /**
     * Deletes journal files strictly older than {@link #RETENTION_DAYS} calendar days
     * (keeping {@code today} and the previous {@code RETENTION_DAYS - 1} days).
     */
    synchronized int purgeOld(LocalDate today) {
        if (folder == null || !folder.isDirectory()) {
            return 0;
        }
        LocalDate cutoff = today.minusDays(RETENTION_DAYS - 1L);
        int deleted = 0;
        File[] files = folder.listFiles((d, name) -> isJournalFile(name));
        if (files == null) {
            return 0;
        }
        for (File f : files) {
            LocalDate d = dateOf(f.getName());
            if (d != null && d.isBefore(cutoff)) {
                try {
                    if (Files.deleteIfExists(f.toPath())) {
                        deleted++;
                    }
                } catch (IOException e) {
                    Log.Debug(AgentJournal.class, e);
                }
            }
        }
        return deleted;
    }

    File fileFor(LocalDate date) {
        return new File(folder, PREFIX + date + SUFFIX);
    }

    static boolean isJournalFile(String name) {
        return name != null && name.startsWith(PREFIX) && name.endsWith(SUFFIX);
    }

    static LocalDate dateOf(String name) {
        if (!isJournalFile(name)) {
            return null;
        }
        String part = name.substring(PREFIX.length(), name.length() - SUFFIX.length());
        try {
            return LocalDate.parse(part);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    private void readFile(File f, Map<String, Entry> byId) {
        try {
            for (String line : Files.readAllLines(f.toPath(), StandardCharsets.UTF_8)) {
                if (line.isBlank()) {
                    continue;
                }
                JsonNode n;
                try {
                    n = Schemas.JSON.readTree(line);
                } catch (IOException bad) {
                    Log.Debug(AgentJournal.class, bad);
                    continue;
                }
                String event = n.path("event").asText("tx");
                String txId = n.path("tx_id").asText("");
                if (txId.isEmpty()) {
                    continue;
                }
                if ("rollback".equals(event)) {
                    Entry existing = byId.get(txId);
                    if (existing != null) {
                        existing.rolledBack = true;
                        existing.rollbackTime = n.path("time").asText("");
                        existing.rollbackUser = n.path("user").asText("");
                        existing.rollbackNote = n.path("note").asText("");
                    }
                } else {
                    LocalDate d;
                    try {
                        d = LocalDate.parse(n.path("date").asText(""));
                    } catch (DateTimeParseException e) {
                        d = dateOf(f.getName());
                        if (d == null) {
                            d = LocalDate.now();
                        }
                    }
                    ObjectNode before = n.has("before") && n.get("before").isObject() ? (ObjectNode) n.get("before") : null;
                    ObjectNode after = n.has("after") && n.get("after").isObject() ? (ObjectNode) n.get("after") : null;
                    ArrayNode diff = n.has("diff") && n.get("diff").isArray() ? (ArrayNode) n.get("diff") : Schemas.JSON.createArrayNode();
                    Entry e = new Entry(
                            txId,
                            n.path("time").asText(""),
                            d,
                            n.path("user").asText(""),
                            n.path("tool").asText(""),
                            n.path("summary").asText(""),
                            n.path("target_type").asText(""),
                            n.path("document_type").asText(""),
                            n.path("target_id").asInt(0),
                            n.path("target_number").asText(""),
                            before,
                            after,
                            diff,
                            n.path("rollbackable").asBoolean(false));
                    byId.put(txId, e);
                }
            }
        } catch (IOException e) {
            Log.Debug(AgentJournal.class, e);
        }
    }

    private void append(File file, ObjectNode n) {
        try {
            File parent = file.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            boolean existed = file.exists();
            Files.write(file.toPath(), (n + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            if (!existed) {
                AgentApiPlugin.restrictOwnerOnly(file);
            }
        } catch (IOException e) {
            Log.Debug(AgentJournal.class, e);
        }
    }

    /**
     * Computes a structured field-level diff between {@code before} and {@code after}.
     */
    static ArrayNode computeDiff(ObjectNode before, ObjectNode after) {
        ArrayNode out = Schemas.JSON.createArrayNode();
        Set<String> keys = new TreeSet<String>();
        if (before != null) {
            before.fieldNames().forEachRemaining(keys::add);
        }
        if (after != null) {
            after.fieldNames().forEachRemaining(keys::add);
        }
        for (String k : keys) {
            if (IGNORED_DIFF_FIELDS.contains(k)) {
                continue;
            }
            JsonNode bv = before != null ? before.get(k) : null;
            JsonNode av = after != null ? after.get(k) : null;
            if (!Objects.equals(bv, av)) {
                ObjectNode d = out.addObject();
                d.put("field", k);
                if (bv != null) {
                    d.set("before", bv);
                } else {
                    d.putNull("before");
                }
                if (av != null) {
                    d.set("after", av);
                } else {
                    d.putNull("after");
                }
            }
        }
        return out;
    }

    /**
     * Formats a transaction entry with its full field-level diff as plain text.
     */
    static String formatDetails(Entry e) {
        StringBuilder b = new StringBuilder();
        b.append("TX ").append(e.txId).append(" | ").append(e.time)
                .append(" | ").append(e.tool)
                .append(" | ").append(e.targetType);
        if (!e.documentType.isEmpty()) {
            b.append(" (").append(e.documentType).append(')');
        }
        if (e.targetId > 0) {
            b.append(" #").append(e.targetId);
        }
        if (!e.targetNumber.isEmpty()) {
            b.append(' ').append(e.targetNumber);
        }
        b.append("\nUser: ").append(e.user);
        if (e.rolledBack) {
            b.append("\nRolled back: ").append(e.rollbackTime)
                    .append(" by ").append(e.rollbackUser)
                    .append(e.rollbackNote != null && !e.rollbackNote.isEmpty() ? " — " + e.rollbackNote : "");
        }
        if (!e.summary.isEmpty()) {
            b.append("\n\n").append(e.summary);
        }
        if (!e.diff.isEmpty()) {
            b.append("\n\n--- Changes ---");
            for (Iterator<JsonNode> it = e.diff.elements(); it.hasNext();) {
                JsonNode d = it.next();
                String field = d.path("field").asText();
                String bv = formatValue(d.get("before"));
                String av = formatValue(d.get("after"));
                b.append("\n").append(field).append(": ").append(bv).append(" -> ").append(av);
            }
        }
        return b.toString();
    }

    private static String formatValue(JsonNode v) {
        if (v == null || v.isNull()) {
            return "(none)";
        }
        if (v.isTextual()) {
            return v.asText();
        }
        return v.toString();
    }
}
