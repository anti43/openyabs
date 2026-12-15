# OpenYaBS Euro-Compliance, E-Rechnung & GoBD-Plugin / Euro-Compliance, E-Invoicing & GoBD Plugin

> **Plugin ID:** `groovy.gobd-compliance` · **Sprachen / Languages:** Deutsch (`de`), English (`en`, fallback)

---

## Deutsch — Überblick & Umgesetzte Standards

Dieses Plugin erweitert **OpenYaBS** um eine modulare, europaweit nutzbare Basis für elektronische Rechnungsstellung, revisionssichere Langzeitarchivierung und Prüfer-Exporte im Euroraum ("kleinster gemeinsamer Nenner").

### Technisch umgesetzte Normen & Standards

1. **EN 16931** *(Europäische Norm für elektronische Rechnungen – CII / UBL)*
   - Vorab-Prüfung (Pre-Flight-Check) vor dem Festschreiben, insbesondere bei grenzüberschreitenden Rechnungen (`Kunden-Land != Firmen-Land`) sowie optional für alle Rechnungen:
     - Aussteller- und Empfänger-USt-IdNr. (VAT-ID)
     - Firmen-IBAN und BIC/SWIFT für Euro-Zahlungen
     - Leistungs-/Lieferdatum (`BT-72`)
     - Steueraufschlüsselung inkl. Reverse-Charge- / innergemeinschaftlichem Hinweis (`AE` / `K` / Befreiungsvermerk) bei `0 %` Positionen
     - Käuferreferenz / Leitweg-ID (`BT-10`, bei XRechnung / Peppol UBL)
     - Strukturelle und Schematron-/XSD-Validierung über `EInvoiceValidator` (blockiert das Festschreiben bei Fehlern)
2. **Factur-X / ZUGFeRD** *(Hybrides E-Rechnungsformat nach ISO 19005-3 / PDF/A-3)*
   - Erzeugung und Validierung von PDF/A-3-Dokumenten mit eingebettetem EN-16931-CII-XML (`factur-x.xml`).
3. **XRechnung** *(CIUS der EN 16931 für den öffentlichen Sektor / B2B & Peppol UBL)*
   - Erzeugung und Validierung von XRechnung-konformem CII-XML sowie EN-16931-/Peppol-UBL-2.1-XML.
4. **GoBD** *(Grundsätze zur ordnungsmäßigen Führung und Aufbewahrung von Büchern, Aufzeichnungen und Unterlagen in elektronischer Form)*
   - **Unveränderbarkeit:** Schreib-, Status- und Lösch-/Papierkorbschutz nach dem Festschreiben; Korrekturen ausschließlich über Stornorechnungen / Gutschriften.
   - **Kryptografische Integrität & Nachvollziehbarkeit:** Fortlaufende **SHA-256-Hash-Verkettung** über Belegdaten, Einnahmen, Eingangsbelege, Anhänge (`filestoitems`), Audit-Log (`gobd_audit_log`) und Jahres-Manifeste (`SHA256SUMS`).
   - **Datenzugriff (Z1–Z3):** Strukturierter Betriebsprüfer-Export mit GDPdU-`index.xml`, `gdpdu-01-09-2004.dtd` und CSV-Tabellen.
5. **ISO 15489** *(Records Management & Revisionssicherheit)*
   - Konfigurierbare gesetzliche Aufbewahrungsfristen je Land (**5 bis 10 Jahre**; Standard: **10 Jahre** für Deutschland `DE` und Österreich `AT`), Schutz vor vorzeitigem Löschen, DSGVO-/Datenschutz-Integration über `PrivacyContributor`, protokollierte Löschung erst nach Fristablauf.
6. **ISO 19005 (PDF/A)** *(Langzeitarchivierung)*
   - Archivierung schreibgeschützter PDF/A-Belege mit eingebetteten Schriften bzw. PDF/A-3-E-Rechnungen.
7. **OECD SAF-T** *(Standard Audit File for Tax – Strukturierter Datenexport für Betriebsprüfungen)*
   - Zeitraumbezogener Export einer vollständigen `saft.xml` (`urn:OECD:StandardAuditFile-Tax:2.00`) im Prüfer-ZIP gemeinsam mit `hash_chains.csv`, `SHA256SUMS.txt` und Beleg-PDF/As bzw. XMLs.

### Nationale Besonderheiten & Rechtlicher Hinweis

