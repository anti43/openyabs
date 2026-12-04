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

/**
 * Integrity problem detected when verifying an archived file against its
 * stored SHA-256 digest and size.
 */
public final class ArchiveVerificationIssue {

    public enum Kind {
        MISSING_FILE,
        SIZE_MISMATCH,
        CHECKSUM_MISMATCH,
        READ_ERROR
    }

    private final String archiveId;
    private final Kind kind;
    private final String detail;

    public ArchiveVerificationIssue(String archiveId, Kind kind, String detail) {
        this.archiveId = archiveId;
        this.kind = kind;
        this.detail = detail == null ? "" : detail;
    }

    public String archiveId() {
        return archiveId;
    }

    public Kind kind() {
        return kind;
    }

    public String detail() {
        return detail;
    }

    @Override
    public String toString() {
        return kind + " [" + archiveId + "]: " + detail;
    }
}
