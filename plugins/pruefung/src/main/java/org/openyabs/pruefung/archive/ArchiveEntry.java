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

import java.time.Instant;
import java.time.LocalDate;

/**
 * Immutable metadata record for a file stored in the local openYabs plugin
 * archive.
 */
public final class ArchiveEntry {

    private final String archiveId;
    private final String pluginId;
    private final String entityType;
    private final String entityId;
    private final Integer yabsContactId;
    private final Integer yabsItemId;
    private final String originalName;
    private final String mimeType;
    private final long sizeBytes;
    private final String sha256;
    private final String relativePath;
    private final LocalDate retentionUntil;
    private final Instant createdAt;

    public ArchiveEntry(String archiveId, String pluginId, String entityType, String entityId,
            Integer yabsContactId, Integer yabsItemId, String originalName, String mimeType,
            long sizeBytes, String sha256, String relativePath, LocalDate retentionUntil, Instant createdAt) {
        this.archiveId = archiveId;
        this.pluginId = pluginId;
        this.entityType = entityType;
        this.entityId = entityId;
        this.yabsContactId = yabsContactId;
        this.yabsItemId = yabsItemId;
        this.originalName = originalName;
        this.mimeType = mimeType;
        this.sizeBytes = sizeBytes;
        this.sha256 = sha256;
        this.relativePath = relativePath;
        this.retentionUntil = retentionUntil;
        this.createdAt = createdAt;
    }

    public String archiveId() {
        return archiveId;
    }

    public String pluginId() {
        return pluginId;
    }

    public String entityType() {
        return entityType;
    }

    public String entityId() {
        return entityId;
    }

    public Integer yabsContactId() {
        return yabsContactId;
    }

    public Integer yabsItemId() {
        return yabsItemId;
    }

    public String originalName() {
        return originalName;
    }

    public String mimeType() {
        return mimeType;
    }

    public long sizeBytes() {
        return sizeBytes;
    }

    public String sha256() {
        return sha256;
    }

    public String relativePath() {
        return relativePath;
    }

    public LocalDate retentionUntil() {
        return retentionUntil;
    }

    public Instant createdAt() {
        return createdAt;
    }
}
