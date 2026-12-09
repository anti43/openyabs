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
package org.openyabs.kurzfristig.calc;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Findings of one or more checks.
 */
public final class CheckResult {

    private final List<Finding> findings = new ArrayList<>();

    public CheckResult add(Finding f) {
        if (f != null) {
            findings.add(f);
        }
        return this;
    }

    public CheckResult addAll(Collection<Finding> fs) {
        if (fs != null) {
            fs.forEach(this::add);
        }
        return this;
    }

    public CheckResult addAll(CheckResult other) {
        return other == null ? this : addAll(other.findings);
    }

    public List<Finding> findings() {
        return Collections.unmodifiableList(findings);
    }

    public boolean hasErrors() {
        return findings.stream().anyMatch(Finding::isError);
    }

    public boolean hasWarnings() {
        return findings.stream().anyMatch(f -> f.severity() == Finding.Severity.WARNING);
    }

    public boolean has(String code) {
        return findings.stream().anyMatch(f -> f.code().equals(code));
    }

    public List<Finding> errors() {
        return findings.stream().filter(Finding::isError).collect(Collectors.toList());
    }

    /**
     * @return all findings, one per line
     */
    public String asText() {
        return findings.stream().map(Finding::toString).collect(Collectors.joining("\n"));
    }

    @Override
    public String toString() {
        return asText();
    }
}
