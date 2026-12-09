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
package org.openyabs.kurzfristig.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

/**
 * One daily time record according to § 17 MiLoG (table
 * {@code short_term_work_log}).
 */
public final class WorkLog {

    public long id;
    public long contractId;
    public long employeeId;
    public LocalDate workDate;
    public LocalTime startTime;
    public LocalTime endTime;
    public int breakMinutes;
    public BigDecimal netHours = BigDecimal.ZERO;
    public BigDecimal hourlyRateApplied = BigDecimal.ZERO;
    public BigDecimal grossDayWage = BigDecimal.ZERO;
    public WorkLogStatus status = WorkLogStatus.DRAFT;
    public Long payrollRunId;
    public String note = "";
    public LocalDateTime createdAt;
    public LocalDateTime updatedAt;

    public WorkLog() {
    }

    public WorkLog(LocalDate day, LocalTime start, LocalTime end, int breakMinutes, BigDecimal rate) {
        this.workDate = day;
        this.startTime = start;
        this.endTime = end;
        this.breakMinutes = breakMinutes;
        this.hourlyRateApplied = rate;
    }
}
