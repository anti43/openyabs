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

/**
 * Fixed texts of the protocol type {@link DomainModels.ProtocolType#BESTANDSAUFNAHME}
 * (visuelle Bestandsaufnahme / technische Kaufberatung).
 * <p>
 * The notice is part of the software, not of the rule package: it cannot be edited or
 * left out, and it appears in the app, on every page of the PDF and in the JSON
 * snapshot. The tablet app uses the same wording ({@code apps/pruef-tablet/src/model/visualSurvey.ts}).
 */
public final class VisualSurvey {

    public static final String TITEL = "Visuelle Bestandsaufnahme / technische Kaufberatung";

    /**
     * Full notice on the cover page, in the app and in the snapshot.
     */
    public static final String HINWEIS = "Wichtiger Hinweis: Dieser Bericht beruht ausschließlich auf einer "
            + "visuellen Bestandsaufnahme (Besichtigen). Es sind keine Messungen und keine Erprobungen erfolgt. "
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

    /**
     * Suffix of the number range, so these reports never share numbers with inspection
     * protocols ({@code <PRÄFIX>-BA-<JAHR>-<LAUFNUMMER>}).
     */
    public static final String NUMMERNKREIS_SUFFIX = "-BA";

    private VisualSurvey() {
    }
}
