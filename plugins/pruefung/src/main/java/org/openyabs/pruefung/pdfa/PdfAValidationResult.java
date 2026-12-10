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
package org.openyabs.pruefung.pdfa;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Result of validating a PDF file against ISO 19005-3 (PDF/A-3b) using veraPDF.
 */
public final class PdfAValidationResult {

    private final boolean compliant;
    private final String profileName;
    private final int totalAssertions;
    private final List<String> errors;

    public PdfAValidationResult(boolean compliant, String profileName, int totalAssertions, List<String> errors) {
        this.compliant = compliant;
        this.profileName = profileName == null ? "PDF/A-3B" : profileName;
        this.totalAssertions = totalAssertions;
        this.errors = errors == null
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<String>(errors));
    }

    public boolean isCompliant() {
        return compliant;
    }

    public String profileName() {
        return profileName;
    }

    public int totalAssertions() {
        return totalAssertions;
    }

    public List<String> errors() {
        return errors;
    }

    @Override
    public String toString() {
        return "PdfAValidationResult{compliant=" + compliant + ", profile=" + profileName
                + ", assertions=" + totalAssertions + ", errors=" + errors.size() + "}";
    }
}
