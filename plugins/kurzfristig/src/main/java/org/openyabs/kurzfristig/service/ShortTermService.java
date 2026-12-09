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
package org.openyabs.kurzfristig.service;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.openyabs.kurzfristig.archive.DocumentArchive;
import org.openyabs.kurzfristig.calc.CheckResult;
import org.openyabs.kurzfristig.calc.PayrollInput;
import org.openyabs.kurzfristig.calc.PayrollResult;
import org.openyabs.kurzfristig.calc.ShortTermPayrollCalculator;
import org.openyabs.kurzfristig.db.ShortTermRepository;
import org.openyabs.kurzfristig.docs.TemplateFields;
import org.openyabs.kurzfristig.docs.TemplateRenderer;
import org.openyabs.kurzfristig.export.DatevLohnExport;
import org.openyabs.kurzfristig.export.PortalHandoverReport;
import org.openyabs.kurzfristig.export.SepaCreditTransfer;
import org.openyabs.kurzfristig.export.YearEndReport;
import org.openyabs.kurzfristig.model.ArchivedDocument;
import org.openyabs.kurzfristig.model.Contract;
import org.openyabs.kurzfristig.model.DocumentType;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.model.EmployerSettings;
import org.openyabs.kurzfristig.model.PayrollRun;
import org.openyabs.kurzfristig.model.WorkLog;
import org.openyabs.kurzfristig.rates.RateKeys;

/**
 * The workflows of the plugin on top of repository, calculator, archive,
 * templates and exports. Used by the UI and the wizards; free of Swing.
 */
public final class ShortTermService {

    public static final String TEMPLATE_BASE = "/org/openyabs/kurzfristig/templates/";

    private final ShortTermRepository repo;
    private final DocumentArchive archive;
    private final File outputFolder;
    private final File templateFolder;
    private final Supplier<EmployerSettings> settings;

    /**
     * @param repo the repository
     * @param dataFolder the folder of the plugin (archive, documents,
     * customized templates)
     * @param settings supplies the employer settings
     */
    public ShortTermService(ShortTermRepository repo, File dataFolder, Supplier<EmployerSettings> settings) {
        this.repo = repo;
        this.archive = new DocumentArchive(new File(dataFolder, "entgeltunterlagen"), repo);
        this.outputFolder = new File(dataFolder, "dokumente");
        this.templateFolder = new File(dataFolder, "vorlagen");
        this.settings = settings;
    }

    public ShortTermRepository repo() {
        return repo;
    }

    public DocumentArchive archive() {
        return archive;
    }

    public EmployerSettings settings() {
        return settings.get();
    }

    public File templateFolder() {
        return templateFolder;
    }

    public ShortTermPayrollCalculator calculator() throws SQLException {
        return new ShortTermPayrollCalculator(repo.loadRates());
    }

    // ------------------------------------------------------------------ time records

    /**
     * Calculates and saves a time record.
     *
     * @return the findings of the record (breaks, minimum wage ...)
     */
    public CheckResult saveWorkLog(WorkLog w) throws SQLException {
        Employee e = repo.findEmployee(w.employeeId);
        Contract c = repo.findContract(w.contractId);
        if (w.hourlyRateApplied == null || w.hourlyRateApplied.signum() == 0) {
            w.hourlyRateApplied = c.agreedHourlyWage;
        }
        ShortTermPayrollCalculator calc = calculator();
        CheckResult r = calc.applyWorkTime(w, e);
        if (!c.covers(w.workDate)) {
            r.add(org.openyabs.kurzfristig.calc.Finding.error("LOG_CONTRACT", "Der Tag liegt außerhalb der Vertragslaufzeit " + c + "."));
            return r;
        }
        r.addAll(calc.checkMinimumWage(e, w.hourlyRateApplied, w.workDate));
        if (!r.hasErrors()) {
            repo.saveWorkLog(w);
        }
        return r;
    }

    // ------------------------------------------------------------------ payroll

    /**
     * Collects the input of a monthly run.
     */
    public PayrollInput input(long contractId, int year, int month, BigDecimal elstamLst, BigDecimal elstamSoli) throws SQLException {
        Contract c = repo.findContract(contractId);
        Employee e = repo.findEmployee(c.employeeId);
        PayrollInput in = new PayrollInput();
        in.employee = e;
        in.contract = c;
        in.allContracts = repo.listContracts(e.id);
        in.periodLogs = repo.listWorkLogsOfPeriod(contractId, year, month);
        in.workDatesInYear.addAll(repo.workDatesInYear(e.id, year));
        in.contractWorkDates.addAll(repo.workDatesOfContract(contractId));
        in.employer = settings.get();
        in.year = year;
        in.month = month;
        in.elstamLohnsteuer = elstamLst;
        in.elstamSoli = elstamSoli;
        return in;
    }

