# Prüf-System v4 – Systemarchitektur, Schnittstellenverträge & Sicherheitskonzept

Dieses Dokument ist die verbindliche Architektur- und Schnittstellenspezifikation für die Umsetzung von `Pruef-System_Prompt_v4.md` (Format 1.2, Variablenkatalog 1.0) im Repository `anti43/openyabs`.

Alle technischen Aussagen zu openYabs stützen sich direkt auf den Quellcode im Repository (`mpv5.plugin.*`, `mpv5.db.common.*`, `mpv5.handler.Privacy`, `mpv5.globals.CompanyInfo`, `mpv5.utils.export.EInvoiceValidator`, `plugins/gobd`, `plugins/handwerk`).

---

## 1. Systemarchitektur & vollständiger Datenfluss

### 1.1 Komponentenübersicht
- **System of Record (führend):** Lokales openYabs (Java 21, H2/Derby/MySQL/PostgreSQL) + lokaler Safe-Storage (plugin-internes Archiv, Teil A). Kernbuchhaltung, Rechnungen, GoBD-Archiv und Kundenstamm verlassen das lokale System nie.
- **Teil A – plugin-interne Infrastruktur (`plugins/pruefung`, kein Eingriff in den yabs-Kern):**
  - `org.openyabs.pruefung.db.migration`: Dialektbezogene Schema-Migrationen des Plugins (`H2`, `DERBY`, `MYSQL`, `POSTGRES`) mit Versionsprüfung (`pruef_schema_version`), ausgeführt im eigenen `start()` auf der bestehenden yabs-Verbindung.
  - `org.openyabs.pruefung.pdfa`: PDF/A-3b-Erzeugung auf Basis von **Apache FOP 2.11** (`lib/fop-core-2.11.jar`) und **Apache PDFBox 3.0.8** (`lib/pdfbox-3.0.8.jar`) mit sRGB-ICC-Profil, Schriftarten-Einbettung, echten Seitenumbrüchen/wiederholten Tabellenköpfen, eingebetteten Dateien (`AFRelationship`) und **veraPDF-Validierung** über den vorhandenen Mustang-Validator.
  - `org.openyabs.pruefung.archive`: Unveränderliche lokale Ablage im `dataFolder()` des Plugins mit SHA-256-Prüfsumme, Integritätsprüfung (`pruef_archiv`), Verknüpfung zu yabs-Datensätzen sowie Anbindung an die bestehenden `LockedDocumentProvider` und `PrivacyContributor`.
- **Teil B – Prüf-Plugin (`plugins/pruefung/`, gebaut als `build/plugins/pruefung.jar`):**
  - Regelpaket-Verwaltung (Format 1.2, RFC-8785 JCS, Editor, Freigabe), Objekt-/Messmittel-/Auftragsverwaltung (neu, Folgeprüfung, direkte lokale Erfassung ohne Bridge), verbindliche Formel- & Bedingungs-Engine, Vollständigkeits-Gate, Versionierung (`v1`/`v2`/Nachprüfungsprotokoll), Audit-Hash-Kette, PDF/A-3b-Prüfbericht & Gefahrenhinweis, Remote-Bridge-Sync & **vollständige Remote-Bereinigung**, Messgeräte-CSV-Import (M4).
- **Flüchtige Remote-SQL-Brücke (`pruef_bridge` auf PostgreSQL 15+ oder MySQL 8+/MariaDB 10.6+):**
  - Reiner Transport- und Synchronisationspuffer (aktives Regelpaket, aktive Messmittel, gerade laufende Außendienst-Aufträge). Keine yabs-Kerntabellen.
- **Teil C – Tablet-App (`apps/pruef-tablet/`, Tauri 2 + TypeScript/React/Tailwind + Rust-Kern + Android Kotlin-Bridge):**
  - QR-Onboarding, Argon2id + AES-256-GCM + Android Keystore/Biometrie, verschlüsseltes lokales SQLite + verschlüsselte Fotos, Offline-Erfassung Phasen 1–6 mit orientierender Vor-Ort-Grenzwertwarnung, Vorab-Gefahrenhinweis, Zwischen-Sync und fortsetzbarer Chunk-Upload.

### 1.2 End-to-End-Datenfluss

