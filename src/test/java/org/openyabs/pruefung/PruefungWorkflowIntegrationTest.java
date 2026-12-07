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
package org.openyabs.pruefung;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import mpv5.db.objects.Contact;
import org.openyabs.pruefung.archive.LocalArchiveService;
import org.openyabs.pruefung.db.migration.JdbcMigrationService;
import org.openyabs.pruefung.pdfa.FopPdfAService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openyabs.pruefung.bridge.BridgeAdminClient;
import org.openyabs.pruefung.bridge.BridgeConfig;
import org.openyabs.pruefung.db.PruefungMigrations;
import org.openyabs.pruefung.db.PruefungRepository;
import org.openyabs.pruefung.engine.JcsCanonicalizer;
import org.openyabs.pruefung.engine.VariableCatalog;
import org.openyabs.pruefung.model.DomainModels.CaptureMode;
import org.openyabs.pruefung.model.DomainModels.DefectRecord;
import org.openyabs.pruefung.model.DomainModels.InspectionObject;
import org.openyabs.pruefung.model.DomainModels.InspectionOrder;
import org.openyabs.pruefung.model.DomainModels.MeasuringInstrument;
import org.openyabs.pruefung.model.DomainModels.OrderAggregate;
import org.openyabs.pruefung.model.DomainModels.OrderStatus;
import org.openyabs.pruefung.model.DomainModels.PlantNodeRecord;
import org.openyabs.pruefung.model.DomainModels.ProtocolType;
import org.openyabs.pruefung.model.DomainModels.RulePackageRecord;
import org.openyabs.pruefung.model.DomainModels.SignatureRecord;
import org.openyabs.pruefung.service.CompletenessGate.GateResult;
import org.openyabs.pruefung.service.InspectionWorkflowService;
import org.openyabs.pruefung.service.InspectionWorkflowService.FinalizationOutcome;
import org.openyabs.pruefung.service.PruefungPrivacyContributor;
import org.openyabs.pruefung.service.RuleEvaluationService.EvalOutcome;
import org.openyabs.pruefung.service.RuleEvaluationService.OrderEvaluationReport;
import org.openyabs.pruefung.util.UuidV7;

class PruefungWorkflowIntegrationTest {

    @TempDir
    Path tempDir;