    /**
     * Calculates a run and saves it as draft (unless locked already).
     */
    public PayrollResult calculate(long contractId, int year, int month, BigDecimal elstamLst, BigDecimal elstamSoli) throws SQLException {
        PayrollResult r = calculator().calculate(input(contractId, year, month, elstamLst, elstamSoli));
        PayrollRun existing = repo.findRun(contractId, year, month);
        if (existing == null || !existing.isLocked()) {
            repo.saveDraftRun(r.run);
        } else {
            r.run.id = existing.id;
        }
        return r;
    }

    /**
     * Locks a run after a fresh calculation without errors, then creates the
     * payslip and the time sheet and archives both.
     *
     * @return the archived documents
     * @throws IllegalStateException with the errors if the run can not be
     * locked
     */
    public List<ArchivedDocument> lock(long contractId, int year, int month, BigDecimal elstamLst, BigDecimal elstamSoli) throws Exception {
        PayrollResult r = calculate(contractId, year, month, elstamLst, elstamSoli);
        if (!r.canLock()) {
            StringBuilder sb = new StringBuilder("Festschreibung nicht möglich:\n");
            r.checks.errors().forEach(f -> sb.append("• ").append(f.message()).append('\n'));
            throw new IllegalStateException(sb.toString());
        }
        PayrollRun locked = repo.lockRun(r.run.id);
        List<ArchivedDocument> docs = new ArrayList<>();
        docs.add(archive.archive(locked.employeeId, locked.contractId, locked.id, DocumentType.PAYSLIP,
                "Entgeltabrechnung " + locked.periodLabel(), payslip(locked.id, true)));
        docs.add(archive.archive(locked.employeeId, locked.contractId, locked.id, DocumentType.TIME_SHEET,
                "Arbeitszeitnachweis " + locked.periodLabel(), timesheet(locked.id, true)));
        return docs;
    }

    // ------------------------------------------------------------------ documents

    /**
     * @return the template text: a customized copy in the folder
     * {@code vorlagen} of the plugin wins over the built-in one
     */
    public String template(String name) throws IOException {
        File custom = new File(templateFolder, name + ".fodt");
        if (custom.isFile()) {
            return Files.readString(custom.toPath(), StandardCharsets.UTF_8);
        }
        return builtInTemplate(name);
    }

