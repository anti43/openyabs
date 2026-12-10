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
package org.openyabs.pruefung.archive;

import java.io.File;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import mpv5.db.common.DatabaseObject;
import mpv5.plugin.api.LockedDocumentProvider;

/**
 * Immutable local archive service exposed to openYabs plugins via
 * {@link mpv5.plugin.api.ExtensionContext#archive()}.
 * <p>
 * Stores documents and binary attachments (PDF/A, photos, JSON snapshots) with
 * SHA-256 checksums, read-only permissions, integrity verification, record
 * linkage, and integration with {@link LockedDocumentProvider} and GDPR
 * retention checks.
 */
public interface ArchiveService {

    /**
     * Stores a file immutably in the local archive, computing and verifying its
     * SHA-256 checksum. Existing archive IDs cannot be overwritten.
     */
    ArchiveEntry store(ArchiveRequest request);

    Optional<ArchiveEntry> findById(String archiveId);

    List<ArchiveEntry> findByEntity(String entityType, String entityId);

    List<ArchiveEntry> findByContact(int yabsContactId);

    /**
     * Returns the latest retention date across all archive entries linked to
     * {@code yabsContactId}, or {@code null} if none impose a retention period.
     */
    LocalDate latestRetentionForContact(int yabsContactId);

    /**
     * Resolves the local filesystem path for an {@link ArchiveEntry}.
     */
    File resolveFile(ArchiveEntry entry);

    /**
     * Verifies that the archived file exists and matches its recorded size and
     * SHA-256 checksum.
     */
    boolean verify(String archiveId);

    /**
     * Verifies all entries stored by this plugin and returns any detected
     * integrity issues (empty list if all entries are intact).
     */
    List<ArchiveVerificationIssue> verifyAll();

    /**
     * Deletes archive entries for {@code yabsContactId} whose retention period
     * has expired (or is null). Refuses deletion if any entry for the contact
     * still has a retention date on or after {@code today}.
     *
     * @return number of purged archive entries
     */
    int purgeExpiredByContact(int yabsContactId, LocalDate today);

    /**
     * Creates a {@link LockedDocumentProvider} backed by this archive service.
     *
     * @param archiveIdLookup maps a {@link DatabaseObject} to its archived
     * document ID, or {@code null} if the record is not locked by this plugin
     */
    LockedDocumentProvider asLockedDocumentProvider(Function<DatabaseObject, String> archiveIdLookup);
}