    /**
     * Purely synthetic verified Format 1.2 rule package (no real norm values!).
     */
    private static String syntheticVerifiedRulePackage() {
        return """
        {
          "formatVersion": "1.2",
          "paket": {
            "id": "synth-paket",
            "rulesVersion": "2026.1",
            "titel": "Synthetisches Test-Regelpaket",
            "beschreibung": "Nur synthetische Testwerte",
            "benoetigtKatalogVersion": "1.0",
            "gueltigAb": "2026-01-01",
            "gueltigBis": null,
            "vorgaengerPaketId": null,
            "autor": "Test Autor",
            "erstelltAm": "2026-01-01",
            "aenderungsnotiz": null
          },
          "quellen": [
            {
              "id": "src-synth",
              "art": "Eigene_Festlegung",
              "kennung": "SYNTH-001",
              "ausgabe": "2026-01",
              "aenderungen": [],
              "titel": "Synthetische Testquelle",
              "bezug": null,
              "abgerufenAm": null
            }
          ],
          "begriffe": [],
          "auswahllisten": [
            {
              "id": "netzsystem",
              "bezeichnung": "Netzsystem",
              "eintraege": [
                {"code": "TN-S", "bezeichnung": "TN-S", "hinweis": null, "aktiv": true,
                 "nachweis": {"quelleId": "src-synth", "fundstelle": "Abschnitt 1", "verified": true, "verifiedBy": "Max Prüfer", "verifiedAt": "2026-01-02"}},
                {"code": "TT", "bezeichnung": "TT", "hinweis": null, "aktiv": true,
                 "nachweis": {"quelleId": "src-synth", "fundstelle": "Abschnitt 1", "verified": true, "verifiedBy": "Max Prüfer", "verifiedAt": "2026-01-02"}},
                {"code": "IT", "bezeichnung": "IT", "hinweis": "Ausgeschlossen", "aktiv": true,
                 "nachweis": {"quelleId": "src-synth", "fundstelle": "Abschnitt 1", "verified": true, "verifiedBy": "Max Prüfer", "verifiedAt": "2026-01-02"}}
              ]
            }
          ],
          "parameter": [
            {
              "id": "p-zs-max",
              "bezeichnung": "Synthetische Obergrenze Z_S",
              "symbol": "Z_max",
              "wert": 2.0,
              "einheit": "Ohm",
              "nachweis": {"quelleId": "src-synth", "fundstelle": "Abschnitt 2", "verified": true, "verifiedBy": "Max Prüfer", "verifiedAt": "2026-01-02"}
            },
            {
              "id": "p-ta-max",
              "bezeichnung": "Synthetische Obergrenze t_A",
              "symbol": "t_max",
              "wert": 250.0,
              "einheit": "ms",
              "nachweis": {"quelleId": "src-synth", "fundstelle": "Abschnitt 3", "verified": true, "verifiedBy": "Max Prüfer", "verifiedAt": "2026-01-02"}
            },
            {
              "id": "p-frist-std",
              "bezeichnung": "Synthetische Standardfrist",
              "symbol": "T_std",
              "wert": 48,
              "einheit": "Monate",
              "nachweis": {"quelleId": "src-synth", "fundstelle": "Abschnitt 4", "verified": true, "verifiedBy": "Max Prüfer", "verifiedAt": "2026-01-02"}
            }
          ],
          "tabellen": [],
          "formeln": [
            {
              "id": "f-zs-ok",
              "bezeichnung": "Synthetisch Z_S <= Z_max",
              "ergebnisTyp": "bedingung",
              "ergebnisEinheit": null,
              "berechnung": {
                "ausdruck": "Z_S <= Z_max",
                "variablen": [
                  {"name": "Z_S", "herkunft": "katalog", "ref": "stromkreis.schleifenimpedanz_ZS", "einheit": "Ohm"},
                  {"name": "Z_max", "herkunft": "parameter", "ref": "p-zs-max", "einheit": "Ohm"}
                ]
              },
              "darstellung": "Z_S <= Z_max",
              "nachweis": {"quelleId": "src-synth", "fundstelle": "Abschnitt 2", "verified": true, "verifiedBy": "Max Prüfer", "verifiedAt": "2026-01-02"}
            },
            {
              "id": "f-rcd-ok",
              "bezeichnung": "Synthetisch t_A <= t_max",
              "ergebnisTyp": "bedingung",
              "ergebnisEinheit": null,
              "berechnung": {
                "ausdruck": "t_A <= t_max",
                "variablen": [
                  {"name": "t_A", "herkunft": "katalog", "ref": "rcd.ausloesezeit_tA", "einheit": "ms"},
                  {"name": "t_max", "herkunft": "parameter", "ref": "p-ta-max", "einheit": "ms"}
                ]
              },
              "darstellung": "t_A <= t_max",
              "nachweis": {"quelleId": "src-synth", "fundstelle": "Abschnitt 3", "verified": true, "verifiedBy": "Max Prüfer", "verifiedAt": "2026-01-02"}
            }
          ],
          "pruefregeln": [
            {
              "id": "r-zs",
              "bezeichnung": "Synthetische Z_S-Regel",
              "ebene": "stromkreis",
              "messgroesse": "stromkreis.schleifenimpedanz_ZS",
              "ersatzverfahrenFuer": null,
              "anwendbarWenn": {"alle": [{"variable": "wirksam.netzsystem", "operator": "in", "werte": ["TN-S"]}]},
              "formelId": "f-zs-ok",
              "pflichtmessung": true,
              "beiNichtErfuellt": {
                "mangelklasseVorschlaege": [{"mangelschemaId": "ms-1", "klasseCode": "K1"}],
                "meldung": "Synthetischer Grenzwert überschritten."
              },
              "nachweis": {"quelleId": "src-synth", "fundstelle": "Abschnitt 2", "verified": true, "verifiedBy": "Max Prüfer", "verifiedAt": "2026-01-02"}
            },
            {
              "id": "r-rcd-ta",
              "bezeichnung": "Synthetische RCD-tA-Regel",
              "ebene": "rcd",
              "messgroesse": "rcd.ausloesezeit_tA",
              "ersatzverfahrenFuer": null,
              "anwendbarWenn": null,
              "formelId": "f-rcd-ok",
              "pflichtmessung": true,
              "beiNichtErfuellt": {
                "mangelklasseVorschlaege": [{"mangelschemaId": "ms-1", "klasseCode": "K1"}],
                "meldung": "Synthetische RCD-Auslösezeit überschritten."
              },
              "nachweis": {"quelleId": "src-synth", "fundstelle": "Abschnitt 3", "verified": true, "verifiedBy": "Max Prüfer", "verifiedAt": "2026-01-02"}
            }
          ],
          "plausibilitaet": [],
          "mangelschemata": [
            {
              "id": "ms-1",
              "bezeichnung": "Synthetisches Mängelschema",
              "klassen": [
                {"code": "K1", "bezeichnung": "Gefahr", "rang": 1, "istMangel": true, "konsequenz": "Sofort beheben",
                 "erzeugtGefahrenhinweisBlatt": true,
                 "nachweis": {"quelleId": "src-synth", "fundstelle": "Abschnitt 5", "verified": true, "verifiedBy": "Max Prüfer", "verifiedAt": "2026-01-02"}}
              ],
              "nachweis": {"quelleId": "src-synth", "fundstelle": "Abschnitt 5", "verified": true, "verifiedBy": "Max Prüfer", "verifiedAt": "2026-01-02"}
            }
          ],
          "rechtsrahmen": [
            {
              "id": "rr-1",
              "bezeichnung": "Synthetischer Rechtsrahmen",
              "beschreibung": null,
              "quellenIds": ["src-synth"],
              "mangelschemaId": "ms-1",
              "prueffristRichtwertParameterId": "p-frist-std",
              "prueffristVorschlaege": [],
              "pdfHinweisTextbausteinIds": ["tb-1"],
              "nachweis": {"quelleId": "src-synth", "fundstelle": "Abschnitt 4", "verified": true, "verifiedBy": "Max Prüfer", "verifiedAt": "2026-01-02"}
            }
          ],
          "checklisten": [],
          "textbausteine": [
            {
              "id": "tb-1",
              "verwendung": "pdf_rechtsrahmen",
              "text": "Synthetischer Hinweistext aus dem Regelpaket.",
              "nachweis": {"quelleId": "src-synth", "fundstelle": "Abschnitt 6", "verified": true, "verifiedBy": "Max Prüfer", "verifiedAt": "2026-01-02"}
            },
            {
              "id": "tb-gef",
              "verwendung": "gefahrenhinweis_blatt",
              "text": "Synthetischer Gefahrenhinweis-Textbaustein.",
              "nachweis": {"quelleId": "src-synth", "fundstelle": "Abschnitt 6", "verified": true, "verifiedBy": "Max Prüfer", "verifiedAt": "2026-01-02"}
            }
          ]
        }
        """;
    }

