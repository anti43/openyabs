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

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * An electronic payroll record (§ 8 Abs. 2 BVV) linked to an employee (table
 * {@code short_term_entgeltunterlage}).
 */
public final class ArchivedDocument {

    public long id;
    public long employeeId;
    public Long contractId;
    public Long payrollRunId;
    public DocumentType documentType;
    public String title = "";
    public String fileName = "";
    public String storagePath = "";
    public String mimeType = "application/octet-stream";
    public String sha256 = "";
    public long fileSize;
    public LocalDateTime archivedAt;
    public LocalDate retainUntil;
    public String archivedBy = "";
}
