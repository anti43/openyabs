# Prüf-System v4 – A–Z Umsetzungsplan & Fortschrittstracker

> **Resume-Hinweis für neue Sitzungen / nach Context-Compaction:**
> Branch: `pruef-system-spec-v4` (PR #276).
> Testing-Policy: **Niemals `./gradlew test` lokal ausführen** (VM-Truststore-Fehler); Java-Tests werden ausschließlich über GitHub Actions CI nach `git push` verifiziert (`gh pr checks 276` / `gh run view --log-failed`). Python-Prüfer, Node/Vitest und Rust/Cargo-Tests können lokal und in CI ausgeführt werden.
> Nach jedem abgeschlossenen Meilenstein-Subtask: Status hier auf `[x]` setzen, sauber committen, pushen und CI-Ergebnis prüfen.

## Gesamtstatus

- [x] **Step 0 / Step 1 – Architektur, Verträge, Variablenkatalog & Testvektoren**
  - [x] `plugins/pruefung/specs/ARCHITECTURE.md`
  - [x] `plugins/pruefung/specs/variablenkatalog-1.0.json` (validiert mit `pruefe_regelpaket_v1.2.py`)
  - [x] `plugins/pruefung/specs/shared_test_vectors.json` (verifiziert gegen Python-Referenz)
  - [x] `plugins/pruefung/specs/norm_test_vectors.json` (Platzhalter, alle Fachwerte `null` / `"TODO"`)
  - [x] `plugins/pruefung/specs/schema/bridge_postgres.sql` (PG 15+, RLS, Mode 1 & 2, `SECURITY DEFINER`, Purge)
  - [x] `plugins/pruefung/specs/schema/bridge_mysql.sql` (MySQL 8+/MariaDB 10.6+, Procedures only, Mode 1 & 2, Purge)

- [x] **M1 – Teil A (plugin-interne Infrastruktur) + Plugin-Kern (Regelpaket-Engine, Lokales Schema, Bridge-Client, QR)**
  - [x] **M1.1:** Teil A Migrationen – plugin-intern (`org.openyabs.pruefung.db.migration.*`, Aufruf im `start()` des Plugins, Tabelle `pruef_schema_version`) + JUnit 5 Tests
  - [x] **M1.2:** Teil A PDF/A-3b – plugin-intern (`org.openyabs.pruefung.pdfa.*` mit FOP 2.11 + PDFBox 3.0.8 + veraPDF) + JUnit 5 Tests mit veraPDF-Validierung
  - [x] **M1.3:** Teil A Archiv – plugin-intern (`org.openyabs.pruefung.archive.*`, Tabelle `pruef_archiv`) + Fail-Closed über den bestehenden `PrivacyContributor.retentionUntil` + JUnit 5 Tests
  - [x] **M1.3a:** Kern-Trennung: `src/main` unverändert gegenüber `master` (keine neuen Kern-APIs, keine Änderung an `ExtensionManager`, `ExtensionContext`, `YabsExtension`, `PrivacyContributor`, `Privacy`)
  - [x] **M1.4:** `plugins/pruefung` Kern: RFC-8785 JCS, I-JSON-Parser, Variablenkatalog-Loader, Regelpaket-1.2-Importer (exakte Parität zu `pruefe_regelpaket_v1.2.py`), Bedingungs- & Formel-Engine (3-wertig, Lazy, Einheitenumrechnung, Qualifikatoren, Vorfahren-/RCBO-Auflösung, `prueffristVorschlaege`, Diff) + JUnit 5 Tests gegen `shared_test_vectors.json` & alle Python-Fehlerfälle
  - [x] **M1.5:** `plugins/pruefung` Persistenz & Bridge: Lokales Schema `pruef_*` (plugin-interne Migrationen), UUIDv7, verschlüsselter Bridge-Credential-Store, Bridge-Admin-Client (PG & MySQL/MariaDB, TLS `verify-full`/`VERIFY_IDENTITY`, Offline-Start), QR-Code-Generator (ZXing) & Geräteaktivierung + JUnit 5 Tests

- [x] **M2 – Teil C: Tablet-App (`plugins/pruefung/pruef-tablet/`, Tauri 2 + React/TS/Tailwind + Rust + Kotlin-Bridge)**
  - [x] **M2.1:** Projekt-Scaffold + TypeScript-Engine (Bedingungen, Formeln, Vorfahren/RCBO, Qualifikatoren, `prueffristVorschlaege`, RFC-8785 JCS) + Vitest gegen `shared_test_vectors.json`
  - [x] **M2.2:** Rust-Kern (`src-tauri/src/`): Argon2id + AES-256-GCM + Lockout-Backoff, verschlüsseltes lokales SQLite + Foto-Vault, `BridgeClient`-Trait (PostgreSQL & MySQL/MariaDB via `rustls`), QR-Aktivierung, Zwischen-Sync, fortsetzbarer Chunk-Upload & Manifest + `cargo test` + Android Kotlin-Bridge (Keystore/BiometricPrompt, Kamera/Galerie, PDF-Teilen)
  - [x] **M2.3:** React/Tailwind Baustellen-UI: QR-Einrichtung, Masterpasswort + Biometrie, Phasen 1–6 (flexibler Anlagenbaum, RCBO, HPA/ZPA, Auto-Inkrement/Presets, deutsches Komma-Ziffernfeld + `> 200/500/999 MΩ`, Sticky Defaults, Zurückgestellt + Filter, 3~ L1/L2/L3 Worst-Case, orientierende Warnung, Thermografie-Import, Vorab-Gefahrenhinweis, Unterschriften, Sync-Status) + Vitest UI-Tests

- [x] **M3 – Teil B: Vollständiger Prüf-Plugin-Workflow, PDF/A-3b, Archiv, Remote-Bereinigung & UI**
  - [x] **M3.1:** Services: Auftrags-Lebenszyklus, Folgeprüfung, direkte lokale Erfassung, Reservierungsaufhebung & Konflikterkennung, Bridge-Pull + SHA-256-Manifestprüfung + lokaler Safe-Storage, Bewertungs-Service (inkl. Bestandschutz, Unsicherheits-Schutz, Stapel-Bestätigung), Vollständigkeits-Gate, Protokollnummern, Versionierung (`v1`/`v2`/Nachprüfungsprotokoll), Hash-Audit-Kette, **Remote-Bridge-Bereinigung**, Fail-Closed `PrivacyContributor` & `LockedDocumentProvider` + JUnit 5 Tests
  - [x] **M3.2:** PDF/A-3b Prüfbericht (`CompanyInfo`-Briefkopf, DIN A4, Tabellen mit Seitenumbruch & wiederholtem Kopf, Fotos, JSON-Snapshot-Einbettung, Entwurfs-Wasserzeichen, Seite X von Y) & 1-Seiten-Gefahrenhinweis + JUnit 5 Tests mit veraPDF-Validierung
  - [x] **M3.3:** Swing-UI (`PruefungPlugin implements YabsExtension`): Dashboard, Regelpaket-Editor (tabellarisch, Offene-Nachweise-Filter, Stapel-Verifizierung, Diff, Freigabe), Objekt-/Messmittel-/Bridge-/Tablet-Verwaltung (QR-Dialog), Prüfer-Workbench (Anlagenbaum, Korrektur mit Audit-Grund, Berechnungsnachweis, Stapel-Bestätigung, Gate, Finalisierung & Nachprüfung) + Integrationstests

- [x] **M4 – Messgeräte-CSV-Import (`MeasurementImporter`) & vollständige CI-Absicherung**
  - [x] **M4.1:** `MeasurementImporter`-SPI + CSV-Importer für Benning, Gossen Metrawatt und Fluke + JUnit 5 Tests
  - [x] **M4.2:** GitHub Actions CI-Erweiterung (Bridge-DB-Sicherheitstests gegen echte PostgreSQL 15 & MySQL 8 Service-Container für Modus 1 & Modus 2, Python-Referenzprüfer, Vitest & Cargo-Tests der Tablet-App) + grüner Gesamt-CI-Durchlauf auf PR #276