```mermaid
flowchart LR
    subgraph LocalYabs["Lokales openYabs (System of Record)"]
        YCore["yabs Kern (Contact, Item, CompanyInfo, Privacy)"]
        PartA["Teil A, plugin-intern (Migration, PDF/A-3b, Archiv)"]
        Plugin["Teil B: Prüf-Plugin (pruef_* DB + Engine)"]
        Vault["Lokaler Safe-Storage (PDF/A, Fotos, Snapshots)"]
        YCore <--> Plugin
        PartA <--> Plugin
        PartA --> Vault
    end

    subgraph Bridge["Flüchtige Remote-SQL-Brücke (PG 15+ / MySQL 8+)"]
        BTables["pruef_bridge Basistabellen"]
        BProcs["SECURITY DEFINER Routinen (Modus 1 / 2)"]
        BProcs <--> BTables
    end

    subgraph Tablet["Teil C: Android Tablet-App (Tauri 2 + Rust)"]
        AppUI["React/Tailwind UI (Phasen 1-6, Orient. Warnung)"]
        RustCore["Rust Kern (Argon2id, AES-256-GCM, SQLite, BridgeClient)"]
        Kotlin["Kotlin Bridge (Keystore/Biometrie, Kamera/Galerie, Teilen)"]
        AppUI <--> RustCore
        RustCore <--> Kotlin
    end

    Plugin -- "1. QR-Setup / Regelpaket / Messmittel / Auftrag (TLS verify-full)" --> BTables
    RustCore -- "2. bridge_activate_device & Download" --> BProcs
    RustCore -- "3. bridge_reserve_order" --> BProcs
    RustCore -- "4. Offline Erfassung -> Zwischen-Sync / Chunk-Upload + Manifest" --> BProcs
    Plugin -- "5. Pull + SHA-256 Verify -> lokale DB + Archiv" --> BTables
    Plugin -- "6. Bewertung, Gate, PDF/A-3b + veraPDF, Lokales Archiv" --> Vault
    Plugin -- "7. bridge_purge_order (Remote-Bereinigung)" --> BTables
```

**Direkte lokale Erfassung (ohne Bridge/Tablet):** `lokal_vorbereitet` → `in_bearbeitung` → `final` (komplett lokal in `pruef_*` + Safe-Storage, ohne Remote-SQL-Verbindung).

**Statusautomat (Außendienst):**
`lokal_vorbereitet` → `bereitgestellt` → `reserviert` → (`Zwischen-Sync`, Status bleibt `reserviert`) → `hochgeladen` (oder `konflikt` bei zwischenzeitlich aufgehobener Reservierung) → `uebernommen` → `in_bearbeitung` → `final` → `bridge_bereinigt`.

---

## 2. Datenbankschemata als Schnittstellenverträge

### 2.1 Lokales Schema `pruef_*` (openYabs, dialekttauglich H2 / Derby / MySQL / PostgreSQL)
Alle Tabellen legt das Plugin selbst über seine internen Migrationen (Teil A, ohne `DatabaseConnection.withPrefix`/`runQueries`) auf der bestehenden yabs-Verbindung an. Fachliche Primärschlüssel sind UUIDv7 (`VARCHAR(36)`). Große Textspalten nutzen das dialektbezogene `CLOB`/`LONGTEXT`/`TEXT`-Mapping; Zeitstempel `TIMESTAMP` (MySQL `DATETIME(3)`).