Dieses Plugin bildet die gemeinsame europäische bzw. DACH-technische Grundlage. Folgende länderspezifische Verpflichtungen ersetzt es nicht automatisch und müssen bei Bedarf zusätzlich organisatorisch oder über eigene Länder-Module abgedeckt werden:
- **Nationale Melde- & Clearance-Portale:** z. B. **Italien (SDI – Sistema di Interscambio)**, **Frankreich (PPF / Chorus Pro / PDP)**, Ungarn (RTIR) oder künftige ViDA-Meldesysteme.
- **Kassensicherungsverordnungen & Fiskalsignaturen:** z. B. **Deutschland (TSE – Technische Sicherheitseinrichtung nach KassenSichV)** und **Österreich (RKSV – Registrierkassensicherheitsverordnung)**.
- **Peppol-Übermittlung:** Das Plugin erzeugt und validiert das konforme UBL/CII-Dokument; der Netzversand über einen zertifizierten **Peppol Access Point** erfolgt extern.

---

## English — Overview & Implemented Standards

This plugin extends **OpenYaBS** with a modular Eurozone lowest-common-denominator foundation for compliant electronic invoicing, audit-proof long-term archiving, and tax auditor exports.

### Technically Implemented Standards

1. **EN 16931** *(European Standard for Electronic Invoicing – CII / UBL)*
   - Pre-flight check prior to finalization, automatically enforced on cross-border invoices (`Buyer country != Seller country`) and optionally for all invoices:
     - Seller and Buyer VAT ID (USt-IdNr.)
     - Company bank IBAN and BIC/SWIFT
     - Delivery / performance date (`BT-72`)
     - VAT breakdown including Reverse Charge / Intra-Community exemption notes (`AE` / `K` / reason note) for `0%` lines
     - Buyer Reference / Leitweg-ID (`BT-10`, for XRechnung / Peppol UBL)
     - Structural and schema/Schematron validation via `EInvoiceValidator` (blocks finalization on failure)
2. **Factur-X / ZUGFeRD** *(Hybrid E-Invoice Format per ISO 19005-3 / PDF/A-3)*
   - Generates and validates PDF/A-3 invoices embedding EN 16931 CII XML (`factur-x.xml`).
3. **XRechnung** *(EN 16931 CIUS for Public Sector / B2B & Peppol UBL)*
   - Generates and validates XRechnung CII XML and EN 16931 / Peppol UBL 2.1 XML.
4. **GoBD** *(German Principles for Proper Management and Storage of Books, Records, and Documents in Electronic Form)*
   - **Immutability:** Edit, status, delete, and trash locks once finalized; corrections are permitted exclusively via cancellation credit notes.
   - **Cryptographic Integrity & Audit Trail:** Continuous **SHA-256 hash chaining** across finalized invoices, locked revenues, archived expense receipts, attachments (`filestoitems`), the immutable audit log (`gobd_audit_log`), and yearly `SHA256SUMS` manifests.
   - **Auditor Access (Z1–Z3):** GDPdU/IDEA `index.xml`, `gdpdu-01-09-2004.dtd`, and structured CSV tables.
5. **ISO 15489** *(Records Management & Audit-Proof Archiving)*
   - Country-configurable retention periods (**5 to 10 years**, defaulting to **10 years** for Germany `DE` and Austria `AT`), deletion protection prior to expiry, GDPR/privacy alignment via `PrivacyContributor`, and audited post-expiry deletion logging.
6. **ISO 19005 (PDF/A)** *(Long-Term Preservation)*
   - Archives read-only PDF/A-compliant documents with embedded fonts or PDF/A-3 hybrid e-invoices.
7. **OECD SAF-T** *(Standard Audit File for Tax)*
   - Period-selectable auditor ZIP archive containing `saft.xml` (`urn:OECD:StandardAuditFile-Tax:2.00`), GDPdU Z3 exports, `hash_chains.csv`, `SHA256SUMS.txt` over all ZIP entries, technical procedures documentation, and archived PDF/A & XML files.

### National Specifics & Legal Caveat

While this plugin covers core European and DACH technical requirements, certain country-specific obligations remain separate:
- **National E-Reporting / Clearance Portals:** e.g., **Italy (SDI)**, **France (PPF / Chorus Pro / PDP)**, or country tax hubs.
- **POS Fiscal Signing Devices:** e.g., **Germany (TSE)** and **Austria (RKSV)** fiscal cash-register signatures.
- **Peppol Network Transport:** Valid UBL/CII payloads are produced and verified locally; transmission over a **Peppol Access Point** takes place outside the archiving plugin.
