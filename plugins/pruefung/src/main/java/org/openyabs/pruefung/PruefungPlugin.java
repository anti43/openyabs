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
package org.openyabs.pruefung;

import mpv5.plugin.api.ExtensionContext;
import mpv5.plugin.api.YabsExtension;

/**
 * openYabs plugin for periodic inspection of fixed electrical installations
 * (ortsfeste elektrische Anlagen). Local openYabs is the System of Record; an
 * optional ephemeral PostgreSQL or MySQL/MariaDB bridge synchronizes field
 * tablets.
 */
public final class PruefungPlugin implements YabsExtension {

    public static final String ID = "org.openyabs.pruefung";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public String name() {
        return "Prüf-System (Ortsfeste Anlagen)";
    }

    @Override
    public String description() {
        return "Wiederkehrende Prüfung ortsfester elektrischer Anlagen: Regelpakete (Format 1.2), "
                + "Auftrags- und Anlagenverwaltung, Bewertung, PDF/A-3b-Prüfberichte und Tablet-Sync.";
    }

    @Override
    public String version() {
        return YabsExtension.jarVersionOr(getClass(), "1.0.0");
    }

    @Override
    public String author() {
        return "openYabs";
    }

    @Override
    public String minYabsVersion() {
        return "2.0.10";
    }

    @Override
    public java.util.List<mpv5.plugin.api.migration.PluginMigration> migrations() {
        return org.openyabs.pruefung.db.PruefungMigrations.all();
    }

    @Override
    public void start(ExtensionContext ctx) throws Exception {
        // Commands, PrivacyContributor, LockedDocumentProvider, and Swing UI
        // are wired in M3.
    }
}
