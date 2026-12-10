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

import java.io.File;
import java.math.BigDecimal;
import java.util.function.Supplier;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTextField;
import mpv5.plugin.api.ExtensionContext;
import mpv5.ui.modern.Applets;
import mpv5.ui.modern.Card;
import mpv5.ui.modern.PrimaryButton;
import mpv5.ui.modern.SetupPage;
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
        PrimaryButton save = SetupPage.saveButton("Speichern");
        JButton templates = new JButton("Vorlagen exportieren …");
        for (JComponent c : new JComponent[]{name, street, zip, city, bnr, taxNo, taxOffice, count, household, church, churchRate, bg, uvBnr,
            uvMember, payHolder, payIban, payBic, chart, aWages, aTax, aLevies, aWagesP, aTaxP, aSocP}) {
            Ui.Form.input(c);
        }
        SetupPage page = new SetupPage("Kurzfristige Beschäftigung",
                "Arbeitgeberdaten, Kirchensteuer, Unfallversicherung, Auszahlung und Konten. Die Angaben stehen in Abrechnungen, Meldehilfen und Exporten.");
        page.action("Vorlagen", templates, "Vorlagen anpassen",
                "Kopiert Entgeltabrechnung, Arbeitszeitnachweis, Personalfragebogen und Lohnkonto (FODT) in den Plugin-Ordner „vorlagen“."
                + " Dort geänderte Dateien ersetzen die eingebauten; Platzhalter haben die Form [employee.firstName].");
        page.card(new Card("Arbeitgeber")
                .row(Card.field("Name", name))
                .row(Card.field("Straße", street, 3), Card.field("PLZ", zip, 1), Card.field("Ort", city, 2))
                .row(Card.field("Betriebsnummer", Ui.placeholder(bnr, "8 Ziffern")), Card.field("Steuernummer", taxNo), Card.field("Finanzamt", taxOffice))
                .row(Card.field("Beschäftigte (für U1)", Ui.placeholder(count, "ohne Auszubildende")), Card.field(null, new JLabel()), Card.field(null, new JLabel()))
                .addFull(household));
        page.card(new Card("Pauschale Kirchensteuer")
                .row(Card.field("Verfahren", church, 2), Card.field("Pauschaler Kirchensteuersatz (%)", churchRate, 1)));
        page.card(new Card("Berufsgenossenschaft (Unfallversicherung)")
                .row(Card.field("Betriebsnummer der BG", Ui.placeholder(uvBnr, "8 Ziffern")), Card.field("Mitglieds-/Unternehmernummer", uvMember),
                        Card.field("Beitragsfuß (für die Schätzung)", bg))
                .addFull(Applets.plainHint("Für die UV-Jahresmeldung und den digitalen Lohnnachweis im Jahresabschluss.")));
        page.card(new Card("Auszahlungskonto (SEPA-Überweisungsdatei)")
                .row(Card.field("Kontoinhaber", payHolder))
                .row(Card.field("IBAN", payIban, 2), Card.field("BIC (optional)", payBic, 1))
                .addFull(Applets.plainHint("Vorbelegt mit dem ersten Bankkonto aus den Firmendaten von YaBS.")));
        page.card(new Card("Konten für den DATEV-Export")
                .row(Card.field("Kontenrahmen", chart), Card.field(null, new JLabel()), Card.field(null, new JLabel()))
                .row(Card.field("Aushilfslöhne", aWages), Card.field("Pauschale Steuern", aTax), Card.field("Umlagen U1/U2/U3", aLevies))
                .row(Card.field("Verb. Lohn", aWagesP), Card.field("Verb. Lohnsteuer", aTaxP),
                        Card.field("Verb. soziale Sicherheit", aSocP)));
        JComponent f = page.build(save);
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
        return f;
    }
}