| Tabelle | Zweck & Schlüsselspalten |
|---|---|
| `pruef_regelpaket` | `paket_uuid (PK)`, `paket_id`, `rules_version`, `katalog_version`, `vorgaenger_paket_id`, `sha256`, `canonical_json`, `status` (`entwurf`\|`freigegeben`\|`archiviert`), `unverified_count`, `released_by`, `released_at`, `created_at` |
| `pruef_objekt` | `objekt_id (PK)`, `yabs_contact_id (INT)`, `bezeichnung`, `standort_strasse`, `standort_plz`, `standort_ort`, `ansprechpartner_name`, `ansprechpartner_telefon`, `gebaeudetyp`, `netzsystem`, `nennspannung_gegen_erde`, `nennspannung_aussenleiter`, `netzfrequenz`, `errichtungsjahr`, `errichtungsjahr_geschaetzt`, `errichtungsnorm`, `hauptabsicherung_art`, `hauptabsicherung_nennstrom`, `notizen`, `created_at`, `updated_at` |
| `pruef_messmittel` | `instrument_id (PK)`, `label`, `manufacturer`, `model`, `serial_number`, `calibration_valid_until`, `uncertainty_percent`, `is_default`, `active`, `updated_at` |
| `pruef_tablet` | `device_id (PK)`, `label`, `auth_mode`, `db_login`, `status` (`setup_offen`\|`aktiv`\|`gesperrt`), `setup_expires_at`, `activated_at`, `revoked_at`, `last_seen_at`, `created_at` |
| `pruef_auftrag` | `order_id (PK)`, `objekt_id (FK)`, `yabs_contact_id`, `yabs_item_id`, `vorprotokoll_id`, `hauptprotokoll_id`, `protokoll_typ` (`hauptpruefung`\|`folgepruefung`\|`nachpruefung`), `version_nr`, `protokollnummer (UNIQUE)`, `paket_uuid (FK)`, `rechtsrahmen_id`, `status`, `erfassungsmodus` (`tablet_bridge`\|`lokal_direkt`), `assigned_device_id`, `pruefbeginn`, `pruefende`, `stammdaten_snapshot_json`, `rollen_json`, `pflichtabfrage_json`, `ausschluesse_json`, `bewertung_json`, `empfohlene_frist_monate`, `frist_begruendung`, `gesamtergebnis`, `kalibrierung_ausnahme_begruendung`, `pdf_archive_id`, `gefahrenhinweis_archive_id`, `snapshot_archive_id`, `snapshot_sha256`, `bridge_purged_at`, `finalized_at`, `finalized_by`, `created_at`, `updated_at` |
| `pruef_knoten` | Flexibler Anlagenbaum: `node_id (PK)`, `order_id (FK)`, `parent_node_id`, `sort_order`, `ebene` (`objekt`\|`bereich`\|`verteiler`\|`rcd`\|`stromkreis`), `bezeichnung`, `nummer`, `ist_rcbo`, `ausgeschlossen`, `ausschluss_grund`, `zurueckgestellt`, `zurueckgestellt_notiz`, `daten_json` (Katalog-Stammdaten & Messwerte inkl. Qualifikator, L1/L2/L3, Geräte-ID), `vorjahr_json`, `bewertung_json` |
| `pruef_pa_messpunkt` | HPA/HES & ZPA Messpunkte: `point_id (PK)`, `order_id (FK)`, `node_id (FK)`, `art` (`HPA`\|`ZPA`), `bezeichnung`, `messwert_ohm`, `qualifikator`, `instrument_id`, `status`, `notiz` |
| `pruef_checkliste_antwort` | `answer_id (PK)`, `order_id (FK)`, `node_id (FK)`, `checkliste_id`, `punkt_id`, `status` (`offen`\|`io`\|`mangel`\|`nz`\|`np`), `begruendung`, `bemerkung`, `updated_at` |
| `pruef_mangel` | `defect_id (PK)`, `order_id (FK)`, `node_id`, `checkliste_punkt_id`, `vorprotokoll_defect_id`, `altmangel_status` (`neu`\|`behoben`\|`weiterhin_offen`), `titel`, `beschreibung`, `ort_text`, `klasse_vorschlag_tablet`, `klasse_final`, `abweichung_begruendung`, `erzeugt_gefahrenhinweis`, `gefahrenhinweis_json`, `created_at` |
| `pruef_anhang` | `attachment_id (PK)`, `order_id (FK)`, `node_id`, `defect_id`, `checkliste_punkt_id`, `kind` (`photo`\|`thermography`\|`signature`\|`vorab_pdf`), `mime_type`, `sha256`, `archive_id`, `meta_json` (Thermografie-Lastzustand, Markierungen, Bildtitel), `created_at` |
| `pruef_unterschrift` | `signature_id (PK)`, `order_id (FK)`, `rolle` (`pruefer`\|`betreiber`\|`gefahrenhinweis_betreiber`), `signer_name`, `signed_at`, `ort`, `abwesend_oder_verweigert`, `grund`, `content_sha256`, `attachment_id` |
| `pruef_audit_log` | Unveränderliche Hash-Kette (`prev_hash` → `row_hash` über SHA-256): `audit_id (PK)`, `chain_seq (UNIQUE)`, `order_id`, `source` (`tablet`\|`plugin`\|`bridge_sync`\|`bridge_purge`), `actor`, `occurred_at`, `entity_type`, `entity_id`, `action`, `field_name`, `old_value`, `new_value`, `reason`, `prev_hash`, `row_hash` |
| `pruef_nummernkreis` | Lokale Protokollnummern-Sequenz: `prefix`, `jahr`, `last_number` (`PRIMARY KEY (prefix, jahr)`) → `[PRÄFIX]-[JAHR]-[LAUFNUMMER]` |

