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
package org.openyabs.kurzfristig.docs;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * All placeholders of the document templates: English keys (as
 * {@code [employee.firstName]} in the templates) with the German form or
 * payroll field they fill. The catalog is the reference table of the
 * documentation and is checked by the tests against the templates.
 */
public final class PlaceholderCatalog {

    /**
     * A placeholder.
     *
     * @param key English key, e.g. employee.firstName
     * @param germanField German field in the form / payslip
     * @param templates the templates using it (P = payslip_short_term, T =
     * timesheet_milog, Q = onboarding_questionnaire, L = payroll_account)
     */
    public record Placeholder(String key, String germanField, String templates) {

    }

    /**
     * Placeholder syntax in the templates: {@code [group.name]} with ASCII
     * letters only (English identifiers).
     */
    public static final Pattern SYNTAX = Pattern.compile("\\[([a-z][A-Za-z0-9]*(?:\\.[a-z][A-Za-z0-9]*)+)\\]");

    private static final Map<String, Placeholder> ALL = new LinkedHashMap<>();

    static {
        // employer
        p("employer.name", "Arbeitgeber (Name/Firma)", "PTQL");
        p("employer.street", "Arbeitgeber – Straße, Hausnummer", "PTQL");
        p("employer.zip", "Arbeitgeber – PLZ", "PTQL");
        p("employer.city", "Arbeitgeber – Ort", "PTQL");
        p("employer.betriebsnummer", "Betriebsnummer des Arbeitgebers", "PQL");
        p("employer.taxNumber", "Steuernummer der lohnsteuerlichen Betriebsstätte", "PL");
        // employee
        p("employee.personnelNumber", "Personalnummer", "PTQL");
        p("employee.firstName", "Vorname", "PTQ");
        p("employee.lastName", "Familienname", "PTQ");
        p("employee.fullName", "Name, Vorname (Anzeige)", "PTL");
        p("employee.birthName", "Geburtsname", "Q");
        p("employee.birthDate", "Geburtsdatum", "PQL");
        p("employee.birthPlace", "Geburtsort", "Q");
        p("employee.nationality", "Staatsangehörigkeit", "Q");
        p("employee.gender", "Geschlecht", "Q");
        p("employee.street", "Straße, Hausnummer", "PQL");
        p("employee.zip", "PLZ", "PQL");
        p("employee.city", "Ort", "PQL");
        p("employee.taxId", "Steuerliche Identifikationsnummer", "PQL");
        p("employee.svNumber", "Versicherungsnummer (Rentenversicherung)", "PQL");
        p("employee.iban", "IBAN", "PQ");
        p("employee.bic", "BIC", "Q");
        p("employee.accountHolder", "Kontoinhaber/in", "Q");
        p("employee.statusGroup", "Status (Schüler/in, Student/in, Rentner/in ...)", "Q");
        p("employee.berufsmaessig", "Berufsmäßige Beschäftigung (Ja/Nein)", "Q");
        p("employee.churchTaxLiable", "Kirchensteuerpflicht (Ja/Nein)", "Q");
        p("employee.churchDenomination", "Konfession", "QL");
        p("employee.under18NoTraining", "Unter 18 ohne abgeschlossene Berufsausbildung (Ja/Nein)", "Q");
        p("employee.healthInsuranceType", "Art der Krankenversicherung (gesetzlich/privat)", "Q");
        p("employee.healthInsurer", "Krankenkasse / Versicherungsunternehmen", "QL");
        p("employee.priorEmploymentYear", "Kalenderjahr der Vorbeschäftigungen", "Q");
        p("employee.priorDaysOtherEmployers", "Arbeitstage bei anderen Arbeitgebern im Kalenderjahr", "Q");
        p("employee.priorMonthsOtherEmployers", "Monate bei anderen Arbeitgebern im Kalenderjahr", "Q");
        // contract
        p("contract.number", "Vertragsnummer", "PTQ");
        p("contract.type", "Vertragsart (befristet / Rahmenvereinbarung)", "PQ");
        p("contract.startDate", "Beschäftigungsbeginn", "PQ");
        p("contract.endDate", "Beschäftigungsende (Befristung)", "PQ");
        p("contract.hourlyWage", "Vereinbarter Stundenlohn", "PTQ");
        p("contract.jobDescription", "Tätigkeit", "PQ");
        p("contract.daysPerWeek", "Arbeitstage je Woche", "Q");
        // payroll
        p("payroll.periodStart", "Abrechnungszeitraum von", "PT");
        p("payroll.periodEnd", "Abrechnungszeitraum bis", "PT");
        p("payroll.periodLabel", "Abrechnungsmonat (MM/JJJJ)", "PT");
        p("payroll.daysWorked", "Arbeitstage im Abrechnungszeitraum", "PT");
        p("payroll.totalHours", "Geleistete Stunden", "PT");
        p("payroll.hourlyRate", "Stundensatz", "P");
        p("payroll.grossAmount", "Bruttoentgelt (steuer- und SV-Brutto)", "PT");
        p("payroll.taxMode", "Besteuerungsart (Pauschalsteuer / ELStAM)", "P");
        p("payroll.lohnsteuer", "Lohnsteuer", "P");
        p("payroll.soli", "Solidaritätszuschlag", "P");
        p("payroll.kirchensteuer", "Kirchensteuer", "P");
        p("payroll.totalTax", "Steuern gesamt", "P");
        p("payroll.taxBorneBy", "Steuern getragen von (Arbeitgeber/Arbeitnehmer)", "P");
        p("payroll.employeeDeductions", "Abzüge Arbeitnehmer gesamt", "P");
        p("payroll.kvAmount", "Krankenversicherung (AN-Anteil)", "P");
        p("payroll.rvAmount", "Rentenversicherung (AN-Anteil)", "P");
        p("payroll.avAmount", "Arbeitslosenversicherung (AN-Anteil)", "P");
        p("payroll.pvAmount", "Pflegeversicherung (AN-Anteil)", "P");
        p("payroll.personGroupKey", "Personengruppenschlüssel", "PL");
        p("payroll.contributionGroupKey", "Beitragsgruppenschlüssel", "PL");
        p("payroll.leviesNote", "Hinweis Umlagen (vom Arbeitgeber getragen)", "P");
        p("payroll.u1Amount", "Umlage U1 (Arbeitgeber)", "P");
        p("payroll.u2Amount", "Umlage U2 (Arbeitgeber)", "P");
        p("payroll.u3Amount", "Insolvenzgeldumlage U3 (Arbeitgeber)", "P");
        p("payroll.netPayout", "Auszahlungsbetrag", "P");
        p("payroll.paymentIban", "Überweisung auf IBAN", "P");
        p("payroll.issueDate", "Abrechnungsdatum", "PTQL");
        p("payroll.documentId", "Abrechnungs-/Dokumentkennung (GoBD)", "PT");
        // time sheet
        p("timesheet.totalHours", "Summe Nettoarbeitszeit", "T");
        p("timesheet.totalGross", "Summe Entgelt", "T");
        p("timesheet.minWage", "Gesetzlicher Mindestlohn im Zeitraum", "T");
        p("workLogs.date", "Datum", "T");
        p("workLogs.weekday", "Wochentag", "T");
        p("workLogs.start", "Beginn", "T");
        p("workLogs.end", "Ende", "T");
        p("workLogs.breakMinutes", "Pause (Minuten)", "T");
        p("workLogs.netHours", "Nettoarbeitszeit (Stunden)", "T");
        p("workLogs.rate", "Stundensatz", "T");
        p("workLogs.gross", "Tagesentgelt", "T");
        // payroll account (Lohnkonto)
        p("account.year", "Kalenderjahr des Lohnkontos", "L");
        p("account.workingDaysInYear", "Arbeitstage im Kalenderjahr (inkl. Vorbeschäftigungen)", "L");
        p("account.totalDays", "Summe Arbeitstage", "L");
        p("account.totalHours", "Summe Stunden", "L");
        p("account.totalGross", "Summe Bruttoarbeitslohn", "L");
        p("account.totalLohnsteuer", "Summe Lohnsteuer", "L");
        p("account.totalSoli", "Summe Solidaritätszuschlag", "L");
        p("account.totalKirchensteuer", "Summe Kirchensteuer", "L");
        p("account.totalLevies", "Summe Umlagen U1/U2/U3", "L");
        p("account.totalNetPayout", "Summe Auszahlungen", "L");
        p("account.documentId", "Dokumentkennung Lohnkonto", "L");
        p("accountRows.month", "Abrechnungsmonat", "L");
        p("accountRows.contract", "Vertrag", "L");
        p("accountRows.days", "Arbeitstage", "L");
        p("accountRows.hours", "Stunden", "L");
        p("accountRows.gross", "Bruttoarbeitslohn", "L");
        p("accountRows.taxMode", "Besteuerungsart", "L");
        p("accountRows.lohnsteuer", "Lohnsteuer", "L");
        p("accountRows.soli", "Solidaritätszuschlag", "L");
        p("accountRows.kirchensteuer", "Kirchensteuer", "L");
        p("accountRows.taxBorneBy", "Steuer getragen von", "L");
        p("accountRows.levies", "Umlagen U1/U2/U3", "L");
        p("accountRows.netPayout", "Auszahlungsbetrag", "L");
        // questionnaire
        p("questionnaire.year", "Kalenderjahr der Erklärung", "Q");
    }