    public static String builtInTemplate(String name) throws IOException {
        try (InputStream in = ShortTermService.class.getResourceAsStream(TEMPLATE_BASE + name + ".fodt")) {
            if (in == null) {
                throw new IOException("Vorlage fehlt: " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * Copies the built-in templates into the folder {@code vorlagen} (for
     * customizing them in LibreOffice); existing copies are kept.
     */
    public File exportTemplates() throws IOException {
        Files.createDirectories(templateFolder.toPath());
        for (String t : TemplateFields.TEMPLATES) {
            File f = new File(templateFolder, t + ".fodt");
            if (!f.exists()) {
                Files.writeString(f.toPath(), builtInTemplate(t), StandardCharsets.UTF_8);
            }
        }
        return templateFolder;
    }

    public File payslip(long runId, boolean pdf) throws Exception {
        PayrollRun r = repo.findRun(runId);
        Contract c = repo.findContract(r.contractId);
        Employee e = repo.findEmployee(r.employeeId);
        Map<String, Object> f = TemplateFields.payslip(settings.get(), e, c, r, LocalDate.now());
        return write(TemplateFields.TEMPLATE_PAYSLIP, f, Map.of(), "Entgeltabrechnung_" + r.periodYear + "-" + String.format("%02d", r.periodMonth)
                + "_" + fileSafe(e.lastName) + "_" + c.id, pdf);
    }

    public File timesheet(long runId, boolean pdf) throws Exception {
        PayrollRun r = repo.findRun(runId);
        Contract c = repo.findContract(r.contractId);
        Employee e = repo.findEmployee(r.employeeId);
        List<WorkLog> logs = repo.listWorkLogs(c.id, r.periodStart, r.periodEnd);
        BigDecimal minWage = repo.loadRates().value(RateKeys.MIN_WAGE_HOURLY, r.periodStart);
        Map<String, Object> f = TemplateFields.timesheet(settings.get(), e, c, r, logs, minWage, LocalDate.now());
        return write(TemplateFields.TEMPLATE_TIMESHEET, f, Map.of("workLogs", TemplateFields.workLogRows(logs)),
                "Arbeitszeitnachweis_" + r.periodYear + "-" + String.format("%02d", r.periodMonth) + "_" + fileSafe(e.lastName) + "_" + c.id, pdf);
    }

    public File questionnaire(long employeeId, Long contractId, boolean pdf) throws Exception {
        Employee e = repo.findEmployee(employeeId);
        Contract c = contractId == null ? null : repo.findContract(contractId);
        Map<String, Object> f = TemplateFields.questionnaire(settings.get(), e, c, LocalDate.now());
        return write(TemplateFields.TEMPLATE_QUESTIONNAIRE, f, Map.of(), "Personalfragebogen_" + fileSafe(e.lastName) + "_" + e.id, pdf);
    }

    private File write(String template, Map<String, Object> fields, Map<String, List<Map<String, ?>>> lists, String baseName, boolean pdf) throws Exception {
        String filled = new TemplateRenderer().render(template(template), fields, lists);
        Files.createDirectories(outputFolder.toPath());
        String stamp = "_" + LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        if (pdf) {
            File out = new File(outputFolder, baseName + stamp + ".pdf");
            try {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                TemplateRenderer.toPdf(filled, bos);
                Files.write(out.toPath(), bos.toByteArray());
                return out;
            } catch (Throwable t) {
                mpv5.logging.Log.Debug(ShortTermService.class, t);
                //no PDF converter: the ODF document instead
            }
        }
        File out = new File(outputFolder, baseName + stamp + ".odt");
        Files.write(out.toPath(), TemplateRenderer.toOdt(filled));
        return out;
    }

    static String fileSafe(String s) {
        String t = (s == null ? "" : s).replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("Ä", "Ae")
                .replace("Ö", "Oe").replace("Ü", "Ue").replace("ß", "ss").replaceAll("[^A-Za-z0-9-]", "_");
        return t.isEmpty() ? "x" : t;
    }

    // ------------------------------------------------------------------ exports

    public PortalHandoverReport handover(int year, int month) throws SQLException {
        List<PortalHandoverReport.Item> items = new ArrayList<>();
        for (Contract c : repo.listContractsInMonth(year, month)) {
            items.add(new PortalHandoverReport.Item(repo.findEmployee(c.employeeId), c, repo.findRun(c.id, year, month)));
        }
        return PortalHandoverReport.build(year, month, items, settings.get());
    }

    /**
     * @return the DATEV bookings of the locked runs of a month
     */
    public List<DatevLohnExport.Booking> datevBookings(int year, int month) throws SQLException {
        List<DatevLohnExport.Entry> entries = new ArrayList<>();
        for (PayrollRun r : repo.listRuns(year, month)) {
            if (r.isLocked()) {
                entries.add(new DatevLohnExport.Entry(repo.findEmployee(r.employeeId), r));
            }
        }
        return DatevLohnExport.bookings(entries, settings.get());
    }

    public String datevCsv(int year, int month) throws SQLException {
        return DatevLohnExport.render(DatevLohnExport.Header.fromYabsSettings(settings.get()), year, month,
                datevBookings(year, month), LocalDateTime.now());
    }

    /**
     * Writes the DATEV file and the hand-over report of a month into a folder.
     *
     * @return the files
     */
    public List<File> exportMonth(int year, int month, File folder) throws Exception {
        Files.createDirectories(folder.toPath());
        File datev = new File(folder, DatevLohnExport.fileName(year, month));
        Files.write(datev.toPath(), DatevLohnExport.encode(datevCsv(year, month)));
        PortalHandoverReport rep = handover(year, month);
        File csv = new File(folder, rep.fileName());
        Files.write(csv.toPath(), rep.toCsvBytes());
        return List.of(datev, csv);
    }

    // ------------------------------------------------------------------ payouts

    /**
     * @return the net payouts of the locked runs of a month (amount above zero)
     */
    public List<SepaCreditTransfer.Payment> payouts(int year, int month) throws SQLException {
        List<SepaCreditTransfer.Payment> out = new ArrayList<>();
        for (PayrollRun r : repo.listRuns(year, month)) {
            if (!r.isLocked() || r.netPayout.signum() <= 0) {
                continue;
            }
            Employee e = repo.findEmployee(r.employeeId);
            String holder = e.accountHolder == null || e.accountHolder.isBlank() ? e.firstName + " " + e.lastName : e.accountHolder;
            out.add(new SepaCreditTransfer.Payment("KB-" + year + String.format("%02d", month) + "-" + r.employeeId + "-" + r.contractId,
                    holder, e.iban, e.bic, r.netPayout, "Lohn " + r.periodLabel() + " " + e.firstName + " " + e.lastName + " Pers.-Nr. " + e.personnelNumber));
        }
        return out;
    }

    public SepaCreditTransfer.Debtor payoutAccount() {
        EmployerSettings s = settings.get();
        String name = s.payoutAccountHolder == null || s.payoutAccountHolder.isBlank() ? s.employerName : s.payoutAccountHolder;
        return new SepaCreditTransfer.Debtor(name, s.payoutIban, s.payoutBic);
    }

    /**
     * Writes the SEPA credit transfer file of the payouts of a month.
     */
    public File exportSepa(int year, int month, LocalDate execution, File folder) throws Exception {
        String xml = SepaCreditTransfer.toXml(payoutAccount(), payouts(year, month), execution, LocalDateTime.now());
        Files.createDirectories(folder.toPath());
        File f = new File(folder, SepaCreditTransfer.fileName(year, month));
        Files.write(f.toPath(), xml.getBytes(StandardCharsets.UTF_8));
        return f;
    }

    // ------------------------------------------------------------------ year end

    /**
     * @return the locked runs of an employee in a year, by month
     */
    public List<PayrollRun> lockedRuns(long employeeId, int year) throws SQLException {
        List<PayrollRun> out = new ArrayList<>();
        for (PayrollRun r : repo.listRunsOfEmployee(employeeId)) {
            if (r.periodYear == year && r.isLocked()) {
                out.add(r);
            }
        }
        out.sort(java.util.Comparator.comparingInt((PayrollRun r) -> r.periodMonth).thenComparingLong(r -> r.contractId));
        return out;
    }

    public YearEndReport yearEnd(int year) throws SQLException {
        List<YearEndReport.EmployeeYear> list = new ArrayList<>();
        for (Employee e : repo.listEmployees(false)) {
            List<PayrollRun> runs = new ArrayList<>();
            for (PayrollRun r : repo.listRunsOfEmployee(e.id)) {
                if (r.periodYear == year) {
                    runs.add(r);
                }
            }
            int days = repo.workDatesInYear(e.id, year).size();
            if (!runs.isEmpty() || days > 0) {
                list.add(new YearEndReport.EmployeeYear(e, repo.listContracts(e.id), runs, days));
            }
        }
        int max = repo.loadRates().intValue(RateKeys.SHORT_TERM_MAX_WORKING_DAYS, LocalDate.of(year, 12, 31));
        return YearEndReport.build(year, list, settings.get(), max);
    }

    /**
     * @return the payroll account (Lohnkonto) of an employee for a year
     */
    public File payrollAccount(long employeeId, int year, boolean pdf) throws Exception {
        Employee e = repo.findEmployee(employeeId);
        List<PayrollRun> runs = lockedRuns(employeeId, year);
        int days = repo.workDatesInYear(employeeId, year).size() + e.priorDaysFor(year);
        Map<String, Object> f = TemplateFields.payrollAccount(settings.get(), e, year, runs, days, LocalDate.now());
        return write(TemplateFields.TEMPLATE_PAYROLL_ACCOUNT, f, Map.of("accountRows", TemplateFields.accountRows(runs, repo.listContracts(employeeId))),
                "Lohnkonto_" + year + "_" + fileSafe(e.lastName) + "_" + e.id, pdf);
    }

    /**
     * Archives the payroll account of every employee with locked runs in the
     * year. An account archived before is kept; a new version is added only
     * with {@code again}.
     *
     * @return the archived documents
     */
    public List<ArchivedDocument> archivePayrollAccounts(int year, boolean again) throws Exception {
        List<ArchivedDocument> out = new ArrayList<>();
        String title = "Lohnkonto " + year;
        for (Employee e : repo.listEmployees(false)) {
            if (lockedRuns(e.id, year).isEmpty()) {
                continue;
            }
            boolean exists = repo.listDocuments(e.id).stream()
                    .anyMatch(d -> d.documentType == DocumentType.PAYROLL_ACCOUNT && d.title.startsWith(title));
            if (exists && !again) {
                continue;
            }
            out.add(archive.archive(e.id, null, null, DocumentType.PAYROLL_ACCOUNT, exists ? title + " (neue Fassung)" : title,
                    payrollAccount(e.id, year, true)));
        }
        return out;
    }

    /**
     * Writes the year-end report (CSV) into a folder.
     */
    public File exportYear(int year, File folder) throws Exception {
        Files.createDirectories(folder.toPath());
        YearEndReport rep = yearEnd(year);
        File f = new File(folder, rep.fileName());
        Files.write(f.toPath(), rep.toCsvBytes());
        return f;
    }
}