**Unveränderlichkeit finalisierter Protokolle:**
1. Anwendungslogik sperrt alle Schreibzugriffe auf `pruef_auftrag`, `pruef_knoten`, `pruef_mangel`, `pruef_checkliste_antwort`, `pruef_unterschrift` sobald `status IN ('final', 'bridge_bereinigt')` (Ausnahme: erlaubter Statusübergang `final` → `bridge_bereinigt` für `bridge_purged_at` + `status` ausschließlich nach Remote-Löschung).
2. Hash-Kette in `pruef_audit_log` (analog `plugins/gobd`) + SHA-256-Archiv-Verifikation über das plugin-interne Archiv (Teil A) + `LockedDocumentProvider`.
3. Wo von der lokalen DB unterstützt (PostgreSQL/MySQL), optionale `BEFORE UPDATE/DELETE`-Trigger; unter H2/Derby über die transaktionale Sperrprüfung und Hash-Kette abgesichert.

### 2.2 Remote-Bridge-Schema `pruef_bridge` (PostgreSQL & MySQL/MariaDB)
Verbindliche SQL-Dateien im Repository:
- [`schema/bridge_postgres.sql`](schema/bridge_postgres.sql) (PostgreSQL 15+, `pgcrypto`, RLS, `SECURITY DEFINER`-Funktionen mit fixiertem `search_path`).
- [`schema/bridge_mysql.sql`](schema/bridge_mysql.sql) (MySQL 8+ / MariaDB 10.6+, ausschließlich `SQL SECURITY DEFINER`-Stored-Procedures – **keine** Stored Functions wegen Binärlog-Einschränkung `log_bin_trust_function_creators`).

Beide Schemata implementieren dieselben 10 Tablet-Routinen (`bridge_activate_device`, `bridge_get_active_rule_package`, `bridge_list_active_instruments`, `bridge_list_available_orders`, `bridge_reserve_order`, `bridge_sync_intermediate`, `bridge_put_chunk`, `bridge_list_uploaded_chunks`, `bridge_put_audit_event`, `bridge_finalize_upload`) sowie die reine Admin-Routine `bridge_purge_order`.

---

## 3. Datenmodelle & Variablenkatalog 1.0

- **Variablenkatalog 1.0:** [`variablenkatalog-1.0.json`](variablenkatalog-1.0.json) — vollständig validiert mit `python3 -I pruefe_regelpaket_v1.2.py regelpaket-1.2.schema.json regelpaket-vorlage-1.2.json --katalog variablenkatalog-1.0.json` (0 Fehler).
- **Gemeinsame Testvektoren:** [`shared_test_vectors.json`](shared_test_vectors.json) — verbindliche Testvektoren für RFC-8785 JCS, I-JSON-Ablehnung, dreiwertige `anwendbarWenn`-Bedingungen (inkl. `code_liste` & strukturelle Abwesenheit), Formeln (inkl. Lazy-Evaluation, `tabelle()` mit Einheitenumrechnung, Typfehler), Qualifikatoren (`>`/`<`/`=`), Vorfahren- & `wirksam.*`-Auflösung (inkl. RCBO und vorgeschaltetem RCD vor UV) und existenzielle `prueffristVorschlaege`-Auswertung.
- **Norm-Testvektor-Platzhalter:** [`norm_test_vectors.json`](norm_test_vectors.json) — getrennt von `regelpaket-1.2.json` (`additionalProperties: false`), alle Fachwerte `null`, Fundstellen `"TODO"`.
- **Java-Datenmodell (`org.openyabs.pruefung.model.*`):** Records/POJOs für `RulePackage`, `VariableCatalog`, `PlantNode`, `MeasurementValue` (`Double value`, `String unit`, `Qualifier qualifier` (`EQ`/`GT`/`LT`), `String instrumentId`, optional `L1`/`L2`/`L3`), `PaPoint`, `ChecklistAnswer`, `Defect`, `HazardNotice`, `SignatureRecord`, `InspectionOrder`, `UploadManifest`, `AuditEvent`.
- **TypeScript-Datenmodell (`apps/pruef-tablet/src/model/types.ts`):** 1:1-JSON-Spiegelung der Java-Modelle (UUIDv7-Strings, ISO-8601-Zeitstempel, identische Feldnamen für Snapshots, Payloads und Manifeste).

---

## 4. QR-Code-Format & Einrichtungsablauf

