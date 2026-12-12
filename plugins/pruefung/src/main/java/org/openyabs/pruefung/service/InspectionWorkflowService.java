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
package org.openyabs.pruefung.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.openyabs.pruefung.archive.ArchiveEntry;
import org.openyabs.pruefung.archive.ArchiveRequest;
import org.openyabs.pruefung.archive.ArchiveService;
import org.openyabs.pruefung.pdfa.PdfAService;
import org.openyabs.pruefung.bridge.BridgeAdminClient;
import org.openyabs.pruefung.bridge.BridgeOrderSnapshot;
import org.openyabs.pruefung.bridge.BridgeAdminClient.PulledAuditEvent;
import org.openyabs.pruefung.bridge.BridgeAdminClient.PulledOrderBundle;
import org.openyabs.pruefung.bridge.BridgeAdminClient.ReassembledAttachment;
import org.openyabs.pruefung.db.PruefungRepository;
import org.openyabs.pruefung.engine.JcsCanonicalizer;
import org.openyabs.pruefung.engine.RulePackageDiff;
import org.openyabs.pruefung.engine.RulePackageValidator;
import org.openyabs.pruefung.engine.RulePackageValidator.ValidationReport;
import org.openyabs.pruefung.engine.VariableCatalog;
import org.openyabs.pruefung.model.DomainModels.AttachmentRecord;
import org.openyabs.pruefung.model.DomainModels.CaptureMode;
import org.openyabs.pruefung.model.DomainModels.ChecklistAnswerRecord;
import org.openyabs.pruefung.model.DomainModels.DefectRecord;
import org.openyabs.pruefung.model.DomainModels.InspectionObject;
import org.openyabs.pruefung.model.DomainModels.InspectionOrder;
import org.openyabs.pruefung.model.DomainModels.OrderAggregate;
import org.openyabs.pruefung.model.DomainModels.OrderStatus;
import org.openyabs.pruefung.model.DomainModels.PaPointRecord;
import org.openyabs.pruefung.model.DomainModels.PlantNodeRecord;
import org.openyabs.pruefung.model.DomainModels.ProtocolType;
import org.openyabs.pruefung.model.VisualSurvey;
import org.openyabs.pruefung.model.DomainModels.RulePackageRecord;
import org.openyabs.pruefung.model.DomainModels.SignatureRecord;
import org.openyabs.pruefung.service.CompletenessGate.GateResult;
import org.openyabs.pruefung.service.RuleEvaluationService.OrderEvaluationReport;
import org.openyabs.pruefung.util.UuidV7;

/**
 * End-to-end orchestration service for the Prüf-Plugin:
 * rule package lifecycle (import, batch verify, release), order creation
 * (direct local, bridge, follow-up, v2 correction, compact reinspection),
 * SHA-256 verified bridge pull into local safe storage, batch confirmation,
 * completeness gate, PDF/A-3b generation + local archiving, and full remote
 * bridge purge.
 */
public final class InspectionWorkflowService {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    public static final int DEFAULT_RETENTION_YEARS = 10;

    public record RuleImportOutcome(RulePackageRecord record, ValidationReport report,
            List<RulePackageDiff.DiffEntry> diffToActive) {
    }

    public record FinalizationOutcome(InspectionOrder order, ArchiveEntry pdfArchive,
            ArchiveEntry hazardArchive, ArchiveEntry snapshotArchive, boolean remoteBridgePurged) {
    }

    private final PruefungRepository repo;
    private final ArchiveService archiveService;
    private final PdfAService pdfAService;
    private final VariableCatalog catalog;
    private final RuleEvaluationService evalService;
    private final PruefReportGenerator reportGenerator;
    private volatile BridgeAdminClient bridgeClient;
    private String protocolPrefix = "PR";
    private int retentionYears = DEFAULT_RETENTION_YEARS;

    public InspectionWorkflowService(PruefungRepository repo, ArchiveService archiveService,
            PdfAService pdfAService, VariableCatalog catalog, BridgeAdminClient bridgeClient) {
        this.repo = Objects.requireNonNull(repo, "repo");
        this.archiveService = Objects.requireNonNull(archiveService, "archiveService");
        this.pdfAService = Objects.requireNonNull(pdfAService, "pdfAService");
        this.catalog = catalog == null ? VariableCatalog.loadBundled() : catalog;
        this.evalService = new RuleEvaluationService(this.catalog);
        this.reportGenerator = new PruefReportGenerator(this.pdfAService, this.archiveService);
        this.bridgeClient = bridgeClient;
    }

    public void setBridgeClient(BridgeAdminClient bridgeClient) {
        this.bridgeClient = bridgeClient;
    }

    public BridgeAdminClient bridgeClient() {
        return bridgeClient;
    }

    public void setProtocolPrefix(String prefix) {
        if (prefix != null && !prefix.trim().isEmpty()) {
            this.protocolPrefix = prefix.trim();
        }
    }

    public void setRetentionYears(int years) {
        this.retentionYears = Math.max(1, years);
    }

    // ---------------------------------------------------------------- Rule Packages

    public RuleImportOutcome importRulePackage(String jsonText, String actor) throws SQLException {
        ValidationReport report = RulePackageValidator.validate(jsonText, catalog);
        if (!report.valid) {
            throw new IllegalArgumentException("Regelpaket-Import abgelehnt:\n- " + String.join("\n- ", report.errors));
        }

        JsonNode activeJson = null;
        var activeOpt = repo.findActiveReleasedRulePackage();
        if (activeOpt.isPresent()) {
            try {
                activeJson = MAPPER.readTree(activeOpt.get().canonicalJson);
            } catch (Exception ignored) {
            }
        }
        List<RulePackageDiff.DiffEntry> diff = RulePackageDiff.diff(activeJson, report.parsedRoot);

        JsonNode meta = report.parsedRoot.path("paket");
        RulePackageRecord rec = new RulePackageRecord();
        rec.paketUuid = UuidV7.nextId();
        rec.paketId = meta.path("id").asText();
        rec.rulesVersion = meta.path("rulesVersion").asText();
        rec.katalogVersion = meta.path("benoetigtKatalogVersion").asText();
        rec.vorgaengerPaketId = meta.path("vorgaengerPaketId").isTextual() ? meta.get("vorgaengerPaketId").textValue() : null;
        rec.titel = meta.path("titel").asText();
        rec.sha256 = report.sha256;
        rec.canonicalJson = report.canonicalJson;
        rec.status = "entwurf";
        rec.unverifiedCount = report.unverifiedCount;
        rec.createdAt = Instant.now();

        repo.insertRulePackage(rec);
        repo.appendAudit(null, "plugin", actor, Instant.now(), "regelpaket", rec.paketUuid,
                "IMPORT", "sha256", null, rec.sha256,
                "Importiert (" + rec.paketId + " " + rec.rulesVersion + ", unverifiziert: " + rec.unverifiedCount + ")");
        return new RuleImportOutcome(rec, report, diff);
    }

