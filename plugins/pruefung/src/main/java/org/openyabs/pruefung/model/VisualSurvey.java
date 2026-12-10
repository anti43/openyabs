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
package org.openyabs.pruefung.model;

import org.openyabs.pruefung.model.DomainModels.ProtocolType;

/**
 * Fixed texts of the report types without measurements:
 * {@link ProtocolType#BESTANDSAUFNAHME} (visuelle Bestandsaufnahme) and
 * {@link ProtocolType#KAUFBERATUNG} (technische Kaufberatung).
 * <p>
 * The notice is part of the software, not of the rule package: it cannot be edited or
 * left out, and it appears in the app, on every page of the PDF and in the JSON
 * snapshot. The tablet app uses the same wording ({@code plugins/pruefung/pruef-tablet/src/model/visualSurvey.ts}).
 */
public final class VisualSurvey {

    public static final String TITEL_BESTANDSAUFNAHME = "Visuelle Bestandsaufnahme";

    public static final String TITEL_KAUFBERATUNG = "Technische Kaufberatung";

    /**
     * Full notice on the cover page, in the app and in the snapshot (same for both types).
     */
    public static final String HINWEIS = "Wichtiger Hinweis: Dieser Bericht beruht ausschließlich auf einer "
            + "Besichtigung der elektrischen Anlage. Es sind keine Messungen und keine Erprobungen erfolgt. "
            + "Der Bericht ist keine Prüfung nach DIN VDE 0105-100 und ersetzt keine Sicherheitsprüfung der "
            + "elektrischen Anlage (auch keine wiederkehrende Prüfung nach DGUV Vorschrift 3 bzw. BetrSichV). "
            + "Ohne Messungen sind insbesondere keine Aussagen zur Wirksamkeit der Schutzmaßnahmen möglich "
            + "(z. B. Abschaltbedingungen, Isolationszustand, Schutzleiterverbindungen, Auslösung von "
            + "Fehlerstrom-Schutzeinrichtungen).";

    /**
     * Short notice for the footer of every PDF page.
     */
    public static final String HINWEIS_KURZ = "Keine Messungen erfolgt – kein Ersatz für eine "
            + "Sicherheitsprüfung nach DIN VDE 0105-100";

    private VisualSurvey() {
    }

    /**
     * @return report title of a type without measurements
     */
    public static String titel(ProtocolType type) {
        return type == ProtocolType.KAUFBERATUNG ? TITEL_KAUFBERATUNG : TITEL_BESTANDSAUFNAHME;
    }

    /**
     * Suffix of the number range, so these reports never share numbers with inspection
     * protocols or with each other ({@code <PRÄFIX>-BA-…} / {@code <PRÄFIX>-KB-…}).
     */
    public static String nummernkreisSuffix(ProtocolType type) {
        return type == ProtocolType.KAUFBERATUNG ? "-KB" : "-BA";
    }
}
