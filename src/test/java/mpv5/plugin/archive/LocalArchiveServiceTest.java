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
package mpv5.plugin.archive;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import mpv5.plugin.api.LockedDocumentProvider;
import mpv5.plugin.api.archive.ArchiveEntry;
import mpv5.plugin.api.archive.ArchiveRequest;
import mpv5.plugin.api.archive.ArchiveVerificationIssue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalArchiveServiceTest {

    @TempDir
    Path tempDir;

    private static Connection openMemoryH2() throws Exception {
        String db = "archtest_" + UUID.randomUUID().toString().replace("-", "");
        return DriverManager.getConnection("jdbc:h2:mem:" + db + ";DB_CLOSE_DELAY=-1", "sa", "");
    }

    @Test
    void storesVerifiesDetectsTamperingAndEnforcesRetention() throws Exception {
        try (Connection c = openMemoryH2()) {
            LocalArchiveService archive = new LocalArchiveService(
                    "org.example.archive",
                    tempDir.resolve("vault").toFile(),
                    () -> c);

            byte[] payload = "Immutable PDF/A or snapshot bytes".getBytes(StandardCharsets.UTF_8);
            String expectedSha = LocalArchiveService.sha256Hex(payload);

            // Wrong expected SHA-256 is rejected before anything is stored
            assertThrows(IllegalArgumentException.class, () -> archive.store(
                    ArchiveRequest.builder("report.pdf", "application/pdf", payload)
                            .expectedSha256("0000000000000000000000000000000000000000000000000000000000000000")
                            .build()));

            ArchiveEntry entry = archive.store(
                    ArchiveRequest.builder("report.pdf", "application/pdf", payload)
                            .archiveId("arch-001")
                            .entity("order", "ord-1")
                            .yabsContactId(42)
                            .expectedSha256(expectedSha)
                            .retentionUntil(LocalDate.of(2030, 12, 31))
                            .build());

            assertEquals("arch-001", entry.archiveId());
            assertEquals(expectedSha, entry.sha256());
            assertTrue(archive.verify("arch-001"));
            assertTrue(archive.verifyAll().isEmpty());
            assertEquals(LocalDate.of(2030, 12, 31), archive.latestRetentionForContact(42));

            // Immutability: storing same archiveId again must fail
            assertThrows(IllegalStateException.class, () -> archive.store(
                    ArchiveRequest.builder("report.pdf", "application/pdf", payload)
                            .archiveId("arch-001")
                            .build()));

            // LockedDocumentProvider returns archived file and allows when intact
            LockedDocumentProvider locked = archive.asLockedDocumentProvider(rec -> "arch-001");
            File resolved = locked.lockedDocument(null);
            assertNotNull(resolved);
            assertTrue(resolved.isFile());
            assertNull(locked.duplicateRefused(null));

            // Retention guard prevents premature deletion
            assertThrows(IllegalStateException.class,
                    () -> archive.purgeExpiredByContact(42, LocalDate.of(2026, 12, 4)));

            // Tampering with archived file is detected
            assertTrue(resolved.setWritable(true));
            Files.write(resolved.toPath(), "Tampered bytes!!".getBytes(StandardCharsets.UTF_8));
            assertFalse(archive.verify("arch-001"));
            List<ArchiveVerificationIssue> issues = archive.verifyAll();
            assertEquals(1, issues.size());
            assertEquals(ArchiveVerificationIssue.Kind.SIZE_MISMATCH, issues.get(0).kind());

            // Same-size tampering triggers CHECKSUM_MISMATCH and refuses duplicate
            byte[] sameSizeTampered = new byte[payload.length];
            sameSizeTampered[0] = 'X';
            Files.write(resolved.toPath(), sameSizeTampered);
            issues = archive.verifyAll();
            assertEquals(1, issues.size());
            assertEquals(ArchiveVerificationIssue.Kind.CHECKSUM_MISMATCH, issues.get(0).kind());
            assertNotNull(locked.duplicateRefused(null));

            // After retention expiry, contact entries can be purged
            int purged = archive.purgeExpiredByContact(42, LocalDate.of(2031, 1, 1));
            assertEquals(1, purged);
            assertTrue(archive.findByContact(42).isEmpty());
            assertFalse(resolved.exists());
        }
    }
}