### 4.1 Kompaktes QR-Payload (JSON → UTF-8 → Base64URL, Präfix `YABSPRUEF1:`)
```json
{
  "v": 1,
  "bt": "postgres",
  "h": "bridge.example.internal",
  "p": 5432,
  "db": "pruef_bridge",
  "m": "mode2",
  "u": "pruef_bridge_tablet",
  "pw": "<transport-password-or-mode1-onetime-pw>",
  "did": "<uuidv7-device-id>",
  "st": "<32-byte-base64url-setup-token>",
  "exp": "2026-12-04T09:15:00Z",
  "ca": "<sha256-pin-or-compact-ca-pem-base64>"
}
```
Erzeugung im Plugin über die bereits in openYabs enthaltene ZXing-Bibliothek (`lib/core-3.3.0.jar`, analog `YabsQRCodeGenerator`).

### 4.2 Atomare Aktivierung & Token-Rotation
1. Plugin erzeugt `device_id` (UUIDv7) + 256-Bit-`setup_token`, speichert `sha256(setup_token)` mit `setup_expires_at = NOW() + 15 min` in `bridge_devices` (Modus 1: legt zusätzlich DB-Login an).
2. Tablet scannt QR-Code, prüft `exp` lokal, zwingt zur Vergabe des App-Masterpassworts, erzeugt 256-Bit-`device_token` im Rust-Kern (CSPRNG) und verbindet sich über **TLS `verify-full` / `VERIFY_IDENTITY` + CA-Pin**.
3. Tablet ruft `bridge_activate_device(device_id, setup_token, sha256(device_token))` auf. Die `SECURITY DEFINER`-Routine sperrt die Zeile (`FOR UPDATE`), prüft Ablaufzeit, Einmaligkeit und Login, speichert `device_token_hash` und löscht `setup_token_hash` + `setup_expires_at` atomar (in Modus 1 rotiert das Tablet zusätzlich sein eigenes DB-Passwort über `ALTER ROLE CURRENT_USER` / `SET PASSWORD`).
4. Der QR-Code ist ab diesem Moment unwiderruflich wertlos.
5. Erst nach erfolgreichem Download von Regelpaket, Messmittelliste und verfügbaren Aufträgen wechselt die App in den Offline-Arbeitsmodus.

---

## 5. Spezifikation der plugin-internen Infrastruktur (Teil A)

Alle Bausteine liegen im Plugin (`plugins/pruefung`, Pakete `org.openyabs.pruefung.db.migration`, `.pdfa`, `.archive`). Der yabs-Kern (`src/main`) bleibt unverändert; das Plugin nutzt nur die bestehende Plugin-API, die bestehende Datenbankverbindung und die Bibliotheken in `lib/`. Datenbanken früherer Entwicklungsstände (Tabellen `yabs_plugin_schema_version` / `yabs_plugin_archive`) werden beim ersten Start einmalig übernommen.

### 5.1 Migrationen (`org.openyabs.pruefung.db.migration`)
- `DatabaseDialect`: `H2`, `DERBY`, `MYSQL`, `POSTGRES` (ermittelt über `ConnectionTypeHandler` / `SqlDialect` / JDBC `DatabaseMetaData`).
- `PluginMigration`: Version (`int > 0`), Beschreibung, dialektspezifische SQL-Statements (`Map<DatabaseDialect, List<String>>` oder Dialekt-Resolver), SHA-256-Prüfsumme.
- `JdbcMigrationService` (im `start()` des Plugins aufgerufen):
  - Verwaltet die plugin-eigene Metadatentabelle `pruef_schema_version (plugin_id, version, description, checksum, applied_at)`.
  - Führt ausstehende Migrationen strikt in aufsteigender Reihenfolge transaktional über direkte JDBC-Statements aus (**ohne** `DatabaseConnection.withPrefix` / `runQueries`). MySQL/MariaDB committen DDL implizit.
  - Bricht den Plugin-Start mit `SchemaVersionException` ab, wenn die DB eine höhere Schemaversion enthält als das Plugin unterstützt oder eine bereits angewandte Migrations-Prüfsumme abweicht.

