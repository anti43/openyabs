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

/**
 * Thrown when a plugin's database schema cannot be migrated safely or is at a
 * version incompatible with the running plugin build.
 */
public class SchemaVersionException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public SchemaVersionException(String message) {
        super(message);
    }

    public SchemaVersionException(String message, Throwable cause) {
        super(message, cause);
    }
}
