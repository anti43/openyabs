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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openyabs.kurzfristig.calc.PayrollResult;
import org.openyabs.kurzfristig.db.AuditLog;
import org.openyabs.kurzfristig.db.SchemaMigrator;
import org.openyabs.kurzfristig.db.ShortTermRepository;
import org.openyabs.kurzfristig.model.ArchivedDocument;
import org.openyabs.kurzfristig.model.Contract;
import org.openyabs.kurzfristig.model.DocumentType;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.model.EmployerSettings;
import org.openyabs.kurzfristig.model.PayrollRun;
import org.openyabs.kurzfristig.model.StatusGroup;
import org.openyabs.kurzfristig.model.TaxMode;
import org.openyabs.kurzfristig.model.WorkLog;
import org.openyabs.kurzfristig.model.WorkLogStatus;
import org.openyabs.kurzfristig.rates.InMemoryStatutoryRates;
import org.openyabs.kurzfristig.rates.RateEntry;
import org.openyabs.kurzfristig.rates.RateKeys;
import org.openyabs.kurzfristig.service.ShortTermService;

/**
 * Migrations (H2, PostgreSQL script in H2's PostgreSQL mode), repository,
 * GoBD locking, audit chain and archive of the short-term employment plugin.
 */
class ShortTermPersistenceTest {

    @TempDir
    Path tmp;

    static Connection h2() throws Exception {
        Connection c = DriverManager.getConnection("jdbc:h2:mem:kb" + UUID.randomUUID().toString().replace("-", "") + ";DB_CLOSE_DELAY=-1");
        SchemaMigrator.migrate(c);
        return c;
    }

    static EmployerSettings employer() {
        EmployerSettings s = new EmployerSettings();
        s.employerName = "Café Sonnenschein GmbH";
        s.employerStreet = "Marktplatz 3";
        s.employerZip = "79098";
        s.employerCity = "Freiburg";
        s.betriebsnummer = "12345678";
        s.taxNumber = "06/123/45678";
        s.employeeCount = 8;
        return s;
    }

    static long[] seed(ShortTermRepository repo, LocalDate from, LocalDate to, int days) throws Exception {
        Employee e = new Employee();
        e.firstName = "Jonas";
        e.lastName = "Müller";
        e.birthDate = LocalDate.of(2004, 3, 12);
        e.street = "Bertoldstr. 5";
        e.zip = "79098";
        e.city = "Freiburg";
        e.taxId = "86095742719";
        e.iban = "DE89370400440532013000";
        e.statusGroup = StatusGroup.STUDENT;
        e.priorEmploymentYear = from.getYear();
        e.healthInsurer = "AOK Baden-Württemberg";
        repo.saveEmployee(e);
        Contract c = new Contract();
        c.employeeId = e.id;
        c.startDate = from;
        c.endDate = to;
        c.agreedHourlyWage = new BigDecimal("15.00");
        c.taxMode = TaxMode.FLAT_25_PERCENT;
        c.sofortmeldungRequired = true;
        c.jobDescription = "Servicekraft";
        c.exceeds4Weeks = c.spansMoreThan4Weeks();
        repo.saveContract(c);
        LocalDate d = from;
        int n = 0;
        while (n < days) {
            if (d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY) {
                WorkLog w = new WorkLog(d, LocalTime.of(10, 0), LocalTime.of(16, 30), 30, c.agreedHourlyWage);
                w.contractId = c.id;
                w.employeeId = e.id;
                n++;
                w.netHours = new BigDecimal("6.00");
                w.grossDayWage = new BigDecimal("90.00");
                repo.saveWorkLog(w);
            }
            d = d.plusDays(1);
        }
        return new long[]{e.id, c.id};
    }

