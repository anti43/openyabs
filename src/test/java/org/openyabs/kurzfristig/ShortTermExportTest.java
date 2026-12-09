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
package org.openyabs.kurzfristig;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.mrtyldr.datev.core.DatevRowValidator;
import io.github.mrtyldr.datev.core.DatevSchema;
import io.github.mrtyldr.datev.core.DatevValidationMode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.openyabs.kurzfristig.docs.PlaceholderCatalog;
import org.openyabs.kurzfristig.docs.TemplateFields;
import org.openyabs.kurzfristig.docs.TemplateRenderer;
import org.openyabs.kurzfristig.export.BankDays;
import org.openyabs.kurzfristig.export.DatevLohnExport;
import org.openyabs.kurzfristig.export.PortalHandoverReport;
import org.openyabs.kurzfristig.model.Contract;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.model.EmployerSettings;
import org.openyabs.kurzfristig.model.PayrollRun;
import org.openyabs.kurzfristig.model.TaxMode;
import org.openyabs.kurzfristig.model.WorkLog;
import org.openyabs.kurzfristig.service.ShortTermService;
import mpv5.plugin.api.YabsExtension;

/**
 * DATEV export, hand-over report for SV-Meldeportal / ELSTER and the document
 * templates (English placeholder keys).
 */
class ShortTermExportTest {

    static Employee employee(long id, String den) {
        Employee e = new Employee();
        e.id = id;
        e.firstName = "Anna";
        e.lastName = "Schäfer";
        e.birthDate = LocalDate.of(2001, 1, 2);
        e.svNumber = "15070649C103";
        e.taxId = "86095742719";
        e.churchDenomination = den;
        e.healthInsurer = "TK";
        return e;
    }

    static PayrollRun run(long emp, long contract, TaxMode mode, boolean employer, String gross, String lst, String soli, String kist,
            String u1, String u2, String u3) {
        PayrollRun r = new PayrollRun();
        r.employeeId = emp;
        r.contractId = contract;
        r.periodYear = 2026;
        r.periodMonth = 11;
        r.periodStart = LocalDate.of(2026, 11, 1);
        r.periodEnd = LocalDate.of(2026, 11, 30);
        r.taxModeUsed = mode;
        r.taxBorneByEmployer = employer;
        r.grossWage = new BigDecimal(gross);
        r.lohnsteuerAmount = new BigDecimal(lst);
        r.soliAmount = new BigDecimal(soli);
        r.kirchensteuerAmount = new BigDecimal(kist);
        r.u1Amount = new BigDecimal(u1);
        r.u2Amount = new BigDecimal(u2);
        r.u3Amount = new BigDecimal(u3);
        r.status = "LOCKED";
        r.lockedAt = LocalDateTime.now();
        return r;
    }

