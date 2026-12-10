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
package org.openyabs.pruefung.db.migration;

import java.util.List;

/**
 * Dialect-aware, transactional schema migration service exposed to plugins via
 * {@link mpv5.plugin.api.ExtensionContext#migrations()}.
 */
public interface MigrationService {

    /**
     * @return the detected {@link DatabaseDialect} of the local openYabs database
     */
    DatabaseDialect dialect();

    /**
     * @return the highest schema version currently recorded for this plugin, or {@code 0} if none
     */
    int currentVersion();

    /**
     * Applies all pending migrations for this plugin in strictly ascending
     * version order. Each migration executes transactionally.
     * <p>
     * Fails with {@link SchemaVersionException} if:
     * <ul>
     * <li>the database already contains a version higher than the maximum
     * version supplied by the plugin (incompatible newer schema)</li>
     * <li>an already-applied migration's checksum does not match</li>
     * <li>duplicate or non-positive version numbers are provided</li>
     * <li>any SQL statement fails</li>
     * </ul>
     *
     * @param migrations ordered or unordered list of plugin migrations
     * @return the resulting schema version
     */
    int migrate(List<PluginMigration> migrations);
}