    @Test
    void migrationsAreIdempotentAndSeedTheStatutoryValues() throws Exception {
        try (Connection c = h2()) {
            assertEquals(3, SchemaMigrator.migrate(c), "second run applies nothing");
            assertEquals(3, SchemaMigrator.currentVersion(c));
            ShortTermRepository repo = new ShortTermRepository(c, "test");
            List<RateEntry> db = repo.listRates();
            List<RateEntry> defaults = InMemoryStatutoryRates.defaultEntries();
            assertEquals(defaults.size(), db.size());
            Map<String, BigDecimal> dbValues = db.stream().collect(Collectors.toMap(r -> r.key() + "@" + r.validFrom(), RateEntry::value));
            for (RateEntry d : defaults) {
                BigDecimal v = dbValues.get(d.key() + "@" + d.validFrom());
                assertNotNull(v, "seed has " + d.key() + " " + d.validFrom());
                assertEquals(0, d.value().compareTo(v), d.key());
            }
            InMemoryStatutoryRates rates = repo.loadRates();
            assertEquals(0, new BigDecimal("13.90").compareTo(rates.value(RateKeys.MIN_WAGE_HOURLY, LocalDate.of(2026, 12, 31))));
            assertEquals(0, new BigDecimal("14.60").compareTo(rates.value(RateKeys.MIN_WAGE_HOURLY, LocalDate.of(2027, 1, 1))));
            assertEquals(0, new BigDecimal("633.00").compareTo(rates.value(RateKeys.GERINGFUEGIGKEITSGRENZE_MONTHLY, LocalDate.of(2027, 6, 1))));

            //a change of the law is a new row, effective from its date
            repo.addRate(new RateEntry(0, RateKeys.MIN_WAGE_HOURLY, LocalDate.of(2027, 7, 1), new BigDecimal("15.00"), "EUR", "test", "test"));
            assertEquals(0, new BigDecimal("14.60").compareTo(repo.loadRates().value(RateKeys.MIN_WAGE_HOURLY, LocalDate.of(2027, 6, 30))));
            assertEquals(0, new BigDecimal("15.00").compareTo(repo.loadRates().value(RateKeys.MIN_WAGE_HOURLY, LocalDate.of(2027, 7, 1))));
        }
    }