### 5.2 PDF/A-3b (`org.openyabs.pruefung.pdfa`)
- **Technologie-Begründung für PDF/A-3b + FOP 2.11 / PDFBox 3.0.8:**
  - **PDF/A-3b** (ISO 19005-3) erlaubt gegenüber PDF/A-1b/2b das normgerechte Einbetten beliebiger maschinenlesbarer Begleitdateien (hier: kanonischer JSON-Datensnapshot mit `AFRelationship="Data"`, analog ZUGFeRD/Factur-X), während vollständige Schriftarten-Einbettung und geräteunabhängige Farbdarstellung (sRGB ICC OutputIntent) für langfristige Lesbarkeit sorgen.
  - **Apache FOP 2.11** (in `lib/fop-core-2.11.jar`) bietet nativen XSL-FO-Layout-Satz mit **echtem Seitenumbruch, automatischer Tabellenkopf-Wiederholung (`fo:table-header`)**, `fo:page-number`/`fo:page-number-citation-last` („Seite X von Y“), eingebetteten TrueType-Schriften (`Liberation Sans` / System-Fonts) und direktem `pdf-a-mode=PDF/A-3b`-Ausgabemodus.
  - **Apache PDFBox 3.0.8** (`lib/pdfbox-3.0.8.jar`) dient zum Nachrüsten/Prüfen eingebetteter Dateien, XMP-Metadaten (inkl. `pdfaExtension` für Associated Files) sowie Wasserzeichen/Stempel ohne die veraltete `xdocreport`/`itext-2.1.7`-Strecke.
  - **Validierung:** Automatische PDF/A-3b-Prüfung über **veraPDF** (`org.verapdf.gf.foundry.VeraGreenfieldFoundryProvider` / `PDFAFlavour.PDFA_3_B`, bereits in `lib/validation-model-jakarta-1.30.2.jar` + `lib/validator-2.26.0.jar` über Mustang vorhanden).
- Schnittstelle `PdfAService` (Implementierung `FopPdfAService`):
  - `PdfADocument` Builder: Metadaten (Titel, Autor, Sprache), Briefkopf (`CompanyInfo`), optionales Wasserzeichen, Abschnitte, Key-Value-Blöcke, mehrseitige `PdfATable` mit wiederholtem Kopf, eingebettete Bilder/Unterschriften (`PdfAImage`), `PdfAEmbeddedFile` (Name, MIME-Type, Beschreibung, `AFRelationship`, Bytes).
  - `void renderToPdfA3b(PdfADocument doc, File target) throws PdfAException`
  - `PdfAValidationResult validatePdfA3b(File pdfFile)` (veraPDF-Validierung).

### 5.3 Archiv (`org.openyabs.pruefung.archive`) & Fail-Closed-`PrivacyContributor`
- `ArchiveService` (Implementierung `LocalArchiveService`):
  - Unveränderliche Ablage unter `<pluginDataFolder>/archive/<yyyy>/<archiveId>_<safeName>` (mit Read-Only-Dateirechten) + Metadatentabelle `pruef_archiv (archive_id, plugin_id, entity_type, entity_id, yabs_contact_id, yabs_item_id, original_name, mime_type, size_bytes, sha256, relative_path, retention_until, created_at)`.
  - `ArchiveEntry store(ArchiveRequest req)` (berechnet SHA-256, schreibt atomar via Temp-Datei + Move, setzt Read-Only).
  - `boolean verify(String archiveId)` / `List<ArchiveVerificationIssue> verifyAll()`.
  - `LockedDocumentProvider asLockedDocumentProvider()` zur direkten Verknüpfung archivierter Dokumente mit `DatabaseObject`.
- **Fail-Closed über den bestehenden `PrivacyContributor`-Hook (keine Kernänderung):**
  - `PruefungPrivacyContributor.retentionUntil(Contact)` meldet eine Aufbewahrung bis mindestens morgen, solange unbereinigte Bridge-Daten des Kontakts nicht ausgeschlossen werden können (Bridge nicht erreichbar oder noch nicht bereinigt). `Privacy` sperrt den Kontakt dann statt ihn zu löschen; `Privacy.expired()` und `Privacy.deleteFinally()` rufen `check()` erneut auf, prüfen also unmittelbar vor dem Löschen noch einmal.
  - Der Hook fängt alle Ausnahmen selbst ab und meldet im Zweifel „aufbewahren“, da der Kern Ausnahmen aus `retentionUntil` nur protokolliert (sonst fail-open).

---

## 6. Bedrohungsmodell (Abschnitt 7) & Hoster-Anforderungsliste

### 6.1 Bedrohungsmodell