    private static Connection openH2() throws Exception {
        String db = "wf_" + UUID.randomUUID().toString().replace("-", "");
        return DriverManager.getConnection("jdbc:h2:mem:" + db + ";DB_CLOSE_DELAY=-1", "sa", "");
    }

    @Test
    void fullDirectLocalLifecyclePdfA3bArchiveFollowUpVersionAndReinspection() throws Exception {
        try (Connection c = openH2()) {
            new JdbcMigrationService(PruefungPlugin.ID, () -> c).migrate(PruefungMigrations.all());
            PruefungRepository repo = new PruefungRepository(() -> c);
            LocalArchiveService archive = new LocalArchiveService(PruefungPlugin.ID, tempDir.resolve("archive").toFile(), () -> c);
            FopPdfAService pdfA = new FopPdfAService();
            InspectionWorkflowService wf = new InspectionWorkflowService(repo, archive, pdfA, VariableCatalog.loadBundled(), null);

            // 1. Import & release synthetic rule package
            RulePackageRecord rp = wf.importRulePackage(syntheticVerifiedRulePackage(), "Max Prüfer").record();
            assertEquals("entwurf", rp.status);
            assertEquals(0, rp.unverifiedCount);

            // Create object + instrument
            InspectionObject obj = new InspectionObject();
            obj.yabsContactId = 7;
            obj.bezeichnung = "Werkstatt Nord";
            obj.standortStrasse = "Industrieweg 10";
            obj.standortPlz = "12345";
            obj.standortOrt = "Musterstadt";
            obj.netzsystem = "TN-S";
            obj.errichtungsjahr = 2015;
            repo.saveObject(obj);

            MeasuringInstrument inst = new MeasuringInstrument();
            inst.label = "Messgerät 1";
            inst.manufacturer = "TestCorp";
            inst.model = "M1";
            inst.serialNumber = "SN-100";
            inst.calibrationValidUntil = LocalDate.of(2027, 6, 30);
            inst.isDefault = true;
            repo.saveInstrument(inst);

            // 2. Direct local order without bridge
            InspectionOrder order = wf.createOrder(obj.objektId, rp.paketUuid, "rr-1", CaptureMode.LOKAL_DIREKT, "Max Prüfer");
            OrderAggregate agg = repo.loadAggregate(order.orderId);
            String rootId = agg.nodes.get(0).nodeId;

            // Add RCBO circuit (evaluates BOTH stromkreis and rcd rules!) + IT sub-distribution (auto-excluded!)
            PlantNodeRecord rcbo = new PlantNodeRecord();
            rcbo.orderId = order.orderId;
            rcbo.parentNodeId = rootId;
            rcbo.sortOrder = 1;
            rcbo.ebene = "stromkreis";
            rcbo.nummer = "F1";
            rcbo.bezeichnung = "Steckdosen Werkbank";
            rcbo.istRcbo = true;
            rcbo.datenJson = "{\"_instrumentId\":\"" + inst.instrumentId + "\","
                    + "\"stromkreis.schleifenimpedanz_ZS\":{\"wert\":0.45,\"qualifikator\":\"=\"},"
                    + "\"rcd.ausloesezeit_tA\":{\"wert\":28,\"qualifikator\":\"=\"}}";
            repo.saveNode(rcbo);

            PlantNodeRecord itUv = new PlantNodeRecord();
            itUv.orderId = order.orderId;
            itUv.parentNodeId = rootId;
            itUv.sortOrder = 2;
            itUv.ebene = "verteiler";
            itUv.bezeichnung = "UV Spezial IT";
            itUv.datenJson = "{\"verteiler.netzsystem\":\"IT\"}";
            repo.saveNode(itUv);

            PlantNodeRecord itCircuit = new PlantNodeRecord();
            itCircuit.orderId = order.orderId;
            itCircuit.parentNodeId = itUv.nodeId;
            itCircuit.sortOrder = 3;
            itCircuit.ebene = "stromkreis";
            itCircuit.bezeichnung = "SK unter IT";
            itCircuit.datenJson = "{}";
            repo.saveNode(itCircuit);

            // Evaluate: RCBO must pass both r-zs and r-rcd-ta; IT subtree auto-excluded!
            OrderEvaluationReport eval = wf.evaluateOrder(order.orderId);
            assertTrue(eval.autoExcludedNodeIds.contains(itUv.nodeId));
            assertTrue(eval.autoExcludedNodeIds.contains(itCircuit.nodeId));
            long rcboPassed = eval.items.stream()
                    .filter(i -> rcbo.nodeId.equals(i.nodeId) && i.outcome == EvalOutcome.ERFUELLT).count();
            assertEquals(2, rcboPassed, "RCBO must evaluate and pass both stromkreis and rcd rules");

            // Batch confirm green circuits
            assertEquals(1, wf.batchConfirmGreenCircuits(order.orderId, "Max Prüfer"));

            // Gate blocks while rule package is not released & signature/interval missing
            GateResult gateBlocked = wf.checkCompletenessGate(order.orderId, LocalDate.of(2026, 12, 4));
            assertFalse(gateBlocked.passed);
            assertTrue(gateBlocked.blockers.stream().anyMatch(b -> b.contains("Entwurfsmodus")));

            // Release rule package, add hazard defect, confirm interval/result/signature
            wf.releaseRulePackage(rp.paketUuid, "Max Prüfer");
            DefectRecord def = new DefectRecord();
            def.orderId = order.orderId;
            def.nodeId = rcbo.nodeId;
            def.titel = "Abdeckung beschädigt";
            def.beschreibung = "Berührungsschutz offen";
            def.ortText = "Werkstatt Nord / F1";
            def.klasseFinal = "K1";
            def.erzeugtGefahrenhinweis = true;
            repo.saveDefect(def);

            SignatureRecord sig = new SignatureRecord();
            sig.orderId = order.orderId;
            sig.rolle = "pruefer";
            sig.signerName = "Max Prüfer";
            sig.signedAt = Instant.now();
            sig.ort = "Musterstadt";
            repo.saveSignature(sig);

            SignatureRecord opSig = new SignatureRecord();
            opSig.orderId = order.orderId;
            opSig.rolle = "betreiber";
            opSig.abwesendOderVerweigert = true;
            opSig.grund = "Betreiber nicht vor Ort – elektronische Übermittlung vereinbart";
            repo.saveSignature(opSig);

            InspectionOrder toUpdate = repo.findOrder(order.orderId).orElseThrow();
            toUpdate.empfohleneFristMonate = 48;
            toUpdate.fristBegruendung = "Standard-Richtwert aus Regelpaket";
            toUpdate.gesamtergebnis = "Mängel festgestellt";
            toUpdate.gesamtergebnisBestaetigt = true;
            repo.saveOrder(toUpdate);

            // Finalize -> PDF/A-3b + 1-page Gefahrenhinweis (both veraPDF-validated!) + local archive
            FinalizationOutcome fin = wf.finalizeOrder(order.orderId, "Max Prüfer", LocalDate.of(2026, 12, 4));
            assertEquals(OrderStatus.FINAL, fin.order().status);
            assertEquals("PR-2026-0001", fin.order().protokollnummer);
            assertNotNull(fin.pdfArchive());
            assertNotNull(fin.hazardArchive());
            assertNotNull(fin.snapshotArchive());
            assertTrue(archive.verify(fin.pdfArchive().archiveId()));
            assertTrue(archive.verify(fin.hazardArchive().archiveId()));
            assertTrue(archive.verify(fin.snapshotArchive().archiveId()));
            assertTrue(repo.verifyAuditChain());

            // Immutability check: finalized order cannot be mutated
            assertThrows(IllegalStateException.class, () -> repo.saveNode(rcbo));

            // Follow-up inspection copies tree + vorjahrJson + open defects
            InspectionOrder followUp = wf.createFollowUpOrder(order.orderId, rp.paketUuid, CaptureMode.TABLET_BRIDGE, "Max Prüfer");
            assertEquals(ProtocolType.FOLGEPRUEFUNG, followUp.protokollTyp);
            OrderAggregate fuAgg = repo.loadAggregate(followUp.orderId);
            assertEquals(1, fuAgg.defects.size());
            assertEquals("weiterhin_offen", fuAgg.defects.get(0).altmangelStatus);
            assertTrue(fuAgg.nodes.stream().anyMatch(n -> n.vorjahrJson != null && n.vorjahrJson.contains("0.45")));

            // Correction v2 & compact Nachprüfungsprotokoll
            InspectionOrder v2 = wf.createCorrectionVersion(order.orderId, "Tippfehler in Standortbezeichnung", "Max Prüfer");
            assertEquals(2, v2.versionNr);
            InspectionOrder reinsp = wf.createReinspectionProtocol(order.orderId, "Max Prüfer");
            assertEquals(ProtocolType.NACHPRUEFUNG, reinsp.protokollTyp);
            assertEquals(order.orderId, reinsp.hauptprotokollId);
        }
    }

