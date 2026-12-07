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
package org.openyabs.pruefung.ui;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Properties;
import javax.swing.BorderFactory;
import javax.swing.ImageIcon;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.table.DefaultTableModel;
import mpv5.plugin.api.ExtensionContext;
import mpv5.plugin.api.PluginSettings;
import org.openyabs.pruefung.bridge.BridgeAdminClient;
import org.openyabs.pruefung.bridge.BridgeConfig;
import org.openyabs.pruefung.bridge.BridgeConfig.AuthMode;
import org.openyabs.pruefung.bridge.BridgeConfig.BridgeType;
import org.openyabs.pruefung.bridge.EncryptedCredentialStore;
import org.openyabs.pruefung.bridge.EncryptedCredentialStore.BridgeSecrets;
import org.openyabs.pruefung.db.PruefungRepository;
import org.openyabs.pruefung.engine.RulePackageDiff;
import org.openyabs.pruefung.importer.MeasurementImporter;
import org.openyabs.pruefung.importer.VendorCsvImporters;
import org.openyabs.pruefung.model.VisualSurvey;
import org.openyabs.pruefung.model.DomainModels.ProtocolType;
import org.openyabs.pruefung.model.DomainModels.CaptureMode;
import org.openyabs.pruefung.model.DomainModels.InspectionObject;
import org.openyabs.pruefung.model.DomainModels.InspectionOrder;
import org.openyabs.pruefung.model.DomainModels.MeasuringInstrument;
import org.openyabs.pruefung.model.DomainModels.RulePackageRecord;
import org.openyabs.pruefung.model.DomainModels.TabletRecord;
import org.openyabs.pruefung.service.CompletenessGate.GateResult;
import org.openyabs.pruefung.service.InspectionWorkflowService;
import org.openyabs.pruefung.service.InspectionWorkflowService.FinalizationOutcome;
import org.openyabs.pruefung.service.InspectionWorkflowService.RuleImportOutcome;
import org.openyabs.pruefung.service.PruefReportGenerator;
import org.openyabs.pruefung.service.RuleEvaluationService.OrderEvaluationReport;
import org.openyabs.pruefung.service.RuleEvaluationService.RuleEvalItem;

/**
 * Swing workbench and settings UI for the openYabs Prüf-Plugin (M3.3).
 * Runs all Remote-Bridge operations off the Swing EDT via {@code ctx.background}.
 */
public final class PruefungWorkbenchUi {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String OUT_OF_SCOPE_NOTICE =
            "Abgrenzung: Prüfungen nach Klausel SK 3602 / VdS 2871, ortsveränderliche Betriebsmittel "
            + "(VDE 0701/0702), Raumgruppe 2, ausgewiesene Ex-Bereiche und IT-Systeme werden nicht abgebildet.";

    interface UiPrompts {
        void showMessage(java.awt.Component parent, Object message, String title, int messageType);

        int showConfirm(java.awt.Component parent, Object message, String title, int optionType, int messageType);

        String showInput(java.awt.Component parent, String message);

        int showOption(java.awt.Component parent, Object message, String title, Object[] options, Object initialValue);

        java.io.File chooseOpenFile(java.awt.Component parent);

        UiPrompts SWING_DEFAULT = new UiPrompts() {
            @Override
            public void showMessage(java.awt.Component parent, Object message, String title, int messageType) {
                JOptionPane.showMessageDialog(parent, message, title, messageType);
            }

            @Override
            public int showConfirm(java.awt.Component parent, Object message, String title, int optionType, int messageType) {
                return JOptionPane.showConfirmDialog(parent, message, title, optionType, messageType);
            }

            @Override
            public String showInput(java.awt.Component parent, String message) {
                return JOptionPane.showInputDialog(parent, message);
            }

            @Override
            public int showOption(java.awt.Component parent, Object message, String title, Object[] options, Object initialValue) {
                return JOptionPane.showOptionDialog(parent, message, title,
                        JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE, null, options, initialValue);
            }

            @Override
            public java.io.File chooseOpenFile(java.awt.Component parent) {
                JFileChooser fc = new JFileChooser();
                return fc.showOpenDialog(parent) == JFileChooser.APPROVE_OPTION ? fc.getSelectedFile() : null;
            }
        };
    }

    private final ExtensionContext ctx;
    private final PruefungRepository repo;
    private final InspectionWorkflowService workflow;
    private final EncryptedCredentialStore credentialStore;
    private final UiPrompts prompts;
    private BridgeConfig bridgeConfig;

    private JLabel bridgeStatusLabel;
    private JLabel draftBannerLabel;

    public PruefungWorkbenchUi(ExtensionContext ctx, PruefungRepository repo,
            InspectionWorkflowService workflow, BridgeConfig bridgeConfig,
            EncryptedCredentialStore credentialStore) {
        this(ctx, repo, workflow, bridgeConfig, credentialStore, UiPrompts.SWING_DEFAULT);
    }

    PruefungWorkbenchUi(ExtensionContext ctx, PruefungRepository repo,
            InspectionWorkflowService workflow, BridgeConfig bridgeConfig,
            EncryptedCredentialStore credentialStore, UiPrompts prompts) {
        this.ctx = ctx;
        this.repo = repo;
        this.workflow = workflow;
        this.bridgeConfig = bridgeConfig;
        this.credentialStore = credentialStore;
        this.prompts = prompts == null ? UiPrompts.SWING_DEFAULT : prompts;
    }

