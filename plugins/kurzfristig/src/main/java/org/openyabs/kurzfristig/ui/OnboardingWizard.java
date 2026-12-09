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
package org.openyabs.kurzfristig.ui;

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.io.File;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JEditorPane;
import javax.swing.JFileChooser;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import mpv5.plugin.api.ExtensionContext;
import org.openyabs.kurzfristig.calc.CheckResult;
import org.openyabs.kurzfristig.calc.Finding;
import org.openyabs.kurzfristig.calc.MasterDataValidator;
import org.openyabs.kurzfristig.calc.ShortTermPayrollCalculator;
import org.openyabs.kurzfristig.model.Contract;
import org.openyabs.kurzfristig.model.ContractType;
import org.openyabs.kurzfristig.model.DocumentType;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.model.TaxMode;
import org.openyabs.kurzfristig.rates.RateKeys;
import org.openyabs.kurzfristig.service.ShortTermService;

/**
 * Assistant "Aushilfe einstellen": master data, status and prior employment,
 * contract, the checks of the short-term employment (forecast of the time
 * limits, minimum wage, Berufsmäßigkeit, flat tax), registrations and payroll
 * records. Also used to add a new contract for an existing employee.
 */
final class OnboardingWizard {

    private static final DateTimeFormatter D = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private OnboardingWizard() {
    }

