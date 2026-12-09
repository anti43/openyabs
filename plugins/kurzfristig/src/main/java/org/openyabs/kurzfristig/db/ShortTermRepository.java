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
package org.openyabs.kurzfristig.db;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.openyabs.kurzfristig.model.ArchivedDocument;
import org.openyabs.kurzfristig.model.Contract;
import org.openyabs.kurzfristig.model.ContractType;
import org.openyabs.kurzfristig.model.DocumentType;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.model.HealthInsuranceType;
import org.openyabs.kurzfristig.model.PayrollRun;
import org.openyabs.kurzfristig.model.StatusGroup;
import org.openyabs.kurzfristig.model.TaxMode;
import org.openyabs.kurzfristig.model.WorkLog;
import org.openyabs.kurzfristig.model.WorkLogStatus;
import org.openyabs.kurzfristig.rates.InMemoryStatutoryRates;
import org.openyabs.kurzfristig.rates.RateEntry;

/**
 * Persistence of the plugin over the JDBC connection of YaBS. Every change is
 * logged in the {@link AuditLog}; locked payroll runs and locked time records
 * can not be changed or deleted (GoBD).
 */
public final class ShortTermRepository {

    /**
     * Thrown when a locked record should be changed.
     */
    public static final class LockedException extends SQLException {

        private static final long serialVersionUID = 1L;

        public LockedException(String message) {
            super(message);
        }
    }

    @FunctionalInterface
    public interface SqlWork<T> {

        T run() throws SQLException;
    }

    private final Connection c;
    private final String user;

    public ShortTermRepository(Connection c, String user) {
        this.c = c;
        this.user = user == null || user.isBlank() ? "system" : user;
    }

    public Connection connection() {
        return c;
    }

    public String user() {
        return user;
    }

    /**
     * Runs work in one transaction.
     */
    public <T> T inTransaction(SqlWork<T> work) throws SQLException {
        synchronized (c) {
            boolean auto = c.getAutoCommit();
            c.setAutoCommit(false);
            try {
                T r = work.run();
                c.commit();
                return r;
            } catch (SQLException | RuntimeException e) {
                try {
                    c.rollback();
                } catch (SQLException ignored) {
                }
                throw e;
            } finally {
                c.setAutoCommit(auto);
            }
        }
    }

    // ===================================================================== rates