    public JComponent createMainWorkbench() {
        JPanel root = new JPanel(new BorderLayout(8, 8));
        root.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));

        // Top status header (offline-tolerant Bridge status + draft warning + SK 3602 / Out-of-Scope notice)
        JPanel header = new JPanel(new BorderLayout(4, 4));
        JPanel statusRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 2));
        bridgeStatusLabel = new JLabel("Bridge-Status: wird geprüft …");
        bridgeStatusLabel.setFont(bridgeStatusLabel.getFont().deriveFont(Font.BOLD));
        JButton reconnectBtn = new JButton("Bridge neu verbinden");
        reconnectBtn.addActionListener(e -> refreshBridgeStatusAsync());
        statusRow.add(bridgeStatusLabel);
        statusRow.add(reconnectBtn);
        header.add(statusRow, BorderLayout.NORTH);

        draftBannerLabel = new JLabel("");
        draftBannerLabel.setOpaque(true);
        draftBannerLabel.setBackground(new Color(0xFC, 0xE8, 0xE6));
        draftBannerLabel.setForeground(new Color(0xB3, 0x26, 0x1E));
        draftBannerLabel.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        draftBannerLabel.setVisible(false);
        header.add(draftBannerLabel, BorderLayout.CENTER);

        JLabel scopeNote = new JLabel(OUT_OF_SCOPE_NOTICE);
        scopeNote.setForeground(new Color(0x55, 0x55, 0x55));
        scopeNote.setFont(scopeNote.getFont().deriveFont(11f));
        header.add(scopeNote, BorderLayout.SOUTH);

        root.add(header, BorderLayout.NORTH);

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Aufträge & Bewertung", createOrdersTab());
        tabs.addTab("Regelpakete (1.2)", createRulePackagesTab());
        tabs.addTab("Objekte & Messmittel", createObjectsAndInstrumentsTab());
        tabs.addTab("Bridge & Tablets", createBridgeAndTabletsTab());
        root.add(tabs, BorderLayout.CENTER);

        refreshBridgeStatusAsync();
        refreshDraftBanner();
        return root;
    }

    public JComponent createSetupPage() {
        return createBridgeAndTabletsTab();
    }

    private void refreshBridgeStatusAsync() {
        if (bridgeStatusLabel != null) {
            bridgeStatusLabel.setText("Bridge-Status: prüfe Verbindung …");
        }
        ctx.background(() -> {
            BridgeAdminClient client = workflow.bridgeClient();
            return client == null
                    ? new BridgeAdminClient.ConnectionStatus(false, "Bridge deaktiviert (lokaler Modus)")
                    : client.testConnection();
        }, st -> {
            if (bridgeStatusLabel != null) {
                bridgeStatusLabel.setText("Bridge: " + st.message());
                bridgeStatusLabel.setForeground(st.online() ? new Color(0x1B, 0x6E, 0x2D) : new Color(0x9A, 0x4D, 0x00));
            }
        });
    }

    private void refreshDraftBanner() {
        try {
            var active = repo.findActiveReleasedRulePackage();
            if (active.isEmpty()) {
                draftBannerLabel.setText(PruefReportGenerator.DRAFT_WATERMARK
                        + " – Noch kein freigegebenes Regelpaket aktiv (Finalisierung gesperrt).");
                draftBannerLabel.setVisible(true);
            } else {
                draftBannerLabel.setVisible(false);
            }
        } catch (Exception ignored) {
        }
    }

    // ---------------------------------------------------------------- Tab 1: Orders & Evaluation Workbench

    private JComponent createOrdersTab() {
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        DefaultTableModel orderModel = new DefaultTableModel(
                new Object[]{"Order-ID", "Protokoll-Nr.", "Typ", "v", "Modus", "Status", "Ergebnis", "Frist (Mon.)"}, 0) {
            @Override
            public boolean isCellEditable(int row, int col) {
                return false;
            }
        };
        JTable orderTable = new JTable(orderModel);
        orderTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JTextArea detailArea = new JTextArea();
        detailArea.setEditable(false);
        detailArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));

        Runnable reloadOrders = () -> {
            orderModel.setRowCount(0);
            try {
                for (InspectionOrder o : repo.listOrders()) {
                    orderModel.addRow(new Object[]{
                        o.orderId, o.protokollnummer == null ? "–" : o.protokollnummer,
                        o.protokollTyp.dbValue, o.versionNr, o.erfassungsmodus.dbValue,
                        o.status.dbValue, o.gesamtergebnis == null ? "–" : o.gesamtergebnis,
                        o.empfohleneFristMonate == null ? "–" : o.empfohleneFristMonate
                    });
                }
            } catch (Exception ex) {
                detailArea.setText("Fehler beim Laden: " + ex.getMessage());
            }
        };

        orderTable.getSelectionModel().addListSelectionListener(e -> {
            if (e.getValueIsAdjusting() || orderTable.getSelectedRow() < 0) {
                return;
            }
            String orderId = String.valueOf(orderModel.getValueAt(orderTable.getSelectedRow(), 0));
            showOrderBreakdown(orderId, detailArea);
        });

        JPanel toolbar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        JButton newLocalBtn = new JButton("Neu (Lokal ohne Bridge)");
        JButton newBridgeBtn = new JButton("Neu (Tablet-Bridge)");
        JButton surveyBtn = new JButton("Neu: " + VisualSurvey.TITEL_BESTANDSAUFNAHME + " (ohne Messung)");
        surveyBtn.setToolTipText(VisualSurvey.HINWEIS);
        JButton purchaseBtn = new JButton("Neu: " + VisualSurvey.TITEL_KAUFBERATUNG + " (ohne Messung)");
        purchaseBtn.setToolTipText(VisualSurvey.HINWEIS);
        JButton followUpBtn = new JButton("Folgeprüfung");
        JButton pushOrderBtn = new JButton("Auf Bridge bereitstellen");
        JButton pullBtn = new JButton("Von Bridge holen (SHA-256)");
        JButton csvBtn = new JButton("Messgeräte-CSV importieren");
        JButton greenBtn = new JButton("Alle grünen bestätigen");
        JButton gateBtn = new JButton("Gate prüfen");
        JButton finalizeBtn = new JButton("Finalisieren (PDF/A-3b + Purge)");
        JButton v2Btn = new JButton("Korrektur v2");
        JButton reinspBtn = new JButton("Nachprüfungsprotokoll");

        newLocalBtn.addActionListener(e -> createOrderInteractive(CaptureMode.LOKAL_DIREKT, reloadOrders));
        newBridgeBtn.addActionListener(e -> createOrderInteractive(CaptureMode.TABLET_BRIDGE, reloadOrders));
        surveyBtn.addActionListener(e -> createReportWithoutMeasurementsInteractive(ProtocolType.BESTANDSAUFNAHME, reloadOrders));
        purchaseBtn.addActionListener(e -> createReportWithoutMeasurementsInteractive(ProtocolType.KAUFBERATUNG, reloadOrders));
        followUpBtn.addActionListener(e -> withSelectedOrder(orderTable, orderModel, orderId -> {
            try {
                InspectionOrder fu = workflow.createFollowUpOrder(orderId, null, CaptureMode.TABLET_BRIDGE, currentActor());
                ctx.notify("Folgeprüfung angelegt: " + fu.orderId);
                reloadOrders.run();
            } catch (Exception ex) {
                showError(ex);
            }
        }));
        pushOrderBtn.addActionListener(e -> withSelectedOrder(orderTable, orderModel, orderId -> {
            String device = prompts.showInput(panel,
                    "Geräte-ID des Tablets (leer = jedes eingerichtete Tablet):");
            if (device == null) {
                return;
            }
            ctx.background(() -> {
                try {
                    InspectionOrder o = workflow.publishOrderToBridge(orderId, device, currentActor());
                    return "Auftrag bereitgestellt (" + o.protokollTyp.dbValue + ").";
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            }, msg -> {
                ctx.notify(msg);
                reloadOrders.run();
            });
        }));
        pullBtn.addActionListener(e -> withSelectedOrder(orderTable, orderModel, orderId ->
                ctx.background(() -> {
                    try {
                        workflow.pullUploadedOrderFromBridge(orderId, currentActor());
                        return "Übernahme + SHA-256-Prüfung erfolgreich.";
                    } catch (Exception ex) {
                        throw new RuntimeException(ex);
                    }
                }, msg -> {
                    ctx.notify(msg);
                    reloadOrders.run();
                    showOrderBreakdown(orderId, detailArea);
                })));
        csvBtn.addActionListener(e -> withSelectedOrder(orderTable, orderModel, orderId -> {
            java.io.File selectedFile = prompts.chooseOpenFile(panel);
            if (selectedFile != null) {
                try {
                    String csv = Files.readString(selectedFile.toPath(), StandardCharsets.UTF_8);
                    MeasurementImporter imp = VendorCsvImporters.detect(csv);
                    if (imp == null) {
                        prompts.showMessage(panel, "CSV-Format nicht erkannt (unterstützt: Benning, Gossen Metrawatt, Fluke).",
                                "Hinweis", JOptionPane.INFORMATION_MESSAGE);
                        return;
                    }
                    var rows = imp.parseCsv(csv);
                    int applied = VendorCsvImporters.applyToOrder(repo, orderId, rows, imp.vendorName(), currentActor());
                    ctx.notify(imp.vendorName() + ": " + applied + " von " + rows.size() + " Stromkreisen übernommen.");
                    showOrderBreakdown(orderId, detailArea);
                } catch (Exception ex) {
                    showError(ex);
                }
            }
        }));
        greenBtn.addActionListener(e -> withSelectedOrder(orderTable, orderModel, orderId -> {
            try {
                int n = workflow.batchConfirmGreenCircuits(orderId, currentActor());
                ctx.notify(n + " rechnerisch unauffällige (grüne) Stromkreise gesammelt bestätigt.");
                showOrderBreakdown(orderId, detailArea);
            } catch (Exception ex) {
                showError(ex);
            }
        }));
        gateBtn.addActionListener(e -> withSelectedOrder(orderTable, orderModel, orderId -> {
            try {
                GateResult g = workflow.checkCompletenessGate(orderId, LocalDate.now());
                String msg = g.passed
                        ? "Vollständigkeits-Gate bestanden – Finalisierung möglich."
                        : "Finalisierung gesperrt:\n- " + String.join("\n- ", g.blockers);
                prompts.showMessage(panel, msg, "Vollständigkeits-Gate",
                        g.passed ? JOptionPane.INFORMATION_MESSAGE : JOptionPane.WARNING_MESSAGE);
            } catch (Exception ex) {
                showError(ex);
            }
        }));
        finalizeBtn.addActionListener(e -> withSelectedOrder(orderTable, orderModel, orderId ->
                ctx.background(() -> {
                    try {
                        return workflow.finalizeOrder(orderId, currentActor(), LocalDate.now());
                    } catch (Exception ex) {
                        throw new RuntimeException(ex);
                    }
                }, (FinalizationOutcome res) -> {
                    ctx.notify("Finalisiert: " + res.order().protokollnummer
                            + (res.remoteBridgePurged() ? " (Remote-Bridge bereinigt)" : " (lokal archiviert)"));
                    reloadOrders.run();
                    showOrderBreakdown(orderId, detailArea);
                })));
        v2Btn.addActionListener(e -> withSelectedOrder(orderTable, orderModel, orderId -> {
            String reason = prompts.showInput(panel, "Begründung für neue Version (Pflicht):");
            if (reason != null && !reason.trim().isEmpty()) {
                try {
                    workflow.createCorrectionVersion(orderId, reason, currentActor());
                    reloadOrders.run();
                } catch (Exception ex) {
                    showError(ex);
                }
            }
        }));
        reinspBtn.addActionListener(e -> withSelectedOrder(orderTable, orderModel, orderId -> {
            try {
                workflow.createReinspectionProtocol(orderId, currentActor());
                reloadOrders.run();
            } catch (Exception ex) {
                showError(ex);
            }
        }));

        for (JButton b : new JButton[]{newLocalBtn, newBridgeBtn, surveyBtn, purchaseBtn, followUpBtn, pushOrderBtn, pullBtn, csvBtn, greenBtn, gateBtn, finalizeBtn, v2Btn, reinspBtn}) {
            toolbar.add(b);
        }
        panel.add(toolbar, BorderLayout.NORTH);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(orderTable), new JScrollPane(detailArea));
        split.setResizeWeight(0.45);
        panel.add(split, BorderLayout.CENTER);
        reloadOrders.run();
        return panel;
    }

    private void showOrderBreakdown(String orderId, JTextArea area) {
        try {
            OrderEvaluationReport eval = workflow.evaluateOrder(orderId);
            StringBuilder sb = new StringBuilder();
            sb.append("=== Rechnerische Bewertungsvorschläge (verbindlich nach Prüfer-Bestätigung) ===\n");
            for (RuleEvalItem it : eval.items) {
                sb.append(String.format("[%s] %s | %s (%s) -> %s",
                        it.outcome, it.nodeLabel, it.ruleTitle, it.ebene, it.formulaDisplay == null ? "" : it.formulaDisplay));
                if (it.suggestedDefectClass != null) {
                    sb.append(" | Mangel-Vorschlag: ").append(it.suggestedDefectClass);
                }
                sb.append('\n');
                for (String step : it.calculationTrace) {
                    sb.append("    • ").append(step).append('\n');
                }
                if (it.fundstelle != null && !it.fundstelle.isEmpty()) {
                    sb.append("    Fundstelle: ").append(it.fundstelle).append('\n');
                }
            }
            if (eval.intervalRecommendation != null) {
                sb.append("\n=== Empfohlene Prüffrist ===\n");
                sb.append("Status: ").append(eval.intervalRecommendation.status)
                        .append(" | Vorschlag: ").append(eval.intervalRecommendation.recommendedMonths).append(" Monate\n");
            }
            var audits = repo.listAuditForOrder(orderId);
            sb.append("\n=== Audit-Protokoll (").append(audits.size()).append(" Einträge) ===\n");
            for (var a : audits) {
                sb.append(String.format("#%d [%s] %s | %s %s.%s | %s\n",
                        a.chainSeq, a.source, a.actor, a.action, a.entityType,
                        a.fieldName == null ? "" : a.fieldName, a.reason == null ? "" : a.reason));
            }
            area.setText(sb.toString());
            area.setCaretPosition(0);
        } catch (Exception ex) {
            area.setText("Fehler bei Auswertung: " + ex.getMessage());
        }
    }

    /**
     * Creates a visual survey or technical purchase consultation after the user confirmed the
     * notice that no measurements are made and the report is no inspection according to
     * DIN VDE 0105-100. A released rule package is used for its checklists if there is one.
     */
    private void createReportWithoutMeasurementsInteractive(ProtocolType type, Runnable onDone) {
        try {
            List<InspectionObject> objs = repo.listObjects();
            if (objs.isEmpty()) {
                prompts.showMessage(null, "Bitte zuerst mindestens ein Objekt anlegen.",
                        "Hinweis", JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            int ok = prompts.showConfirm(null,
                    "<html><body style='width:420px'><b>" + VisualSurvey.titel(type) + "</b><br><br>"
                    + VisualSurvey.HINWEIS + "<br><br>Diesen Hinweis enthält der Bericht auf dem Deckblatt und "
                    + "auf jeder Seite. " + VisualSurvey.titel(type) + " anlegen?</body></html>",
                    VisualSurvey.titel(type), JOptionPane.OK_CANCEL_OPTION, JOptionPane.WARNING_MESSAGE);
            if (ok != JOptionPane.OK_OPTION) {
                return;
            }
            Object[] modes = {"Tablet (Bridge)", "Direkt lokal"};
            int m = prompts.showOption(null, "Wo wird die Besichtigung erfasst?", VisualSurvey.titel(type),
                    modes, modes[0]);
            if (m < 0) {
                return;
            }
            CaptureMode mode = m == 0 ? CaptureMode.TABLET_BRIDGE : CaptureMode.LOKAL_DIREKT;
            InspectionObject obj = objs.get(0);
            String paketUuid = repo.findActiveReleasedRulePackage().map(rp -> rp.paketUuid).orElse(null);
            workflow.createReportWithoutMeasurements(type, obj.objektId, paketUuid, mode, currentActor());
            onDone.run();
        } catch (Exception ex) {
            showError(ex);
        }
    }

    private void createOrderInteractive(CaptureMode mode, Runnable onDone) {
        try {
            List<InspectionObject> objs = repo.listObjects();
            List<RulePackageRecord> rps = repo.listRulePackages();
            if (objs.isEmpty() || rps.isEmpty()) {
                prompts.showMessage(null, "Bitte zuerst mindestens ein Objekt und ein Regelpaket anlegen/importieren.",
                        "Hinweis", JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            InspectionObject obj = objs.get(0);
            RulePackageRecord rp = repo.findActiveReleasedRulePackage().orElse(rps.get(0));
            JsonNode root = MAPPER.readTree(rp.canonicalJson);
            String rrId = root.path("rechtsrahmen").size() > 0
                    ? root.path("rechtsrahmen").get(0).path("id").asText("rr-gewerblich")
                    : "rr-gewerblich";
            workflow.createOrder(obj.objektId, rp.paketUuid, rrId, mode, currentActor());
            onDone.run();
        } catch (Exception ex) {
            showError(ex);
        }
    }

    // ---------------------------------------------------------------- Tab 2: Rule Packages (Format 1.2)

    private JComponent createRulePackagesTab() {
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        DefaultTableModel rpModel = new DefaultTableModel(
                new Object[]{"UUID", "Paket-ID", "Version", "Status", "Unverifiziert", "SHA-256 (JCS)"}, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
        JTable rpTable = new JTable(rpModel);
        DefaultTableModel entryModel = new DefaultTableModel(
                new Object[]{"Abschnitt", "ID", "Quelle", "Fundstelle", "Verifiziert", "Geprüft von"}, 0) {
            @Override
            public boolean isCellEditable(int r, int c) {
                return false;
            }
        };
        JTable entryTable = new JTable(entryModel);
        JCheckBox onlyUnverifiedCb = new JCheckBox("Nur offene / unverifizierte Nachweise anzeigen");

        Runnable reloadEntries = () -> {
            entryModel.setRowCount(0);
            int row = rpTable.getSelectedRow();
            if (row < 0) {
                return;
            }
            String uuid = String.valueOf(rpModel.getValueAt(row, 0));
            try {
                RulePackageRecord rec = repo.findRulePackage(uuid).orElse(null);
                if (rec == null) {
                    return;
                }
                JsonNode root = MAPPER.readTree(rec.canonicalJson);
                for (String sec : new String[]{"begriffe", "parameter", "tabellen", "formeln", "pruefregeln",
                    "plausibilitaet", "mangelschemata", "rechtsrahmen", "textbausteine"}) {
                    for (JsonNode item : root.path(sec)) {
                        JsonNode n = item.path("nachweis");
                        boolean ver = n.path("verified").asBoolean(false);
                        if (onlyUnverifiedCb.isSelected() && ver) {
                            continue;
                        }
                        entryModel.addRow(new Object[]{sec, item.path("id").asText(),
                            n.path("quelleId").asText(), n.path("fundstelle").asText(),
                            ver ? "Ja" : "OFFEN", n.path("verifiedBy").asText("–")});
                    }
                }
            } catch (Exception ignored) {
            }
        };

        Runnable reloadRps = () -> {
            rpModel.setRowCount(0);
            try {
                for (RulePackageRecord r : repo.listRulePackages()) {
                    rpModel.addRow(new Object[]{r.paketUuid, r.paketId, r.rulesVersion, r.status, r.unverifiedCount, r.sha256});
                }
            } catch (Exception ignored) {
            }
            refreshDraftBanner();
        };

        rpTable.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                reloadEntries.run();
            }
        });
        onlyUnverifiedCb.addActionListener(e -> reloadEntries.run());

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        JButton importBtn = new JButton("Regelpaket JSON importieren");
        JButton batchVerifyOwnBtn = new JButton("Stapel-Verifizierung (Eigene Festlegung)");
        JButton releaseBtn = new JButton("Freigeben");
        JButton pushBtn = new JButton("Auf Bridge veröffentlichen");

        importBtn.addActionListener(e -> {
            java.io.File selectedFile = prompts.chooseOpenFile(panel);
            if (selectedFile != null) {
                try {
                    String json = Files.readString(selectedFile.toPath(), StandardCharsets.UTF_8);
                    RuleImportOutcome out = workflow.importRulePackage(json, currentActor());
                    StringBuilder summary = new StringBuilder();
                    summary.append("Import erfolgreich: ").append(out.record().paketId)
                            .append(" v").append(out.record().rulesVersion).append('\n')
                            .append("SHA-256 (RFC 8785 JCS): ").append(out.record().sha256).append('\n')
                            .append("Unverifizierte Nachweise: ").append(out.record().unverifiedCount).append('\n')
                            .append("Änderungen zur aktiven Version: ").append(out.diffToActive().size());
                    for (int i = 0; i < Math.min(10, out.diffToActive().size()); i++) {
                        RulePackageDiff.DiffEntry d = out.diffToActive().get(i);
                        summary.append("\n  - ").append(d.kind()).append(' ').append(d.section()).append('/').append(d.id());
                    }
                    prompts.showMessage(panel, summary.toString(), "Regelpaket importiert", JOptionPane.INFORMATION_MESSAGE);
                    reloadRps.run();
                } catch (Exception ex) {
                    showError(ex);
                }
            }
        });
        batchVerifyOwnBtn.addActionListener(e -> {
            int row = rpTable.getSelectedRow();
            if (row < 0) {
                return;
            }
            String uuid = String.valueOf(rpModel.getValueAt(row, 0));
            String newVer = prompts.showInput(panel, "Neue rulesVersion für verifizierte Version (z. B. 2027.2):");
            if (newVer != null && !newVer.trim().isEmpty()) {
                try {
                    workflow.batchVerifyAsNewVersion(uuid, newVer.trim(), null, null, null, null, currentActor(), LocalDate.now());
                    reloadRps.run();
                } catch (Exception ex) {
                    showError(ex);
                }
            }
        });
        releaseBtn.addActionListener(e -> {
            int row = rpTable.getSelectedRow();
            if (row < 0) {
                return;
            }
            String uuid = String.valueOf(rpModel.getValueAt(row, 0));
            try {
                workflow.releaseRulePackage(uuid, currentActor());
                ctx.notify("Regelpaket freigegeben.");
                reloadRps.run();
            } catch (Exception ex) {
                showError(ex);
            }
        });
        pushBtn.addActionListener(e -> {
            int row = rpTable.getSelectedRow();
            if (row < 0) {
                return;
            }
            String uuid = String.valueOf(rpModel.getValueAt(row, 0));
            ctx.background(() -> {
                try {
                    RulePackageRecord r = repo.findRulePackage(uuid).orElseThrow();
                    BridgeAdminClient client = workflow.bridgeClient();
                    if (client == null) {
                        throw new IllegalStateException("Keine Bridge konfiguriert");
                    }
                    client.publishRulePackage(r.paketUuid, r.paketId, r.rulesVersion, r.katalogVersion,
                            r.sha256, !"freigegeben".equals(r.status), r.canonicalJson);
                    return "Regelpaket auf Remote-Bridge veröffentlicht.";
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            }, ctx::notify);
        });

        bar.add(importBtn);
        bar.add(batchVerifyOwnBtn);
        bar.add(releaseBtn);
        bar.add(pushBtn);
        bar.add(onlyUnverifiedCb);

        panel.add(bar, BorderLayout.NORTH);
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(rpTable), new JScrollPane(entryTable));
        split.setResizeWeight(0.35);
        panel.add(split, BorderLayout.CENTER);
        reloadRps.run();
        return panel;
    }

    // ---------------------------------------------------------------- Tab 3: Objects & Instruments

    private JComponent createObjectsAndInstrumentsTab() {
        JPanel panel = new JPanel(new BorderLayout(6, 6));
        DefaultTableModel objModel = new DefaultTableModel(
                new Object[]{"Objekt-ID", "Bezeichnung", "Standort", "Ansprechpartner", "Netzsystem", "Errichtungsjahr"}, 0);
        DefaultTableModel instModel = new DefaultTableModel(
                new Object[]{"Gerät-ID", "Bezeichnung", "Hersteller/Typ", "Seriennummer", "Kalibrierung bis", "Aktiv"}, 0);
        JTable objTable = new JTable(objModel);
        JTable instTable = new JTable(instModel);

        Runnable reload = () -> {
            objModel.setRowCount(0);
            instModel.setRowCount(0);
            try {
                for (InspectionObject o : repo.listObjects()) {
                    objModel.addRow(new Object[]{o.objektId, o.bezeichnung,
                        (o.standortStrasse == null ? "" : o.standortStrasse) + " " + (o.standortOrt == null ? "" : o.standortOrt),
                        o.ansprechpartnerName, o.netzsystem,
                        o.errichtungsjahr == null ? "–" : o.errichtungsjahr + (o.errichtungsjahrGeschaetzt ? " (gesch.)" : "")});
                }
                for (MeasuringInstrument i : repo.listInstruments(false)) {
                    instModel.addRow(new Object[]{i.instrumentId, i.label,
                        (i.manufacturer == null ? "" : i.manufacturer) + " " + (i.model == null ? "" : i.model),
                        i.serialNumber, i.calibrationValidUntil, i.active ? "Ja" : "Nein"});
                }
            } catch (Exception ignored) {
            }
        };

        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        JButton addObjBtn = new JButton("Prüfobjekt anlegen");
        JButton addInstBtn = new JButton("Messmittel anlegen");
        addObjBtn.addActionListener(e -> {
            String name = prompts.showInput(panel, "Bezeichnung des Prüfobjekts:");
            if (name != null && !name.trim().isEmpty()) {
                try {
                    InspectionObject o = new InspectionObject();
                    o.yabsContactId = 1;
                    o.bezeichnung = name.trim();
                    o.netzsystem = "TN-C-S";
                    repo.saveObject(o);
                    reload.run();
                } catch (Exception ex) {
                    showError(ex);
                }
            }
        });
        addInstBtn.addActionListener(e -> {
            String label = prompts.showInput(panel, "Bezeichnung des Messmittels (z. B. PROFITEST MXTRA):");
            if (label != null && !label.trim().isEmpty()) {
                try {
                    MeasuringInstrument i = new MeasuringInstrument();
                    i.label = label.trim();
                    i.calibrationValidUntil = LocalDate.now().plusYears(1);
                    i.active = true;
                    repo.saveInstrument(i);
                    reload.run();
                } catch (Exception ex) {
                    showError(ex);
                }
            }
        });
        bar.add(addObjBtn);
        bar.add(addInstBtn);
        panel.add(bar, BorderLayout.NORTH);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, new JScrollPane(objTable), new JScrollPane(instTable));
        split.setResizeWeight(0.5);
        panel.add(split, BorderLayout.CENTER);
        reload.run();
        return panel;
    }

    // ---------------------------------------------------------------- Tab 4: Bridge & Tablets (QR Onboarding)

    private JComponent createBridgeAndTabletsTab() {
        JPanel panel = new JPanel(new BorderLayout(8, 8));
        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(BorderFactory.createTitledBorder("Remote-SQL-Brücke (flüchtiger Transport – Büro-LAN oder VPS + WireGuard)"));
        GridBagConstraints gc = new GridBagConstraints();
        gc.insets = new Insets(3, 5, 3, 5);
        gc.fill = GridBagConstraints.HORIZONTAL;

        JCheckBox enabledCb = new JCheckBox("Remote-Bridge aktivieren", bridgeConfig.enabled);
        JComboBox<BridgeType> typeCb = new JComboBox<BridgeType>(BridgeType.values());
        typeCb.setSelectedItem(bridgeConfig.bridgeType);
        JComboBox<AuthMode> modeCb = new JComboBox<AuthMode>(AuthMode.values());
        modeCb.setSelectedItem(bridgeConfig.authMode);
        JTextField hostTf = new JTextField(bridgeConfig.host, 24);
        JTextField portTf = new JTextField(String.valueOf(bridgeConfig.port), 6);
        JTextField dbTf = new JTextField(bridgeConfig.database, 18);
        JTextField adminTf = new JTextField(bridgeConfig.adminUser, 18);
        JTextField tabletUserTf = new JTextField(bridgeConfig.tabletTransportUser, 18);
        JTextField caPathTf = new JTextField(bridgeConfig.caCertPath, 24);
        JCheckBox earlyPurgeCb = new JCheckBox("Remote-Daten bereits nach lokaler Übernahme (statt erst bei Finalisierung) löschen",
                bridgeConfig.purgeImmediatelyAfterAccept);

        int row = 0;
        addFormRow(form, gc, row++, "Aktiv:", enabledCb);
        addFormRow(form, gc, row++, "Datenbanktyp (TLS verify-full / VERIFY_IDENTITY):", typeCb);
        addFormRow(form, gc, row++, "Isolationsmodus (Modus 1 / Modus 2):", modeCb);
        addFormRow(form, gc, row++, "Host:", hostTf);
        addFormRow(form, gc, row++, "Port:", portTf);
        addFormRow(form, gc, row++, "Datenbank:", dbTf);
        addFormRow(form, gc, row++, "Admin-Benutzer:", adminTf);
        addFormRow(form, gc, row++, "Tablet-Transport-Benutzer (Modus 2):", tabletUserTf);
        addFormRow(form, gc, row++, "Server-CA-Zertifikat (.pem/.crt):", caPathTf);
        addFormRow(form, gc, row++, "Bereinigung:", earlyPurgeCb);

        JPanel btns = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 4));
        JButton saveCfgBtn = new JButton("Konfiguration speichern (ohne Passwörter)");
        JButton credsBtn = new JButton("Passwörter verschlüsselt speichern / entsperren");
        JButton testBtn = new JButton("Verbindung testen");
        JButton qrBtn = new JButton("Neues Tablet + QR-Code erzeugen");
        JButton revokeBtn = new JButton("Ausgewähltes Tablet sperren");

        DefaultTableModel tabModel = new DefaultTableModel(
                new Object[]{"Device-ID", "Name", "Modus", "Status", "Ablauf Setup", "Gesperrt"}, 0);
        JTable tabTable = new JTable(tabModel);
        Runnable reloadTablets = () -> {
            tabModel.setRowCount(0);
            try {
                for (TabletRecord t : repo.listTablets()) {
                    tabModel.addRow(new Object[]{t.deviceId, t.label, t.authMode, t.status, t.setupExpiresAt, t.revokedAt});
                }
            } catch (Exception ignored) {
            }
        };

        saveCfgBtn.addActionListener(e -> {
            bridgeConfig.enabled = enabledCb.isSelected();
            bridgeConfig.bridgeType = (BridgeType) typeCb.getSelectedItem();
            bridgeConfig.authMode = (AuthMode) modeCb.getSelectedItem();
            bridgeConfig.host = hostTf.getText().trim();
            try {
                bridgeConfig.port = Integer.parseInt(portTf.getText().trim());
            } catch (NumberFormatException ignored) {
            }
            bridgeConfig.database = dbTf.getText().trim();
            bridgeConfig.adminUser = adminTf.getText().trim();
            bridgeConfig.tabletTransportUser = tabletUserTf.getText().trim();
            bridgeConfig.caCertPath = caPathTf.getText().trim();
            bridgeConfig.purgeImmediatelyAfterAccept = earlyPurgeCb.isSelected();
            saveBridgeNonSecretSettings(ctx.settings(), bridgeConfig);
            workflow.setBridgeClient(new BridgeAdminClient(bridgeConfig, credentialStore));
            ctx.notify("Bridge-Konfiguration gespeichert.");
            refreshBridgeStatusAsync();
        });

        credsBtn.addActionListener(e -> {
            JPasswordField adminPw = new JPasswordField(20);
            JPasswordField tabPw = new JPasswordField(20);
            JPasswordField masterPw = new JPasswordField(20);
            JPanel p = new JPanel(new GridBagLayout());
            GridBagConstraints c2 = new GridBagConstraints();
            c2.insets = new Insets(2, 4, 2, 4);
            c2.fill = GridBagConstraints.HORIZONTAL;
            addFormRow(p, c2, 0, "Bridge-Admin-Passwort:", adminPw);
            addFormRow(p, c2, 1, "Tablet-Transport-Passwort (Modus 2):", tabPw);
            addFormRow(p, c2, 2, "Masterpasswort (leer = nur für diese Sitzung im RAM):", masterPw);
            if (prompts.showConfirm(panel, p, "Geschützte Bridge-Zugangsdaten",
                    JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) == JOptionPane.OK_OPTION) {
                try {
                    BridgeSecrets sec = new BridgeSecrets(new String(adminPw.getPassword()), new String(tabPw.getPassword()));
                    char[] mp = masterPw.getPassword();
                    if (mp.length == 0) {
                        credentialStore.setSessionOnly(sec);
                        ctx.notify("Bridge-Zugangsdaten nur im Arbeitsspeicher für diese Sitzung aktiv.");
                    } else {
                        credentialStore.saveEncrypted(sec, mp);
                        ctx.notify("Bridge-Zugangsdaten AES-256-GCM verschlüsselt gespeichert.");
                    }
                    refreshBridgeStatusAsync();
                } catch (Exception ex) {
                    showError(ex);
                }
            }
        });

        testBtn.addActionListener(e -> refreshBridgeStatusAsync());

        qrBtn.addActionListener(e -> {
            String label = prompts.showInput(panel, "Bezeichnung des Tablets (z. B. Tablet Baustelle 1):");
            if (label == null || label.trim().isEmpty()) {
                return;
            }
            ctx.background(() -> {
                try {
                    BridgeAdminClient client = workflow.bridgeClient();
                    if (client == null) {
                        throw new IllegalStateException("Bridge nicht konfiguriert");
                    }
                    var prov = client.provisionTablet(label.trim(), Duration.ofMinutes(15));
                    TabletRecord tr = new TabletRecord();
                    tr.deviceId = prov.deviceId();
                    tr.label = prov.label();
                    tr.authMode = prov.authMode().wireName;
                    tr.dbLogin = prov.dbLogin();
                    tr.status = "setup_offen";
                    tr.setupExpiresAt = prov.setupExpiresAt();
                    repo.saveTablet(tr);
                    return prov;
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            }, prov -> {
                reloadTablets.run();
                try {
                    BufferedImage qrImg = prov.qrPayload().renderQrImage(280);
                    JLabel imgLabel = new JLabel(new ImageIcon(qrImg));
                    prompts.showMessage(panel, imgLabel,
                            "Einmal-QR-Code (gültig 15 Min.) – " + prov.label(), JOptionPane.PLAIN_MESSAGE);
                } catch (Exception ex) {
                    showError(ex);
                }
            });
        });

        revokeBtn.addActionListener(e -> {
            int r = tabTable.getSelectedRow();
            if (r < 0) {
                return;
            }
            String deviceId = String.valueOf(tabModel.getValueAt(r, 0));
            ctx.background(() -> {
                try {
                    if (workflow.bridgeClient() != null) {
                        workflow.bridgeClient().revokeTablet(deviceId);
                    }
                    return "Tablet gesperrt: " + deviceId;
                } catch (Exception ex) {
                    throw new RuntimeException(ex);
                }
            }, msg -> {
                ctx.notify(msg);
                reloadTablets.run();
            });
        });

        btns.add(saveCfgBtn);
        btns.add(credsBtn);
        btns.add(testBtn);
        btns.add(qrBtn);
        btns.add(revokeBtn);

        JPanel top = new JPanel(new BorderLayout(4, 4));
        top.add(form, BorderLayout.CENTER);
        top.add(btns, BorderLayout.SOUTH);

        panel.add(top, BorderLayout.NORTH);
        panel.add(new JScrollPane(tabTable), BorderLayout.CENTER);
        reloadTablets.run();
        return panel;
    }

    private static void addFormRow(JPanel panel, GridBagConstraints gc, int row, String label, JComponent field) {
        gc.gridx = 0;
        gc.gridy = row;
        gc.weightx = 0.0;
        panel.add(new JLabel(label), gc);
        gc.gridx = 1;
        gc.weightx = 1.0;
        panel.add(field, gc);
    }

    private void withSelectedOrder(JTable table, DefaultTableModel model, java.util.function.Consumer<String> action) {
        int r = table.getSelectedRow();
        if (r < 0) {
            prompts.showMessage(table, "Bitte zuerst einen Auftrag auswählen.", "Hinweis", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        action.accept(String.valueOf(model.getValueAt(r, 0)));
    }

    private static String currentActor() {
        try {
            mpv5.db.objects.User u = mpv5.db.objects.User.getCurrentUser();
            if (u != null && u.__getCname() != null && !u.__getCname().isEmpty()) {
                return u.__getCname();
            }
        } catch (Throwable ignored) {
        }
        return "Prüfer";
    }

    private void showError(Throwable t) {
        String msg = t.getCause() != null ? t.getCause().getMessage() : t.getMessage();
        prompts.showMessage(null, msg == null ? t.toString() : msg, "Fehler", JOptionPane.ERROR_MESSAGE);
    }

    public static BridgeConfig loadBridgeNonSecretSettings(PluginSettings settings) {
        Properties p = new Properties();
        for (String key : new String[]{
            "bridge.enabled", "bridge.type", "bridge.authMode", "bridge.host", "bridge.port",
            "bridge.database", "bridge.adminUser", "bridge.tabletTransportUser",
            "bridge.caCertPath", "bridge.caPinSha256", "bridge.purgeImmediatelyAfterAccept"
        }) {
            String val = settings.get(key, null);
            if (val != null) {
                p.setProperty(key, val);
            }
        }
        return BridgeConfig.fromProperties(p);
    }

    public static void saveBridgeNonSecretSettings(PluginSettings settings, BridgeConfig cfg) {
        Properties p = cfg.toNonSecretProperties();
        for (String key : p.stringPropertyNames()) {
            settings.set(key, p.getProperty(key));
        }
    }
}
