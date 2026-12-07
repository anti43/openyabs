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
package org.openyabs.pruefung.bridge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.openyabs.pruefung.model.DomainModels.DefectRecord;
import org.openyabs.pruefung.model.DomainModels.InspectionObject;
import org.openyabs.pruefung.model.DomainModels.InspectionOrder;
import org.openyabs.pruefung.model.DomainModels.OrderAggregate;
import org.openyabs.pruefung.model.DomainModels.PlantNodeRecord;
import org.openyabs.pruefung.model.VisualSurvey;

/**
 * The order snapshot the plugin puts on the bridge ({@code bridge_orders.order_snapshot_json})
 * and the tablet reads after reserving the order: the contract between plugin and app.
 * <p>
 * Only what the tablet needs for capturing (minimal master data snapshot, Spec 3.1): order
 * and protocol type, object master data, plant tree, roles, mandatory screening and open
 * defects of the prior protocol. No accounting data, no full customer record. An example
 * is in {@code plugins/pruefung/specs/bridge_order_snapshot_example.json}; the app parses it
 * in {@code plugins/pruefung/pruef-tablet/src/model/bridgeSnapshot.ts}.
 */
public final class BridgeOrderSnapshot {

    /**
     * Version of the snapshot format; the app rejects other versions.
     */
    public static final int VERSION = 1;

    private BridgeOrderSnapshot() {
    }

    public static ObjectNode build(OrderAggregate agg, ObjectMapper mapper) {
        InspectionOrder o = agg.order;
        ObjectNode root = mapper.createObjectNode();
        root.put("snapshotVersion", VERSION);
        root.put("orderId", o.orderId);
        root.put("objektId", o.objektId);
        root.put("protokollTyp", o.protokollTyp.dbValue);
        if (o.protokollTyp.ohneMessungen()) {
            // the tablet shows exactly this title and notice
            root.put("titel", VisualSurvey.titel(o.protokollTyp));
            root.put("hinweis", VisualSurvey.HINWEIS);
        }
        root.put("paketUuid", o.paketUuid);
        root.put("rechtsrahmenId", o.rechtsrahmenId);
        root.put("vorprotokollId", o.vorprotokollId);
        root.put("pruefbeginn", o.pruefbeginn != null ? o.pruefbeginn.toString() : null);

        ObjectNode obj = root.putObject("objekt");
        InspectionObject io = agg.object;
        if (io != null) {
            obj.put("bezeichnung", io.bezeichnung);
            obj.put("standortAdresse", join(", ", io.standortStrasse, join(" ", io.standortPlz, io.standortOrt)));
            obj.put("ansprechpartner", join(" / ", io.ansprechpartnerName, io.ansprechpartnerTelefon));
            obj.put("gebaeudetyp", io.gebaeudetyp);
            obj.put("netzsystem", io.netzsystem);
            if (io.nennspannungGegenErde != null) {
                obj.put("nennspannungGegenErde", io.nennspannungGegenErde);
            }
            if (io.netzfrequenz != null) {
                obj.put("netzfrequenz", io.netzfrequenz);
            }
            if (io.errichtungsjahr != null) {
                obj.put("errichtungsjahr", io.errichtungsjahr);
            }
            obj.put("errichtungsjahrGeschaetzt", io.errichtungsjahrGeschaetzt);
        }

        root.set("rollen", parse(mapper, o.rollenJson));
        root.set("pflichtabfrage", parse(mapper, o.pflichtabfrageJson));

        ArrayNode knoten = root.putArray("knoten");
        for (PlantNodeRecord n : agg.nodes) {
            ObjectNode k = knoten.addObject();
            k.put("nodeId", n.nodeId);
            k.put("parentNodeId", n.parentNodeId);
            k.put("sortOrder", n.sortOrder);
            k.put("ebene", n.ebene);
            k.put("bezeichnung", n.bezeichnung);
            k.put("nummer", n.nummer);
            k.put("istRcbo", n.istRcbo);
            k.put("ausgeschlossen", n.ausgeschlossen);
            k.put("ausschlussGrund", n.ausschlussGrund);
            JsonNode daten = parse(mapper, n.datenJson);
            k.set("daten", daten.isNull() ? mapper.createObjectNode() : daten);
            k.set("vorjahr", parse(mapper, n.vorjahrJson));
        }

        ArrayNode alt = root.putArray("altmaengel");
        for (DefectRecord d : agg.defects) {
            if (d.vorprotokollDefectId == null) {
                continue;
            }
            ObjectNode m = alt.addObject();
            m.put("defectId", d.defectId);
            m.put("vorprotokollDefectId", d.vorprotokollDefectId);
            m.put("nodeId", d.nodeId);
            m.put("titel", d.titel);
            m.put("beschreibung", d.beschreibung);
            m.put("ortText", d.ortText);
            m.put("klasse", d.klasseFinal);
            m.put("altmangelStatus", d.altmangelStatus);
        }
        return root;
    }

    private static JsonNode parse(ObjectMapper mapper, String json) {
        if (json == null || json.trim().isEmpty()) {
            return mapper.nullNode();
        }
        try {
            return mapper.readTree(json);
        } catch (Exception e) {
            throw new IllegalStateException("Ungültiges JSON im Auftrag: " + e.getMessage(), e);
        }
    }

    private static String join(String sep, String... parts) {
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p != null && !p.trim().isEmpty()) {
                if (sb.length() > 0) {
                    sb.append(sep);
                }
                sb.append(p.trim());
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }
}
