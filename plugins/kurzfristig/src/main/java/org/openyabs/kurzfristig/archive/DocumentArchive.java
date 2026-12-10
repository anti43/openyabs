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
package org.openyabs.kurzfristig.archive;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import org.openyabs.kurzfristig.db.ShortTermRepository;
import org.openyabs.kurzfristig.model.ArchivedDocument;
import org.openyabs.kurzfristig.model.DocumentType;

/**
 * Electronic payroll records: files are copied into the
 * archive folder of the plugin, made read-only and registered with their
 * SHA-256 checksum, the time of archiving and the end of the retention period.
 * {@link #verify(ArchivedDocument)} detects changed or missing files.
 */
public final class DocumentArchive {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final File root;
    private final ShortTermRepository repo;

    public DocumentArchive(File root, ShortTermRepository repo) {
        this.root = root;
        this.repo = repo;
    }

    public File root() {
        return root;
    }

    /**
     * Archives a file.
     *
     * @param employeeId the employee
     * @param contractId the contract, may be null
     * @param runId the payroll run, may be null
     * @param type the kind of record
     * @param title a title
     * @param source the file
     * @return the registered record
     * @throws IOException
     * @throws SQLException
     */
    public ArchivedDocument archive(long employeeId, Long contractId, Long runId, DocumentType type, String title, File source)
            throws IOException, SQLException {
        if (source == null || !source.isFile()) {
            throw new IOException("Datei nicht gefunden: " + source);
        }
        LocalDateTime now = LocalDateTime.now();
        Path dir = root.toPath().resolve(String.valueOf(employeeId)).resolve(String.valueOf(now.getYear()));
        Files.createDirectories(dir);
        String name = STAMP.format(now) + "_" + type.name().toLowerCase(Locale.ROOT) + "_" + safeName(source.getName());
        Path target = dir.resolve(name);
        int n = 1;
        while (Files.exists(target)) {
            target = dir.resolve((n++) + "_" + name);
        }
        Files.copy(source.toPath(), target, StandardCopyOption.COPY_ATTRIBUTES);
        target.toFile().setWritable(false, false);

        ArchivedDocument d = new ArchivedDocument();
        d.employeeId = employeeId;
        d.contractId = contractId;
        d.payrollRunId = runId;
        d.documentType = type;
        d.title = title == null || title.isBlank() ? type.label() : title;
        d.fileName = source.getName();
        d.storagePath = root.toPath().relativize(target).toString().replace('\\', '/');
        d.mimeType = mimeType(source.getName());
        d.sha256 = sha256(target.toFile());
        d.fileSize = Files.size(target);
        d.archivedAt = now;
        d.retainUntil = retainUntil(type, now.toLocalDate());
        repo.insertDocument(d);
        return d;
    }

    /**
     * @return the end of the retention period: 31.12. of the year of the
     * record plus the years of the document type
     */
    public static LocalDate retainUntil(DocumentType type, LocalDate recordDate) {
        return LocalDate.of(recordDate.getYear() + type.retentionYears(), 12, 31);
    }

    public File file(ArchivedDocument d) {
        return root.toPath().resolve(d.storagePath).toFile();
    }

    /**
     * @return true if the file exists and has the registered checksum
     */
    public boolean verify(ArchivedDocument d) {
        File f = file(d);
        try {
            return f.isFile() && sha256(f).equalsIgnoreCase(d.sha256.trim());
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Checks all records of an employee.
     *
     * @return problems, empty if all files are intact
     */
    public List<String> verifyAll(long employeeId) throws SQLException {
        List<String> out = new ArrayList<>();
        for (ArchivedDocument d : repo.listDocuments(employeeId)) {
            if (!verify(d)) {
                out.add(d.documentType.label() + " '" + d.title + "' (" + d.storagePath + "): Datei fehlt oder wurde verändert.");
            }
        }
        return out;
    }

    /**
     * @return the document types missing for an employee (checklist)
     */
    public List<DocumentType> missingTypes(long employeeId, boolean hasRuns) throws SQLException {
        return missingTypes(employeeId, hasRuns, java.time.LocalDate.now());
    }

    /**
     * @param hasRuns whether the employee has payroll runs (payslips and time
     * sheets are needed then)
     * @param today the payroll account of a year is needed once the year is
     * over and it has locked payroll runs
     * @return the document types that are not archived yet
     */
    public List<DocumentType> missingTypes(long employeeId, boolean hasRuns, java.time.LocalDate today) throws SQLException {
        List<DocumentType> present = repo.listDocuments(employeeId).stream().map(x -> x.documentType).toList();
        boolean closedYear = hasRuns && repo.listRunsOfEmployee(employeeId).stream()
                .anyMatch(r -> r.isLocked() && r.periodYear < today.getYear());
        List<DocumentType> out = new ArrayList<>();
        for (DocumentType t : DocumentType.values()) {
            boolean needed = switch (t) {
                case TIME_SHEET, PAYSLIP -> hasRuns;
                case PAYROLL_ACCOUNT -> closedYear;
                default -> true;
            };
            if (needed && !present.contains(t)) {
                out.add(t);
            }
        }
        return out;
    }

    public static String sha256(File f) throws IOException {
        try (InputStream in = new DigestInputStream(Files.newInputStream(f.toPath()), MessageDigest.getInstance("SHA-256"))) {
            in.transferTo(java.io.OutputStream.nullOutputStream());
            return HexFormat.of().formatHex(((DigestInputStream) in).getMessageDigest().digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    static String safeName(String n) {
        String s = n == null ? "dokument" : n.replaceAll("[^A-Za-z0-9._-]", "_");
        return s.length() > 120 ? s.substring(s.length() - 120) : s;
    }

    static String mimeType(String name) {
        String n = name.toLowerCase(Locale.ROOT);
        if (n.endsWith(".pdf")) {
            return "application/pdf";
        }
        if (n.endsWith(".odt")) {
            return "application/vnd.oasis.opendocument.text";
        }
        if (n.endsWith(".fodt")) {
            return "application/vnd.oasis.opendocument.text-flat-xml";
        }
        if (n.endsWith(".png")) {
            return "image/png";
        }
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (n.endsWith(".xml")) {
            return "application/xml";
        }
        if (n.endsWith(".csv")) {
            return "text/csv";
        }
        return "application/octet-stream";
    }
}