    @Test
    void postgresScriptRunsInPostgresMode() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:h2:mem:pg" + UUID.randomUUID().toString().replace("-", "") + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE");
                Statement st = c.createStatement()) {
            for (String sql : SchemaMigrator.split(SchemaMigrator.load("/org/openyabs/kurzfristig/db/V1__short_term_schema.postgresql.sql"))) {
                st.execute(sql);
            }
            for (String sql : SchemaMigrator.split(SchemaMigrator.load("/org/openyabs/kurzfristig/db/V2__seed_statutory_rates.sql"))) {
                st.execute(sql);
            }
            try (var rs = st.executeQuery("SELECT COUNT(*) FROM payroll_statutory_rates")) {
                rs.next();
                assertEquals(InMemoryStatutoryRates.defaultEntries().size(), rs.getInt(1));
            }
        }
        String h2 = SchemaMigrator.load("/org/openyabs/kurzfristig/db/V1__short_term_schema.h2.sql");
        String pg = SchemaMigrator.load("/org/openyabs/kurzfristig/db/V1__short_term_schema.postgresql.sql");
        for (String table : List.of("payroll_statutory_rates", "short_term_employee", "short_term_contract", "short_term_work_log",
                "short_term_payroll_run", "short_term_entgeltunterlage", "short_term_audit_log")) {
            assertTrue(h2.contains("CREATE TABLE " + table + " "), table);
            assertTrue(pg.contains("CREATE TABLE " + table + " "), table);
        }
    }

    @Test
    void payrollIsLockedGobdCompliantAndArchived() throws Exception {
        try (Connection c = h2()) {
            ShortTermRepository repo = new ShortTermRepository(c, "lohnbuero");
            long[] ids = seed(repo, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 19), 10);
            ShortTermService svc = new ShortTermService(repo, tmp.toFile(), ShortTermPersistenceTest::employer);
            assertFalse(svc.archive().missingTypes(ids[0], false).contains(DocumentType.PAYROLL_ACCOUNT),
                    "annual payroll account is not missing before any payroll run exists");

            //drafts can not be locked
            List<WorkLog> logs = repo.listWorkLogsOfPeriod(ids[1], 2026, 6);
            assertEquals(10, logs.size());
            PayrollResult draft = svc.calculate(ids[1], 2026, 6, null, null);
            assertFalse(draft.canLock());
            assertTrue(draft.checks.has("LOG_DRAFT"));
            assertThrows(IllegalStateException.class, () -> svc.lock(ids[1], 2026, 6, null, null));

            assertEquals(10, repo.approveWorkLogs(logs.stream().map(w -> w.id).toList()));
            PayrollResult r = svc.calculate(ids[1], 2026, 6, null, null);
            assertTrue(r.canLock(), r.checks.asText());
            assertEquals(0, new BigDecimal("900.00").compareTo(r.run.grossWage));

            List<ArchivedDocument> docs = svc.lock(ids[1], 2026, 6, null, null);
            assertEquals(2, docs.size());
            PayrollRun run = repo.findRun(ids[1], 2026, 6);
            assertTrue(run.isLocked());
            assertEquals(64, run.contentHash.length());
            assertTrue(repo.verifyRun(run.id));

            assertFalse(svc.archive().missingTypes(ids[0], true, LocalDate.of(2026, 12, 31)).contains(DocumentType.PAYROLL_ACCOUNT),
                    "the payroll account of a year is not missing before the year is over");
            assertTrue(svc.archive().missingTypes(ids[0], true, LocalDate.of(2027, 1, 2)).contains(DocumentType.PAYROLL_ACCOUNT),
                    "after the year end the payroll account is missing until it is archived");

            //year end: payroll account archived once (document type added by migration 3), annual values, payouts
            List<ArchivedDocument> accounts = svc.archivePayrollAccounts(2026, false);
            assertEquals(1, accounts.size());
            assertEquals(DocumentType.PAYROLL_ACCOUNT, accounts.get(0).documentType);
            assertTrue(svc.archive().verify(accounts.get(0)));
            assertTrue(svc.archivePayrollAccounts(2026, false).isEmpty(), "archived only once");
            assertFalse(svc.archive().missingTypes(ids[0], true, LocalDate.of(2027, 1, 2)).contains(DocumentType.PAYROLL_ACCOUNT));
            org.openyabs.kurzfristig.export.YearEndReport year = svc.yearEnd(2026);
            assertEquals(1, year.uv.size());
            assertEquals(0, new BigDecimal("900.00").compareTo(year.uv.get(0).pay()));
            assertEquals(0, new BigDecimal("900.00").compareTo(year.months.get(5).gross()));
            assertTrue(year.taxCertificates.isEmpty(), "flat-taxed wages are not certified");
            assertTrue(svc.exportYear(2026, tmp.resolve("jahr").toFile()).isFile());
            List<org.openyabs.kurzfristig.export.SepaCreditTransfer.Payment> pay = svc.payouts(2026, 6);
            assertEquals(1, pay.size());
            assertEquals(0, run.netPayout.compareTo(pay.get(0).amount()));
            assertThrows(IllegalStateException.class, () -> svc.exportSepa(2026, 6, LocalDate.of(2026, 7, 1), tmp.toFile()),
                    "no payout account configured");
            EmployerSettings withAccount = employer();
            withAccount.payoutIban = "DE02120300000000202051";
            ShortTermService svc2 = new ShortTermService(repo, tmp.toFile(), () -> withAccount);
            String xml = Files.readString(svc2.exportSepa(2026, 6, LocalDate.of(2026, 7, 1), tmp.resolve("sepa").toFile()).toPath());
            assertTrue(xml.contains("<CtrlSum>" + run.netPayout.setScale(2).toPlainString() + "</CtrlSum>"), xml);

            //all time records of the run are locked and can not be changed or deleted
            for (WorkLog w : repo.listWorkLogsOfPeriod(ids[1], 2026, 6)) {
                assertEquals(WorkLogStatus.LOCKED, w.status);
                assertEquals(run.id, w.payrollRunId);
                w.breakMinutes = 0;
                w.status = WorkLogStatus.APPROVED;
                assertThrows(ShortTermRepository.LockedException.class, () -> repo.saveWorkLog(w));
                assertThrows(ShortTermRepository.LockedException.class, () -> repo.deleteWorkLog(w.id));
            }
            //adding a new time record into an already-locked month is also blocked to preserve GoBD hash integrity
            WorkLog extra = new WorkLog(LocalDate.of(2026, 6, 22), LocalTime.of(9, 0), LocalTime.of(13, 0), 0, new BigDecimal("15.00"));
            extra.contractId = ids[1];
            extra.employeeId = ids[0];
            assertThrows(ShortTermRepository.LockedException.class, () -> repo.saveWorkLog(extra));
            assertTrue(repo.verifyRun(run.id), "locked run hash remains intact");
            //the run can not be recalculated or locked again
            assertThrows(ShortTermRepository.LockedException.class, () -> repo.saveDraftRun(r.run));
            assertThrows(ShortTermRepository.LockedException.class, () -> repo.lockRun(run.id));
            //the payroll terms of the contract are frozen
            Contract k = repo.findContract(ids[1]);
            k.agreedHourlyWage = new BigDecimal("16.00");
            assertThrows(ShortTermRepository.LockedException.class, () -> repo.saveContract(k));

            //archive: checksums, retention, tamper detection
            for (ArchivedDocument d : docs) {
                assertTrue(svc.archive().verify(d), d.storagePath);
                assertEquals(64, d.sha256.length());
            }
            ArchivedDocument payslip = docs.stream().filter(d -> d.documentType == DocumentType.PAYSLIP).findFirst().orElseThrow();
            assertEquals(LocalDate.now().getYear() + 8, payslip.retainUntil.getYear());
            assertTrue(svc.archive().verifyAll(ids[0]).isEmpty());
            File f = svc.archive().file(payslip);
            f.setWritable(true);
            Files.write(f.toPath(), new byte[]{1, 2, 3});
            assertFalse(svc.archive().verify(payslip));
            assertEquals(1, svc.archive().verifyAll(ids[0]).size());
            assertTrue(svc.archive().missingTypes(ids[0], true).contains(DocumentType.PERSONALFRAGEBOGEN));
            assertFalse(svc.archive().missingTypes(ids[0], false).contains(DocumentType.PAYROLL_ACCOUNT),
                    "annual payroll account is not missing before any payroll run exists");

            //the change log is complete and intact
            assertTrue(AuditLog.verify(c).isEmpty(), AuditLog.verify(c).toString());
            try (Statement st = c.createStatement()) {
                st.executeUpdate("UPDATE short_term_audit_log SET new_values = 'manipuliert' WHERE id = 3");
            }
            assertFalse(AuditLog.verify(c).isEmpty(), "a changed entry is detected");
        }
    }

    @Test
    void dialectMysqlAdaptsLargeVarcharsAndChecksumsNormalizeLineEndings() {
        String h2 = SchemaMigrator.load("/org/openyabs/kurzfristig/db/V1__short_term_schema.h2.sql");
        String mysql = org.openyabs.kurzfristig.db.Dialect.MYSQL.adapt(h2);
        assertFalse(mysql.contains("GENERATED BY DEFAULT AS IDENTITY"));
        assertFalse(mysql.contains("VARCHAR(16000)"));
        assertFalse(mysql.contains("VARCHAR(4000)"));
        assertTrue(mysql.contains("AUTO_INCREMENT"));
        assertTrue(mysql.contains("TEXT"));
        assertEquals(SchemaMigrator.sha256("SELECT 1;\nSELECT 2;\n"), SchemaMigrator.sha256("SELECT 1;\r\nSELECT 2;\r\n"));

        RateEntry rate = new RateEntry(7, RateKeys.MIN_WAGE_HOURLY, LocalDate.of(2027, 7, 1), new BigDecimal("15.00"), "EUR", "basis", "desc");
        String described = AuditLog.describe(rate);
        assertTrue(described.contains("key=min_wage_hourly"), described);
        assertTrue(described.contains("value=15.00"), described);
    }

    @Test
    void documentsAreGeneratedFromTheTemplates() throws Exception {
        try (Connection c = h2()) {
            ShortTermRepository repo = new ShortTermRepository(c, "test");
            long[] ids = seed(repo, LocalDate.of(2026, 6, 1), LocalDate.of(2026, 6, 19), 3);
            repo.approveWorkLogs(repo.listWorkLogsOfPeriod(ids[1], 2026, 6).stream().map(w -> w.id).toList());
            ShortTermService svc = new ShortTermService(repo, tmp.toFile(), ShortTermPersistenceTest::employer);
            PayrollResult r = svc.calculate(ids[1], 2026, 6, null, null);
            File odt = svc.timesheet(r.run.id, false);
            assertTrue(odt.getName().endsWith(".odt"));
            assertTrue(odt.length() > 500);
            File q = svc.questionnaire(ids[0], ids[1], false);
            assertTrue(q.isFile());
            File pdfOrOdt = svc.payslip(r.run.id, true);
            assertTrue(pdfOrOdt.isFile() && pdfOrOdt.length() > 500);

            //customized templates in the plugin folder win
            svc.exportTemplates();
            File custom = new File(svc.templateFolder(), "payslip_short_term.fodt");
            assertTrue(custom.isFile());
            String t = Files.readString(custom.toPath()).replace("Entgeltabrechnung für", "Lohnabrechnung für");
            Files.writeString(custom.toPath(), t);
            assertTrue(svc.template("payslip_short_term").contains("Lohnabrechnung für"));
        }
    }
}