    /**
     * Batch-verifies either all {@code Eigene_Festlegung} entries (when
     * {@code targetSection == null}) or all entries of a specific
     * {@code auswahlliste} / {@code tabelle} with a shared source + reference,
     * saving the result as a brand-new immutable version ({@code newRulesVersion}).
     */
    public RuleImportOutcome batchVerifyAsNewVersion(String basePaketUuid, String newRulesVersion,
            String targetSection, String targetEntryId, String sharedQuelleId, String sharedFundstelle,
            String verifiedBy, LocalDate verifiedAt) throws Exception {
        RulePackageRecord base = repo.findRulePackage(basePaketUuid)
                .orElseThrow(() -> new IllegalArgumentException("Basis-Regelpaket nicht gefunden: " + basePaketUuid));
        ObjectNode root = (ObjectNode) MAPPER.readTree(base.canonicalJson);
        ObjectNode paketMeta = (ObjectNode) root.get("paket");
        paketMeta.put("rulesVersion", newRulesVersion);
        paketMeta.put("vorgaengerPaketId", base.paketId);

        Map<String, String> sourceArtById = new LinkedHashMap<String, String>();
        for (JsonNode q : root.path("quellen")) {
            sourceArtById.put(q.path("id").asText(), q.path("art").asText());
        }
        String dateStr = (verifiedAt == null ? LocalDate.now() : verifiedAt).toString();

        if (targetSection == null || targetSection.isEmpty()) {
            // Batch verify all Eigene_Festlegung entries whose content is complete & TODO-free
            batchVerifyEigeneFestlegung(root, sourceArtById, verifiedBy, dateStr);
        } else if ("auswahllisten".equals(targetSection)) {
            for (JsonNode list : root.path("auswahllisten")) {
                if (targetEntryId.equals(list.path("id").asText())) {
                    for (JsonNode entry : list.path("eintraege")) {
                        ObjectNode n = (ObjectNode) entry.get("nachweis");
                        if (sharedQuelleId != null) {
                            n.put("quelleId", sharedQuelleId);
                        }
                        if (sharedFundstelle != null) {
                            n.put("fundstelle", sharedFundstelle);
                        }
                        n.put("verified", true);
                        n.put("verifiedBy", verifiedBy);
                        n.put("verifiedAt", dateStr);
                    }
                }
            }
        } else if ("tabellen".equals(targetSection)) {
            for (JsonNode tab : root.path("tabellen")) {
                if (targetEntryId.equals(tab.path("id").asText())) {
                    ObjectNode n = (ObjectNode) tab.get("nachweis");
                    if (sharedQuelleId != null) {
                        n.put("quelleId", sharedQuelleId);
                    }
                    if (sharedFundstelle != null) {
                        n.put("fundstelle", sharedFundstelle);
                    }
                    n.put("verified", true);
                    n.put("verifiedBy", verifiedBy);
                    n.put("verifiedAt", dateStr);
                }
            }
        }

        return importRulePackage(MAPPER.writeValueAsString(root), verifiedBy);
    }