    @Test
    void bridgePullVerifyFinalRemotePurgeAndFailClosedPrivacyContributor() throws Exception {
        try (Connection c = openH2()) {
            new JdbcMigrationService(PruefungPlugin.ID, () -> c).migrate(PruefungMigrations.all());
            PruefungRepository repo = new PruefungRepository(() -> c);
            LocalArchiveService archive = new LocalArchiveService(PruefungPlugin.ID, tempDir.resolve("vault2").toFile(), () -> c);
            FopPdfAService pdfA = new FopPdfAService();

            AtomicBoolean bridgeUnreachable = new AtomicBoolean(false);
            AtomicBoolean remoteOrderPurged = new AtomicBoolean(false);
            AtomicReference<BridgeAdminClient.PulledOrderBundle> stubBundle = new AtomicReference<BridgeAdminClient.PulledOrderBundle>();

            BridgeConfig cfg = new BridgeConfig();
            cfg.enabled = true;
            BridgeAdminClient fakeBridge = new BridgeAdminClient(cfg, null) {
                @Override
                public PulledOrderBundle pullAndVerifyOrder(String orderId) {
                    return stubBundle.get();
                }

                @Override
                public void markOrderAccepted(String orderId) {
                }

                @Override
                public boolean purgeOrder(String orderId) {
                    remoteOrderPurged.set(true);
                    return true;
                }

                @Override
                public boolean hasUnpurgedOrders(Collection<String> orderIds) throws SQLException {
                    if (bridgeUnreachable.get()) {
                        throw new SQLException("Connection timed out");
                    }
                    return !remoteOrderPurged.get();
                }
            };

            InspectionWorkflowService wf = new InspectionWorkflowService(repo, archive, pdfA, VariableCatalog.loadBundled(), fakeBridge);
            RulePackageRecord rp = wf.importRulePackage(syntheticVerifiedRulePackage(), "Max Prüfer").record();
            wf.releaseRulePackage(rp.paketUuid, "Max Prüfer");

            InspectionObject obj = new InspectionObject();
            obj.yabsContactId = 99;
            obj.bezeichnung = "Büro Süd";
            obj.netzsystem = "TN-S";
            repo.saveObject(obj);

            InspectionOrder ord = wf.createOrder(obj.objektId, rp.paketUuid, "rr-1", CaptureMode.TABLET_BRIDGE, "Max Prüfer");
            byte[] photoBytes = "fake-jpeg-bytes".getBytes(StandardCharsets.UTF_8);
            String photoSha = JcsCanonicalizer.sha256Hex(photoBytes);
            String payloadJson = """
            {
              "knoten": [],
              "paMesspunkte": [],
              "checklistenAntworten": [],
              "maengel": [
                {"defectId": "def-tab-1", "titel": "Abdeckung fehlt", "beschreibung": "UV Keller", "ortText": "Keller"}
              ],
              "unterschriften": [
                {"signatureId": "sig-1", "rolle": "pruefer", "signerName": "Max Prüfer", "ort": "Berlin", "abwesendOderVerweigert": false}
              ],
              "anhaenge": [
                {"attachmentId": "att-1", "defectId": "def-tab-1", "titel": "Foto zum Mangel", "thermografieLastzustand": null}
              ]
            }
            """;
            String manifestJson = "{\"attachments\":[{\"attachmentId\":\"att-1\",\"sha256\":\"" + photoSha + "\"}]}";
            String manifestSha = JcsCanonicalizer.sha256Hex(manifestJson.getBytes(StandardCharsets.UTF_8));
            stubBundle.set(new BridgeAdminClient.PulledOrderBundle(
                    ord.orderId, "hochgeladen", "dev-1", payloadJson, manifestJson, manifestSha,
                    List.of(new BridgeAdminClient.ReassembledAttachment("att-1", "photo", "image/jpeg", photoSha, photoBytes)),
                    List.of(new BridgeAdminClient.PulledAuditEvent(UuidV7.nextId(), ord.orderId, "dev-1", Instant.now(),
                            "knoten", "n1", "Z_S", null, "0.42", null))));

            // Pull from bridge -> verifies SHA-256 -> stores in local archive
            wf.pullUploadedOrderFromBridge(ord.orderId, "Max Prüfer");
            assertEquals(OrderStatus.UEBERNOMMEN, repo.findOrder(ord.orderId).orElseThrow().status);
            assertTrue(archive.verify("att-att-1"));
            // the photo keeps its link to the defect from the tablet (embedded in the report)
            var pulledAtt = repo.loadAggregate(ord.orderId).attachments.stream()
                    .filter(x -> "att-1".equals(x.attachmentId)).findFirst().orElseThrow();
            assertEquals("def-tab-1", pulledAtt.defectId);
            assertTrue(pulledAtt.metaJson.contains("Foto zum Mangel"));

            // Fail-Closed PrivacyContributor: blocks deletion while bridge is unreachable OR unpurged
            PruefungPrivacyContributor privacy = new PruefungPrivacyContributor(repo, archive, () -> fakeBridge);
            Contact contact = new Contact();
            contact.setIDS(99);

            bridgeUnreachable.set(true);
            String blockedUnreachable = privacy.deletionBlockedReason(contact);
            assertNotNull(blockedUnreachable);
            assertTrue(blockedUnreachable.contains("Fail-Closed"));
            // the core only asks retentionUntil(): while blocked, the contact must be kept at least until tomorrow
            java.util.Date keepWhileUnreachable = privacy.retentionUntil(contact);
            assertNotNull(keepWhileUnreachable);
            assertTrue(keepWhileUnreachable.after(new java.util.Date()));
            assertThrows(IllegalStateException.class, () -> privacy.onDeleteFinally(contact));

            bridgeUnreachable.set(false);
            String blockedUnpurged = privacy.deletionBlockedReason(contact);
            assertNotNull(blockedUnpurged);
            assertTrue(blockedUnpurged.contains("unbereinigte"));

            // the electrician classifies the defect captured on the tablet in yabs (required by the gate)
            DefectRecord tabletDefect = repo.loadAggregate(ord.orderId).defects.stream()
                    .filter(x -> "def-tab-1".equals(x.defectId)).findFirst().orElseThrow();
            tabletDefect.klasseFinal = "K1";
            repo.saveDefect(tabletDefect);

            // Finalize order -> automatically triggers Remote-Bridge purge!
            InspectionOrder ready = repo.findOrder(ord.orderId).orElseThrow();
            ready.empfohleneFristMonate = 48;
            ready.fristBegruendung = "Standard";
            ready.gesamtergebnis = "Mängel festgestellt";
            ready.gesamtergebnisBestaetigt = true;
            repo.saveOrder(ready);

            FinalizationOutcome out = wf.finalizeOrder(ord.orderId, "Max Prüfer", LocalDate.of(2026, 12, 4));
            assertTrue(out.remoteBridgePurged());
            assertTrue(remoteOrderPurged.get());
            assertEquals(OrderStatus.BRIDGE_BEREINIGT, out.order().status);
            assertTrue(repo.verifyAuditChain());

            // Now remote bridge is purged -> deletionBlockedReason is null (retention still applies via retentionUntil)
            assertNull(privacy.deletionBlockedReason(contact));
            assertNotNull(privacy.retentionUntil(contact));
        }
    }
}