    public List<RateEntry> listRates() throws SQLException {
        List<RateEntry> out = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(
                "SELECT id, rate_key, valid_from, rate_value, unit, legal_basis, description FROM payroll_statutory_rates ORDER BY rate_key, valid_from")) {
            while (rs.next()) {
                out.add(new RateEntry(rs.getLong("id"), rs.getString("rate_key"), Jdbc.date(rs, "valid_from"), Jdbc.dec(rs, "rate_value"),
                        Jdbc.str(rs, "unit"), Jdbc.str(rs, "legal_basis"), Jdbc.str(rs, "description")));
            }
        }
        return out;
    }

    public InMemoryStatutoryRates loadRates() throws SQLException {
        return new InMemoryStatutoryRates(listRates());
    }

    /**
     * Adds a new version of a statutory value (existing versions are never
     * changed: the history stays traceable).
     */
    public long addRate(RateEntry e) throws SQLException {
        return inTransaction(() -> {
            long id;
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO payroll_statutory_rates (rate_key, valid_from, rate_value, unit, "
                    + "legal_basis, description, created_by) VALUES (?, ?, ?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS)) {
                ps.setString(1, e.key());
                Jdbc.date(ps, 2, e.validFrom());
                ps.setBigDecimal(3, e.value());
                ps.setString(4, Jdbc.s(e.unit()));
                ps.setString(5, Jdbc.s(e.legalBasis()));
                ps.setString(6, Jdbc.s(e.description()));
                ps.setString(7, user);
                ps.executeUpdate();
                id = key(ps);
            }
            AuditLog.append(c, "payroll_statutory_rates", id, "INSERT", user, null, AuditLog.describe(e));
            return id;
        });
    }

    // ===================================================================== employees

    private static final String EMP_COLS = "contact_id, personnel_number, first_name, last_name, birth_name, birth_date, birth_place, "
            + "nationality, gender, street, zip, city, country, tax_id, sv_number, iban, bic, account_holder, status_group, is_berufsmaessig, "
            + "church_tax_liable, church_tax_rate, church_denomination, under_18_no_training, prior_days_other_employers, prior_months_other_employers, "
            + "prior_employment_year, health_insurance_type, health_insurer, active, notes";

    public long saveEmployee(Employee e) throws SQLException {
        return inTransaction(() -> {
            LocalDateTime now = LocalDateTime.now();
            if (e.id <= 0) {
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO short_term_employee (" + EMP_COLS
                        + ", created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        Statement.RETURN_GENERATED_KEYS)) {
                    int i = bindEmployee(ps, e);
                    Jdbc.ts(ps, i++, now);
                    Jdbc.ts(ps, i, now);
                    ps.executeUpdate();
                    e.id = key(ps);
                }
                e.createdAt = now;
                e.updatedAt = now;
                AuditLog.append(c, "short_term_employee", e.id, "INSERT", user, null, AuditLog.describe(e));
            } else {
                Employee old = findEmployee(e.id);
                try (PreparedStatement ps = c.prepareStatement("UPDATE short_term_employee SET contact_id=?, personnel_number=?, first_name=?, "
                        + "last_name=?, birth_name=?, birth_date=?, birth_place=?, nationality=?, gender=?, street=?, zip=?, city=?, country=?, "
                        + "tax_id=?, sv_number=?, iban=?, bic=?, account_holder=?, status_group=?, is_berufsmaessig=?, church_tax_liable=?, "
                        + "church_tax_rate=?, church_denomination=?, under_18_no_training=?, prior_days_other_employers=?, prior_months_other_employers=?, "
                        + "prior_employment_year=?, health_insurance_type=?, health_insurer=?, active=?, notes=?, updated_at=? WHERE id=?")) {
                    int i = bindEmployee(ps, e);
                    Jdbc.ts(ps, i++, now);
                    ps.setLong(i, e.id);
                    ps.executeUpdate();
                }
                e.updatedAt = now;
                AuditLog.append(c, "short_term_employee", e.id, "UPDATE", user, AuditLog.describe(old), AuditLog.describe(e));
            }
            return e.id;
        });
    }

    private static int bindEmployee(PreparedStatement ps, Employee e) throws SQLException {
        int i = 1;
        Jdbc.integer(ps, i++, e.contactId);
        ps.setString(i++, Jdbc.s(e.personnelNumber));
        ps.setString(i++, Jdbc.s(e.firstName));
        ps.setString(i++, Jdbc.s(e.lastName));
        ps.setString(i++, Jdbc.s(e.birthName));
        Jdbc.date(ps, i++, e.birthDate);
        ps.setString(i++, Jdbc.s(e.birthPlace));
        ps.setString(i++, Jdbc.s(e.nationality));
        ps.setString(i++, Jdbc.s(e.gender));
        ps.setString(i++, Jdbc.s(e.street));
        ps.setString(i++, Jdbc.s(e.zip));
        ps.setString(i++, Jdbc.s(e.city));
        ps.setString(i++, Jdbc.s(e.country).isEmpty() ? "DE" : Jdbc.s(e.country).substring(0, Math.min(2, Jdbc.s(e.country).length())));
        ps.setString(i++, Jdbc.s(e.taxId).replace(" ", ""));
        ps.setString(i++, Jdbc.s(e.svNumber).replace(" ", "").toUpperCase(java.util.Locale.ROOT));
        ps.setString(i++, Jdbc.s(e.iban).replace(" ", "").toUpperCase(java.util.Locale.ROOT));
        ps.setString(i++, Jdbc.s(e.bic).replace(" ", "").toUpperCase(java.util.Locale.ROOT));
        ps.setString(i++, Jdbc.s(e.accountHolder));
        ps.setString(i++, (e.statusGroup == null ? StatusGroup.OTHER : e.statusGroup).name());
        ps.setBoolean(i++, e.berufsmaessig);
        ps.setBoolean(i++, e.churchTaxLiable);
        ps.setBigDecimal(i++, e.churchTaxRate == null ? BigDecimal.ZERO : e.churchTaxRate);
        ps.setString(i++, Jdbc.s(e.churchDenomination).toLowerCase(java.util.Locale.ROOT));
        ps.setBoolean(i++, e.under18NoTraining);
        ps.setInt(i++, Math.max(0, e.priorDaysOtherEmployers));
        ps.setBigDecimal(i++, e.priorMonthsOtherEmployers == null ? BigDecimal.ZERO : e.priorMonthsOtherEmployers);
        ps.setInt(i++, e.priorEmploymentYear);
        ps.setString(i++, (e.healthInsuranceType == null ? HealthInsuranceType.STATUTORY : e.healthInsuranceType).name());
        ps.setString(i++, Jdbc.s(e.healthInsurer));
        ps.setBoolean(i++, e.active);
        ps.setString(i++, Jdbc.s(e.notes));
        return i;
    }

    public Employee findEmployee(long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM short_term_employee WHERE id=?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? readEmployee(rs) : null;
            }
        }
    }

    public Employee findEmployeeByContact(int contactId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM short_term_employee WHERE contact_id=? ORDER BY id")) {
            ps.setInt(1, contactId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? readEmployee(rs) : null;
            }
        }
    }

    public List<Employee> listEmployees(boolean activeOnly) throws SQLException {
        List<Employee> out = new ArrayList<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT * FROM short_term_employee"
                + (activeOnly ? " WHERE active = TRUE" : "") + " ORDER BY last_name, first_name, id")) {
            while (rs.next()) {
                out.add(readEmployee(rs));
            }
        }
        return out;
    }

    private static Employee readEmployee(ResultSet rs) throws SQLException {
        Employee e = new Employee();
        e.id = rs.getLong("id");
        e.contactId = Jdbc.intOrNull(rs, "contact_id");
        e.personnelNumber = Jdbc.str(rs, "personnel_number");
        e.firstName = Jdbc.str(rs, "first_name");
        e.lastName = Jdbc.str(rs, "last_name");
        e.birthName = Jdbc.str(rs, "birth_name");
        e.birthDate = Jdbc.date(rs, "birth_date");
        e.birthPlace = Jdbc.str(rs, "birth_place");
        e.nationality = Jdbc.str(rs, "nationality");
        e.gender = Jdbc.str(rs, "gender");
        e.street = Jdbc.str(rs, "street");
        e.zip = Jdbc.str(rs, "zip");
        e.city = Jdbc.str(rs, "city");
        e.country = Jdbc.str(rs, "country");
        e.taxId = Jdbc.str(rs, "tax_id");
        e.svNumber = Jdbc.str(rs, "sv_number");
        e.iban = Jdbc.str(rs, "iban");
        e.bic = Jdbc.str(rs, "bic");
        e.accountHolder = Jdbc.str(rs, "account_holder");
        e.statusGroup = StatusGroup.parse(rs.getString("status_group"));
        e.berufsmaessig = rs.getBoolean("is_berufsmaessig");
        e.churchTaxLiable = rs.getBoolean("church_tax_liable");
        e.churchTaxRate = Jdbc.dec(rs, "church_tax_rate");
        e.churchDenomination = Jdbc.str(rs, "church_denomination");
        e.under18NoTraining = rs.getBoolean("under_18_no_training");
        e.priorDaysOtherEmployers = rs.getInt("prior_days_other_employers");
        e.priorMonthsOtherEmployers = Jdbc.dec(rs, "prior_months_other_employers");
        e.priorEmploymentYear = rs.getInt("prior_employment_year");
        e.healthInsuranceType = HealthInsuranceType.parse(rs.getString("health_insurance_type"));
        e.healthInsurer = Jdbc.str(rs, "health_insurer");
        e.active = rs.getBoolean("active");
        e.notes = Jdbc.str(rs, "notes");
        e.createdAt = Jdbc.ts(rs, "created_at");
        e.updatedAt = Jdbc.ts(rs, "updated_at");
        return e;
    }

    // ===================================================================== contracts

    private static final String CON_COLS = "employee_id, contract_number, start_date, end_date, contract_type, agreed_hourly_wage, tax_mode, "
            + "tax_borne_by_employer, is_emergency_hire, sofortmeldung_required, bg_hazard_class, bg_hazard_factor, contract_exceeds_4_weeks, "
            + "days_per_week, expected_monthly_wage, job_description, status, deuev_registered_on, deuev_deregistered_on";

    public long saveContract(Contract k) throws SQLException {
        return inTransaction(() -> {
            LocalDateTime now = LocalDateTime.now();
            if (k.id <= 0) {
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO short_term_contract (" + CON_COLS
                        + ", created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                    int i = bindContract(ps, k);
                    Jdbc.ts(ps, i++, now);
                    Jdbc.ts(ps, i, now);
                    ps.executeUpdate();
                    k.id = key(ps);
                }
                if (k.contractNumber == null || k.contractNumber.isBlank()) {
                    k.contractNumber = "KB-" + k.startDate.getYear() + "-" + String.format("%04d", k.id);
                    try (PreparedStatement ps = c.prepareStatement("UPDATE short_term_contract SET contract_number=? WHERE id=?")) {
                        ps.setString(1, k.contractNumber);
                        ps.setLong(2, k.id);
                        ps.executeUpdate();
                    }
                }
                k.createdAt = now;
                k.updatedAt = now;
                AuditLog.append(c, "short_term_contract", k.id, "INSERT", user, null, AuditLog.describe(k));
            } else {
                Contract old = findContract(k.id);
                if (old != null && hasLockedRuns(k.id) && changesPayrollTerms(old, k)) {
                    throw new LockedException("Vertrag " + old + " hat festgeschriebene Abrechnungen: Lohn, Steuerverfahren und Umlage-Kennzeichen "
                            + "können nicht mehr geändert werden. Bitte einen neuen Vertrag anlegen.");
                }
                try (PreparedStatement ps = c.prepareStatement("UPDATE short_term_contract SET employee_id=?, contract_number=?, start_date=?, "
                        + "end_date=?, contract_type=?, agreed_hourly_wage=?, tax_mode=?, tax_borne_by_employer=?, is_emergency_hire=?, "
                        + "sofortmeldung_required=?, bg_hazard_class=?, bg_hazard_factor=?, contract_exceeds_4_weeks=?, days_per_week=?, "
                        + "expected_monthly_wage=?, job_description=?, status=?, deuev_registered_on=?, deuev_deregistered_on=?, updated_at=? WHERE id=?")) {
                    int i = bindContract(ps, k);
                    Jdbc.ts(ps, i++, now);
                    ps.setLong(i, k.id);
                    ps.executeUpdate();
                }
                k.updatedAt = now;
                AuditLog.append(c, "short_term_contract", k.id, "UPDATE", user, AuditLog.describe(old), AuditLog.describe(k));
            }
            return k.id;
        });
    }

    private static boolean changesPayrollTerms(Contract a, Contract b) {
        return a.agreedHourlyWage.compareTo(b.agreedHourlyWage) != 0 || a.taxMode != b.taxMode
                || a.taxBorneByEmployer != b.taxBorneByEmployer || a.exceeds4Weeks != b.exceeds4Weeks
                || !a.startDate.equals(b.startDate) || a.employeeId != b.employeeId;
    }

    private static int bindContract(PreparedStatement ps, Contract k) throws SQLException {
        int i = 1;
        ps.setLong(i++, k.employeeId);
        ps.setString(i++, Jdbc.s(k.contractNumber));
        Jdbc.date(ps, i++, k.startDate);
        Jdbc.date(ps, i++, k.endDate);
        ps.setString(i++, k.contractType.name());
        ps.setBigDecimal(i++, k.agreedHourlyWage == null ? BigDecimal.ZERO : k.agreedHourlyWage);
        ps.setString(i++, k.taxMode.name());
        ps.setBoolean(i++, k.taxBorneByEmployer);
        ps.setBoolean(i++, k.emergencyHire);
        ps.setBoolean(i++, k.sofortmeldungRequired);
        ps.setString(i++, Jdbc.s(k.bgHazardClass));
        ps.setBigDecimal(i++, k.bgHazardFactor == null ? BigDecimal.ZERO : k.bgHazardFactor);
        ps.setBoolean(i++, k.exceeds4Weeks);
        ps.setInt(i++, Math.max(1, Math.min(7, k.daysPerWeek)));
        Jdbc.dec(ps, i++, k.expectedMonthlyWage);
        ps.setString(i++, Jdbc.s(k.jobDescription));
        ps.setString(i++, k.status == null || k.status.isBlank() ? "ACTIVE" : k.status);
        Jdbc.date(ps, i++, k.deuevRegisteredOn);
        Jdbc.date(ps, i++, k.deuevDeregisteredOn);
        return i;
    }

    public Contract findContract(long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM short_term_contract WHERE id=?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? readContract(rs) : null;
            }
        }
    }

    public List<Contract> listContracts(long employeeId) throws SQLException {
        List<Contract> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM short_term_contract WHERE employee_id=? ORDER BY start_date, id")) {
            ps.setLong(1, employeeId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readContract(rs));
                }
            }
        }
        return out;
    }

    /**
     * @return the contracts active in a month (all employees)
     */
    public List<Contract> listContractsInMonth(int year, int month) throws SQLException {
        LocalDate from = LocalDate.of(year, month, 1);
        LocalDate to = from.withDayOfMonth(from.lengthOfMonth());
        List<Contract> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM short_term_contract WHERE status <> 'CANCELLED' AND start_date <= ? "
                + "AND (end_date IS NULL OR end_date >= ?) ORDER BY employee_id, start_date")) {
            Jdbc.date(ps, 1, to);
            Jdbc.date(ps, 2, from);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readContract(rs));
                }
            }
        }
        return out;
    }

    private static Contract readContract(ResultSet rs) throws SQLException {
        Contract k = new Contract();
        k.id = rs.getLong("id");
        k.employeeId = rs.getLong("employee_id");
        k.contractNumber = Jdbc.str(rs, "contract_number");
        k.startDate = Jdbc.date(rs, "start_date");
        k.endDate = Jdbc.date(rs, "end_date");
        k.contractType = ContractType.parse(rs.getString("contract_type"));
        k.agreedHourlyWage = Jdbc.dec(rs, "agreed_hourly_wage");
        k.taxMode = TaxMode.parse(rs.getString("tax_mode"));
        k.taxBorneByEmployer = rs.getBoolean("tax_borne_by_employer");
        k.emergencyHire = rs.getBoolean("is_emergency_hire");
        k.sofortmeldungRequired = rs.getBoolean("sofortmeldung_required");
        k.bgHazardClass = Jdbc.str(rs, "bg_hazard_class");
        k.bgHazardFactor = Jdbc.dec(rs, "bg_hazard_factor");
        k.exceeds4Weeks = rs.getBoolean("contract_exceeds_4_weeks");
        k.daysPerWeek = rs.getInt("days_per_week");
        k.expectedMonthlyWage = Jdbc.decOrNull(rs, "expected_monthly_wage");
        k.jobDescription = Jdbc.str(rs, "job_description");
        k.status = Jdbc.str(rs, "status");
        k.deuevRegisteredOn = Jdbc.date(rs, "deuev_registered_on");
        k.deuevDeregisteredOn = Jdbc.date(rs, "deuev_deregistered_on");
        k.createdAt = Jdbc.ts(rs, "created_at");
        k.updatedAt = Jdbc.ts(rs, "updated_at");
        return k;
    }

    private boolean hasLockedRuns(long contractId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM short_term_payroll_run WHERE contract_id=? AND status='LOCKED'")) {
            ps.setLong(1, contractId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getInt(1) > 0;
            }
        }
    }

    // ===================================================================== work logs

    /**
     * Saves a time record (values as calculated by the caller). Locked records
     * can not be changed.
     */
    public long saveWorkLog(WorkLog w) throws SQLException {
        return inTransaction(() -> {
            LocalDateTime now = LocalDateTime.now();
            if (w.status == WorkLogStatus.LOCKED) {
                throw new LockedException("Festgeschriebene Arbeitszeiten können nicht gespeichert werden.");
            }
            if (w.workDate != null) {
                PayrollRun lockedRun = findRun(w.contractId, w.workDate.getYear(), w.workDate.getMonthValue());
                if (lockedRun != null && lockedRun.isLocked()) {
                    throw new LockedException("Die Abrechnung für " + lockedRun.periodLabel()
                            + " ist festgeschrieben (GoBD); für diesen Monat können keine Arbeitszeiten mehr erfasst oder geändert werden.");
                }
            }
            if (w.id <= 0) {
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO short_term_work_log (contract_id, employee_id, work_date, start_time, "
                        + "end_time, break_minutes, net_hours, hourly_rate_applied, gross_day_wage, status, note, created_at, updated_at) "
                        + "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                    int i = bindLog(ps, w);
                    Jdbc.ts(ps, i++, now);
                    Jdbc.ts(ps, i, now);
                    ps.executeUpdate();
                    w.id = key(ps);
                }
                AuditLog.append(c, "short_term_work_log", w.id, "INSERT", user, null, AuditLog.describe(w));
            } else {
                WorkLog old = findWorkLog(w.id);
                if (old != null && old.status == WorkLogStatus.LOCKED) {
                    throw new LockedException("Die Arbeitszeit vom " + old.workDate + " ist festgeschrieben (GoBD) und kann nicht geändert werden.");
                }
                try (PreparedStatement ps = c.prepareStatement("UPDATE short_term_work_log SET contract_id=?, employee_id=?, work_date=?, "
                        + "start_time=?, end_time=?, break_minutes=?, net_hours=?, hourly_rate_applied=?, gross_day_wage=?, status=?, note=?, "
                        + "updated_at=? WHERE id=? AND status <> 'LOCKED'")) {
                    int i = bindLog(ps, w);
                    Jdbc.ts(ps, i++, now);
                    ps.setLong(i, w.id);
                    if (ps.executeUpdate() == 0) {
                        throw new LockedException("Die Arbeitszeit ist festgeschrieben oder existiert nicht mehr.");
                    }
                }
                AuditLog.append(c, "short_term_work_log", w.id, "UPDATE", user, AuditLog.describe(old), AuditLog.describe(w));
            }
            w.updatedAt = now;
            return w.id;
        });
    }

    private static int bindLog(PreparedStatement ps, WorkLog w) throws SQLException {
        int i = 1;
        ps.setLong(i++, w.contractId);
        ps.setLong(i++, w.employeeId);
        Jdbc.date(ps, i++, w.workDate);
        Jdbc.time(ps, i++, w.startTime);
        Jdbc.time(ps, i++, w.endTime);
        ps.setInt(i++, Math.max(0, w.breakMinutes));
        ps.setBigDecimal(i++, w.netHours == null ? BigDecimal.ZERO : w.netHours);
        ps.setBigDecimal(i++, w.hourlyRateApplied == null ? BigDecimal.ZERO : w.hourlyRateApplied);
        ps.setBigDecimal(i++, w.grossDayWage == null ? BigDecimal.ZERO : w.grossDayWage);
        ps.setString(i++, w.status.name());
        ps.setString(i++, Jdbc.s(w.note));
        return i;
    }

    /**
     * Deletes a time record in status DRAFT (approved or locked records stay).
     */
    public void deleteWorkLog(long id) throws SQLException {
        inTransaction(() -> {
            WorkLog old = findWorkLog(id);
            if (old == null) {
                return null;
            }
            if (old.status != WorkLogStatus.DRAFT) {
                throw new LockedException("Nur Entwürfe können gelöscht werden (Status: " + old.status.label() + ").");
            }
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM short_term_work_log WHERE id=? AND status='DRAFT'")) {
                ps.setLong(1, id);
                ps.executeUpdate();
            }
            AuditLog.append(c, "short_term_work_log", id, "DELETE", user, AuditLog.describe(old), null);
            return null;
        });
    }

    /**
     * Approves draft time records (employer's confirmation).
     *
     * @return the number of approved records
     */
    public int approveWorkLogs(Collection<Long> ids) throws SQLException {
        return inTransaction(() -> {
            int n = 0;
            for (Long id : ids) {
                try (PreparedStatement ps = c.prepareStatement("UPDATE short_term_work_log SET status='APPROVED', updated_at=? WHERE id=? AND status='DRAFT'")) {
                    Jdbc.ts(ps, 1, LocalDateTime.now());
                    ps.setLong(2, id);
                    if (ps.executeUpdate() > 0) {
                        n++;
                        AuditLog.append(c, "short_term_work_log", id, "APPROVE", user, "status=DRAFT", "status=APPROVED");
                    }
                }
            }
            return n;
        });
    }

    public WorkLog findWorkLog(long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM short_term_work_log WHERE id=?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? readLog(rs) : null;
            }
        }
    }

    public List<WorkLog> listWorkLogs(long contractId, LocalDate from, LocalDate to) throws SQLException {
        List<WorkLog> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM short_term_work_log WHERE contract_id=? AND work_date BETWEEN ? AND ? "
                + "ORDER BY work_date, start_time")) {
            ps.setLong(1, contractId);
            Jdbc.date(ps, 2, from);
            Jdbc.date(ps, 3, to);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readLog(rs));
                }
            }
        }
        return out;
    }

    public List<WorkLog> listWorkLogsOfPeriod(long contractId, int year, int month) throws SQLException {
        LocalDate from = LocalDate.of(year, month, 1);
        return listWorkLogs(contractId, from, from.withDayOfMonth(from.lengthOfMonth()));
    }

    /**
     * @return distinct working days of the employee in a year (all contracts)
     */
    public Set<LocalDate> workDatesInYear(long employeeId, int year) throws SQLException {
        Set<LocalDate> out = new TreeSet<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT DISTINCT work_date FROM short_term_work_log WHERE employee_id=? "
                + "AND work_date BETWEEN ? AND ? AND net_hours > 0")) {
            ps.setLong(1, employeeId);
            Jdbc.date(ps, 2, LocalDate.of(year, 1, 1));
            Jdbc.date(ps, 3, LocalDate.of(year, 12, 31));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getDate(1).toLocalDate());
                }
            }
        }
        return out;
    }

    public Set<LocalDate> workDatesOfContract(long contractId) throws SQLException {
        Set<LocalDate> out = new TreeSet<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT DISTINCT work_date FROM short_term_work_log WHERE contract_id=? AND net_hours > 0")) {
            ps.setLong(1, contractId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getDate(1).toLocalDate());
                }
            }
        }
        return out;
    }

    private static WorkLog readLog(ResultSet rs) throws SQLException {
        WorkLog w = new WorkLog();
        w.id = rs.getLong("id");
        w.contractId = rs.getLong("contract_id");
        w.employeeId = rs.getLong("employee_id");
        w.workDate = Jdbc.date(rs, "work_date");
        w.startTime = Jdbc.time(rs, "start_time");
        w.endTime = Jdbc.time(rs, "end_time");
        w.breakMinutes = rs.getInt("break_minutes");
        w.netHours = Jdbc.dec(rs, "net_hours");
        w.hourlyRateApplied = Jdbc.dec(rs, "hourly_rate_applied");
        w.grossDayWage = Jdbc.dec(rs, "gross_day_wage");
        w.status = WorkLogStatus.parse(rs.getString("status"));
        w.payrollRunId = Jdbc.lngOrNull(rs, "payroll_run_id");
        w.note = Jdbc.str(rs, "note");
        w.createdAt = Jdbc.ts(rs, "created_at");
        w.updatedAt = Jdbc.ts(rs, "updated_at");
        return w;
    }

    // ===================================================================== payroll runs

    private static final String RUN_COLS = "employee_id, contract_id, period_year, period_month, period_start, period_end, total_days_worked, "
            + "total_hours, gross_wage, tax_mode_used, lohnsteuer_amount, soli_amount, kirchensteuer_amount, tax_borne_by_employer, kv_amount, "
            + "rv_amount, av_amount, pv_amount, u1_amount, u2_amount, u3_amount, bg_estimate_amount, net_payout, total_employer_cost, "
            + "rates_snapshot, findings, status";

    /**
     * Saves a draft payroll run (replaces the draft of the same contract and
     * month). A locked run of the month can not be replaced.
     */
    public long saveDraftRun(PayrollRun r) throws SQLException {
        return inTransaction(() -> {
            PayrollRun existing = findRun(r.contractId, r.periodYear, r.periodMonth);
            LocalDateTime now = LocalDateTime.now();
            r.status = "DRAFT";
            if (existing != null && existing.isLocked()) {
                throw new LockedException("Die Abrechnung " + existing.periodLabel() + " ist bereits festgeschrieben (GoBD). "
                        + "Korrekturen nur über eine Korrekturabrechnung im Folgemonat.");
            }
            if (existing == null) {
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO short_term_payroll_run (" + RUN_COLS
                        + ", created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                    int i = bindRun(ps, r);
                    Jdbc.ts(ps, i++, now);
                    Jdbc.ts(ps, i, now);
                    ps.executeUpdate();
                    r.id = key(ps);
                }
                AuditLog.append(c, "short_term_payroll_run", r.id, "INSERT", user, null, AuditLog.describe(r));
            } else {
                r.id = existing.id;
                try (PreparedStatement ps = c.prepareStatement("UPDATE short_term_payroll_run SET employee_id=?, contract_id=?, period_year=?, "
                        + "period_month=?, period_start=?, period_end=?, total_days_worked=?, total_hours=?, gross_wage=?, tax_mode_used=?, "
                        + "lohnsteuer_amount=?, soli_amount=?, kirchensteuer_amount=?, tax_borne_by_employer=?, kv_amount=?, rv_amount=?, "
                        + "av_amount=?, pv_amount=?, u1_amount=?, u2_amount=?, u3_amount=?, bg_estimate_amount=?, net_payout=?, "
                        + "total_employer_cost=?, rates_snapshot=?, findings=?, status=?, updated_at=? WHERE id=? AND status='DRAFT'")) {
                    int i = bindRun(ps, r);
                    Jdbc.ts(ps, i++, now);
                    ps.setLong(i, r.id);
                    ps.executeUpdate();
                }
                AuditLog.append(c, "short_term_payroll_run", r.id, "UPDATE", user, AuditLog.describe(existing), AuditLog.describe(r));
            }
            r.updatedAt = now;
            return r.id;
        });
    }

    private static int bindRun(PreparedStatement ps, PayrollRun r) throws SQLException {
        int i = 1;
        ps.setLong(i++, r.employeeId);
        ps.setLong(i++, r.contractId);
        ps.setInt(i++, r.periodYear);
        ps.setInt(i++, r.periodMonth);
        Jdbc.date(ps, i++, r.periodStart);
        Jdbc.date(ps, i++, r.periodEnd);
        ps.setInt(i++, r.totalDaysWorked);
        ps.setBigDecimal(i++, r.totalHours);
        ps.setBigDecimal(i++, r.grossWage);
        ps.setString(i++, r.taxModeUsed.name());
        ps.setBigDecimal(i++, r.lohnsteuerAmount);
        ps.setBigDecimal(i++, r.soliAmount);
        ps.setBigDecimal(i++, r.kirchensteuerAmount);
        ps.setBoolean(i++, r.taxBorneByEmployer);
        ps.setBigDecimal(i++, r.kvAmount);
        ps.setBigDecimal(i++, r.rvAmount);
        ps.setBigDecimal(i++, r.avAmount);
        ps.setBigDecimal(i++, r.pvAmount);
        ps.setBigDecimal(i++, r.u1Amount);
        ps.setBigDecimal(i++, r.u2Amount);
        ps.setBigDecimal(i++, r.u3Amount);
        ps.setBigDecimal(i++, r.bgEstimateAmount);
        ps.setBigDecimal(i++, r.netPayout);
        ps.setBigDecimal(i++, r.totalEmployerCost);
        ps.setString(i++, r.ratesSnapshot);
        ps.setString(i++, r.findings);
        ps.setString(i++, r.status);
        return i;
    }

    /**
     * Locks a draft run (GoBD): the run gets a content hash and becomes
     * unchangeable; all time records of the contract in the period are set
     * to {@link WorkLogStatus#LOCKED} and linked with the run.
     *
     * @param runId the run
     * @return the locked run
     * @throws LockedException if it is locked already, or a time record of the
     * period is still a draft
     */
    public PayrollRun lockRun(long runId) throws SQLException {
        return inTransaction(() -> {
            PayrollRun r = findRun(runId);
            if (r == null) {
                throw new SQLException("Abrechnung " + runId + " nicht gefunden.");
            }
            if (r.isLocked()) {
                throw new LockedException("Die Abrechnung " + r.periodLabel() + " ist bereits festgeschrieben.");
            }
            List<WorkLog> logs = listWorkLogs(r.contractId, r.periodStart, r.periodEnd);
            for (WorkLog w : logs) {
                if (w.status == WorkLogStatus.DRAFT) {
                    throw new LockedException("Die Arbeitszeit vom " + w.workDate + " ist noch nicht freigegeben – Festschreibung nicht möglich.");
                }
            }
            LocalDateTime now = LocalDateTime.now();
            r.status = "LOCKED";
            r.lockedAt = now;
            r.lockedBy = user;
            r.contentHash = contentHash(r, logs);
            try (PreparedStatement ps = c.prepareStatement("UPDATE short_term_payroll_run SET status='LOCKED', locked_at=?, locked_by=?, "
                    + "content_hash=?, updated_at=? WHERE id=? AND status='DRAFT'")) {
                Jdbc.ts(ps, 1, now);
                ps.setString(2, user);
                ps.setString(3, r.contentHash);
                Jdbc.ts(ps, 4, now);
                ps.setLong(5, r.id);
                if (ps.executeUpdate() != 1) {
                    throw new LockedException("Die Abrechnung wurde zwischenzeitlich verändert.");
                }
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE short_term_work_log SET status='LOCKED', payroll_run_id=?, updated_at=? "
                    + "WHERE contract_id=? AND work_date BETWEEN ? AND ? AND status='APPROVED'")) {
                ps.setLong(1, r.id);
                Jdbc.ts(ps, 2, now);
                ps.setLong(3, r.contractId);
                Jdbc.date(ps, 4, r.periodStart);
                Jdbc.date(ps, 5, r.periodEnd);
                ps.executeUpdate();
            }
            AuditLog.append(c, "short_term_payroll_run", r.id, "LOCK", user, "status=DRAFT",
                    "status=LOCKED\ncontentHash=" + r.contentHash + "\nworkLogs=" + logs.size());
            return r;
        });
    }

    /**
     * Recomputes the content hash of a locked run.
     *
     * @return true if the stored run and its time records are unchanged
     */
    public boolean verifyRun(long runId) throws SQLException {
        PayrollRun r = findRun(runId);
        if (r == null || !r.isLocked()) {
            return false;
        }
        return contentHash(r, listWorkLogs(r.contractId, r.periodStart, r.periodEnd)).equals(r.contentHash.trim());
    }

    static String contentHash(PayrollRun r, List<WorkLog> logs) {
        StringBuilder sb = new StringBuilder();
        sb.append(r.employeeId).append('|').append(r.contractId).append('|').append(r.periodYear).append('|').append(r.periodMonth)
                .append('|').append(r.totalDaysWorked).append('|').append(n(r.totalHours)).append('|').append(n(r.grossWage))
                .append('|').append(r.taxModeUsed).append('|').append(n(r.lohnsteuerAmount)).append('|').append(n(r.soliAmount))
                .append('|').append(n(r.kirchensteuerAmount)).append('|').append(r.taxBorneByEmployer).append('|').append(n(r.u1Amount))
                .append('|').append(n(r.u2Amount)).append('|').append(n(r.u3Amount)).append('|').append(n(r.bgEstimateAmount))
                .append('|').append(n(r.netPayout)).append('|').append(n(r.totalEmployerCost)).append('\n');
        for (WorkLog w : logs) {
            sb.append(w.workDate).append('|').append(w.startTime).append('|').append(w.endTime).append('|').append(w.breakMinutes)
                    .append('|').append(n(w.netHours)).append('|').append(n(w.hourlyRateApplied)).append('|').append(n(w.grossDayWage)).append('\n');
        }
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String n(BigDecimal v) {
        return v == null ? "0.00" : v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    public PayrollRun findRun(long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM short_term_payroll_run WHERE id=?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? readRun(rs) : null;
            }
        }
    }

    public PayrollRun findRun(long contractId, int year, int month) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM short_term_payroll_run WHERE contract_id=? AND period_year=? AND period_month=?")) {
            ps.setLong(1, contractId);
            ps.setInt(2, year);
            ps.setInt(3, month);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? readRun(rs) : null;
            }
        }
    }

    public List<PayrollRun> listRuns(int year, int month) throws SQLException {
        List<PayrollRun> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM short_term_payroll_run WHERE period_year=? AND period_month=? ORDER BY employee_id, contract_id")) {
            ps.setInt(1, year);
            ps.setInt(2, month);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readRun(rs));
                }
            }
        }
        return out;
    }

    public List<PayrollRun> listRunsOfEmployee(long employeeId) throws SQLException {
        List<PayrollRun> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM short_term_payroll_run WHERE employee_id=? ORDER BY period_year, period_month, contract_id")) {
            ps.setLong(1, employeeId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(readRun(rs));
                }
            }
        }
        return out;
    }

    private static PayrollRun readRun(ResultSet rs) throws SQLException {
        PayrollRun r = new PayrollRun();
        r.id = rs.getLong("id");
        r.employeeId = rs.getLong("employee_id");
        r.contractId = rs.getLong("contract_id");
        r.periodYear = rs.getInt("period_year");
        r.periodMonth = rs.getInt("period_month");
        r.periodStart = Jdbc.date(rs, "period_start");
        r.periodEnd = Jdbc.date(rs, "period_end");
        r.totalDaysWorked = rs.getInt("total_days_worked");
        r.totalHours = Jdbc.dec(rs, "total_hours");
        r.grossWage = Jdbc.dec(rs, "gross_wage");
        r.taxModeUsed = TaxMode.parse(rs.getString("tax_mode_used"));
        r.lohnsteuerAmount = Jdbc.dec(rs, "lohnsteuer_amount");
        r.soliAmount = Jdbc.dec(rs, "soli_amount");
        r.kirchensteuerAmount = Jdbc.dec(rs, "kirchensteuer_amount");
        r.taxBorneByEmployer = rs.getBoolean("tax_borne_by_employer");
        r.kvAmount = Jdbc.dec(rs, "kv_amount");
        r.rvAmount = Jdbc.dec(rs, "rv_amount");
        r.avAmount = Jdbc.dec(rs, "av_amount");
        r.pvAmount = Jdbc.dec(rs, "pv_amount");
        r.u1Amount = Jdbc.dec(rs, "u1_amount");
        r.u2Amount = Jdbc.dec(rs, "u2_amount");
        r.u3Amount = Jdbc.dec(rs, "u3_amount");
        r.bgEstimateAmount = Jdbc.dec(rs, "bg_estimate_amount");
        r.netPayout = Jdbc.dec(rs, "net_payout");
        r.totalEmployerCost = Jdbc.dec(rs, "total_employer_cost");
        r.ratesSnapshot = Jdbc.str(rs, "rates_snapshot");
        r.findings = Jdbc.str(rs, "findings");
        r.status = Jdbc.str(rs, "status");
        r.lockedAt = Jdbc.ts(rs, "locked_at");
        r.lockedBy = Jdbc.str(rs, "locked_by");
        r.contentHash = Jdbc.str(rs, "content_hash").trim();
        r.createdAt = Jdbc.ts(rs, "created_at");
        r.updatedAt = Jdbc.ts(rs, "updated_at");
        return r;
    }

    // ===================================================================== documents

    public long insertDocument(ArchivedDocument d) throws SQLException {
        return inTransaction(() -> {
            LocalDateTime now = LocalDateTime.now();
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO short_term_entgeltunterlage (employee_id, contract_id, payroll_run_id, "
                    + "document_type, title, file_name, storage_path, mime_type, sha256, file_size, archived_at, retain_until, archived_by, "
                    + "created_at, updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                int i = 1;
                ps.setLong(i++, d.employeeId);
                Jdbc.lng(ps, i++, d.contractId);
                Jdbc.lng(ps, i++, d.payrollRunId);
                ps.setString(i++, d.documentType.name());
                ps.setString(i++, Jdbc.s(d.title));
                ps.setString(i++, Jdbc.s(d.fileName));
                ps.setString(i++, Jdbc.s(d.storagePath));
                ps.setString(i++, Jdbc.s(d.mimeType));
                ps.setString(i++, d.sha256);
                ps.setLong(i++, d.fileSize);
                Jdbc.ts(ps, i++, d.archivedAt);
                Jdbc.date(ps, i++, d.retainUntil);
                ps.setString(i++, user);
                Jdbc.ts(ps, i++, now);
                Jdbc.ts(ps, i, now);
                ps.executeUpdate();
                d.id = key(ps);
            }
            d.archivedBy = user;
            AuditLog.append(c, "short_term_entgeltunterlage", d.id, "ARCHIVE", user, null, AuditLog.describe(d));
            return d.id;
        });
    }

    public List<ArchivedDocument> listDocuments(long employeeId) throws SQLException {
        List<ArchivedDocument> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM short_term_entgeltunterlage WHERE employee_id=? ORDER BY archived_at, id")) {
            ps.setLong(1, employeeId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ArchivedDocument d = new ArchivedDocument();
                    d.id = rs.getLong("id");
                    d.employeeId = rs.getLong("employee_id");
                    d.contractId = Jdbc.lngOrNull(rs, "contract_id");
                    d.payrollRunId = Jdbc.lngOrNull(rs, "payroll_run_id");
                    d.documentType = DocumentType.parse(rs.getString("document_type"));
                    d.title = Jdbc.str(rs, "title");
                    d.fileName = Jdbc.str(rs, "file_name");
                    d.storagePath = Jdbc.str(rs, "storage_path");
                    d.mimeType = Jdbc.str(rs, "mime_type");
                    d.sha256 = Jdbc.str(rs, "sha256").trim();
                    d.fileSize = rs.getLong("file_size");
                    d.archivedAt = Jdbc.ts(rs, "archived_at");
                    d.retainUntil = Jdbc.date(rs, "retain_until");
                    d.archivedBy = Jdbc.str(rs, "archived_by");
                    out.add(d);
                }
            }
        }
        return out;
    }

    // ===================================================================== helpers

    private static long key(PreparedStatement ps) throws SQLException {
        try (ResultSet rs = ps.getGeneratedKeys()) {
            if (rs.next()) {
                return rs.getLong(1);
            }
        }
        throw new SQLException("Keine ID erzeugt");
    }
}