    /**
     * @param existing an employee for a new contract, or null for a new
     * employee
     * @return true if saved
     */
    static boolean open(Component parent, ExtensionContext ctx, ShortTermService svc, Employee existing) {
        Employee emp = existing == null ? new Employee() : existing;
        Contract con = new Contract();
        EmployeeForm ef = new EmployeeForm();
        ContractForm cf = new ContractForm();
        if (existing != null) {
            ef.load(existing);
        }
        cf.start.setText(Ui.date(LocalDate.now().plusDays(1)));
        try {
            cf.wage.setText(Ui.num(svc.calculator().rates().value(RateKeys.MIN_WAGE_HOURLY, LocalDate.now())));
        } catch (Exception ignored) {
        }
        final CheckResult[] checks = {new CheckResult()};

        JEditorPane checkPane = Ui.htmlPane();
        JEditorPane deuevPane = Ui.htmlPane();
        JCheckBox makeQuestionnaire = new JCheckBox("Personalfragebogen jetzt erzeugen und zur Unterschrift öffnen", true);
        Map<DocumentType, File> uploads = new EnumMap<>(DocumentType.class);
        JPanel docs = new JPanel();
        docs.setLayout(new javax.swing.BoxLayout(docs, javax.swing.BoxLayout.Y_AXIS));
        for (DocumentType t : List.of(DocumentType.PERSONALFRAGEBOGEN, DocumentType.STATUS_PROOF, DocumentType.CONTRACT, DocumentType.DEUEV_RECEIPT)) {
            JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT));
            JLabel name = new JLabel("– keine Datei –");
            JButton pick = new JButton(t.label() + " …");
            pick.addActionListener(a -> {
                JFileChooser fc = new JFileChooser();
                fc.setDialogTitle(t.label() + " archivieren");
                if (fc.showOpenDialog(docs) == JFileChooser.APPROVE_OPTION) {
                    uploads.put(t, fc.getSelectedFile());
                    name.setText(fc.getSelectedFile().getName());
                }
            });
            row.add(pick);
            row.add(name);
            docs.add(row);
        }

        WizardDialog w = new WizardDialog(parent, existing == null ? "Aushilfe einstellen" : "Neuer Vertrag für " + existing.fullName());
        if (existing == null) {
            w.step(new WizardDialog.Step("Person", "Stammdaten nach § 8 Abs. 1 BVV. Steuer-ID, Versicherungsnummer und IBAN werden auf gültige Prüfziffern geprüft.",
                    new JScrollPane(ef.masterData())) {
                @Override
                String leave() {
                    ef.save(emp);
                    CheckResult r = MasterDataValidator.check(emp, LocalDate.now());
                    List<Finding> errors = r.errors().stream().filter(f -> !f.code().equals("MD_UNDER18_FLAG")).toList();
                    return errors.isEmpty() ? null : errors.get(0).message();
                }
            });
        }
        w.step(new WizardDialog.Step("Status", "Status, Krankenversicherung, Kirchensteuer und Vorbeschäftigungen im Kalenderjahr (Angaben aus dem Personalfragebogen).",
                new JScrollPane(ef.statusData())) {
            @Override
            String leave() {
                ef.save(emp);
                return null;
            }
        });
        w.step(new WizardDialog.Step("Vertrag", "Die kurzfristige Beschäftigung muss im Voraus auf drei Monate bzw. 70 Arbeitstage im Kalenderjahr begrenzt sein.",
                new JScrollPane(cf.form())) {
            @Override
            String leave() {
                cf.save(con);
                con.employeeId = emp.id;
                return null;
            }
        });
        w.step(new WizardDialog.Step("Prüfung", "Vorausschauende Beurteilung. Fehler müssen behoben werden, Warnungen bitte prüfen.",
                Ui.scroll(checkPane, 500, 300)) {
            @Override
            void enter() {
                checks[0] = check(svc, emp, con, existing != null);
                checkPane.setText(Ui.html(checks[0].findings()));
                checkPane.setCaretPosition(0);
            }

            @Override
            String leave() {
                return checks[0].hasErrors() ? "Die Prüfung enthält Fehler (" + Ui.summary(checks[0])
                        + "): keine kurzfristige Beschäftigung möglich – bitte die Angaben korrigieren." : null;
            }
        });
        JPanel last = new JPanel(new BorderLayout(0, 8));
        last.add(Ui.scroll(deuevPane, 500, 170), BorderLayout.NORTH);
        JPanel south = new JPanel(new BorderLayout());
        south.add(makeQuestionnaire, BorderLayout.NORTH);
        south.add(new JLabel("<html><b>Entgeltunterlagen archivieren (§ 8 Abs. 2 BVV, optional – später im Register 'Entgeltunterlagen'):</b></html>"), BorderLayout.CENTER);
        south.add(docs, BorderLayout.SOUTH);
        last.add(south, BorderLayout.CENTER);
        w.step(new WizardDialog.Step("Meldungen & Unterlagen", "Was jetzt zu tun ist. Die Meldungen werden im SV-Meldeportal an die Minijob-Zentrale erstattet.", last) {
            @Override
            void enter() {
                deuevPane.setText(deuevHtml(con));
                deuevPane.setCaretPosition(0);
            }
        });
        w.onFinish(() -> {
            try {
                svc.repo().saveEmployee(emp);
                con.employeeId = emp.id;
                con.id = 0;
                svc.repo().saveContract(con);
                for (Map.Entry<DocumentType, File> u : uploads.entrySet()) {
                    svc.archive().archive(emp.id, con.id, null, u.getKey(), u.getKey().label(), u.getValue());
                }
                if (makeQuestionnaire.isSelected()) {
                    File q = svc.questionnaire(emp.id, con.id, true);
                    ctx.openFile(q);
                }
                ctx.notify("Aushilfe " + emp.fullName() + " mit Vertrag " + con.contractNumber + " angelegt.");
                return null;
            } catch (Exception e) {
                return "Speichern fehlgeschlagen: " + e.getMessage();
            }
        });
        return w.open(980, 700);
    }

    static CheckResult check(ShortTermService svc, Employee e, Contract c, boolean existing) {
        CheckResult r = new CheckResult();
        try {
            ShortTermPayrollCalculator calc = svc.calculator();
            r.addAll(MasterDataValidator.check(e, c.startDate == null ? LocalDate.now() : c.startDate));
            List<Contract> others = existing ? svc.repo().listContracts(e.id) : new ArrayList<>();
            Set<LocalDate> worked = existing && c.startDate != null ? svc.repo().workDatesInYear(e.id, c.startDate.getYear()) : Set.of();
            r.addAll(calc.checkContractPlan(e, c, others, worked));
            r.addAll(calc.checkMinimumWage(e, c.agreedHourlyWage, c.startDate));
            if (c.endDate != null && c.endDate.getYear() != c.startDate.getYear()) {
                r.addAll(calc.checkMinimumWage(e, c.agreedHourlyWage, LocalDate.of(c.endDate.getYear(), 1, 1)));
            }
            if (c.expectedMonthlyWage != null) {
                r.addAll(calc.checkBerufsmaessigkeit(e, c.expectedMonthlyWage, c.startDate));
            } else if (e.berufsmaessig) {
                r.add(Finding.warning("PLAN_MONTHLY", "Berufsmäßige Beschäftigung: bitte das erwartete Monatsentgelt angeben – über der Geringfügigkeitsgrenze ist keine kurzfristige Beschäftigung möglich."));
            }
            if (c.taxMode == TaxMode.FLAT_25_PERCENT) {
                java.math.BigDecimal maxHourly = calc.rates().value(RateKeys.FLAT_TAX_MAX_HOURLY_WAGE, c.startDate);
                if (c.agreedHourlyWage.compareTo(maxHourly) > 0) {
                    r.add(Finding.warning("PLAN_FLAT_HOURLY", "Stundenlohn über " + Ui.num(maxHourly) + " EUR: die Pauschalsteuer nach § 40a Abs. 1 EStG ist nicht möglich – bitte 'Individuelle Besteuerung (ELStAM)' wählen."));
                }
                int maxDays = calc.rates().intValue(RateKeys.FLAT_TAX_MAX_CONSECUTIVE_DAYS, c.startDate);
                if (c.contractType == ContractType.FIXED_TERM && c.endDate != null) {
                    int planned = ShortTermPayrollCalculator.maxConsecutiveWorkingDays(
                            ShortTermPayrollCalculator.plannedWorkingDays(c, c.startDate.getYear()));
                    if (planned > maxDays) {
                        r.add(Finding.warning("PLAN_FLAT_DAYS", "Geplant sind bis zu " + planned + " zusammenhängende Arbeitstage (höchstens " + maxDays
                                + "): die Pauschalsteuer wird voraussichtlich nicht zulässig sein, die Abrechnung erfolgt dann nach ELStAM."));
                    }
                }
            }
            if (c.taxMode == TaxMode.INDIVIDUAL_ELSTAM && (e.taxId == null || e.taxId.isBlank())) {
                r.add(Finding.error("PLAN_ELSTAM_TAXID", "Für die individuelle Besteuerung wird die Steuer-ID zum Abruf der ELStAM benötigt."));
            }
            if (c.startDate != null && c.startDate.isBefore(LocalDate.now()) && c.sofortmeldungRequired) {
                r.add(Finding.warning("PLAN_SOFORT_LATE", "Der Beginn liegt in der Vergangenheit: die Sofortmeldung hätte spätestens bei Arbeitsaufnahme erstattet werden müssen."));
            }
        } catch (Exception ex) {
            r.add(Finding.error("CHECK_FAILED", "Prüfung fehlgeschlagen: " + ex.getMessage()));
        }
        return r;
    }

    static String deuevHtml(Contract c) {
        StringBuilder sb = new StringBuilder("<html><body style='font-family:sans-serif;font-size:11pt'><p><b>Meldungen an die Minijob-Zentrale (Betriebsnummer 98000006), Personengruppe 110, Beitragsgruppe 0000:</b></p><ul>");
        if (c.sofortmeldungRequired) {
            sb.append("<li><b>Abgabegrund 20 – Sofortmeldung</b> spätestens bei Beschäftigungsaufnahme am ").append(D.format(c.startDate)).append("</li>");
        }
        if (c.endDate != null && c.endDate.getMonthValue() == c.startDate.getMonthValue() && c.endDate.getYear() == c.startDate.getYear()) {
            sb.append("<li><b>Abgabegrund 40 – gleichzeitige An- und Abmeldung</b> mit der Entgeltabrechnung, spätestens ").append(D.format(c.endDate.plusWeeks(6))).append("</li>");
        } else {
            sb.append("<li><b>Abgabegrund 10 – Anmeldung</b> mit der ersten Entgeltabrechnung, spätestens ").append(D.format(c.startDate.plusWeeks(6))).append("</li>");
            if (c.endDate != null) {
                sb.append("<li><b>Abgabegrund 30 – Abmeldung</b> nach Ende am ").append(D.format(c.endDate)).append(", spätestens ").append(D.format(c.endDate.plusWeeks(6))).append("</li>");
            }
        }
        sb.append("</ul><p>In der Anmeldung ist anzugeben, wie die Person krankenversichert ist. Die Meldebestätigungen als <i>DEÜV-Meldebestätigung</i> archivieren.</p>");
        sb.append("<p>Der Assistent <b>Monatsabschluss</b> stellt alle Meldewerte des Monats als Übergabebericht (Ansicht und CSV) bereit.</p></body></html>");
        return sb.toString();
    }
}
