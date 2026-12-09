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
import java.awt.FlowLayout;
import java.io.File;
import java.math.BigDecimal;
import java.util.function.Supplier;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextField;
import mpv5.plugin.api.ExtensionContext;
import org.openyabs.kurzfristig.model.EmployerSettings;
import org.openyabs.kurzfristig.service.SettingsStore;
import org.openyabs.kurzfristig.service.ShortTermService;

/**
 * Setup: employer data, accounts (SKR03/SKR04), church tax procedure, BG,
 * number of employees (U1), template export.
 */
public final class SettingsPage {

    private SettingsPage() {
    }

    public static JComponent create(ExtensionContext ctx, Supplier<ShortTermService> svc) {
        EmployerSettings s = SettingsStore.load();
        JTextField name = Ui.field(s.employerName, 30);
        JTextField street = Ui.field(s.employerStreet, 30);
        JTextField zip = Ui.field(s.employerZip, 6);
        JTextField city = Ui.field(s.employerCity, 20);
        JTextField bnr = Ui.field(s.betriebsnummer, 8);
        JTextField taxNo = Ui.field(s.taxNumber, 15);
        JTextField taxOffice = Ui.field(s.taxOffice, 20);
        JTextField count = Ui.field(String.valueOf(s.employeeCount), 4);
        JCheckBox household = new JCheckBox("Privathaushalt (Haushaltsscheckverfahren – dann nicht dieses Verfahren nutzen)", s.privateHousehold);
        JComboBox<String> church = new JComboBox<>(new String[]{"Vereinfachtes Verfahren (pauschal für alle)", "Nachweisverfahren (nur Kirchenmitglieder)"});
        church.setSelectedIndex(s.simplifiedChurchTax() ? 0 : 1);
        JTextField churchRate = Ui.field(Ui.num(s.flatChurchTaxRate.movePointRight(2)), 5);
        JTextField bg = Ui.field(Ui.num(s.bgBeitragsfuss), 8);
        JTextField uvBnr = Ui.field(s.uvCarrierBetriebsnummer, 8);
        JTextField uvMember = Ui.field(s.uvMembershipNumber, 15);
        JTextField payHolder = Ui.field(s.payoutAccountHolder, 30);
        JTextField payIban = Ui.field(s.payoutIban, 26);
        JTextField payBic = Ui.field(s.payoutBic, 11);
        JComboBox<String> chart = new JComboBox<>(new String[]{"SKR03", "SKR04"});
        chart.setSelectedItem(s.chartOfAccounts);
        JTextField aWages = Ui.field(s.accountWagesTemporary, 6);
        JTextField aTax = Ui.field(s.accountFlatTax, 6);
        JTextField aLevies = Ui.field(s.accountLevies, 6);
        JTextField aWagesP = Ui.field(s.accountWagesPayable, 6);
        JTextField aTaxP = Ui.field(s.accountTaxPayable, 6);
        JTextField aSocP = Ui.field(s.accountSocialPayable, 6);
        chart.addActionListener(e -> {
            EmployerSettings d = new EmployerSettings();
            d.applyChartDefaults((String) chart.getSelectedItem());
            aWages.setText(d.accountWagesTemporary);
            aTax.setText(d.accountFlatTax);
            aLevies.setText(d.accountLevies);
            aWagesP.setText(d.accountWagesPayable);
            aTaxP.setText(d.accountTaxPayable);
            aSocP.setText(d.accountSocialPayable);
        });
        JButton save = new JButton("Speichern");
        JButton templates = new JButton("Vorlagen zum Anpassen exportieren …");
        JLabel state = new JLabel(" ");
        Ui.Form f = new Ui.Form().section("Arbeitgeber")
                .row("Name", name).row("Straße", street).row("PLZ", zip).row("Ort", city)
                .row("Betriebsnummer (8 Stellen)", bnr).row("Steuernummer", taxNo).row("Finanzamt", taxOffice)
                .row("Beschäftigte (für U1, ohne Auszubildende)", count).full(household)
                .section("Pauschale Kirchensteuer").row("Verfahren", church).row("Pauschaler Kirchensteuersatz (%)", churchRate)
                .section("Berufsgenossenschaft (Unfallversicherung)").row("Betriebsnummer der Berufsgenossenschaft", uvBnr)
                .row("Mitglieds-/Unternehmernummer", uvMember).row("Beitragsfuß (für die Schätzung)", bg)
                .section("Auszahlungskonto (SEPA-Überweisungsdatei)").row("Kontoinhaber", payHolder).row("IBAN", payIban).row("BIC (optional)", payBic)
                .section("Konten für den DATEV-Export").row("Kontenrahmen", chart).row("Aushilfslöhne", aWages).row("Pauschale Steuern", aTax)
                .row("Umlagen U1/U2/U3", aLevies).row("Verbindlichkeiten Lohn", aWagesP).row("Verbindlichkeiten Lohnsteuer", aTaxP)
                .row("Verbindlichkeiten soziale Sicherheit", aSocP)
                .section("Vorlagen")
                .full(new JLabel("<html>Exportierte Vorlagen (FODT) liegen im Plugin-Ordner <i>vorlagen</i> und werden statt der eingebauten verwendet. "
                        + "Platzhalter haben die Form <code>[employee.firstName]</code>.</html>"))
                .full(templates).end();
        save.addActionListener(e -> {
            try {
                s.employerName = name.getText().trim();
                s.employerStreet = street.getText().trim();
                s.employerZip = zip.getText().trim();
                s.employerCity = city.getText().trim();
                s.betriebsnummer = bnr.getText().trim();
                if (!s.betriebsnummer.isEmpty() && !s.betriebsnummer.matches("\\d{8}")) {
                    throw new IllegalArgumentException("Die Betriebsnummer hat 8 Ziffern.");
                }
                s.taxNumber = taxNo.getText().trim();
                s.taxOffice = taxOffice.getText().trim();
                s.employeeCount = Ui.parseInt(count.getText(), "Beschäftigte");
                s.privateHousehold = household.isSelected();
                s.churchTaxProcedure = church.getSelectedIndex() == 0 ? EmployerSettings.CHURCH_SIMPLIFIED : EmployerSettings.CHURCH_PROOF;
                s.flatChurchTaxRate = Ui.parseMoney(churchRate.getText(), "Kirchensteuersatz").movePointLeft(2);
                BigDecimal b = Ui.parseMoney(bg.getText(), "Beitragsfuß");
                s.bgBeitragsfuss = b == null ? BigDecimal.ZERO : b;
                s.uvCarrierBetriebsnummer = uvBnr.getText().trim();
                if (!s.uvCarrierBetriebsnummer.isEmpty() && !s.uvCarrierBetriebsnummer.matches("\\d{8}")) {
                    throw new IllegalArgumentException("Die Betriebsnummer der Berufsgenossenschaft hat 8 Ziffern.");
                }
                s.uvMembershipNumber = uvMember.getText().trim();
                s.payoutAccountHolder = payHolder.getText().trim();
                s.payoutIban = payIban.getText().replaceAll("\\s", "").toUpperCase(java.util.Locale.ROOT);
                if (!s.payoutIban.isEmpty() && !org.openyabs.kurzfristig.calc.MasterDataValidator.isValidIban(s.payoutIban)) {
                    throw new IllegalArgumentException("Die IBAN des Auszahlungskontos ist ungültig.");
                }
                s.payoutBic = payBic.getText().replaceAll("\\s", "").toUpperCase(java.util.Locale.ROOT);
                if (!s.payoutBic.isEmpty() && !org.openyabs.kurzfristig.calc.MasterDataValidator.isValidBic(s.payoutBic)) {
                    throw new IllegalArgumentException("Die BIC des Auszahlungskontos ist ungültig.");
                }
                s.chartOfAccounts = (String) chart.getSelectedItem();
                s.accountWagesTemporary = aWages.getText().trim();
                s.accountFlatTax = aTax.getText().trim();
                s.accountLevies = aLevies.getText().trim();
                s.accountWagesPayable = aWagesP.getText().trim();
                s.accountTaxPayable = aTaxP.getText().trim();
                s.accountSocialPayable = aSocP.getText().trim();
                SettingsStore.save(s);
                state.setText("Gespeichert.");
                ctx.notify("Kurzfristige Beschäftigung: Einstellungen gespeichert.");
            } catch (Exception ex) {
                Ui.error(f, ex);
            }
        });
        templates.addActionListener(e -> {
            try {
                File dir = svc.get().exportTemplates();
                ctx.openFile(dir);
            } catch (Exception ex) {
                Ui.error(f, ex);
            }
        });
        JPanel root = new JPanel(new BorderLayout());
        root.add(new JScrollPane(f), BorderLayout.CENTER);
        JPanel south = new JPanel(new FlowLayout(FlowLayout.LEFT));
        south.add(save);
        south.add(state);
        root.add(south, BorderLayout.SOUTH);
        return root;
    }
}