| # | Bedrohung | Gegenmaßnahmen |
|---|---|---|
| 1 | **Verlorenes / gestohlenes Tablet** | Lokale SQLite-DB + Fotos mit AES-256-GCM verschlüsselt; Schlüsselableitung via Argon2id aus Masterpasswort + Android Keystore/Biometrie mit Fehlversuchs-Backoff und Baustellen-Timeout; sofortiges Sperren im Plugin (`revoked_at` + Modus-1-Login sperren); bereits hochgeladene Aufträge nach Frist lokal gelöscht. |
| 2 | **Abfotografierter QR-Code** | Setup-Token ist kurzlebig (Standard 15 Min.) und streng einmalig: `bridge_activate_device` rotiert atomar auf ein neues 256-Bit-`device_token` (Modus 1 zusätzlich DB-Passwort) und löscht `setup_token_hash`. Ein späterer Scan schlägt fehl. |
| 3 | **Mitgehörte Verbindung (MITM)** | Ausschließlich TLS mit voller Zertifikats- und Hostname-Prüfung (`sslmode=verify-full` / `VERIFY_IDENTITY`) + CA-Pinning in Plugin und Rust-`BridgeClient` (`rustls`). Klartextverbindungen werden im Code abgelehnt. |
| 4 | **DB-Port im Internet (Brute-Force / Connection-Exhaustion)** | Empfohlene Betriebsarten: (a) lokale Büro-LAN-Bridge ohne Internet-Exposition oder (b) eigener VPS mit **WireGuard-VPN** (DB-Port nur auf WireGuard-Interface gebunden, `max_connections` pro Rolle begrenzt, `fail2ban`/Firewall). |
| 5 | **Kompromittierte Tablet-Credentials / kompromittierte Bridge (Modus 1 vs. Modus 2)** | **Modus 1:** Tablet-Login sieht per RLS/Sicht + `SECURITY DEFINER` nur eigene/zugewiesene Aufträge, keine fremden Aufträge, kein `UPDATE`/`DELETE` auf Basistabellen. **Modus 2:** `pruef_bridge_tablet` hat 0 Basistabellen-Rechte, nur `EXECUTE`; kompromittiertes `device_token` ist auf 1 Gerät begrenzt und widerrufbar. **Kompromittierte Bridge insgesamt:** Enthält physisch **keine** yabs-Kerndaten (Buchhaltung, Rechnungen, GoBD, Gesamtkundenstamm) und keine bereits bereinigten/finalisierten Altprotokolle. |
| 6 | **Gestohlene Bridge-Admin-Zugangsdaten am Büro-PC** | Zugangsdaten werden **nie** im Klartext in `ExtensionContext.settings()` (`.properties`) gespeichert, sondern ausschließlich AES-256-GCM-verschlüsselt mit PBKDF2-HMAC-SHA256-Masterpasswort (oder reine Sitzungsabfrage im RAM). |
| 7 | **Manipulierte Regelpakete** | I-JSON-Prüfung (keine doppelten Schlüssel, kein NaN/Infinity, keine Ganzzahlen > 2^53), Schema- + Fachlogik- + Typprüfung beim Import, RFC-8785-JCS-SHA-256 wird lokal und im Tablet gegen das Manifest/Paket geprüft; Entwurfs-Wasserzeichen & Finalisierungssperre bei unverifizierten Nachweisen; Freigabe nur lokal im Plugin. |
| 8 | **Versehentliches Löschen / Dual-Backup-Drift / Hoster-Ausfall** | Führendes Backup ist ausschließlich lokal (openYabs-DB via `DatabaseBackup`/Dump **zusammen mit** lokalem Archiv-Ordner, 3-2-1-Strategie + Wiederherstellungstest). Bridge ist flüchtig; Hoster-Ausfall blockiert lokalen openYabs-Betrieb nicht (Offline-Start). |
| 9 | **Verwaiste personenbezogene Daten auf der Bridge** | Automatische vollständige Remote-Bereinigung (`bridge_purge_order`) bei Finalisierung (konfigurierbar schon nach `uebernommen`) + Audit-Eintrag; Fail-Closed-`PrivacyContributor` blockiert DSGVO-Kontaktlöschung in openYabs, solange unbereinigte Bridge-Aufträge existieren oder die Bridge zur Prüfung nicht erreichbar ist. |

### 6.2 Hoster-Anforderungsliste & Betriebsarten
- **Ungeeignet:** Klassisches Shared-Webhosting (kein externer DB-Port, keine TLS-CA-Kontrolle, meist kein `CREATE ROUTINE`).
- **Pflichtanforderungen an Remote-Bridge-Server:**
  - PostgreSQL 15+ (mit `pgcrypto`, `CREATE FUNCTION` im Schema `pruef_bridge`, TLS mit CA-Zertifikat) **oder** MySQL 8.0+ / MariaDB 10.6+ (mit `CREATE ROUTINE`, `ALTER ROUTINE`, TLS mit CA-Zertifikat; `max_allowed_packet >= 16M`).
  - Kein IP-Whitelisting-Zwang für Mobilfunk-Tablets (außer bei WireGuard-VPN).
  - Für Modus 1 zusätzlich `CREATEROLE` / `CREATE USER`; für Modus 2 reichen genau 2 Konten (`pruef_bridge_admin`, `pruef_bridge_tablet`).