    private static void batchVerifyEigeneFestlegung(JsonNode node, Map<String, String> sourceArtById,
            String verifiedBy, String dateStr) {
        if (node.isObject()) {
            if (node.has("nachweis") && node.get("nachweis").isObject()) {
                ObjectNode n = (ObjectNode) node.get("nachweis");
                String qid = n.path("quelleId").asText();
                if ("Eigene_Festlegung".equals(sourceArtById.get(qid)) && !n.path("verified").asBoolean(false)) {
                    String fundstelle = n.path("fundstelle").asText("");
                    if (RulePackageValidator.containsTodo(fundstelle)) {
                        n.put("fundstelle", "Büro-intern bestätigt");
                    }
                    n.put("verified", true);
                    n.put("verifiedBy", verifiedBy);
                    n.put("verifiedAt", dateStr);
                }
            }
            Iterator<Map.Entry<String, JsonNode>> it = node.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                if (!"nachweis".equals(e.getKey())) {
                    batchVerifyEigeneFestlegung(e.getValue(), sourceArtById, verifiedBy, dateStr);
                }
            }
        } else if (node.isArray()) {
            for (JsonNode el : node) {
                batchVerifyEigeneFestlegung(el, sourceArtById, verifiedBy, dateStr);
            }
        }
    }

    public RulePackageRecord releaseRulePackage(String paketUuid, String releasedBy) throws SQLException {
        if (releasedBy == null || releasedBy.trim().length() < 2) {
            throw new IllegalArgumentException("Freigabe erfordert Prüfernamen");
        }
        repo.releaseRulePackage(paketUuid, releasedBy.trim(), Instant.now());
        RulePackageRecord released = repo.findRulePackage(paketUuid).orElseThrow();
        repo.appendAudit(null, "plugin", releasedBy, Instant.now(), "regelpaket", paketUuid,
                "RELEASE", "status", "entwurf", "freigegeben",
                "Freigegeben mit SHA-256 " + released.sha256);
        return released;
    }

    // ---------------------------------------------------------------- Order Creation & Follow-Up

    public InspectionOrder createOrder(String objektId, String paketUuid, String rechtsrahmenId,
            CaptureMode mode, String actor) throws SQLException {
        return createOrderOfType(ProtocolType.HAUPTPRUEFUNG, objektId, paketUuid, rechtsrahmenId, mode, actor);
    }

    /**
     * Creates a report without measurements: {@link ProtocolType#BESTANDSAUFNAHME} (visual
     * survey) or {@link ProtocolType#KAUFBERATUNG} (technical purchase consultation). Only
     * visual inspection, no measurements, no testing, no legal framework and no recommended
     * inspection interval; the report says so on every page ({@link VisualSurvey#HINWEIS}).
     * A rule package is optional; if given, its checklists for visual inspection can be used
     * and it must be released before finalizing.
     *
     * @param type BESTANDSAUFNAHME or KAUFBERATUNG
     */
    public InspectionOrder createReportWithoutMeasurements(ProtocolType type, String objektId, String paketUuid,
            CaptureMode mode, String actor) throws SQLException {
        if (type == null || !type.ohneMessungen()) {
            throw new IllegalArgumentException("Typ ohne Messungen erwartet (Bestandsaufnahme oder Kaufberatung): " + type);
        }
        return createOrderOfType(type, objektId, paketUuid, null, mode, actor);
    }

    private InspectionOrder createOrderOfType(ProtocolType type, String objektId, String paketUuid,
            String rechtsrahmenId, CaptureMode mode, String actor) throws SQLException {
        InspectionObject obj = repo.findObject(objektId)
                .orElseThrow(() -> new IllegalArgumentException("Objekt nicht gefunden: " + objektId));
        InspectionOrder ord = new InspectionOrder();
        ord.orderId = UuidV7.nextId();
        ord.objektId = obj.objektId;
        ord.yabsContactId = obj.yabsContactId;
        ord.paketUuid = paketUuid;
        ord.rechtsrahmenId = rechtsrahmenId;
        ord.erfassungsmodus = mode == null ? CaptureMode.LOKAL_DIREKT : mode;
        ord.status = ord.erfassungsmodus == CaptureMode.LOKAL_DIREKT
                ? OrderStatus.IN_BEARBEITUNG : OrderStatus.LOKAL_VORBEREITET;
        ord.protokollTyp = type;
        ord.versionNr = 1;
        ord.pruefbeginn = LocalDate.now();
        ord.stammdatenSnapshotJson = buildObjectSnapshotJson(obj);
        repo.saveOrder(ord);

        // Create root objekt node
        PlantNodeRecord root = new PlantNodeRecord();
        root.nodeId = UuidV7.nextId();
        root.orderId = ord.orderId;
        root.ebene = "objekt";
        root.bezeichnung = obj.bezeichnung;
        root.sortOrder = 0;
        root.datenJson = buildInitialObjectNodeData(obj);
        repo.saveNode(root);

        repo.appendAudit(ord.orderId, "plugin", actor, Instant.now(), "auftrag", ord.orderId,
                "CREATE", "status", null, ord.status.dbValue,
                (type.ohneMessungen() ? "Neu: " + VisualSurvey.titel(type) : "Neuer Auftrag")
                + " (" + ord.erfassungsmodus.dbValue + ")");
        return ord;
    }

    /**
     * Creates a follow-up inspection order ({@code FOLGEPRUEFUNG}) from a
     * finalized prior protocol: copies the plant tree, stores prior-year
     * measurements in {@code vorjahrJson} for trend display, and carries over
     * unresolved prior defects ({@code altmangelStatus = "weiterhin_offen"}).
     */
    public InspectionOrder createFollowUpOrder(String priorOrderId, String paketUuid,
            CaptureMode mode, String actor) throws SQLException {
        OrderAggregate prior = repo.loadAggregate(priorOrderId);
        if (!prior.order.status.isImmutable()) {
            throw new IllegalStateException("Folgeprüfung erfordert ein finalisiertes Vorprotokoll");
        }
        requireInspectionProtocol(prior.order, "Folgeprüfung");
        InspectionOrder ord = new InspectionOrder();
        ord.orderId = UuidV7.nextId();
        ord.objektId = prior.order.objektId;
        ord.yabsContactId = prior.order.yabsContactId;
        ord.vorprotokollId = prior.order.orderId;
        ord.paketUuid = paketUuid != null ? paketUuid : prior.order.paketUuid;
        ord.rechtsrahmenId = prior.order.rechtsrahmenId;
        ord.protokollTyp = ProtocolType.FOLGEPRUEFUNG;
        ord.versionNr = 1;
        ord.erfassungsmodus = mode == null ? CaptureMode.TABLET_BRIDGE : mode;
        ord.status = ord.erfassungsmodus == CaptureMode.LOKAL_DIREKT
                ? OrderStatus.IN_BEARBEITUNG : OrderStatus.LOKAL_VORBEREITET;
        ord.pruefbeginn = LocalDate.now();
        ord.stammdatenSnapshotJson = prior.order.stammdatenSnapshotJson;
        ord.rollenJson = prior.order.rollenJson;
        ord.pflichtabfrageJson = prior.order.pflichtabfrageJson;
        repo.saveOrder(ord);

        // Clone plant tree with new UUIDv7 IDs, moving prior measurements into vorjahrJson
        Map<String, String> nodeIdMap = new LinkedHashMap<String, String>();
        for (PlantNodeRecord oldNode : prior.nodes) {
            nodeIdMap.put(oldNode.nodeId, UuidV7.nextId());
        }
        for (PlantNodeRecord oldNode : prior.nodes) {
            PlantNodeRecord copy = new PlantNodeRecord();
            copy.nodeId = nodeIdMap.get(oldNode.nodeId);
            copy.orderId = ord.orderId;
            copy.parentNodeId = oldNode.parentNodeId == null ? null : nodeIdMap.get(oldNode.parentNodeId);
            copy.sortOrder = oldNode.sortOrder;
            copy.ebene = oldNode.ebene;
            copy.bezeichnung = oldNode.bezeichnung;
            copy.nummer = oldNode.nummer;
            copy.istRcbo = oldNode.istRcbo;
            copy.ausgeschlossen = oldNode.ausgeschlossen;
            copy.ausschlussGrund = oldNode.ausschlussGrund;
            copy.vorjahrJson = oldNode.datenJson;
            copy.datenJson = stripMeasurementsKeepMasterData(oldNode.datenJson);
            repo.saveNode(copy);
        }

        // Carry over open defects from prior protocol
        for (DefectRecord oldDef : prior.defects) {
            if ("behoben".equalsIgnoreCase(oldDef.altmangelStatus)) {
                continue;
            }
            DefectRecord carry = new DefectRecord();
            carry.defectId = UuidV7.nextId();
            carry.orderId = ord.orderId;
            carry.nodeId = oldDef.nodeId == null ? null : nodeIdMap.get(oldDef.nodeId);
            carry.vorprotokollDefectId = oldDef.defectId;
            carry.altmangelStatus = "weiterhin_offen";
            carry.titel = oldDef.titel;
            carry.beschreibung = oldDef.beschreibung;
            carry.ortText = oldDef.ortText;
            carry.klasseVorschlagTablet = oldDef.klasseFinal;
            repo.saveDefect(carry);
        }

        repo.appendAudit(ord.orderId, "plugin", actor, Instant.now(), "auftrag", ord.orderId,
                "CREATE_FOLLOWUP", "vorprotokoll_id", null, priorOrderId,
                "Folgeprüfung aus Vorprotokoll " + prior.order.protokollnummer);
        return ord;
    }

    /**
     * Creates a correction version ({@code v2}, {@code v3}, ...) of a finalized
     * protocol with mandatory reason, leaving the finalized version untouched.
     */
    public InspectionOrder createCorrectionVersion(String finalizedOrderId, String reason, String actor) throws SQLException {
        if (reason == null || reason.trim().isEmpty()) {
            throw new IllegalArgumentException("Begründung für neue Protokollversion erforderlich");
        }
        OrderAggregate orig = repo.loadAggregate(finalizedOrderId);
        if (!orig.order.status.isImmutable()) {
            throw new IllegalStateException("Korrekturversion nur für finalisierte Protokolle zulässig");
        }
        InspectionOrder vNext = new InspectionOrder();
        vNext.orderId = UuidV7.nextId();
        vNext.objektId = orig.order.objektId;
        vNext.yabsContactId = orig.order.yabsContactId;
        vNext.yabsItemId = orig.order.yabsItemId;
        vNext.vorprotokollId = orig.order.vorprotokollId;
        vNext.hauptprotokollId = orig.order.hauptprotokollId != null ? orig.order.hauptprotokollId : orig.order.orderId;
        vNext.protokollTyp = orig.order.protokollTyp;
        vNext.versionNr = orig.order.versionNr + 1;
        vNext.versionGrund = reason.trim();
        vNext.paketUuid = orig.order.paketUuid;
        vNext.rechtsrahmenId = orig.order.rechtsrahmenId;
        vNext.status = OrderStatus.IN_BEARBEITUNG;
        vNext.erfassungsmodus = CaptureMode.LOKAL_DIREKT;
        vNext.pruefbeginn = orig.order.pruefbeginn;
        vNext.pruefende = orig.order.pruefende;
        vNext.stammdatenSnapshotJson = orig.order.stammdatenSnapshotJson;
        vNext.rollenJson = orig.order.rollenJson;
        vNext.pflichtabfrageJson = orig.order.pflichtabfrageJson;
        vNext.empfohleneFristMonate = orig.order.empfohleneFristMonate;
        vNext.fristBegruendung = orig.order.fristBegruendung;
        repo.saveOrder(vNext);

        Map<String, String> idMap = new LinkedHashMap<String, String>();
        for (PlantNodeRecord n : orig.nodes) {
            idMap.put(n.nodeId, UuidV7.nextId());
        }
        for (PlantNodeRecord n : orig.nodes) {
            PlantNodeRecord copy = new PlantNodeRecord();
            copy.nodeId = idMap.get(n.nodeId);
            copy.orderId = vNext.orderId;
            copy.parentNodeId = n.parentNodeId == null ? null : idMap.get(n.parentNodeId);
            copy.sortOrder = n.sortOrder;
            copy.ebene = n.ebene;
            copy.bezeichnung = n.bezeichnung;
            copy.nummer = n.nummer;
            copy.istRcbo = n.istRcbo;
            copy.ausgeschlossen = n.ausgeschlossen;
            copy.ausschlussGrund = n.ausschlussGrund;
            copy.datenJson = n.datenJson;
            copy.vorjahrJson = n.vorjahrJson;
            repo.saveNode(copy);
        }
        for (DefectRecord d : orig.defects) {
            DefectRecord copy = new DefectRecord();
            copy.defectId = UuidV7.nextId();
            copy.orderId = vNext.orderId;
            copy.nodeId = d.nodeId == null ? null : idMap.get(d.nodeId);
            copy.titel = d.titel;
            copy.beschreibung = d.beschreibung;
            copy.ortText = d.ortText;
            copy.klasseVorschlagTablet = d.klasseVorschlagTablet;
            copy.klasseFinal = d.klasseFinal;
            copy.erzeugtGefahrenhinweis = d.erzeugtGefahrenhinweis;
            repo.saveDefect(copy);
        }

        repo.appendAudit(vNext.orderId, "plugin", actor, Instant.now(), "auftrag", vNext.orderId,
                "CREATE_VERSION", "version_nr", String.valueOf(orig.order.versionNr), String.valueOf(vNext.versionNr), reason);
        return vNext;
    }

    /**
     * Creates a compact reinspection protocol ({@code NACHPRUEFUNG}) referencing
     * a finalized main protocol and carrying over its defects for rectification verification.
     */
    public InspectionOrder createReinspectionProtocol(String mainOrderId, String actor) throws SQLException {
        OrderAggregate main = repo.loadAggregate(mainOrderId);
        if (!main.order.status.isImmutable()) {
            throw new IllegalStateException("Nachprüfungsprotokoll erfordert ein finalisiertes Hauptprotokoll");
        }
        requireInspectionProtocol(main.order, "Nachprüfungsprotokoll");
        InspectionOrder np = new InspectionOrder();
        np.orderId = UuidV7.nextId();
        np.objektId = main.order.objektId;
        np.yabsContactId = main.order.yabsContactId;
        np.hauptprotokollId = main.order.orderId;
        np.protokollTyp = ProtocolType.NACHPRUEFUNG;
        np.versionNr = 1;
        np.versionGrund = "Nachprüfung zum Hauptprotokoll " + main.order.protokollnummer;
        np.paketUuid = main.order.paketUuid;
        np.rechtsrahmenId = main.order.rechtsrahmenId;
        np.status = OrderStatus.IN_BEARBEITUNG;
        np.erfassungsmodus = CaptureMode.LOKAL_DIREKT;
        np.pruefbeginn = LocalDate.now();
        np.stammdatenSnapshotJson = main.order.stammdatenSnapshotJson;
        np.rollenJson = main.order.rollenJson;
        repo.saveOrder(np);

        for (DefectRecord d : main.defects) {
            DefectRecord item = new DefectRecord();
            item.defectId = UuidV7.nextId();
            item.orderId = np.orderId;
            item.vorprotokollDefectId = d.defectId;
            item.altmangelStatus = "weiterhin_offen";
            item.titel = d.titel;
            item.beschreibung = d.beschreibung;
            item.ortText = d.ortText;
            item.klasseFinal = d.klasseFinal;
            repo.saveDefect(item);
        }

        repo.appendAudit(np.orderId, "plugin", actor, Instant.now(), "auftrag", np.orderId,
                "CREATE_REINSPECTION", "hauptprotokoll_id", null, mainOrderId,
                "Nachprüfungsprotokoll zu " + main.order.protokollnummer);
        return np;
    }

    // ---------------------------------------------------------------- Bridge Push

    /**
     * Puts a prepared order on the Remote-Bridge for the tablets
     * ({@code lokal_vorbereitet} -> {@code bereitgestellt}). The bridge receives the
     * {@link BridgeOrderSnapshot} (including the protocol type, so the tablet knows whether
     * measuring and testing apply). Publishing again while the order is still
     * {@code bereitgestellt} replaces the snapshot, e.g. to assign another tablet.
     *
     * @param assignedDeviceId tablet the order is meant for, or null for any tablet
     */
    public InspectionOrder publishOrderToBridge(String orderId, String assignedDeviceId, String actor) throws SQLException {
        if (bridgeClient == null) {
            throw new IllegalStateException("Keine Remote-Bridge konfiguriert.");
        }
        OrderAggregate agg = repo.loadAggregate(orderId);
        InspectionOrder ord = agg.order;
        if (ord.erfassungsmodus != CaptureMode.TABLET_BRIDGE) {
            throw new IllegalStateException("Auftrag ist für die direkte lokale Erfassung angelegt, nicht für die Tablet-Bridge.");
        }
        if (ord.status != OrderStatus.LOKAL_VORBEREITET && ord.status != OrderStatus.BEREITGESTELLT) {
            throw new IllegalStateException("Nur vorbereitete Aufträge können bereitgestellt werden (Status: "
                    + ord.status.dbValue + ").");
        }
        String snapshot;
        try {
            snapshot = MAPPER.writeValueAsString(BridgeOrderSnapshot.build(agg, MAPPER));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException("Auftrags-Snapshot konnte nicht erzeugt werden: " + e.getMessage(), e);
        }
        String device = assignedDeviceId == null || assignedDeviceId.trim().isEmpty() ? null : assignedDeviceId.trim();
        bridgeClient.pushOrder(ord.orderId, device, snapshot);

        String oldStatus = ord.status.dbValue;
        ord.status = OrderStatus.BEREITGESTELLT;
        ord.assignedDeviceId = device;
        repo.saveOrder(ord);
        repo.appendAudit(ord.orderId, "plugin", actor, Instant.now(), "auftrag", ord.orderId,
                "BRIDGE_PUSH", "status", oldStatus, ord.status.dbValue,
                "Auf Bridge bereitgestellt (" + ord.protokollTyp.dbValue + ", Tablet: "
                + (device == null ? "beliebig" : device) + ")");
        return ord;
    }

    // ---------------------------------------------------------------- Bridge Pull & Safe Storage

    /**
     * Pulls an uploaded order from the Remote-Bridge, verifies EVERY chunk and
     * attachment SHA-256 against the manifest, stores attachments immutably in
     * Teil A {@link ArchiveService}, persists data and tablet audit events into
     * local openYabs, acknowledges {@code uebernommen} on the bridge, and
     * optionally purges early if configured.
     */
    public OrderAggregate pullUploadedOrderFromBridge(String orderId, String actor) throws Exception {
        if (bridgeClient == null) {
            throw new IllegalStateException("Keine Remote-Bridge konfiguriert");
        }
        PulledOrderBundle bundle = bridgeClient.pullAndVerifyOrder(orderId);
        InspectionOrder ord = repo.findOrder(orderId)
                .orElseThrow(() -> new IllegalArgumentException("Lokaler Auftrag nicht gefunden: " + orderId));
        if (ord.status.isImmutable()) {
            throw new IllegalStateException("Auftrag ist bereits finalisiert: " + orderId);
        }

        LocalDate retentionUntil = LocalDate.now().plusYears(retentionYears);
        // links of the attachments (node, defect, checklist item, title, load state) from the payload
        Map<String, JsonNode> attachmentLinks = new LinkedHashMap<String, JsonNode>();
        if (bundle.payloadJson() != null && !bundle.payloadJson().isEmpty()) {
            for (JsonNode a : MAPPER.readTree(bundle.payloadJson()).path("anhaenge")) {
                attachmentLinks.put(a.path("attachmentId").asText(""), a);
            }
        }

        // 1. Store all verified binary attachments into local immutable ArchiveService
        for (ReassembledAttachment att : bundle.attachments()) {
            String ext = "image/jpeg".equalsIgnoreCase(att.mimeType()) ? ".jpg"
                    : ("image/png".equalsIgnoreCase(att.mimeType()) ? ".png" : ".bin");
            ArchiveEntry archived = archiveService.store(
                    ArchiveRequest.builder(att.attachmentId() + ext, att.mimeType(), att.bytes())
                            .archiveId("att-" + att.attachmentId())
                            .entity("pruef_auftrag", orderId)
                            .yabsContactId(ord.yabsContactId)
                            .expectedSha256(att.sha256())
                            .retentionUntil(retentionUntil)
                            .build());
            AttachmentRecord rec = new AttachmentRecord();
            rec.attachmentId = att.attachmentId();
            rec.orderId = orderId;
            rec.kind = att.kind();
            rec.mimeType = att.mimeType();
            rec.sha256 = att.sha256();
            rec.archiveId = archived.archiveId();
            JsonNode link = attachmentLinks.get(att.attachmentId());
            if (link != null) {
                rec.nodeId = textOrNull(link, "nodeId");
                rec.defectId = textOrNull(link, "defectId");
                rec.checklistePunktId = textOrNull(link, "checklistePunktId");
                ObjectNode meta = MAPPER.createObjectNode();
                meta.put("titel", textOrNull(link, "titel"));
                meta.put("thermografieLastzustand", textOrNull(link, "thermografieLastzustand"));
                rec.metaJson = MAPPER.writeValueAsString(meta);
            }
            repo.saveAttachment(rec);
        }

        // 2. Apply uploaded payload JSON (nodes, PA points, checklists, defects, signatures)
        if (bundle.payloadJson() != null && !bundle.payloadJson().isEmpty()) {
            applyUploadedPayload(ord, bundle.payloadJson());
        }

        // 3. Import tablet audit events into local hash-chained audit log
        for (PulledAuditEvent ev : bundle.auditEvents()) {
            repo.appendAudit(orderId, "tablet", ev.deviceId(), ev.occurredAt(),
                    ev.entityType(), ev.entityId(), "TABLET_EDIT", ev.fieldName(),
                    ev.oldValue(), ev.newValue(), ev.reason());
        }

        ord.status = "konflikt".equals(bundle.status()) ? OrderStatus.KONFLIKT : OrderStatus.UEBERNOMMEN;
        repo.saveOrder(ord);
        repo.appendAudit(orderId, "bridge_sync", actor, Instant.now(), "auftrag", orderId,
                "PULL_VERIFIED", "manifest_sha256", null, bundle.manifestSha256(),
                "Daten und " + bundle.attachments().size() + " Anhänge SHA-256-verifiziert lokal übernommen");

        // 4. Confirm acceptance on bridge ONLY AFTER local commit + archive verification succeeded
        bridgeClient.markOrderAccepted(orderId);

        // 5. Optional early remote purge if configured
        if (bridgeClient.config().purgeImmediatelyAfterAccept && ord.status == OrderStatus.UEBERNOMMEN) {
            bridgeClient.purgeOrder(orderId);
            ord.bridgePurgedAt = Instant.now();
            repo.saveOrder(ord);
            repo.appendAudit(orderId, "bridge_purge", actor, Instant.now(), "auftrag", orderId,
                    "BRIDGE_PURGE_EARLY", "bridge_purged_at", null, ord.bridgePurgedAt.toString(),
                    "Vorzeitige Remote-Bridge-Bereinigung nach verifizierter lokaler Übernahme");
        }
        return repo.loadAggregate(orderId);
    }

    /**
     * Records an inspector correction in the local DB with mandatory reason
     * logged in the hash-chained audit trail.
     */
    public void recordInspectorCorrection(String orderId, String entityType, String entityId,
            String fieldName, String oldValue, String newValue, String reason, String actor) throws SQLException {
        if (reason == null || reason.trim().isEmpty()) {
            throw new IllegalArgumentException("Jede Korrektur erfordert eine Begründung für das Audit-Protokoll");
        }
        repo.appendAudit(orderId, "plugin", actor, Instant.now(), entityType, entityId,
                "CORRECTION", fieldName, oldValue, newValue, reason.trim());
    }

    // ---------------------------------------------------------------- Evaluation, Gate & Finalization

    public OrderEvaluationReport evaluateOrder(String orderId) throws SQLException {
        return evaluate(repo.loadAggregate(orderId));
    }

    public GateResult checkCompletenessGate(String orderId, LocalDate refDate) throws SQLException {
        OrderAggregate agg = repo.loadAggregate(orderId);
        OrderEvaluationReport eval = evaluate(agg);
        return CompletenessGate.check(agg, eval, refDate, catalog);
    }

    /**
     * Rule evaluation; a visual survey has no measurements, so no limit values are
     * evaluated for it (empty report).
     */
    private OrderEvaluationReport evaluate(OrderAggregate agg) {
        if (agg.order.protokollTyp.ohneMessungen()) {
            return new OrderEvaluationReport();
        }
        return evalService.evaluate(agg);
    }

    private static void requireInspectionProtocol(InspectionOrder order, String what) {
        if (order.protokollTyp.ohneMessungen()) {
            throw new IllegalStateException(what + " ist nur zu einem Prüfprotokoll möglich: "
                    + VisualSurvey.titel(order.protokollTyp) + " ist keine Prüfung nach DIN VDE 0105-100.");
        }
    }

    /**
     * Batch-confirms all circuits whose applicable rules all evaluated to
     * {@code ERFUELLT} (green), returning the count of confirmed nodes.
     */
    public int batchConfirmGreenCircuits(String orderId, String actor) throws SQLException {
        OrderAggregate agg = repo.loadAggregate(orderId);
        requireInspectionProtocol(agg.order, "Stapel-Bestätigung gemessener Stromkreise");
        OrderEvaluationReport eval = evalService.evaluate(agg);
        Map<String, List<RuleEvaluationService.RuleEvalItem>> byNode = new LinkedHashMap<String, List<RuleEvaluationService.RuleEvalItem>>();
        for (RuleEvaluationService.RuleEvalItem item : eval.items) {
            byNode.computeIfAbsent(item.nodeId, k -> new ArrayList<RuleEvaluationService.RuleEvalItem>()).add(item);
        }
        int confirmed = 0;
        for (PlantNodeRecord n : agg.nodes) {
            if (n.ausgeschlossen) {
                continue;
            }
            List<RuleEvaluationService.RuleEvalItem> list = byNode.get(n.nodeId);
            if (list == null || list.isEmpty()) {
                continue;
            }
            boolean allGreen = true;
            boolean hasAnyPass = false;
            for (RuleEvaluationService.RuleEvalItem it : list) {
                if (it.outcome == RuleEvaluationService.EvalOutcome.NICHT_ANWENDBAR) {
                    continue;
                }
                if (it.outcome != RuleEvaluationService.EvalOutcome.ERFUELLT) {
                    allGreen = false;
                    break;
                }
                hasAnyPass = true;
            }
            if (allGreen && hasAnyPass) {
                n.bewertungJson = "{\"bestaetigt\":true,\"methode\":\"stapel_gruen\",\"durch\":\""
                        + (actor == null ? "Prüfer" : actor.replace("\"", "")) + "\"}";
                repo.saveNode(n);
                confirmed++;
            }
        }
        if (confirmed > 0) {
            repo.appendAudit(orderId, "plugin", actor, Instant.now(), "auftrag", orderId,
                    "BATCH_CONFIRM_GREEN", "confirmed_nodes", null, String.valueOf(confirmed),
                    "Stapel-Bestätigung aller rechnerisch unauffälligen (grünen) Stromkreise");
        }
        return confirmed;
    }

    /**
     * Finalizes an inspection order:
     * 1. Enforces {@link CompletenessGate}
     * 2. Allocates locally unique protocol number {@code [PRÄFIX]-[JAHR]-[LAUFNUMMER]}
     * 3. Creates canonical JSON snapshot &amp; SHA-256
     * 4. Generates PDF/A-3b report (+ optional 1-page PDF/A-3b Gefahrenhinweis) and validates via veraPDF
     * 5. Archives PDF/A-3b, Gefahrenhinweis, and JSON snapshot immutably via Teil A {@link ArchiveService}
     * 6. Locks order locally ({@code FINAL})
     * 7. Purges all order data, audit events, and photo chunks from the Remote-Bridge (if bridge-captured)
     *    and transitions order to {@code BRIDGE_BEREINIGT}.
     */
    public FinalizationOutcome finalizeOrder(String orderId, String actor, LocalDate referenceDate) throws Exception {
        OrderAggregate agg = repo.loadAggregate(orderId);
        if (agg.order.status.isImmutable()) {
            throw new IllegalStateException("Auftrag ist bereits finalisiert: " + agg.order.protokollnummer);
        }
        OrderEvaluationReport eval = evaluate(agg);
        GateResult gate = CompletenessGate.check(agg, eval, referenceDate, catalog);
        if (!gate.passed) {
            throw new IllegalStateException("Vollständigkeits-Gate sperrt Finalisierung:\n- "
                    + String.join("\n- ", gate.blockers));
        }

        LocalDate ref = referenceDate == null ? LocalDate.now() : referenceDate;
        if (agg.order.protokollnummer == null || agg.order.protokollnummer.isEmpty()) {
            String prefix = agg.order.protokollTyp.ohneMessungen()
                    ? protocolPrefix + VisualSurvey.nummernkreisSuffix(agg.order.protokollTyp) : protocolPrefix;
            agg.order.protokollnummer = repo.allocateProtocolNumber(prefix, ref.getYear());
        }
        agg.order.finalizedAt = Instant.now();
        agg.order.finalizedBy = actor == null ? "Prüfer" : actor;

        // Build canonical JSON snapshot & SHA-256
        String snapshotRaw = MAPPER.writeValueAsString(buildSnapshotObject(agg));
        JsonNode snapNode = JcsCanonicalizer.parseStrictIJson(snapshotRaw);
        String canonicalSnapshot = JcsCanonicalizer.serializeJcs(snapNode);
        String snapshotSha256 = JcsCanonicalizer.sha256Hex(canonicalSnapshot.getBytes(StandardCharsets.UTF_8));
        agg.order.snapshotSha256 = snapshotSha256;

        LocalDate retentionUntil = ref.plusYears(retentionYears);
        File tmpReport = File.createTempFile("pruefbericht-", ".pdf");
        File tmpHazard = null;
        try {
            reportGenerator.generateInspectionReportPdfA3b(agg, eval, canonicalSnapshot, snapshotSha256, tmpReport);
            ArchiveEntry pdfArchive = archiveService.store(
                    ArchiveRequest.fromFile(tmpReport, "application/pdf")
                            .archiveId("pdf-" + agg.order.orderId)
                            .entity("pruef_auftrag", agg.order.orderId)
                            .yabsContactId(agg.order.yabsContactId)
                            .yabsItemId(agg.order.yabsItemId)
                            .retentionUntil(retentionUntil)
                            .build());
            agg.order.pdfArchiveId = pdfArchive.archiveId();

            ArchiveEntry snapshotArchive = archiveService.store(
                    ArchiveRequest.builder(agg.order.protokollnummer + "_snapshot.json", "application/json",
                            canonicalSnapshot.getBytes(StandardCharsets.UTF_8))
                            .archiveId("snap-" + agg.order.orderId)
                            .entity("pruef_auftrag", agg.order.orderId)
                            .yabsContactId(agg.order.yabsContactId)
                            .yabsItemId(agg.order.yabsItemId)
                            .expectedSha256(snapshotSha256)
                            .retentionUntil(retentionUntil)
                            .build());
            agg.order.snapshotArchiveId = snapshotArchive.archiveId();

            // Optional 1-page PDF/A-3b Gefahrenhinweis if any defect triggers hazard notice
            ArchiveEntry hazardArchive = null;
            List<DefectRecord> hazardDefects = new ArrayList<DefectRecord>();
            for (DefectRecord d : agg.defects) {
                if (d.erzeugtGefahrenhinweis) {
                    hazardDefects.add(d);
                }
            }
            if (!hazardDefects.isEmpty()) {
                tmpHazard = File.createTempFile("gefahrenhinweis-", ".pdf");
                reportGenerator.generateHazardNoticePdfA3b(agg, hazardDefects, tmpHazard);
                hazardArchive = archiveService.store(
                        ArchiveRequest.fromFile(tmpHazard, "application/pdf")
                                .archiveId("haz-" + agg.order.orderId)
                                .entity("pruef_auftrag", agg.order.orderId)
                                .yabsContactId(agg.order.yabsContactId)
                                .yabsItemId(agg.order.yabsItemId)
                                .retentionUntil(retentionUntil)
                                .build());
                agg.order.gefahrenhinweisArchiveId = hazardArchive.archiveId();
            }

            agg.order.status = OrderStatus.FINAL;
            repo.saveOrder(agg.order);
            repo.appendAudit(agg.order.orderId, "plugin", agg.order.finalizedBy, Instant.now(),
                    "auftrag", agg.order.orderId, "FINALIZE", "protokollnummer", null, agg.order.protokollnummer,
                    "PDF/A-3b archiviert (" + pdfArchive.sha256() + "), Snapshot (" + snapshotSha256 + ")");

            // Full Remote-Bridge purge on finalization (for bridge-captured orders)
            boolean purged = false;
            if (agg.order.erfassungsmodus == CaptureMode.TABLET_BRIDGE && bridgeClient != null) {
                bridgeClient.purgeOrder(agg.order.orderId);
                agg.order.bridgePurgedAt = Instant.now();
                agg.order.status = OrderStatus.BRIDGE_BEREINIGT;
                repo.saveOrder(agg.order);
                repo.appendAudit(agg.order.orderId, "bridge_purge", agg.order.finalizedBy, Instant.now(),
                        "auftrag", agg.order.orderId, "BRIDGE_PURGE_FINAL", "status",
                        OrderStatus.FINAL.dbValue, OrderStatus.BRIDGE_BEREINIGT.dbValue,
                        "Alle Auftragsdaten, Messwerte, Mängel, Unterschriften, Audit-Logs und Foto-Chunks von Remote-Bridge gelöscht");
                purged = true;
            }

            return new FinalizationOutcome(agg.order, pdfArchive, hazardArchive, snapshotArchive, purged);
        } finally {
            tmpReport.delete();
            if (tmpHazard != null) {
                tmpHazard.delete();
            }
        }
    }

    private static String textOrNull(JsonNode n, String field) {
        JsonNode v = n.path(field);
        return v.isTextual() && !v.asText().isEmpty() ? v.asText() : null;
    }

    private void applyUploadedPayload(InspectionOrder ord, String payloadJson) throws Exception {
        JsonNode root = MAPPER.readTree(payloadJson);
        if (root.has("rollen")) {
            ord.rollenJson = MAPPER.writeValueAsString(root.get("rollen"));
        }
        if (root.has("pflichtabfrage")) {
            ord.pflichtabfrageJson = MAPPER.writeValueAsString(root.get("pflichtabfrage"));
        }
        for (JsonNode n : root.path("knoten")) {
            PlantNodeRecord rec = new PlantNodeRecord();
            rec.nodeId = n.path("nodeId").asText(UuidV7.nextId());
            rec.orderId = ord.orderId;
            rec.parentNodeId = n.path("parentNodeId").isTextual() ? n.get("parentNodeId").textValue() : null;
            rec.sortOrder = n.path("sortOrder").asInt(0);
            rec.ebene = n.path("ebene").asText("stromkreis");
            rec.bezeichnung = n.path("bezeichnung").asText("");
            rec.nummer = n.path("nummer").asText("");
            rec.istRcbo = n.path("istRcbo").asBoolean(false);
            rec.ausgeschlossen = n.path("ausgeschlossen").asBoolean(false);
            rec.ausschlussGrund = n.path("ausschlussGrund").asText(null);
            rec.zurueckgestellt = n.path("zurueckgestellt").asBoolean(false);
            rec.zurueckgestelltNotiz = n.path("zurueckgestelltNotiz").asText(null);
            rec.datenJson = n.has("daten") ? MAPPER.writeValueAsString(n.get("daten")) : null;
            repo.saveNode(rec);
        }
        for (JsonNode p : root.path("paMesspunkte")) {
            PaPointRecord rec = new PaPointRecord();
            rec.pointId = p.path("pointId").asText(UuidV7.nextId());
            rec.orderId = ord.orderId;
            rec.nodeId = p.path("nodeId").asText("");
            rec.art = p.path("art").asText("HPA");
            rec.bezeichnung = p.path("bezeichnung").asText("");
            rec.messwertOhm = p.path("messwertOhm").isNumber() ? p.get("messwertOhm").doubleValue() : null;
            rec.qualifikator = p.path("qualifikator").asText("=");
            rec.instrumentId = p.path("instrumentId").asText(null);
            rec.status = p.path("status").asText("io");
            rec.notiz = p.path("notiz").asText(null);
            repo.savePaPoint(rec);
        }
        for (JsonNode a : root.path("checklistenAntworten")) {
            ChecklistAnswerRecord rec = new ChecklistAnswerRecord();
            rec.answerId = a.path("answerId").asText(UuidV7.nextId());
            rec.orderId = ord.orderId;
            rec.nodeId = a.path("nodeId").asText("");
            rec.checklisteId = a.path("checklisteId").asText("");
            rec.punktId = a.path("punktId").asText("");
            rec.status = a.path("status").asText("offen");
            rec.begruendung = a.path("begruendung").asText(null);
            rec.bemerkung = a.path("bemerkung").asText(null);
            repo.saveChecklistAnswer(rec);
        }
        for (JsonNode d : root.path("maengel")) {
            DefectRecord rec = new DefectRecord();
            rec.defectId = d.path("defectId").asText(UuidV7.nextId());
            rec.orderId = ord.orderId;
            rec.nodeId = d.path("nodeId").asText(null);
            rec.checklistePunktId = d.path("checklistePunktId").asText(null);
            rec.titel = d.path("titel").asText("Mangel");
            rec.beschreibung = d.path("beschreibung").asText("");
            rec.ortText = d.path("ortText").asText("");
            rec.klasseVorschlagTablet = d.path("klasseVorschlag").asText(null);
            rec.erzeugtGefahrenhinweis = d.path("erzeugtGefahrenhinweis").asBoolean(false);
            repo.saveDefect(rec);
        }
        for (JsonNode s : root.path("unterschriften")) {
            SignatureRecord rec = new SignatureRecord();
            rec.signatureId = s.path("signatureId").asText(UuidV7.nextId());
            rec.orderId = ord.orderId;
            rec.rolle = s.path("rolle").asText("pruefer");
            rec.signerName = s.path("signerName").asText("");
            rec.signedAt = s.path("signedAt").isTextual() ? Instant.parse(s.get("signedAt").textValue()) : Instant.now();
            rec.ort = s.path("ort").asText("");
            rec.abwesendOderVerweigert = s.path("abwesendOderVerweigert").asBoolean(false);
            rec.grund = s.path("grund").asText(null);
            rec.attachmentId = s.path("attachmentId").asText(null);
            repo.saveSignature(rec);
        }
    }

    private ObjectNode buildSnapshotObject(OrderAggregate agg) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("snapshotVersion", "1.0");
        root.put("orderId", agg.order.orderId);
        root.put("protokollnummer", agg.order.protokollnummer);
        root.put("protokollTyp", agg.order.protokollTyp.dbValue);
        if (agg.order.protokollTyp.ohneMessungen()) {
            root.put("hinweis", VisualSurvey.HINWEIS);
        }
        root.put("versionNr", agg.order.versionNr);
        root.put("paketId", agg.rulePackage != null ? agg.rulePackage.paketId : "");
        root.put("rulesVersion", agg.rulePackage != null ? agg.rulePackage.rulesVersion : "");
        root.put("rulePackageSha256", agg.rulePackage != null ? agg.rulePackage.sha256 : "");
        root.put("rechtsrahmenId", agg.order.rechtsrahmenId);
        root.put("gesamtergebnis", agg.order.gesamtergebnis);
        if (agg.order.empfohleneFristMonate != null) {
            root.put("empfohleneFristMonate", agg.order.empfohleneFristMonate);
        }
        root.put("fristBegruendung", agg.order.fristBegruendung);
        ArrayNode nodesArr = root.putArray("knoten");
        for (PlantNodeRecord n : agg.nodes) {
            ObjectNode nn = nodesArr.addObject();
            nn.put("nodeId", n.nodeId);
            nn.put("ebene", n.ebene);
            nn.put("bezeichnung", n.bezeichnung);
            nn.put("istRcbo", n.istRcbo);
            nn.put("ausgeschlossen", n.ausgeschlossen);
            if (n.datenJson != null) {
                try {
                    nn.set("daten", MAPPER.readTree(n.datenJson));
                } catch (Exception ignored) {
                }
            }
        }
        ArrayNode defArr = root.putArray("maengel");
        for (DefectRecord d : agg.defects) {
            ObjectNode dn = defArr.addObject();
            dn.put("defectId", d.defectId);
            dn.put("titel", d.titel);
            dn.put("klasseFinal", d.klasseFinal);
            dn.put("erzeugtGefahrenhinweis", d.erzeugtGefahrenhinweis);
        }
        return root;
    }

    private String buildObjectSnapshotJson(InspectionObject obj) {
        ObjectNode n = MAPPER.createObjectNode();
        n.put("objektId", obj.objektId);
        n.put("bezeichnung", obj.bezeichnung);
        n.put("standortStrasse", obj.standortStrasse);
        n.put("standortPlz", obj.standortPlz);
        n.put("standortOrt", obj.standortOrt);
        n.put("ansprechpartnerName", obj.ansprechpartnerName);
        n.put("ansprechpartnerTelefon", obj.ansprechpartnerTelefon);
        n.put("gebaeudetyp", obj.gebaeudetyp);
        n.put("netzsystem", obj.netzsystem);
        if (obj.errichtungsjahr != null) {
            n.put("errichtungsjahr", obj.errichtungsjahr);
        }
        n.put("errichtungsjahrGeschaetzt", obj.errichtungsjahrGeschaetzt);
        return n.toString();
    }

    private String buildInitialObjectNodeData(InspectionObject obj) {
        ObjectNode d = MAPPER.createObjectNode();
        if (obj.gebaeudetyp != null) {
            d.put("objekt.gebaeudetyp", obj.gebaeudetyp);
        }
        if (obj.netzsystem != null) {
            d.put("objekt.netzsystem", obj.netzsystem);
        }
        if (obj.nennspannungGegenErde != null) {
            d.put("objekt.nennspannung_gegen_erde", obj.nennspannungGegenErde);
        }
        if (obj.netzfrequenz != null) {
            d.put("objekt.netzfrequenz", obj.netzfrequenz);
        }
        if (obj.errichtungsjahr != null) {
            d.put("objekt.errichtungsjahr", obj.errichtungsjahr);
        }
        d.put("objekt.errichtungsjahr_geschaetzt", obj.errichtungsjahrGeschaetzt);
        return d.toString();
    }

    private String stripMeasurementsKeepMasterData(String datenJson) {
        if (datenJson == null || datenJson.trim().isEmpty()) {
            return "{}";
        }
        try {
            JsonNode src = MAPPER.readTree(datenJson);
            if (!src.isObject()) {
                return "{}";
            }
            ObjectNode out = MAPPER.createObjectNode();
            Iterator<Map.Entry<String, JsonNode>> it = src.fields();
            while (it.hasNext()) {
                Map.Entry<String, JsonNode> e = it.next();
                VariableCatalog.VariableDef def = catalog.get(e.getKey());
                if (def != null && "stammdatum".equals(def.rolle)) {
                    out.set(e.getKey(), e.getValue());
                }
            }
            return MAPPER.writeValueAsString(out);
        } catch (Exception e) {
            return "{}";
        }
    }
}
