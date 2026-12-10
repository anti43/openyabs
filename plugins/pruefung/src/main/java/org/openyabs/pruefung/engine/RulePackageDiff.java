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
package org.openyabs.pruefung.engine;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Computes a structured section-by-section diff between two rule packages
 * (active version vs. newly imported or edited version) for import summaries.
 */
public final class RulePackageDiff {

    public enum ChangeKind {
        ADDED,
        REMOVED,
        MODIFIED
    }

    public record DiffEntry(String section, String id, ChangeKind kind, String summary) {
    }

    private static final String[] SECTIONS = {
        "quellen", "begriffe", "auswahllisten", "parameter", "tabellen",
        "formeln", "pruefregeln", "plausibilitaet", "mangelschemata",
        "rechtsrahmen", "checklisten", "textbausteine"
    };

    private RulePackageDiff() {
    }

    public static List<DiffEntry> diff(JsonNode previousPkg, JsonNode nextPkg) {
        List<DiffEntry> out = new ArrayList<DiffEntry>();
        if (previousPkg == null && nextPkg == null) {
            return Collections.emptyList();
        }
        if (previousPkg == null) {
            for (String sec : SECTIONS) {
                for (JsonNode n : nextPkg.path(sec)) {
                    out.add(new DiffEntry(sec, n.path("id").asText(), ChangeKind.ADDED, "Neu hinzugefügt"));
                }
            }
            return Collections.unmodifiableList(out);
        }

        for (String sec : SECTIONS) {
            Map<String, JsonNode> oldMap = index(previousPkg.path(sec));
            Map<String, JsonNode> newMap = index(nextPkg.path(sec));
            Set<String> allIds = new LinkedHashSet<String>(oldMap.keySet());
            allIds.addAll(newMap.keySet());
            for (String id : allIds) {
                JsonNode oldNode = oldMap.get(id);
                JsonNode newNode = newMap.get(id);
                if (oldNode == null) {
                    out.add(new DiffEntry(sec, id, ChangeKind.ADDED, "Hinzugefügt"));
                } else if (newNode == null) {
                    out.add(new DiffEntry(sec, id, ChangeKind.REMOVED, "Entfernt"));
                } else {
                    String oldCanon = JcsCanonicalizer.serializeJcs(oldNode);
                    String newCanon = JcsCanonicalizer.serializeJcs(newNode);
                    if (!oldCanon.equals(newCanon)) {
                        out.add(new DiffEntry(sec, id, ChangeKind.MODIFIED, "Geändert"));
                    }
                }
            }
        }
        return Collections.unmodifiableList(out);
    }

    private static Map<String, JsonNode> index(JsonNode arr) {
        Map<String, JsonNode> m = new LinkedHashMap<String, JsonNode>();
        if (arr != null && arr.isArray()) {
            for (JsonNode n : arr) {
                m.put(n.path("id").asText(), n);
            }
        }
        return m;
    }
}