- **Empfohlene Betriebsarten:**
  1. **Büro-WLAN-Bridge (Standardempfehlung Kleinbetrieb):** Lokale PostgreSQL/MySQL-Instanz im Büro-LAN (kein AVV, kein offener Internetport, morgens laden, tagsüber offline prüfen, abends hochladen).
  2. **Eigener VPS + WireGuard-VPN (für Unterwegs-Sync):** DB lauscht ausschließlich auf dem WireGuard-Interface; AVV mit VPS-Anbieter.
  3. **Managed-DB (Modus 2):** Nur nach schriftlicher Bestätigung von TLS-CA, `CREATE ROUTINE`, Erreichbarkeit ohne feste Client-IP und AVV.

---

## 7. Abwägungen, Annahmen & Dokumentierte Entscheidungen (Schritt 1.8)

1. **Tauri 2 + Rust + Kotlin-Bridge vs. natives Kotlin/Compose (Android):**
   - *Vorteil Tauri 2:* Gemeinsame TypeScript-Regelpaket-/Bedingungs-/Formel-Logik (identische Testvektoren mit Vitest), Rust-Kern mit `rustls` vermeidet OpenSSL-NDK-Probleme und ermöglicht gemeinsame `BridgeClient`-Tests auf Linux-CI ohne Emulator.
   - *Nachteil / Mitigation:* SQLCipher-Cross-Compile im Android-NDK kann fragil sein; daher nutzt der Rust-Kern verschlüsselte Anwendungs-Payloads + AES-256-GCM-Dateiverschlüsselung über Argon2id + Android Keystore (Kotlin-Bridge) mit Standard-SQLite (`rusqlite` bundled), sodass NDK-Builds stabil bleiben. Wir bleiben wie vorgegeben bei **Tauri 2**.
2. **Sicherheitsstromversorgung (SV) in Raumgruppe 1:**
   - *Entscheidung / Default:* Bauordnungsrechtliche PrüfVO-Prüfungen sicherheitstechnischer Anlagen in Sonderbauten (z. B. Krankenhaus-BSV) bleiben explizit **Out of Scope**. Für reguläre Raumgruppe-1-Bereiche (z. B. Arztpraxis) führt der Katalog das optionale Feld `bereich.hat_sicherheitsstromversorgung`, sodass ein Regelpaket bei Bedarf Sichtprüfungs-/Erprobungspunkte über `anwendbarWenn` einblenden kann, ohne Fachinhalte fest zu codieren.
3. **Eigene `pruef_objekt`-Tabelle vs. `plugins/handwerk` (`trades_sites`):**
   - *Belegte Analyse aus `HandwerkStore.java`:* `trades_sites` ist bauspezifisch (BGB/VOB_B-Vertragsart, Sicherheitseinbehalt, Gewährleistung, Auto-Increment-`INT`-ID) und existiert nur bei installiertem Handwerk-Plugin.
   - *Entscheidung:* Eigene Tabelle `pruef_objekt` (UUIDv7, verknüpft mit `yabs_contact_id`, elektrische Stammfelder + abweichende Standortadresse + Ansprechpartner vor Ort), vollständig unabhängig vom Handwerk-Plugin. Beim Anlegen können Adressdaten bequem aus dem openYabs-`Contact` vorbelegt werden.
4. **Bridge-Betriebsart:**
   - *Entscheidung:* Architektur, DDL, Plugin und App unterstützen **beide** Datenbanken (PostgreSQL 15+ und MySQL 8+/MariaDB 10.6+), **beide** Modi (Modus 1 und Modus 2) sowie **direkte lokale Erfassung ohne Bridge** gleichberechtigt; die Standard-Setup-Hilfe im Plugin empfiehlt die Büro-LAN-Bridge oder VPS+WireGuard.
5. **Keine Fachinhalte / Keine unzulässigen Begriffe:**
   - Weder Code noch UI noch PDF enthalten erfundene Normwerte oder die Begriffe „gerichtsfest“, „rechtssicher“, „manipulationssicher“ oder „E-Check“. Tests nutzen ausschließlich synthetische Regelpakete und `shared_test_vectors.json`.
