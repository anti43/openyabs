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
import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.Arrays;

/**
 * Request describing a file or byte payload to store immutably in the local
 * openYabs plugin archive.
 */
public final class ArchiveRequest {

    private final String archiveId;
    private final String entityType;
    private final String entityId;
    private final Integer yabsContactId;
    private final Integer yabsItemId;
    private final String originalName;
    private final String mimeType;
    private final byte[] content;
    private final String expectedSha256;
    private final LocalDate retentionUntil;

    private ArchiveRequest(Builder b) {
        this.archiveId = b.archiveId;
        this.entityType = b.entityType;
        this.entityId = b.entityId;
        this.yabsContactId = b.yabsContactId;
        this.yabsItemId = b.yabsItemId;
        this.originalName = b.originalName;
        this.mimeType = b.mimeType;
        this.content = Arrays.copyOf(b.content, b.content.length);
        this.expectedSha256 = b.expectedSha256;
        this.retentionUntil = b.retentionUntil;
    }

    public String archiveId() {
        return archiveId;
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

    public byte[] content() {
        return Arrays.copyOf(content, content.length);
    }

    public String expectedSha256() {
        return expectedSha256;
    }

    public LocalDate retentionUntil() {
        return retentionUntil;
    }

    public static Builder builder(String originalName, String mimeType, byte[] content) {
        return new Builder(originalName, mimeType, content);
    }

    public static Builder fromFile(File file, String mimeType) throws IOException {
        if (file == null || !file.isFile()) {
            throw new IOException("File does not exist: " + file);
        }
        return new Builder(file.getName(), mimeType, Files.readAllBytes(file.toPath()));
    }

    public static final class Builder {

        private String archiveId;
        private String entityType = "document";
        private String entityId = "";
        private Integer yabsContactId;
        private Integer yabsItemId;
        private final String originalName;
        private final String mimeType;
        private final byte[] content;
        private String expectedSha256;
        private LocalDate retentionUntil;

        private Builder(String originalName, String mimeType, byte[] content) {
            if (originalName == null || originalName.trim().isEmpty()) {
                throw new IllegalArgumentException("originalName must not be blank");
            }
            if (content == null) {
                throw new IllegalArgumentException("content must not be null");
            }
            this.originalName = originalName.trim();
            this.mimeType = (mimeType == null || mimeType.trim().isEmpty())
                    ? "application/octet-stream" : mimeType.trim();
            this.content = Arrays.copyOf(content, content.length);
        }

        public Builder archiveId(String archiveId) {
            this.archiveId = archiveId;
            return this;
        }

        public Builder entity(String entityType, String entityId) {
            this.entityType = entityType == null ? "document" : entityType;
            this.entityId = entityId == null ? "" : entityId;
            return this;
        }

        public Builder yabsContactId(Integer contactId) {
            this.yabsContactId = contactId;
            return this;
        }

        public Builder yabsItemId(Integer itemId) {
            this.yabsItemId = itemId;
            return this;
        }

        public Builder expectedSha256(String sha256Hex) {
            this.expectedSha256 = sha256Hex;
            return this;
        }

        public Builder retentionUntil(LocalDate retentionUntil) {
            this.retentionUntil = retentionUntil;
            return this;
        }

        public ArchiveRequest build() {
            return new ArchiveRequest(this);
        }
    }
}