    static List<String> splitCsv(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean q = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (q && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    cur.append('"');
                    i++;
                } else {
                    q = !q;
                }
            } else if (ch == ';' && !q) {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(ch);
            }
        }
        out.add(cur.toString());
        return out;
    }

    @Test
    void datevBuchungsstapelIsValidExtf() {
        EmployerSettings s = new EmployerSettings();
        s.applyChartDefaults("SKR03");
        List<DatevLohnExport.Entry> entries = List.of(
                new DatevLohnExport.Entry(employee(1, "rk"), run(1, 10, TaxMode.FLAT_25_PERCENT, true, "1200.00", "300.00", "16.50", "15.00", "0", "2.64", "1.80")),
                new DatevLohnExport.Entry(employee(2, ""), run(2, 11, TaxMode.INDIVIDUAL_ELSTAM, false, "800.00", "42.00", "0", "0", "6.40", "1.76", "1.20")));
        List<DatevLohnExport.Booking> b = DatevLohnExport.bookings(entries, s);
        assertEquals(6, b.size());
        assertEquals("4190", b.get(0).konto());
        assertEquals("1740", b.get(0).gegenkonto());
        assertEquals("4199", b.get(1).konto(), "flat tax borne by the employer is an expense");
        assertEquals(0, new BigDecimal("331.50").compareTo(b.get(1).amount()));
        assertEquals("4130", b.get(2).konto());
        assertEquals("1742", b.get(2).gegenkonto());
        assertEquals("1740", b.get(4).konto(), "ELStAM tax is withheld from the wage");
        assertEquals("1741", b.get(4).gegenkonto());

        DatevLohnExport.Header h = new DatevLohnExport.Header();
        h.beraterNummer = 1001;
        h.mandantenNummer = 10;
        String csv = DatevLohnExport.render(h, 2026, 11, b, LocalDateTime.of(2026, 12, 1, 9, 0));
        String[] lines = csv.split("\r\n");
        assertTrue(lines[0].startsWith("\"EXTF\";700;21;\"Buchungsstapel\";13;"), lines[0]);
        assertTrue(lines[0].contains(";1001;10;20260101;4;20261101;20261130;"), lines[0]);
        List<String> heads = splitCsv(lines[1]);
        assertEquals(DatevSchema.CURRENT_V13.columnCount(), heads.size());
        for (int i = 2; i < lines.length; i++) {
            assertEquals(List.of(), DatevRowValidator.validate(heads, splitCsv(lines[i]), DatevValidationMode.STRICT), lines[i]);
        }
        assertTrue(lines[2].startsWith("1200,00;\"S\";\"EUR\";;;;4190;1740;\"\";3011;"), lines[2]);
        String cp = new String(DatevLohnExport.encode(csv), DatevLohnExport.CHARSET);
        assertTrue(cp.contains("Schäfer"), "umlauts in Windows-1252");

        EmployerSettings s4 = new EmployerSettings();
        s4.applyChartDefaults("SKR04");
        assertEquals("6030", DatevLohnExport.bookings(entries, s4).get(0).konto());
        assertEquals("3720", DatevLohnExport.bookings(entries, s4).get(0).gegenkonto());
    }

    @Test
    void handoverReportForSvMeldeportalAndElster() {
        EmployerSettings s = new EmployerSettings();
        s.employerName = "Test GmbH";
        s.betriebsnummer = "12345678";
        s.taxNumber = "06/123/45678";
        Contract startAndEnd = new Contract();
        startAndEnd.id = 10;
        startAndEnd.startDate = LocalDate.of(2026, 11, 2);
        startAndEnd.endDate = LocalDate.of(2026, 11, 20);
        startAndEnd.sofortmeldungRequired = true;
        Contract starts = new Contract();
        starts.id = 11;
        starts.startDate = LocalDate.of(2026, 11, 16);
        starts.endDate = LocalDate.of(2026, 12, 31);
        Contract ends = new Contract();
        ends.id = 12;
        ends.startDate = LocalDate.of(2026, 10, 1);
        ends.endDate = LocalDate.of(2026, 11, 13);
        List<PortalHandoverReport.Item> items = List.of(
                new PortalHandoverReport.Item(employee(1, "rk"), startAndEnd,
                        run(1, 10, TaxMode.FLAT_25_PERCENT, true, "1200.00", "300.00", "16.50", "15.00", "0", "2.64", "1.80")),
                new PortalHandoverReport.Item(employee(2, "ev"), starts,
                        run(2, 11, TaxMode.INDIVIDUAL_ELSTAM, false, "800.00", "42.00", "0", "3.78", "6.40", "1.76", "1.20")),
                new PortalHandoverReport.Item(employee(3, ""), ends, null));
        PortalHandoverReport r = PortalHandoverReport.build(2026, 11, items, s);
        List<String> codes = r.registrations.stream().map(PortalHandoverReport.Registration::reasonCode).toList();
        assertEquals(List.of("20", "40", "10", "30"), codes);
        assertEquals(0, new BigDecimal("6.40").compareTo(r.contributions.u1()));
        assertEquals(0, new BigDecimal("4.40").compareTo(r.contributions.u2()));
        assertEquals(0, new BigDecimal("3.00").compareTo(r.contributions.u3()));
        assertEquals(LocalDate.of(2026, 11, 26), r.contributions.dueDate(), "third last bank day of November 2026");
        assertEquals(LocalDate.of(2026, 11, 24), r.contributions.submitBy());
        assertEquals(2, r.wageTax.kz86Employees());
        assertEquals(0, new BigDecimal("300.00").compareTo(r.wageTax.kz41FlatTax()));
        assertEquals(0, new BigDecimal("42.00").compareTo(r.wageTax.kz42WithheldTax()));
        assertEquals(0, new BigDecimal("16.50").compareTo(r.wageTax.kz49Soli()));
        assertEquals(0, new BigDecimal("15.00").compareTo(r.wageTax.kz47FlatChurchTax()), "simplified procedure");
        assertEquals(0, new BigDecimal("3.78").compareTo(r.wageTax.kz61Protestant()));
        assertEquals(LocalDate.of(2026, 12, 10), r.wageTax.dueDate());
        assertFalse(r.notes.isEmpty(), "missing run is reported");

        String csv = r.toCsv();
        assertTrue(csv.contains("98000006"));
        assertTrue(csv.contains(";110;0000;"));
        assertTrue(csv.contains("Insolvenzgeldumlage U3;3,00"));
        assertTrue(new String(r.toCsvBytes(), StandardCharsets.UTF_8).startsWith("﻿"));
    }

    /**
     * No law citations in templates, statutory values or the descriptions
     * shown to the user.
     */
    @Test
    void noLawCitations() throws Exception {
        for (String t : TemplateFields.TEMPLATES) {
            assertFalse(ShortTermService.builtInTemplate(t).contains("\u00a7"), t);
        }
        for (String r : List.of("/org/openyabs/kurzfristig/db/V1__short_term_schema.h2.sql", "/org/openyabs/kurzfristig/db/V1__short_term_schema.postgresql.sql",
                "/org/openyabs/kurzfristig/db/V2__seed_statutory_rates.sql")) {
            assertFalse(org.openyabs.kurzfristig.db.SchemaMigrator.load(r).contains("\u00a7"), r);
        }
        for (org.openyabs.kurzfristig.rates.RateEntry e : org.openyabs.kurzfristig.rates.InMemoryStatutoryRates.defaultEntries()) {
            assertFalse((e.legalBasis() + e.description()).contains("\u00a7"), e.key());
        }
        for (org.openyabs.kurzfristig.model.DocumentType d : org.openyabs.kurzfristig.model.DocumentType.values()) {
            assertFalse(d.label().contains("\u00a7"), d.name());
        }
        for (TaxMode m : TaxMode.values()) {
            assertFalse(m.label().contains("\u00a7"), m.name());
        }
        YabsExtension ext = new org.openyabs.kurzfristig.KurzfristigPlugin();
        assertFalse(ext.description().contains("\u00a7"));
    }

    @Test
    void yearEndReport() {
        EmployerSettings s = new EmployerSettings();
        s.betriebsnummer = "12345678";
        Employee anna = employee(1, "rk");
        Employee ben = employee(2, "ev");
        ben.firstName = "Ben";
        ben.priorDaysOtherEmployers = 40;
        ben.priorEmploymentYear = 2026;
        Contract ca = new Contract();
        ca.id = 10;
        ca.startDate = LocalDate.of(2026, 6, 15);
        ca.endDate = LocalDate.of(2026, 7, 10);
        ca.bgHazardClass = "07";
        Contract cb = new Contract();
        cb.id = 20;
        cb.startDate = LocalDate.of(2026, 11, 2);
        cb.endDate = LocalDate.of(2026, 12, 18);
        cb.bgHazardClass = "07";
        PayrollRun a6 = run(1, 10, TaxMode.FLAT_25_PERCENT, true, "600.00", "150.00", "8.25", "7.50", "0", "1.32", "0.90");
        a6.periodMonth = 6;
        a6.periodStart = LocalDate.of(2026, 6, 1);
        a6.periodEnd = a6.periodStart.withDayOfMonth(a6.periodStart.lengthOfMonth());
        a6.totalHours = new BigDecimal("40");
        PayrollRun a7 = run(1, 10, TaxMode.FLAT_25_PERCENT, true, "300.00", "75.00", "4.12", "3.75", "0", "0.66", "0.45");
        a7.periodMonth = 7;
        a7.periodStart = LocalDate.of(2026, 7, 1);
        a7.periodEnd = a7.periodStart.withDayOfMonth(a7.periodStart.lengthOfMonth());
        a7.totalHours = new BigDecimal("20");
        PayrollRun b11 = run(2, 20, TaxMode.INDIVIDUAL_ELSTAM, false, "1500.00", "120.00", "0", "10.80", "12.00", "3.30", "2.25");
        b11.totalHours = new BigDecimal("100");
        PayrollRun b12 = run(2, 20, TaxMode.INDIVIDUAL_ELSTAM, false, "900.00", "40.00", "0", "3.60", "7.20", "1.98", "1.35");
        b12.periodMonth = 12;
        b12.periodStart = LocalDate.of(2026, 12, 1);
        b12.periodEnd = b12.periodStart.withDayOfMonth(b12.periodStart.lengthOfMonth());
        b12.status = "DRAFT";
        b12.lockedAt = null;
        org.openyabs.kurzfristig.export.YearEndReport r = org.openyabs.kurzfristig.export.YearEndReport.build(2026, List.of(
                new org.openyabs.kurzfristig.export.YearEndReport.EmployeeYear(anna, List.of(ca), List.of(a6, a7), 12),
                new org.openyabs.kurzfristig.export.YearEndReport.EmployeeYear(ben, List.of(cb), List.of(b11, b12), 35)), s, 70);

        assertEquals(LocalDate.of(2027, 2, 16), r.uvDeadline());
        assertEquals(LocalDate.of(2027, 2, 28), r.certificateDeadline());
        //one UV report per employee, from the contract dates within the runs
        assertEquals(2, r.uv.size());
        assertEquals(LocalDate.of(2026, 6, 15), r.uv.get(0).from());
        assertEquals(LocalDate.of(2026, 7, 10), r.uv.get(0).to());
        assertEquals(0, new BigDecimal("900.00").compareTo(r.uv.get(0).pay()));
        assertEquals(0, new BigDecimal("60").compareTo(r.uv.get(0).hours()));
        //wage statement: only locked runs, persons per hazard class
        assertEquals(1, r.wageStatement.size());
        assertEquals(0, new BigDecimal("2400.00").compareTo(r.wageStatement.get(0).pay()));
        assertEquals(2, r.wageStatement.get(0).persons());
        //tax certificate only for the individually taxed employee, without the open December run
        assertEquals(1, r.taxCertificates.size());
        assertEquals(0, new BigDecimal("1500.00").compareTo(r.taxCertificates.get(0).gross()));
        assertEquals(0, new BigDecimal("120.00").compareTo(r.taxCertificates.get(0).lohnsteuer()));
        //months
        assertEquals(0, new BigDecimal("150.00").compareTo(r.months.get(5).kz41()));
        assertEquals(0, new BigDecimal("120.00").compareTo(r.months.get(10).kz42()));
        assertEquals(1, r.months.get(11).openRuns());
        assertTrue(r.notes.stream().anyMatch(n -> n.contains("12/2026") && n.contains("nicht festgeschrieben")));
        //days: 35 + 40 prior is above 70
        assertEquals(75, r.days.get(1).total());
        assertTrue(r.notes.stream().anyMatch(n -> n.contains("75 Arbeitstage")));
        assertTrue(r.notes.stream().anyMatch(n -> n.contains("Berufsgenossenschaft")), "UV numbers missing");
        String csv = r.toCsv();
        assertTrue(csv.contains("Abgabegrund 92"));
        assertTrue(csv.contains("07;2400,00;160,00;2"), csv);
    }

    @Test
    void sepaCreditTransferIsValidPain001() throws Exception {
        org.openyabs.kurzfristig.export.SepaCreditTransfer.Debtor d = new org.openyabs.kurzfristig.export.SepaCreditTransfer.Debtor(
                "Café & Bistro GmbH", "DE89 3704 0044 0532 0130 00", "COBADEFFXXX");
        List<org.openyabs.kurzfristig.export.SepaCreditTransfer.Payment> p = List.of(
                new org.openyabs.kurzfristig.export.SepaCreditTransfer.Payment("KB-202611-1-10", "Anna Schäfer", "DE02120300000000202051", "",
                        new BigDecimal("1350"), "Lohn 11/2026 Anna Schäfer"),
                new org.openyabs.kurzfristig.export.SepaCreditTransfer.Payment("KB-202611-2-20", "Jörg Weiß", "DE02 1203 0000 0000 2020 51", "BYLADEM1001",
                        new BigDecimal("868.5"), "Lohn 11/2026"));
        String xml = org.openyabs.kurzfristig.export.SepaCreditTransfer.toXml(d, p, LocalDate.of(2026, 12, 1), LocalDateTime.of(2026, 11, 30, 10, 0));
        javax.xml.validation.SchemaFactory sf = javax.xml.validation.SchemaFactory.newInstance(javax.xml.XMLConstants.W3C_XML_SCHEMA_NS_URI);
        try (java.io.InputStream xsd = getClass().getResourceAsStream("/org/openyabs/kurzfristig/pain.001.001.09.xsd")) {
            sf.newSchema(new javax.xml.transform.stream.StreamSource(xsd)).newValidator()
                    .validate(new javax.xml.transform.stream.StreamSource(new java.io.StringReader(xml)));
        }
        assertTrue(xml.contains("<CtrlSum>2218.50</CtrlSum>"));
        assertTrue(xml.contains("<Cd>SALA</Cd>"));
        assertTrue(xml.contains("<Nm>Joerg Weiss</Nm>"), "SEPA character set");
        assertTrue(xml.contains("<IBAN>DE89370400440532013000</IBAN>"));
        //invalid account, invalid BIC, null execution date, or no payouts: no file
        assertFalse(org.openyabs.kurzfristig.export.SepaCreditTransfer.check(d, List.of(
                new org.openyabs.kurzfristig.export.SepaCreditTransfer.Payment("x", "X", "DE00123", "", BigDecimal.TEN, "x"))).isEmpty());
        assertFalse(org.openyabs.kurzfristig.export.SepaCreditTransfer.check(
                new org.openyabs.kurzfristig.export.SepaCreditTransfer.Debtor("Test", "DE89370400440532013000", "BAD<BIC>"), p).isEmpty());
        assertFalse(org.openyabs.kurzfristig.export.SepaCreditTransfer.check(d, List.of(
                new org.openyabs.kurzfristig.export.SepaCreditTransfer.Payment("x", "X", "DE02120300000000202051", "INVALID", BigDecimal.TEN, "x"))).isEmpty());
        assertFalse(org.openyabs.kurzfristig.export.SepaCreditTransfer.check(d, List.of()).isEmpty());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> org.openyabs.kurzfristig.export.SepaCreditTransfer.toXml(d, p, null, LocalDateTime.of(2026, 11, 30, 10, 0)));
    }

    @Test
    void bankDays() {
        assertEquals(LocalDate.of(2026, 4, 5), BankDays.easterSunday(2026));
        assertEquals(LocalDate.of(2027, 3, 28), BankDays.easterSunday(2027));
        assertEquals(LocalDate.of(2026, 12, 28), BankDays.nthLastBankDay(2026, 12, 3), "24., 25., 26., 31. are no bank days");
    }

    @Test
    void templatesUseOnlyEnglishCatalogKeys() throws Exception {
        Set<String> used = new HashSet<>();
        for (String t : TemplateFields.TEMPLATES) {
            String text = ShortTermService.builtInTemplate(t);
            assertTrue(text.contains("<office:document"), t);
            List<String> keys = PlaceholderCatalog.keysIn(text);
            assertFalse(keys.isEmpty(), t);
            for (String k : keys) {
                assertTrue(k.matches("[a-z][A-Za-z0-9]*(\\.[a-z][A-Za-z0-9]*)+"), "English identifier: " + k);
                assertTrue(PlaceholderCatalog.contains(k), t + ": placeholder not in the reference table: " + k);
            }
            //no placeholder-like text with umlauts or other syntax slipped through
            assertFalse(text.matches("(?s).*\\[[^\\]\\s]*[äöüÄÖÜß][^\\]\\s]*\\].*"), t);
            used.addAll(keys);
        }
        for (PlaceholderCatalog.Placeholder p : PlaceholderCatalog.all()) {
            assertTrue(used.contains(p.key()), "catalog key used in a template: " + p.key());
        }
        assertTrue(PlaceholderCatalog.markdownTable().contains("| `[payroll.netPayout]` | Auszahlungsbetrag |"));
    }

    @Test
    void renderedTemplatesHaveNoMissingValues() throws Exception {
        EmployerSettings s = new EmployerSettings();
        Employee e = employee(1, "rk");
        Contract c = new Contract();
        c.id = 10;
        c.contractNumber = "KB-2026-0001";
        c.startDate = LocalDate.of(2026, 11, 2);
        c.endDate = LocalDate.of(2026, 11, 20);
        c.agreedHourlyWage = new BigDecimal("15.00");
        PayrollRun r = run(1, 10, TaxMode.FLAT_25_PERCENT, true, "90.00", "22.50", "1.23", "1.12", "0", "0.20", "0.14");
        List<WorkLog> logs = List.of(new WorkLog(LocalDate.of(2026, 11, 2), java.time.LocalTime.of(10, 0), java.time.LocalTime.of(16, 30), 30, new BigDecimal("15.00")));
        logs.get(0).netHours = new BigDecimal("6.00");
        logs.get(0).grossDayWage = new BigDecimal("90.00");

        TemplateRenderer p = new TemplateRenderer();
        String payslip = p.render(ShortTermService.builtInTemplate(TemplateFields.TEMPLATE_PAYSLIP),
                TemplateFields.payslip(s, e, c, r, LocalDate.of(2026, 12, 1)), Map.of());
        assertTrue(p.missing().isEmpty(), "payslip: " + p.missing());
        assertTrue(payslip.contains("Schäfer, Anna"));

        TemplateRenderer t = new TemplateRenderer();
        String ts = t.render(ShortTermService.builtInTemplate(TemplateFields.TEMPLATE_TIMESHEET),
                TemplateFields.timesheet(s, e, c, r, logs, new BigDecimal("13.90"), LocalDate.of(2026, 12, 1)),
                Map.of("workLogs", TemplateFields.workLogRows(logs)));
        assertTrue(t.missing().isEmpty(), "timesheet: " + t.missing());
        assertTrue(ts.contains("02.11.2026") && ts.contains("10:00") && ts.contains("16:30"));

        TemplateRenderer q = new TemplateRenderer();
        String quest = q.render(ShortTermService.builtInTemplate(TemplateFields.TEMPLATE_QUESTIONNAIRE),
                TemplateFields.questionnaire(s, e, c, LocalDate.of(2026, 12, 1)), Map.of());
        assertTrue(q.missing().isEmpty(), "questionnaire: " + q.missing());

        byte[] odt = TemplateRenderer.toOdt(payslip);
        assertEquals('P', odt[0]);
        assertEquals('K', odt[1]);

        TemplateRenderer l = new TemplateRenderer();
        String account = l.render(ShortTermService.builtInTemplate(TemplateFields.TEMPLATE_PAYROLL_ACCOUNT),
                TemplateFields.payrollAccount(s, e, 2026, List.of(r), 10, LocalDate.of(2027, 1, 15)),
                Map.of("accountRows", TemplateFields.accountRows(List.of(r), List.of(c))));
        assertTrue(l.missing().isEmpty(), "payroll account: " + l.missing());
        assertTrue(account.contains("Lohnkonto 2026") && account.contains("KB-2026-0001"));

        //the payroll records are archived as PDF: all templates must convert
        for (String doc : List.of(payslip, ts, quest, account)) {
            java.io.ByteArrayOutputStream pdf = new java.io.ByteArrayOutputStream();
            TemplateRenderer.toPdf(doc, pdf);
            assertTrue(new String(pdf.toByteArray(), 0, 5, StandardCharsets.US_ASCII).startsWith("%PDF-"));
        }
    }

    @Test
    void pluginIsFoundByServiceLoader() {
        boolean found = false;
        for (YabsExtension x : ServiceLoader.load(YabsExtension.class)) {
            if (KurzfristigPlugin.ID.equals(x.id())) {
                found = true;
            }
        }
        assertTrue(found);
    }
}