    private PlaceholderCatalog() {
    }

    private static void p(String key, String german, String templates) {
        ALL.put(key, new Placeholder(key, german, templates));
    }

    public static List<Placeholder> all() {
        return Collections.unmodifiableList(new ArrayList<>(ALL.values()));
    }

    public static boolean contains(String key) {
        return ALL.containsKey(key);
    }

    /**
     * @return the placeholders used in a template text, in order
     */
    public static List<String> keysIn(String template) {
        List<String> out = new ArrayList<>();
        Matcher m = SYNTAX.matcher(template);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    /**
     * @return the reference table as Markdown (key, German field, templates)
     */
    public static String markdownTable() {
        StringBuilder sb = new StringBuilder("| Platzhalter (Key) | Deutsches Formular-/Abrechnungsfeld | Vorlagen |\n|---|---|---|\n");
        for (Placeholder p : ALL.values()) {
            List<String> t = new ArrayList<>();
            if (p.templates().contains("P")) {
                t.add("payslip_short_term");
            }
            if (p.templates().contains("T")) {
                t.add("timesheet_milog");
            }
            if (p.templates().contains("Q")) {
                t.add("onboarding_questionnaire");
            }
            if (p.templates().contains("L")) {
                t.add("payroll_account");
            }
            sb.append("| `[").append(p.key()).append("]` | ").append(p.germanField()).append(" | ").append(String.join(", ", t)).append(" |\n");
        }
        return sb.toString();
    }
}
