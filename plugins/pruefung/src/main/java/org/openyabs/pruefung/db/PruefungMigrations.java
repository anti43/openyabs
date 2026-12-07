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
package org.openyabs.pruefung.db;

import java.util.List;
import org.openyabs.pruefung.db.migration.DatabaseDialect;
import org.openyabs.pruefung.db.migration.PluginMigration;

/**
 * Versioned local schema migrations ({@code pruef_*}) for the Prüf-Plugin in
 * openYabs (portable across H2, Derby, MySQL/MariaDB, and PostgreSQL via the
 * Teil-A {@link org.openyabs.pruefung.db.migration.MigrationService}).
 */
public final class PruefungMigrations {

    public static final int LATEST_VERSION = 3;

    private PruefungMigrations() {
    }

    public static List<PluginMigration> all() {
        PluginMigration v1 = PluginMigration.builder(1, "Initial pruef_* local schema (v1)")
                .sql("CREATE TABLE pruef_regelpaket ("
                        + "paket_uuid VARCHAR(36) PRIMARY KEY, "
                        + "paket_id VARCHAR(80) NOT NULL, "
                        + "rules_version VARCHAR(32) NOT NULL, "
                        + "katalog_version VARCHAR(16) NOT NULL, "
                        + "vorgaenger_paket_id VARCHAR(80), "
                        + "titel VARCHAR(200) NOT NULL, "
                        + "sha256 CHAR(64) NOT NULL, "
                        + "canonical_json ${TEXT} NOT NULL, "
                        + "status VARCHAR(24) NOT NULL, "
                        + "unverified_count INTEGER NOT NULL, "
                        + "released_by VARCHAR(120), "
                        + "released_at ${TIMESTAMP}, "
                        + "created_at ${TIMESTAMP} NOT NULL"
                        + ")${TABLE_SUFFIX}")
                .sql("CREATE INDEX idx_pruef_rp_status ON pruef_regelpaket (status)")
                .sql("CREATE TABLE pruef_objekt ("
                        + "objekt_id VARCHAR(36) PRIMARY KEY, "
                        + "yabs_contact_id INTEGER NOT NULL, "
                        + "bezeichnung VARCHAR(200) NOT NULL, "
                        + "standort_strasse VARCHAR(200), "
                        + "standort_plz VARCHAR(20), "
                        + "standort_ort VARCHAR(120), "
                        + "ansprechpartner_name VARCHAR(120), "
                        + "ansprechpartner_telefon VARCHAR(80), "
                        + "gebaeudetyp VARCHAR(60), "
                        + "netzsystem VARCHAR(20), "
                        + "nennspannung_gegen_erde DOUBLE PRECISION, "
                        + "nennspannung_aussenleiter DOUBLE PRECISION, "
                        + "netzfrequenz DOUBLE PRECISION, "
                        + "errichtungsjahr INTEGER, "
                        + "errichtungsjahr_geschaetzt ${BOOLEAN} NOT NULL, "
                        + "errichtungsnorm VARCHAR(200), "
                        + "hauptabsicherung_art VARCHAR(60), "
                        + "hauptabsicherung_nennstrom DOUBLE PRECISION, "
                        + "notizen ${TEXT}, "
                        + "created_at ${TIMESTAMP} NOT NULL, "
                        + "updated_at ${TIMESTAMP} NOT NULL"
                        + ")${TABLE_SUFFIX}")
                .sql("CREATE INDEX idx_pruef_obj_contact ON pruef_objekt (yabs_contact_id)")
                .sql("CREATE TABLE pruef_messmittel ("
                        + "instrument_id VARCHAR(36) PRIMARY KEY, "
                        + "label VARCHAR(120) NOT NULL, "
                        + "manufacturer VARCHAR(120), "
                        + "model VARCHAR(120), "
                        + "serial_number VARCHAR(120), "
                        + "calibration_valid_until DATE, "
                        + "uncertainty_percent DOUBLE PRECISION, "
                        + "is_default ${BOOLEAN} NOT NULL, "
                        + "active ${BOOLEAN} NOT NULL, "
                        + "updated_at ${TIMESTAMP} NOT NULL"
                        + ")${TABLE_SUFFIX}")
                .sql("CREATE TABLE pruef_tablet ("
                        + "device_id VARCHAR(36) PRIMARY KEY, "
                        + "label VARCHAR(120) NOT NULL, "
                        + "auth_mode VARCHAR(16) NOT NULL, "
                        + "db_login VARCHAR(120), "
                        + "status VARCHAR(24) NOT NULL, "
                        + "setup_expires_at ${TIMESTAMP}, "
                        + "activated_at ${TIMESTAMP}, "
                        + "revoked_at ${TIMESTAMP}, "
                        + "last_seen_at ${TIMESTAMP}, "
                        + "created_at ${TIMESTAMP} NOT NULL"
                        + ")${TABLE_SUFFIX}")
                .sql("CREATE TABLE pruef_auftrag ("
                        + "order_id VARCHAR(36) PRIMARY KEY, "
                        + "objekt_id VARCHAR(36) NOT NULL, "
                        + "yabs_contact_id INTEGER NOT NULL, "
                        + "yabs_item_id INTEGER, "
                        + "vorprotokoll_id VARCHAR(36), "
                        + "hauptprotokoll_id VARCHAR(36), "
                        + "protokoll_typ VARCHAR(24) NOT NULL, "
                        + "version_nr INTEGER NOT NULL, "
                        + "version_grund VARCHAR(500), "
                        + "protokollnummer VARCHAR(64), "
                        + "paket_uuid VARCHAR(36) NOT NULL, "
                        + "rechtsrahmen_id VARCHAR(80) NOT NULL, "
                        + "status VARCHAR(32) NOT NULL, "
                        + "erfassungsmodus VARCHAR(24) NOT NULL, "
                        + "assigned_device_id VARCHAR(36), "
                        + "pruefbeginn DATE, "
                        + "pruefende DATE, "
                        + "stammdaten_snapshot_json ${TEXT}, "
                        + "rollen_json ${TEXT}, "
                        + "pflichtabfrage_json ${TEXT}, "
                        + "ausschluesse_json ${TEXT}, "
                        + "bewertung_json ${TEXT}, "
                        + "empfohlene_frist_monate INTEGER, "
                        + "frist_begruendung VARCHAR(500), "
                        + "gesamtergebnis VARCHAR(64), "
                        + "gesamtergebnis_bestaetigt ${BOOLEAN} NOT NULL, "
                        + "kalibrierung_ausnahme_grund VARCHAR(500), "
                        + "pdf_archive_id VARCHAR(64), "
                        + "gefahrenhinweis_archive_id VARCHAR(64), "
                        + "snapshot_archive_id VARCHAR(64), "
                        + "snapshot_sha256 CHAR(64), "
                        + "bridge_purged_at ${TIMESTAMP}, "
                        + "finalized_at ${TIMESTAMP}, "
                        + "finalized_by VARCHAR(120), "
                        + "created_at ${TIMESTAMP} NOT NULL, "
                        + "updated_at ${TIMESTAMP} NOT NULL"
                        + ")${TABLE_SUFFIX}")
                .sql("CREATE UNIQUE INDEX idx_pruef_auftrag_nr ON pruef_auftrag (protokollnummer)")
                .sql("CREATE INDEX idx_pruef_auftrag_contact ON pruef_auftrag (yabs_contact_id)")
                .sql("CREATE INDEX idx_pruef_auftrag_status ON pruef_auftrag (status)")
                .sql("CREATE TABLE pruef_knoten ("
                        + "node_id VARCHAR(36) PRIMARY KEY, "
                        + "order_id VARCHAR(36) NOT NULL, "
                        + "parent_node_id VARCHAR(36), "
                        + "sort_order INTEGER NOT NULL, "
                        + "ebene VARCHAR(24) NOT NULL, "
                        + "bezeichnung VARCHAR(200) NOT NULL, "
                        + "nummer VARCHAR(40), "
                        + "ist_rcbo ${BOOLEAN} NOT NULL, "
                        + "ausgeschlossen ${BOOLEAN} NOT NULL, "
                        + "ausschluss_grund VARCHAR(500), "
                        + "zurueckgestellt ${BOOLEAN} NOT NULL, "
                        + "zurueckgestellt_notiz VARCHAR(500), "
                        + "daten_json ${TEXT}, "
                        + "vorjahr_json ${TEXT}, "
                        + "bewertung_json ${TEXT}"
                        + ")${TABLE_SUFFIX}")
                .sql("CREATE INDEX idx_pruef_knoten_order ON pruef_knoten (order_id)")
                .sql("CREATE TABLE pruef_pa_messpunkt ("
                        + "point_id VARCHAR(36) PRIMARY KEY, "
                        + "order_id VARCHAR(36) NOT NULL, "
                        + "node_id VARCHAR(36) NOT NULL, "
                        + "art VARCHAR(16) NOT NULL, "
                        + "bezeichnung VARCHAR(200) NOT NULL, "
                        + "messwert_ohm DOUBLE PRECISION, "
                        + "qualifikator VARCHAR(4), "
                        + "instrument_id VARCHAR(36), "
                        + "status VARCHAR(24), "
                        + "notiz VARCHAR(500)"
                        + ")${TABLE_SUFFIX}")
                .sql("CREATE INDEX idx_pruef_pa_order ON pruef_pa_messpunkt (order_id)")
                .sql("CREATE TABLE pruef_checkliste_antwort ("
                        + "answer_id VARCHAR(36) PRIMARY KEY, "
                        + "order_id VARCHAR(36) NOT NULL, "
                        + "node_id VARCHAR(36) NOT NULL, "
                        + "checkliste_id VARCHAR(80) NOT NULL, "
                        + "punkt_id VARCHAR(80) NOT NULL, "
                        + "status VARCHAR(24) NOT NULL, "
                        + "begruendung VARCHAR(500), "
                        + "bemerkung VARCHAR(500), "
                        + "updated_at ${TIMESTAMP} NOT NULL"
                        + ")${TABLE_SUFFIX}")
                .sql("CREATE INDEX idx_pruef_cl_order ON pruef_checkliste_antwort (order_id)")
                .sql("CREATE TABLE pruef_mangel ("
                        + "defect_id VARCHAR(36) PRIMARY KEY, "
                        + "order_id VARCHAR(36) NOT NULL, "
                        + "node_id VARCHAR(36), "
                        + "checkliste_punkt_id VARCHAR(80), "
                        + "vorprotokoll_defect_id VARCHAR(36), "
                        + "altmangel_status VARCHAR(24), "
                        + "titel VARCHAR(200) NOT NULL, "
                        + "beschreibung ${TEXT}, "
                        + "ort_text VARCHAR(200), "
                        + "klasse_vorschlag_tablet VARCHAR(40), "
                        + "klasse_final VARCHAR(40), "
                        + "abweichung_begruendung VARCHAR(500), "
                        + "erzeugt_gefahrenhinweis ${BOOLEAN} NOT NULL, "
                        + "gefahrenhinweis_json ${TEXT}, "
                        + "created_at ${TIMESTAMP} NOT NULL"
                        + ")${TABLE_SUFFIX}")
                .sql("CREATE INDEX idx_pruef_mangel_order ON pruef_mangel (order_id)")
                .sql("CREATE TABLE pruef_anhang ("
                        + "attachment_id VARCHAR(36) PRIMARY KEY, "
                        + "order_id VARCHAR(36) NOT NULL, "
                        + "node_id VARCHAR(36), "
                        + "defect_id VARCHAR(36), "
                        + "checkliste_punkt_id VARCHAR(80), "
                        + "kind VARCHAR(32) NOT NULL, "
                        + "mime_type VARCHAR(80) NOT NULL, "
                        + "sha256 CHAR(64) NOT NULL, "
                        + "archive_id VARCHAR(64) NOT NULL, "
                        + "meta_json ${TEXT}, "
                        + "created_at ${TIMESTAMP} NOT NULL"
                        + ")${TABLE_SUFFIX}")
                .sql("CREATE INDEX idx_pruef_anhang_order ON pruef_anhang (order_id)")
                .sql("CREATE TABLE pruef_unterschrift ("
                        + "signature_id VARCHAR(36) PRIMARY KEY, "
                        + "order_id VARCHAR(36) NOT NULL, "
                        + "rolle VARCHAR(40) NOT NULL, "
                        + "signer_name VARCHAR(120), "
                        + "signed_at ${TIMESTAMP}, "
                        + "ort VARCHAR(120), "
                        + "abwesend_oder_verweigert ${BOOLEAN} NOT NULL, "
                        + "grund VARCHAR(500), "
                        + "content_sha256 CHAR(64), "
                        + "attachment_id VARCHAR(36)"
                        + ")${TABLE_SUFFIX}")
                .sql("CREATE INDEX idx_pruef_sig_order ON pruef_unterschrift (order_id)")
                .sql("CREATE TABLE pruef_audit_log ("
                        + "audit_id VARCHAR(36) PRIMARY KEY, "
                        + "chain_seq BIGINT NOT NULL, "
                        + "order_id VARCHAR(36), "
                        + "source VARCHAR(24) NOT NULL, "
                        + "actor VARCHAR(120) NOT NULL, "
                        + "occurred_at ${TIMESTAMP} NOT NULL, "
                        + "entity_type VARCHAR(64) NOT NULL, "
                        + "entity_id VARCHAR(64) NOT NULL, "
                        + "action VARCHAR(64) NOT NULL, "
                        + "field_name VARCHAR(120), "
                        + "old_value ${TEXT}, "
                        + "new_value ${TEXT}, "
                        + "reason VARCHAR(500), "
                        + "prev_hash CHAR(64) NOT NULL, "
                        + "row_hash CHAR(64) NOT NULL"
                        + ")${TABLE_SUFFIX}")
                .sql("CREATE UNIQUE INDEX idx_pruef_audit_seq ON pruef_audit_log (chain_seq)")
                .sql("CREATE INDEX idx_pruef_audit_order ON pruef_audit_log (order_id)")
                .sql("CREATE TABLE pruef_nummernkreis ("
                        + "prefix VARCHAR(24) NOT NULL, "
                        + "jahr INTEGER NOT NULL, "
                        + "last_number INTEGER NOT NULL, "
                        + "PRIMARY KEY (prefix, jahr)"
                        + ")${TABLE_SUFFIX}")
                .build();

        // v2: reports without measurements (Bestandsaufnahme, Kaufberatung) have no legal
        // framework and an optional rule package, so both columns may be empty. Changing a
        // column's NULL constraint has no portable SQL, hence one statement set per database.
        PluginMigration v2 = PluginMigration.builder(2, "pruef_auftrag: paket_uuid und rechtsrahmen_id optional")
                .forDialect(DatabaseDialect.H2,
                        "ALTER TABLE pruef_auftrag ALTER COLUMN paket_uuid SET NULL",
                        "ALTER TABLE pruef_auftrag ALTER COLUMN rechtsrahmen_id SET NULL")
                .forDialect(DatabaseDialect.DERBY,
                        "ALTER TABLE pruef_auftrag ALTER COLUMN paket_uuid NULL",
                        "ALTER TABLE pruef_auftrag ALTER COLUMN rechtsrahmen_id NULL")
                .forDialect(DatabaseDialect.MYSQL,
                        "ALTER TABLE pruef_auftrag MODIFY paket_uuid VARCHAR(36) NULL",
                        "ALTER TABLE pruef_auftrag MODIFY rechtsrahmen_id VARCHAR(80) NULL")
                .forDialect(DatabaseDialect.POSTGRES,
                        "ALTER TABLE pruef_auftrag ALTER COLUMN paket_uuid DROP NOT NULL",
                        "ALTER TABLE pruef_auftrag ALTER COLUMN rechtsrahmen_id DROP NOT NULL")
                .build();
        // v3: for reports without measurements, gesamtergebnis holds the written summary /
        // overall impression instead of a short verdict, so 64 characters are too few.
        PluginMigration v3 = PluginMigration.builder(3, "pruef_auftrag: gesamtergebnis bis 2000 Zeichen")
                .forDialect(DatabaseDialect.H2,
                        "ALTER TABLE pruef_auftrag ALTER COLUMN gesamtergebnis SET DATA TYPE VARCHAR(2000)")
                .forDialect(DatabaseDialect.DERBY,
                        "ALTER TABLE pruef_auftrag ALTER COLUMN gesamtergebnis SET DATA TYPE VARCHAR(2000)")
                .forDialect(DatabaseDialect.MYSQL,
                        "ALTER TABLE pruef_auftrag MODIFY gesamtergebnis VARCHAR(2000) NULL")
                .forDialect(DatabaseDialect.POSTGRES,
                        "ALTER TABLE pruef_auftrag ALTER COLUMN gesamtergebnis TYPE VARCHAR(2000)")
                .build();
        return List.of(v1, v2, v3);
    }
}
