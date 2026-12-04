# Rolle & Aufgabe

Du bist Senior-Softwarearchitekt und Full-Stack-Entwickler für sicherheitskritische Prüf- und Dokumentationssoftware.

Entwickle ein System zur **wiederkehrenden Prüfung ortsfester elektrischer Anlagen** für ein deutsches Elektrotechnik- und Sachverständigenbüro. Es besteht aus drei Teilen:

| Teil | Technik | Aufgabe |
|---|---|---|
| **A – yabs-API-Erweiterung** | Java 21, im Kern von openYabs (`github.com/anti43/openyabs`) | Allgemeine Plugin-Schnittstellen für dialektbezogene Schema-Migrationen, PDF/A-Erzeugung (auf Basis vorhandener `lib/`-Bibliotheken) und unveränderliche lokale Archivierung |
| **B – Prüf-Plugin** | Java 21, `mpv5.plugin.api.YabsExtension`, als Jar | Führender Datenbestand im lokalen openYabs (Regelpakete, Objekte, Aufträge inkl. Folgeprüfung, Messmittel, Bewertung, Audit, PDF/A-3b, lokales Archiv) + Synchronisation über die Remote-SQL-Brücke |
| **C – Tablet-App** | Android, Tauri 2 (TypeScript + React + Tailwind, Rust-Kern; Kotlin-Bridge für Keystore/Kamera) | Offline-Datenerfassung vor Ort mit Validierung und **orientierender** Vor-Ort-Grenzwertwarnung |

## Architektur-Grundprinzip: Lokales openYabs + flüchtige Remote-SQL-Brücke

- **Es gibt keine eigene Server-Anwendung.**
- **Führender Datenbestand (System of Record) ist das lokale openYabs** – mit jeder von openYabs unterstützten Datenbank (insbesondere Standard-**H2**, aber auch Derby, MySQL/MariaDB oder PostgreSQL) sowie dem lokalen unveränderlichen Archiv.
- Die **Remote-SQL-Datenbank** beim Hoster (**PostgreSQL 15+ oder MySQL 8+ / MariaDB 10.6+**) ist **ausschließlich eine flüchtige Transport- und Synchronisationsbrücke (Bridge)** zwischen dem Prüf-Plugin und den Android-Tablets:
  - Die yabs-Kerndaten (Buchhaltung, Rechnungen, GoBD-Archiv, vollständiger Kundenstamm) bleiben **ausschließlich lokal in openYabs** und berühren die Remote-Datenbank **nie**.
  - Auf der Bridge liegen nur das aktuell freigegebene Regelpaket, die aktive Messmittelliste und gerade aktive Außendienst-Aufträge (mit minimalem Stammdaten-Snapshot und optionalem Vorprüfungs-Anlagenbaum).
  - Nach dem Hochladen durch das Tablet lädt das Prüf-Plugin alle Daten, Fotos und Änderungsprotokolle von der Bridge herunter, verifiziert sämtliche SHA-256-Prüfsummen und legt alles **sicher im lokalen openYabs** (lokale DB + lokaler sicherer Datei-/Archivspeicher) ab.
  - **Spätestens beim Finalisieren** (konfigurierbar auch schon nach verifizierter lokaler Übernahme) **löscht das Plugin sämtliche Auftragsdaten, Messwerte, Mängel, Unterschriften, Änderungsprotokolle und Foto-Chunks dieses Auftrags vollständig von der Remote-Bridge.**
- Die Schnittstelle zwischen App und Plugin ist das **Bridge-Datenbankschema** (Tabellen, Sichten und `SECURITY DEFINER`-Funktionen/Prozeduren, jeweils für PostgreSQL und MySQL/MariaDB).

## Verhaltensregeln für dich (KI) – KRITISCH

1. **Du erfindest keine Fachinhalte.** Keine Grenzwerte, Faktoren, Formeln, Mängelklassen, Prüffristen, Normbegriffe oder Norm-Fundstellen aus dem Gedächtnis. Alle Fachinhalte kommen aus Regelpaketen, die der Nutzer selbst aus den Originalquellen (VDE-Auswahlabo, BAuA-TRBS, DGUV) erstellt.
2. Wo du für Beispiele oder Tests Fachinhalte bräuchtest, setzt du `null` bzw. `"TODO"` ein und kennzeichnest den Eintrag als Beispiel.
3. Annahmen listest du ausdrücklich auf. Offene Fragen stellst du, statt zu raten. Verhalten von PostgreSQL, MySQL/MariaDB, H2, Android, Tauri und openYabs, auf das du dich stützt, belegst du mit der offiziellen Dokumentation bzw. dem openYabs-Quellcode oder kennzeichnest es als ungeprüft.
4. Keine Begriffe wie „gerichtsfest“, „rechtssicher“ oder „manipulationssicher“ in UI, Code oder PDF. Nur technisch tatsächlich vorhandene Eigenschaften beschreiben. Die geschützte Marke „E-Check“ wird nirgends verwendet.

## Abgrenzung (Out of Scope)

- Prüfung ortsveränderlicher Betriebsmittel (DIN EN 50678 / VDE 0701 und DIN EN 50699 / VDE 0702).
- Erstprüfung von Neuanlagen als eigener Workflow (DIN VDE 0100-600 nur als Referenz für Messverfahren).
- Prüfungen nach Klausel SK 3602 / VdS 2871. Hinweis im UI, dass diese Prüfung nicht abgebildet wird.
- **Medizinisch genutzte Bereiche (DIN VDE 0100-710) – abgestuft:**
  - **Raumgruppen 0 und 1** (typisch z. B. Arzt-, Zahnarzt-, Tierarzt- und Therapiepraxen) **sind im Prüfumfang enthalten** (erfordern dokumentierte Raumgruppen-Zuordnung durch den Betreiber, ggf. Messung des zusätzlichen Schutzpotentialausgleichs (ZPA) sowie passende Regeln/Checklisten im Regelpaket).
  - **Raumgruppe 2** (OP-/Intensivbereiche mit medizinischem IT-System, IMD, automatischen Umschaltzeiten), **bauordnungsrechtliche PrüfVO-Prüfungen sicherheitstechnischer Anlagen** in Sonderbauten (z. B. Krankenhaus-BSV, vorbehalten für bauaufsichtlich anerkannte Prüfsachverständige), **explosionsgefährdete Bereiche** sowie **industrielle IT-Systeme** (mit Isolationsüberwachungsgerät IMD und 1./2.-Fehler-Prüfung) sind **Out of Scope**: kompakte Pflichtabfrage bei jedem Auftrag (2 Ja/Nein-Schalter für medizinisch genutzte Bereiche und ausgewiesene Ex-Bereiche; Praxis-Beispiele wie OP-Bereiche, Altenheime, Kfz-Gruben, Batterieladeräume, Heizräume, Lackierbereiche, Mehlsilo/Späneabsaugung als ausklappbarer `(i)`-Hinweis statt Checklistenwand; Gebäudetyp „Praxis / medizinische Einrichtung“ klappt die Raumgruppen-Abfrage 0/1/2 direkt auf). Sind Gruppe-2-, Ex- oder IT-Bereiche vorhanden, werden sie automatisch mit Begründung („außerhalb des Prüfumfangs dieser Software“) ausgeschlossen; die übrigen Anlagenteile (einschließlich Raumgruppen 0 und 1) bleiben prüfbar.
  - **Abgrenzung feuergefährdet ↔ explosionsgefährdet:** **Feuergefährdete Betriebsstätten** (z. B. Bäckerei-Backstube, Tischlerei-Werkstatt, Scheunen; DIN VDE 0100-420/-482) sind **keine** Ex-Bereiche und **bleiben im Prüfumfang**. Sie werden über die Raumart (`bereich.raumart`, Abschnitt 2.3) erfasst; zusätzliche Anforderungen (z. B. Fehlerlichtbogen- oder Fehlerstrom-Schutz für den Brandschutz) und ggf. verkürzte Prüffristen kommen ausschließlich aus dem Regelpaket. Nur tatsächlich ausgewiesene Ex-Zonen (Explosionsschutzdokument) werden ausgeschlossen.
- Prüfungen von Medizinprodukten (STK/MTK nach MPBetreibV, DIN EN 62353).
- Andere Remote-Bridge-Datenbanken als **PostgreSQL** oder **MySQL/MariaDB** (das lokale openYabs darf hingegen jede von openYabs unterstützte Datenbank nutzen, einschließlich H2). Hinweis: Mit lokalem H2 ist openYabs ein Einzelplatzsystem am Büro-PC (plus 1..N Tablets im Feld); gleichzeitiger Mehrplatzbetrieb am Desktop erfordert eine gemeinsame yabs-Server-DB.

---

# 1. Aufgabenteilung

**Tablet-App (C) – Offline-Erfassung + orientierende Vor-Ort-Prüfung:**
- Einrichtung per QR-Code, App-Passwort, verschlüsselte lokale Daten (SQLite + lokale Fotos).
- Herunterladen von der Remote-SQL-Bridge (PostgreSQL oder MySQL/MariaDB): reservierte Aufträge (inkl. optionalem Anlagenbaum und Vorjahres-Referenzwerten aus einem Vorprotokoll), freigegebenes Regelpaket, aktive Messmittelliste.
- Offline-Erfassung der Phasen 1–6, Mängel mit Fotos & Thermografie (Kamera **und** Galerie-/Datei-Import), Unterschriften, Gefahrenhinweis vor Ort (inkl. sofort teilbarer Vorab-Kopie für den Betreiber).
- **Validierung vor Ort:** Pflichtfelder, Pflichtbegründungen (`n.p.`, Ausschlüsse, Ersatzverfahren), Einheiten-Plausibilität (aus dem Regelpaket), Warnung bei abgelaufener Kalibrierung, Anwendbarkeit von Checklisten und Messungen (`anwendbarWenn`, `pflichtmessung`).
- **Orientierende Vor-Ort-Grenzwertwarnung:** Die App wertet die Formeln aus dem Regelpaket lokal mit demselben eingeschränkten Parser (gegen dieselben Testvektoren wie das Plugin) **ausschließlich orientierend** aus und zeigt Soll-Grenzwert sowie Ampel-Warnung an, damit der Prüfer vor Ort sofort nachmessen, Ursachen suchen oder eine akute Gefahr erkennen kann. Klare Kennzeichnung im UI: *„Orientierender Vor-Ort-Hinweis – verbindliche Bewertung erfolgt in yabs.“* Auf dem Tablet erfolgt keine Protokoll-Finalisierung.
- Hochladen der Erfassung mit lokalem Änderungsprotokoll auf die Remote-Bridge (idempotent, fortsetzbar).

**Prüf-Plugin (B) – Führender Datenbestand, verbindliche Bewertung, PDF/A, Archiv & Bridge-Bereinigung:**
- Lokale Speicherung aller Regelpakete, Kunden-Objekte, Aufträge, übernommenen Messdaten, Fotos, Audit-Protokolle und finalisierten Protokolle im lokalen openYabs (über Migrations-API und Archiv-API aus Teil A).
- **Offline-toleranter Start:** Ist die Remote-Bridge beim Start von openYabs nicht erreichbar, startet das Plugin normal im Offline-Modus („Bridge nicht verbunden – erneut verbinden“) statt fehlzuschlagen; lokale Daten bleiben vollständig benutzbar.
- Import, Prüfung, Anzeige, Bearbeitung (als neue Version, inkl. Offene-Nachweise-Filter und Stapel-Verifizierung für `Eigene_Festlegung`) und Freigabe von Regelpaketen.
- Variablenkatalog, Aufträge vorbereiten (**neu oder als Folgeprüfung aus einem Vorprotokoll**), auf die Bridge stellen, Tablets einrichten und sperren.
- Abholen hochgeladener Erfassungen inkl. Download aller Fotos/Unterschriften von der Bridge, SHA-256-Prüfung gegen das Manifest und transaktionale Sicherung im lokalen openYabs-Speicher.
- Verbindliche Formel-Engine und rechnerische Bewertungsvorschläge, Durchsicht/Korrektur durch den Prüfer, Mängelbewertung, Vollständigkeits-Gate, Finalisierung.
- Versionierung (`v1`/`v2`), Audit-Protokoll, Prüfbericht und Gefahrenhinweis als PDF/A-3b, unveränderliche Ablage im lokalen yabs-Archiv.
- **Vollständige Remote-Bereinigung:** Nach erfolgreicher lokaler Archivierung (bei Finalisierung; konfigurierbar auch schon nach verifizierter lokaler Übernahme) löscht das Plugin alle Auftragsdaten und Foto-Chunks des Auftrags von der Remote-Bridge.

---

# 2. Regelpakete

## 2.1 Format
Verbindlich ist `regelpaket-1.2.schema.json` (**Format 1.2**, liegt bei). Dazu `regelpaket-vorlage-1.2.json` (leere Vorlage, alle fachlichen Werte `null`, alle Fundstellen `"TODO"`) und `pruefe_regelpaket_v1.2.py` (Referenz-Prüfer). Der Java-Importer im Plugin muss sich exakt wie der Referenz-Prüfer verhalten; dessen Fehlerfälle sind als JUnit-Testvektoren zu übernehmen.

Inhalt: Quellen, Begriffe, Auswahllisten, Parameter, Tabellen, Formeln, Prüfregeln, Plausibilitätsregeln, Mängelschemata, Rechtsrahmen, Checklisten, Textbausteine. Jeder Eintrag trägt einen Nachweis (`quelleId`, `fundstelle`, `verified`, `verifiedBy`, `verifiedAt`). `verified: true` ist nur gültig ohne `TODO` (als eigenständiges Wort, z. B. `TODO`, `todo:`, `TODOs`, unabhängig von Groß-/Kleinschreibung und Position – aber **nicht** als Wortteil wie in „Fotodokumentation“; geprüft in **allen Textfeldern** des verifizierten Eintrags, z. B. Textbausteine, Checklistenpunkte, Meldungen, Bezeichnungen, sowie in `paket.autor` und `quellen[].ausgabe`), mit Prüfername und Datum; leere Parameter, leere Tabellen/Zellen und Plausibilitätsregeln ohne Grenze können nicht verifiziert sein.

## 2.2 Zwei Sprachen – bewusst getrennt
- **Bedingungen** (`anwendbarWenn`): einfache Feldbedingungen, Liste von Teilbedingungen, die alle zutreffen müssen (`UND`; für `ODER` über verschiedene Felder zwei Einträge anlegen). Operatoren: `in`, `nicht_in`, `vorhanden`, `fehlt` **sowie Zahlenvergleiche `<`, `<=`, `>`, `>=`** (z. B. für Nennstrom- oder Spannungsgrenzen, damit kein Zwischenwert still als „nicht anwendbar“ durchrutscht). Zahlenvergleiche nennen die `einheit` des Vergleichswerts (Umrechnung innerhalb derselben Dimension). Werden von App **und** Plugin identisch ausgewertet; beide laufen gegen dieselben Testvektoren.
  - **Mehrfachauswahl (`code_liste`):** Für Mehrfachauswahl-Felder (wie `bereich.raumart`) ist `in` wahr, wenn **mindestens ein** gewählter Code in `werte` liegt (Schnittmenge ≠ ∅), und `nicht_in` wahr, wenn **kein** gewählter Code in `werte` liegt. Eine explizit leere Auswahl `[]` (z. B. „normale Räume / keine besondere Raumart“) ist ein bekannter Wert (`in` → `falsch`, `nicht_in` → `wahr`, `vorhanden` → `falsch`, `fehlt` → `wahr`); nur eine unbeantwortete Angabe (`null`) ergibt `unklar`.
  - **Dreiwertige Auswertung bei fehlenden Werten:** Fehlt der Wert einer Variablen (`null`, außer bei `vorhanden`/`fehlt`), ist die Teilbedingung `unklar`. Gesamtergebnis: `falsch`, wenn eine Teilbedingung falsch ist; sonst `unklar`, wenn eine unklar ist; sonst `wahr`. `unklar` gilt **nie still als „nicht anwendbar“**: Die Prüfregel/Checkliste bleibt anwendbar, App und Plugin fordern den fehlenden Wert an, und das Vollständigkeits-Gate sperrt bis zur Klärung oder begründeten Entscheidung des Prüfers.
- **Formeln** (`formeln[].berechnung`): Rechenausdrücke. Eigener Parser (rekursiver Abstieg) in Java (Plugin, verbindliche Bewertung) und derselbe kleine Parser in TypeScript/Rust (App, nur orientierende Vor-Ort-Warnung), beide gegen **dieselben gemeinsamen Testvektoren**. `eval`, Skript-Engines oder fremde Formelbibliotheken mit Codeausführung sind verboten.

Grammatik der Formeln:
```
ausdruck  := oder
oder      := und ("oder" und)*
und       := nicht ("und" nicht)*
nicht     := "nicht" nicht | vergleich
vergleich := summe (("<"|"<="|">"|">="|"=="|"!=") summe | "in" "[" literal ("," literal)* "]")?
summe     := produkt (("+"|"-") produkt)*
produkt   := potenz (("*"|"/") potenz)*
potenz    := unaer ("^" potenz)?            -- rechtsassoziativ
unaer     := "-" unaer | primaer
primaer   := ZAHL | TEXT | "wahr" | "falsch" | NAME | FUNKTION "(" args ")" | "(" ausdruck ")"
```
- Funktionen: `min`, `max`, `abs`, `wurzel`, `wenn(b, a, c)`, `vorhanden(x)`, `tabelle("tabellenId", "spalte", schluessel1, …)`.
- Statische Typprüfung beim Import: Typen der Variablen kommen aus der Deklaration bzw. dem Variablenkatalog (`parameter`/`formel` = Zahl; `katalog` = Datentyp aus dem Katalog; `code_liste` ist nur in `anwendbarWenn`, nicht in Skalarformeln zulässig). `und`/`oder`/`nicht` und die Bedingung von `wenn` verlangen Bedingungen; Rechenoperatoren, `<`/`<=`/`>`/`>=`, `min`/`max`/`abs`/`wurzel` verlangen Zahlen; `==`/`!=` nur zwischen gleichen Typen; beide Zweige von `wenn` müssen denselben Typ liefern; `vorhanden()` nimmt genau einen Variablennamen. `ergebnisTyp: "bedingung"` verlangt einen nachweislich booleschen Ausdruck, `"zahl"` einen nachweislich numerischen (z. B. ist `R_iso` allein keine Bedingung).
- Jeder Name muss in `variablen` deklariert sein (Herkunft `katalog`, `parameter` oder `formel`, mit Einheit).
- **Einheiten-Umrechnung:** Beim Abgleich zwischen Variablendeklaration und Quelle (`katalog`, `parameter`, `formel`) wird automatisch innerhalb derselben Dimension umgerechnet (`mOhm↔Ohm↔kOhm↔MOhm↔GOhm`, `mV↔V`, `mA↔A↔kA`, `ms↔s`, `Monate↔Jahre`); dimensionsfremd = Importfehler. (`Grad_C` für Absoluttemperatur und `K` für Temperaturdifferenz ΔT sind bewusst getrennt; Kalenderjahre wie `errichtungsjahr` nutzen die dimensionslose Einheit `"1"`, nicht `"Jahre"`.) Eine physikalische Dimensionsalgebra über `*` und `/` innerhalb des Ausdrucks ist nicht erforderlich; der Autor deklariert die passenden Eingangs- und Ergebniseinheiten. Auch bei `tabelle("tabellenId", "spalte", schluessel1, …)` werden numerische Tabellenschlüssel (`typ: "zahl"`) mit deklarierter Schlüsseleinheit beim Import auf Dimensionsgleichheit gegen die übergebene Variable geprüft und zur Laufzeit automatisch in die Schlüsseleinheit umgerechnet.
- **Kurzschließende Auswertung (`lazy evaluation`):** `wenn(b, a, c)`, `und` sowie `oder` werden strikt kurzschließend ausgewertet: Fehlende Variablen im **nicht gewählten** Zweig führen nicht zu `nicht_bewertbar` (damit Fallunterscheidungen über `vorhanden(x)`, z. B. LS-Charakteristik vs. eingestellter Leistungsschalter-Auslösestrom $I_i$, praxistauglich bleiben).
- Fehlt ein im gewählten Auswertungspfad benötigter Wert (oder gibt es keinen Tabellentreffer), lautet das Ergebnis `nicht_bewertbar`, nie „erfüllt“. Ausnahme: `vorhanden(x)`.
- Zyklen zwischen Formeln = Importfehler.
- **Prüfregeln, Ebenen & Ersatzverfahren:** Jede `pruefregel` benennt optional explizit `messgroesse` (Katalog-ID des eigentlichen Messfelds, damit App und Vollständigkeits-Gate Messwerte eindeutig von Stammdaten trennen) und optional `ersatzverfahrenFuer` (ID der ersetzten `pruefregel`, z. B. Differenz-/Ableitstrom als Ersatz für Isolationswiderstand). Eine Regel auf Ebene `E` darf nur Katalogvariablen auf Ebene `E`, auf übergeordneten Ebenen oder `wirksam.*` referenzieren (keine Kind-Ebenen). **RCBO-Auflösung:** Ein RCBO-Stromkreis ist im UI ein einzelner Stromkreis ohne künstlichen RCD-Zwischenknoten, wertet aber regeltechnisch **sowohl `stromkreis`- als auch `rcd`-Prüfregeln** (mit denselben `rcd.*`-Katalogvariablen, inkl. TT-Abschaltbedingung, $t_A$, $I_A$, $U_B$, Prüftaste) aus, sodass RCD-Regeln im Regelpaket nicht doppelt gepflegt werden müssen. `beiNichtErfuellt.mangelklasseVorschlaege` unterstützt eine Zuordnung je `mangelschemaId`, damit derselbe Grenzwertverstoß zu jedem Rechtsrahmen passt.

## 2.3 Variablenkatalog
Plugin und App teilen einen versionierten Variablenkatalog (`variablenkatalog.json`, Version `1.0`): alle Eingabefelder mit ID, Ebene (`objekt`, `bereich`, `verteiler`, `rcd`, `stromkreis`), Datentyp, gespeicherter Einheit, Rolle (`stammdatum`, `messwert` oder `abgeleitet` für `wirksam.*`), ggf. Auswahlliste. Regelpakete nennen `benoetigtKatalogVersion`; passt sie nicht, lehnen Plugin und App das Paket ab. Erstelle den Katalog in Schritt 1 vollständig aus allen fachlichen Feldern dieses Prompts (inkl. Hauptpotentialausgleich HPA/HES, $R_{LO}/R_{PE}$, $R_{\text{iso}}$ + Prüfspannung + Messart z. B. L+N gegen PE + Ersatzverfahren, $Z_S$ inkl. No-Trip-Kennzeichnung, $Z_I$/$I_K$, optional Spannungsfall $\Delta U$, $R_A$/$R_E$ auf Objekt- **und** Verteiler-Ebene, RCD $t_A$/$I_A$/Prüfstrom-Multiplikator/$U_B$/Prüftaste + optionale DC-Prüfwerte $t_{A,\text{DC}}$/$I_{A,\text{DC}}$ für Typ B/B+/RDC-DD, Drehfeld, Schutzeinrichtungsart inkl. LS/RCBO/Schmelzsicherung/SH-Schalter/Leistungsschalter, Stromkreisart End-/Verteilungsstromkreis sowie auf Bereichs-Ebene `bereich.medizinische_raumgruppe` (`keine`, `gruppe_0`, `gruppe_1`, `gruppe_2_ausgeschlossen`), Nachweis der Betreiber-Festlegung und Messpunkte des **zusätzlichen Schutzpotentialausgleichs (ZPA)** für Gruppe 1).

Zusätzlich verbindlich im Katalog:
- **Objekt-Stammdaten (`pruef_objekt`):** Neben der Verknüpfung zum openYabs-`Contact` (Auftraggeber/Betreiber) eigene Felder für eine ggf. abweichende **Standortadresse der geprüften Anlage** sowie einen **Ansprechpartner vor Ort** (Name, Telefon).
- **Stromkreis-Stammdaten & optionale Leitungsdaten (ZVEH-Praxisstandard):** Am `stromkreis` verpflichtend vorgesehen: **Leitungstyp / Adernzahl / Querschnitt** (`mm2`, z. B. `NYM-J 3×1,5` – wichtig u. a. für Altbau/klassische Nullung und Überlastschutz), **Polzahl / Phasenanzahl** (`1~` vs. `3~`, steuert u. a. `anwendbarWenn` für Drehfeldrichtung) sowie **Schutzmaßnahme** (`automatische_abschaltung` als Standard; daneben `schutzisolierung_sk2`, `selv_pelv`, `schutztrennung` – damit entfallen unnötige `n.p.`-Begründungen für $R_{LO}$/$Z_S$ bei SK-II-/SELV-Stromkreisen); optional **Leitungslänge** (`m`, `stammdatum`) und **Spannungsfall $\Delta U$** (`Prozent`, `messwert`).
- **Bestandsschutz / Errichtungszeitpunkt:** `errichtungsjahr` (Einheit `"1"`, optional mit `errichtungsjahr_geschaetzt: bool` und `errichtungsnorm` Freitext) auf Ebene `objekt`, `verteiler` **und** `stromkreis` (Erweiterungen/Umbauten haben oft einen anderen Errichtungszeitpunkt als der Rest der Anlage). Bei der wiederkehrenden Prüfung wird gegen die zum Errichtungszeitpunkt geltenden Bestimmungen bewertet, sofern das Regelpaket nichts anderes festlegt (Anpassungsforderungen nur, wo das Regelpaket sie mit Fundstelle vorsieht). Regelpakete bilden das über `anwendbarWenn` mit Zahlenvergleichen auf `wirksam.errichtungsjahr` ab. Ist das genaue Baujahr mangels Bestandsunterlagen unbekannt, kann der Prüfer einmalig auf Objektebene ein **geschätztes Errichtungsjahr** mit Kurzhinweis angeben (wird vererbt und gilt als geklärt, statt das Vollständigkeits-Gate bei jedem Stromkreis zu blockieren); fehlt jede Angabe, ergibt sich `unklar` (siehe 2.2).
- **Netzsystem je Verteiler:** `netzsystem` auf Ebene `objekt` **und** `verteiler` (z. B. TN-C-S im Hauptgebäude, TT für Nebengebäude/Wallbox/PV, TN-C-Altbestand). Verteiler-Angabe überschreibt die des übergeordneten Knotens.
- **Erdungswiderstand je Ebene:** `erdungswiderstand_RA` auf Ebene `objekt` und `verteiler`.
- **Vererbte (wirksame) Werte `wirksam.*`:** Für vererbbare Felder (mindestens `netzsystem`, `erdungswiderstand_RA`, `errichtungsjahr`, `nennspannung_gegen_erde`) führt der Katalog abgeleitete IDs `wirksam.<feld>` (Rolle `abgeleitet`). Auflösung: **der nächste vorhandene Wert auf dem Weg vom betrachteten Knoten zur Wurzel gewinnt** (Stromkreis → RCD → Verteiler → übergeordnete Verteiler → Bereich → Objekt). App und Plugin lösen identisch auf (gemeinsame Testvektoren); die Berechnungsanzeige nennt den Knoten, von dem der Wert stammt. Regelpakete verwenden in Bedingungen und Formeln die `wirksam.*`-IDs.
- **Raumart je Bereich & Checklisten-/Friststeuerung:** `bereich.raumart` (Datentyp `code_liste`, Mehrfachauswahl aus dem Regelpaket, z. B. Räume mit Badewanne/Dusche, Baustellen, landwirtschaftliche Betriebsstätten, feuergefährdete Betriebsstätten, Außenanlagen; Standard `[]` = keine besondere Raumart) – steuert über `anwendbarWenn` zusätzliche Regeln, Checklisten (je `checkliste.ebene`: `objekt`, `bereich`, `verteiler`) und bedingte Prüffrist-Vorschläge (`rechtsrahmen.prueffristVorschlaege`).
- **Schutzeinrichtungen:** Art = LS-Schalter (Auswahlliste inkl. Altbau-Charakteristiken wie H/L/G/U im Regelpaket), RCBO, Schmelzsicherung (Diazed/Neozed/NH, mit Betriebsklasse), **selektiver Hauptleitungsschutzschalter (SH-Schalter)**, Leistungsschalter, Motorschutzschalter; für Leistungsschalter/Motorschutzschalter **die eingestellten Auslösewerte** – insbesondere Überlast-Einstellwert ($I_r$, `A`), **eingestellter unverzögerter Kurzschlussauslösestrom ($I_i$, `A`)** und ggf. Verzögerung –, da sonst kein $Z_S$-Grenzwert (z. B. über $k \cdot U_0 / I_i$) berechenbar ist. Zusätzlich als eigene Geräte am Verteiler/Stromkreis: **Fehlerlichtbogen-Schutzeinrichtung (AFDD)** mit Prüftaste (Erproben), **Überspannungsschutz (SPD)** mit Typ und Zustandsanzeige (Besichtigen), RCD-Typen inkl. **RDC-DD** (Ladeeinrichtungen) über die Auswahlliste `rcdTyp`.
- **Drehstrom & Messwert-Konvention:** Standardmäßig wird je Stromkreis der **ungünstigste (maßgebliche) Messwert** (Worst Case) für $Z_S$, $Z_I$/$I_K$, $R_{\text{iso}}$ sowie bei RCDs die längere Halbwelle (0°/180°) erfasst, damit keine unnötigen Pflichtfelder entstehen; für Drehstromkreise sind Einzelwerte L1/L2/L3 optional aufklappbar. Werden Einzelwerte L1/L2/L3 eingetragen, bildet die Software automatisch den maßgeblichen Worst-Case-Wert ($\max$ bei $Z_S$ und $R_{LO}$, $\min$ bei $R_{\text{iso}}$ und $I_K$).
- **Katalogformat:** `{"version": "1.0", "variablen": [{"id", "ebene", "datentyp": "zahl"|"bool"|"code"|"code_liste"|"text", "einheit", "rolle": "stammdatum"|"messwert"|"abgeleitet", "auswahllisteRef"}]}`. Der Referenz-Prüfer prüft damit (Option `--katalog`) Existenz, Datentyp, Einheit/Dimension, Ebenen-Zulässigkeit, Codes gegen Auswahllisten und dass `messgroesse` ein Messwert (oder ein abgeleiteter Messwert) ist.

## 2.4 Ablage, Bearbeitung, Freigabe
- Das Plugin verwaltet Regelpakete **lokal in openYabs** und veröffentlicht nur freigegebene Versionen (im Entwurfsmodus deutlich markierte Entwürfe) auf die Remote-Bridge.
- Jede Bearbeitung erzeugt eine **neue Version** (`rulesVersion`, `vorgaengerPaketId`); freigegebene Versionen sind unveränderlich.
- Import: Schema-Prüfung, Querverweise, Formeln parsen & typprüfen, Variablen + Dimensionen + Ebenen gegen Katalog prüfen, **SHA-256 über die echte kanonische JSON-Form nach RFC 8785 (JCS)** (Feld `"$schema"` wird vor dem Hashen entfernt; Java und `pruefe_regelpaket_v1.2.py` müssen auf denselben Fließkomma-Testvektoren identische Hashes liefern!), Zusammenfassung mit Anzahl unverifizierter Einträge und **Diff zur aktiven Version**. Eingaben müssen I-JSON (RFC 7493) sein: **doppelte JSON-Schlüssel**, `NaN`/`Infinity` und Ganzzahlen über 2^53 werden abgelehnt (sonst können Java- und Python-Hash auseinanderlaufen). Bei Fehlern wird nichts gespeichert; Fehler mit JSON-Pfad anzeigen.
- Gespeichert wird der **kanonische UTF-8-Text** (`TEXT` / `LONGTEXT` / `CLOB`), nie nur umformatiertes JSON/JSONB, damit der Prüfwert jederzeit nachrechenbar bleibt.
- **Praxis-Usability im Editor:** Tabellarischer Editor (kein JSON-Handbetrieb für Elektromeister), gefilterte Liste aller noch unverifizierten Einträge sowie **Stapel-Verifizierung** sowohl für `Eigene_Festlegung`-Einträge (Checklistenpunkte, Textbausteine, Plausibilitätsregeln) als auch **pro Auswahlliste oder Tabelle mit gemeinsamer Quelle und Fundstelle** (damit das Erst-Setup eines Regelpakets nicht in hunderte Einzelklicks ausartet).
- **Entwurfsmodus**, solange ein Nachweis unverifiziert oder ein verwendeter Wert leer ist: Wasserzeichen „UNVERIFIZIERTES REGELWERK – NICHT PRODUKTIV VERWENDEN“ in yabs, in der App und auf jedem PDF; Finalisierung gesperrt.
- Produktiv erst nach **Freigabe im Plugin** mit Name, Datum und Prüfwert.
- Jedes finalisierte Protokoll speichert Paket-ID, `rulesVersion` und Prüfwert; das Paket selbst bleibt lokal unveränderlich in openYabs.

---

# 3. Remote-SQL-Brücke (PostgreSQL oder MySQL/MariaDB) & lokaler Speicher

## 3.1 Architektur der zwei Datenbanken
- **Lokale yabs-Datenbank (führend):** H2 (Standard), Derby, MySQL/MariaDB oder PostgreSQL. Das Prüf-Plugin legt seine dauerhaften Tabellen (`pruef_*`) über die **Migrations-API aus Teil A** an. (Bestehende Plugins wie `plugins/handwerk` – `HandwerkStore` mit eigener `trades_schema_version`-Tabelle – verwalten ihr Schema heute selbst; die Migrations-API verallgemeinert dieses Muster. Bis sie fertig ist, ist dieses Muster ein zulässiger Zwischenschritt.) Prüfe in Schritt 1 die Überschneidung mit den Baustellen/Objekten des Handwerk-Plugins (`trades_sites`, Kontakt → N Baustellen) und begründe Wiederverwendung oder Trennung. Verknüpfung zu yabs-Kunden über `yabs_contact_id` (1 Kunde → N Prüfliegenschaften/Objekte; optional `yabs_item_id` für Abrechnung) plus unveränderlichen Stammdaten-Snapshot je Auftrag.
- **Remote-SQL-Brücke (flüchtig):** Separates Schema/Datenbank `pruef_bridge` auf **PostgreSQL 15+** oder **MySQL 8+ / MariaDB 10.6+** (beide JDBC-Treiber sind bereits in openYabs vorhanden).
  - Das Plugin öffnet dafür **eigene, dedizierte JDBC-Verbindungen** auf Hintergrund-Threads (`ctx.background`), völlig getrennt von `DatabaseConnection.conn` in openYabs (kein Einfrieren der Swing-Oberfläche, kein Konflikt mit `connectionPing`).
  - Die Zugangsdaten des Bridge-Admins werden **niemals im Klartext** in `ExtensionContext.settings()` (`.properties`-Datei) gespeichert, sondern per Sitzungs-Passwortabfrage, OS-Keyring oder Master-Passwort-geschützter Verschlüsselung geschützt.
- Alle fachlichen IDs sind **UUIDv7**, auf dem erzeugenden Gerät gebildet.

## 3.2 Rollen, Isolation & Hoster-Kompatibilität (PostgreSQL + MySQL/MariaDB)
Da Managed-Hoster oft kein `CREATEROLE` / `CREATE USER` erlauben und MySQL/MariaDB kein natives Row-Level-Security (RLS) besitzt, unterstützt die Bridge **zwei klar definierte Betriebsmodi** über dieselbe Prozedur-Schnittstelle:

1. **Modus 1 – Dedizierter DB-Login je Tablet** (empfohlen bei eigenem VPS/Root-Server):
   - Jedes Tablet hat einen eigenen DB-Login.
   - Zugriff ausschließlich über Sichten (`CURRENT_USER`-gefiltert, bei PostgreSQL zusätzlich RLS) und `SECURITY DEFINER`-Funktionen/Prozeduren.
2. **Modus 2 – Geteilter eingeschränkter Tablet-Transport-User + Geräte-Token** (für Managed-Datenbanken ohne `CREATE USER`; Voraussetzungen siehe „Hoster-Realität“ unten):
   - Benötigt nur **2 DB-Konten**: `pruef_bridge_admin` (Plugin) und `pruef_bridge_tablet` (Tablets).
   - `pruef_bridge_tablet` hat **keinerlei direkte Tabellenrechte** (`SELECT`/`INSERT`/`UPDATE`/`DELETE` auf Basistabellen verboten), sondern **ausschließlich `EXECUTE`** auf definierte `SECURITY DEFINER`-Funktionen (PG) bzw. `SQL SECURITY DEFINER`-Stored-Procedures (MySQL/MariaDB).
   - Jede Prozedur prüft atomar `(device_id, sha256(device_token))` gegen `bridge_devices` (inkl. `revoked_at IS NULL`) und liefert ausschließlich Daten, die diesem Gerät zustehen.
- **Minimale Rechte in beiden Modi:** Kein `UPDATE` oder `DELETE` auf Basistabellen für Tablets, kein Zugriff auf fremde Aufträge, keine yabs-Kerntabellen auf der Bridge vorhanden. Sperren eines Tablets = `revoked_at` in `bridge_devices` setzen (in Modus 1 zusätzlich DB-Login deaktivieren/löschen).
- **Hoster-Realität (in Schritt 1 als Anforderungsliste ausarbeiten):** Typisches Shared-Webhosting erlaubt **keinen externen Datenbankzugriff** und ist ungeeignet. Viele Managed-Datenbanken lassen nur freigegebene IP-Adressen zu – Tablets im Mobilfunknetz haben wechselnde Adressen, und Gast-/Firmen-WLANs sperren häufig die Ports 5432/3306. `SECURITY DEFINER`-Routinen setzen das Recht `CREATE ROUTINE` (MySQL/MariaDB) bzw. `CREATE FUNCTION` im Schema voraus; bei MySQL mit Binärlog brauchen gespeicherte **Funktionen** (nicht Prozeduren) zusätzlich `log_bin_trust_function_creators` oder `SUPER` – deshalb nur Prozeduren verwenden. **Zwei praxisnahe Betriebsarten:**
  - **Einfachster Betrieb für Einzel-/Kleinbetriebe (ohne externen Server):** Eine lokale PostgreSQL-/MySQL-Bridge im **Büro-WLAN** (morgens im Büro synchronisieren, tagsüber 100 % offline prüfen, abends im Büro hochladen – kein VPS, kein AVV, kein offener Port im Internet).
  - **Synchronisation von unterwegs:** Kleiner eigener Server (**VPS mit WireGuard**), bei dem der Datenbankport nicht öffentlich erreichbar ist; Managed-Datenbanken nur, wenn der Hoster die genannten Voraussetzungen schriftlich bestätigt.
- **Transportverschlüsselung:** Ausschließlich TLS mit vollständiger Zertifikats- und Hostname-Prüfung (`sslmode=verify-full` bei PostgreSQL, `ssl-mode=VERIFY_IDENTITY` bei MySQL/MariaDB) + CA-Pinning. Empfehlung für den Betrieb außerhalb des Büro-LANs: Zusätzlich **WireGuard-VPN** zwischen Büro-PC/Tablets und Bridge-Server, damit kein DB-Port öffentlich im Internet steht.

## 3.3 Auftragsablauf, Sperre, Download & Remote-Bereinigung
Statusfolge (Außendienst mit Tablet):
`lokal_vorbereitet` (yabs) → `bereitgestellt` (auf Bridge gepusht) → `reserviert` (Tablet hat heruntergeladen; in yabs schreibgeschützt) → `hochgeladen` (Upload mit Manifest auf Bridge abgeschlossen) → `uebernommen` (Plugin hat alle Daten & Fotos lokal gesichert und SHA-256 verifiziert) → `in_bearbeitung` (lokal in yabs) → `final` (lokal in yabs archiviert) → **`bridge_bereinigt`** (Auftragsdaten & Foto-Chunks auf Bridge gelöscht).

- **Direkte lokale Erfassung ohne Bridge/Tablet:** Für Kleinstprüfungen, Nachprüfungen oder direkten Messgeräte-Import im Büro (M4) darf ein Auftrag in openYabs auch direkt lokal ohne Bridge-Umweg bearbeitet und finalisiert werden (`lokal_vorbereitet` → `in_bearbeitung` → `final`).
- Aufträge entstehen **immer in yabs** (neu oder als **Folgeprüfung aus einem Vorprotokoll**). Bei größeren Objekten können in yabs mehrere Teilaufträge (z. B. nach Gebäuden/Verteilern) für mehrere Tablets angelegt werden.
- Das Plugin kann eine Reservierung nur mit Warnung und Begründung aufheben; spätere Uploads des Tablets zu diesem Auftrag werden als Konflikt im Plugin angezeigt, niemals still verworfen.
- **Upload (Tablet → Bridge):**
  - Paket mit **Manifest** (Liste aller Datensätze, Fotos, Thermografiebilder und Unterschriften mit SHA-256). Erst wenn alle Teile vollständig sind und das Manifest stimmt, schließt eine `SECURITY DEFINER`-Prozedur den Upload ab (`hochgeladen`).
  - **Optionaler Zwischen-Sync (mehrtägige Prüfungen):** Das Tablet kann den aktuellen Erfassungsstand inklusive Foto-Chunks zwischendurch als Sicherungsstand auf die Bridge synchronisieren, ohne den Auftrag freizugeben oder lokal schreibzuschützen (Status bleibt `reserviert`).
  - **Idempotent:** `ON CONFLICT DO NOTHING` (PG) bzw. `INSERT IGNORE` (MySQL/MariaDB) in den Bridge-Prozeduren über UUIDv7.
  - **Fortsetzbar:** Fotos werden auf dem Tablet komprimiert und in Chunks (z. B. 256–512 KB, sicher unter MySQL `max_allowed_packet`) als `BYTEA` / `LONGBLOB` hochgeladen; abgebrochene Übertragungen setzen am fehlenden Chunk fort.
  - Das **lokale Änderungsprotokoll** (Zeitstempel, Gerät, Feld, alter/neuer Wert) wird mit hochgeladen.
  - Nach abgeschlossenem End-Upload (`hochgeladen`) sind die Daten auf dem Tablet schreibgeschützt und werden nach konfigurierbarer Frist lokal gelöscht.
- **Download in lokalen yabs-Safe-Storage & Remote-Löschung (Bridge → yabs):**
  - Das Plugin lädt sämtliche Datensätze, das Änderungsprotokoll und alle Binärdateien (Fotos, Thermografie, Unterschriften) von der Bridge herunter, setzt Chunks zusammen, **prüft jeden einzelnen SHA-256-Hash gegen das Manifest** und speichert alles **transaktional im lokalen openYabs** (lokale DB + unveränderlicher/integritätsgeprüfter lokaler Safe-Storage über Teil A).
  - Erst nach erfolgreichem lokalen Commit + Dateiverifikation bestätigt das Plugin der Bridge `uebernommen`.
  - **Remote-Bereinigung:** Beim **Finalisieren** (nach erfolgreicher PDF/A-Erzeugung und lokaler Archivierung; optional konfigurierbar bereits direkt nach bestätigter lokaler Übernahme `uebernommen`) **löscht das Plugin alle Auftragsdaten, Messwerte, Mängel, Unterschriften, Änderungsprotokolle und Foto-Chunks dieses Auftrags vollständig von der Remote-Bridge** und protokolliert die Löschung im lokalen Audit-Log. Auf der Bridge verbleibt nur ein minimalistischer Status-/Bereinigungsvermerk (oder der Auftrag verschwindet vollständig).

## 3.4 Sicherung & DSGVO
- **Führendes Backup ist lokal:** openYabs-Datenbank (über `DatabaseBackup` bzw. DB-Dump) **zusammen mit** dem lokalen yabs-Archiv-/Foto-Speicher → verschlüsselte Offsite-Sicherung (z. B. 3-2-1-Regel) + dokumentierter Wiederherstellungstest.
- **Remote-Bridge-Backup:** Nur für gerade laufende Außendienst-Aufträge nötig (kurze Aufbewahrung, kleines Volumen). Bei externem Hoster ist ein AVV nach DSGVO erforderlich (entfällt bei lokaler Büro-LAN-Bridge).
- **DSGVO-Integration in openYabs:** Das Plugin implementiert `mpv5.plugin.api.PrivacyContributor` **Fail-Closed**: Wenn in openYabs eine Aufbewahrungsprüfung oder endgültige Kontaktlöschung ausgelöst wird, während noch unbereinigte Daten des Kontakts auf einer nicht erreichbaren Bridge liegen könnten, wird die Löschung verweigert, bis die Bridge geprüft und bereinigt wurde.

---

# 4. Teil C – Tablet-App (Android)

## 4.1 Einrichtung per QR-Code
- Das Plugin erzeugt je Tablet einen QR-Code (kompaktes, versioniertes JSON + Base64) mit: `bridgeType` (`postgres` | `mysql`), Host, Port, Datenbankname, Login-Name, Einmal-Setup-Token (plus ggf. Einmal-Transportpasswort), Server-CA bzw. Zertifikats-Pin für `verify-full`/`VERIFY_IDENTITY`, `deviceId`, `setupExpiresAt`.
- **Kurz gültig & nur einmal nutzbar – ohne `CREATEROLE`-/`VALID UNTIL`-Falle:**
  - Das Plugin legt in `bridge_devices` das Gerät mit `sha256(setup_token)` und `setup_expires_at` (z. B. +15 Minuten) an.
  - Beim ersten Verbinden erzeugt das Tablet ein neues hoch-entropisches `device_token` und ruft die `SECURITY DEFINER`-Prozedur `bridge_activate_device(device_id, setup_token, sha256(new_device_token))` auf. Die Prozedur prüft Ablaufzeit und Einmaligkeit, speichert den neuen Token-Hash und löscht das Setup-Token atomar (in Modus 1 wird zusätzlich das eigene DB-Passwort rotiert). Der QR-Code ist danach sofort wertlos.
- Erst nach dieser einmaligen Einrichtung + erstem Download (Regelpaket, Messmittel, Aufträge) ist Offline-Arbeit möglich.

## 4.2 App-Passwort, lokale Verschlüsselung & Bridge-Client
- Beim Einrichten wird ein App-Masterpasswort festgelegt (Fehlversuchs-Begrenzung mit wachsender Wartezeit). **Baustellen-Usability:** Masterpasswort-Abfrage nach App-Neustart bzw. langer Sperrzeit (z. B. 8 Stunden); während einer aktiven Prüfsitzung komfortable Entsperrung per **Android-Biometrie** (Fingerabdruck / BiometricPrompt + Android Keystore) mit konfigurierbarem Baustellen-Timeout (z. B. 15/30/60 Min.), damit der Prüfer vor dem Schaltschrank nicht alle 3 Minuten ein Passwort tippen muss.
- Schlüsselableitung über **Argon2id** im Rust-Kern; geschützt werden die Zugangsdaten, die lokale SQLite-Datenbank (verschlüsselt) sowie alle lokal gespeicherten Fotos (z. B. AES-256-GCM mit Geräteschlüssel + Android Keystore via Kotlin-Bridge; begründe die konkrete Kombination inkl. NDK-Build-Tauglichkeit in Schritt 1!).
- **Passwort vergessen:** Lokale Daten sind nicht wiederherstellbar; Neueinrichtung per neuem QR-Code, nicht hochgeladene Daten gehen verloren. Deutlicher Hinweis beim Einrichten + dauerhafte Anzeige offener, noch nicht hochgeladener Aufträge.
- Datenbankzugriff ausschließlich im Rust-Kern hinter einem gemeinsamen **`BridgeClient`-Trait** mit Backends für **PostgreSQL** und **MySQL/MariaDB** (bevorzugt `rustls` statt OpenSSL zur Vermeidung von Android-NDK-Problemen); die Weboberfläche erhält nie Zugangsdaten.
- *(Hinweis für Schritt 1: Belege kurz Vor-/Nachteile von Tauri 2 + Rust + Kotlin-Bridge gegenüber nativem Kotlin/Compose auf reinem Android bzgl. SQLCipher/Keystore/Kamera, bleibe aber bei Tauri 2 als Vorgabe, sofern keine harten Blocker auftreten.)*

## 4.3 Erfassung vor Ort (Phasen 1–6)
Alle Auswahllisten, Checklisten und Hinweistexte stammen aus dem Regelpaket. **Grundsatz für jede Eingabemaske: keine unnötigen Abfragen, sinnvolle Vorbelegungen, schnelle 1-Tipp-Bedienung.**

- **Phase 1 – Auftrag vor Ort:** Stammdaten-Snapshot aus yabs anzeigen; Prüfzeitraum (`pruefbeginn` – `pruefende` für mehrtägige Prüfungen).
  - **Rollen ohne Bürokratie:** `Anlagenbetreiber` (aus yabs-Kunde) und `Prüfer` (inkl. Qualifikation aus Tablet-Profil) sind vorbelegt; `Anlagenverantwortlicher = Anlagenbetreiber` und `Arbeitsverantwortlicher = Prüfer` sind per Standard-Haken vorausgewählt (eigene Eingabefelder klappen nur bei Abweichung auf); `vEFK` optional/eingeklappt.
  - **Bestandsschutz & Technik:** **Errichtungsjahr** auf Objektebene (mit Option **„geschätzt – keine Bestandsunterlagen vorhanden“**; wird automatisch an Verteiler/Stromkreise vererbt und nur bei sichtbaren Umbauten überschrieben), Netzsystem (je Verteiler überschreibbar), Raumarten der Bereiche (Standard `[]` = normal), Nennspannung, Frequenz, Hauptabsicherung.
  - **Kompakte Pflichtabfrage (2 Ja/Nein-Schalter):** Medizinisch genutzte Bereiche (klappt Raumgruppen-Zuordnung 0 / 1 / 2 durch den Betreiber nur bei „Ja“ oder Gebäudetyp „Praxis“ auf; Gruppe 2 automatisch ausschließen) und ausgewiesene Ex-Bereiche (Praxis-Beispiele als `(i)`-Info-Hinweis). Prüfumfang und Ausschlüsse mit 1-Tipp-Standardbegründungen.
  - **Folgeprüfung:** Alle Objekt-Stammdaten & Abfragen werden aus dem Vorprotokoll vorbelegt und können per **1-Tipp „Stammdaten unverändert bestätigen“** übernommen werden; Anzeige noch offener Alt-Mängel (Status „behoben / weiterhin offen“).
- **Phase 2 – Messmittel:** Auswahl aus der Liste aus yabs; Warnung bei abgelaufener Kalibrierung (Sperre in yabs). Standardgerät vorausgewählt; jeder Messwert speichert die Messgerät-ID.
- **Phase 3 – Arbeitsvorbereitung & Sicherheit:** Checkliste (`ebene: "objekt"`).
- **Phase 4 – Besichtigen:** Checklisten nach `ebene` (`objekt`, `bereich`, `verteiler`); Status `i.O.`, `Mangel`, `n.z.`, `n.p.` (Pflichtbegründung mit **1-Tipp-Standardbegründungen**, z. B. „Laufender Betrieb / IT nicht abschaltbar“, „SPD / Elektronik fest angeschlossen“, „Nicht zugänglich“, „Verplombter VNB-Bereich“); pro Checklisten-Gruppe Button **„Alle offenen Punkte dieser Gruppe = i.O.“**; Fotos & Thermografie (Kamera **und** Datei-/Galerie-Import für Wärmebildkameras, optional Lastzustand/Hinweis bei Thermografie) direkt an **Objekt, Bereich, Verteiler**, Checklistenpunkten und Mängeln (z. B. offener Schaltschrank, Stromkreislegende, Typenschild); **1-Tipp-Übernahme** eines Mangels in die Mängelliste (inkl. Ort & Foto, keine Doppelerfassung).
- **Phase 5 – Messen:**
  - **Flexibler Anlagenbaum:** `Objekt → Bereich → Verteiler (verschachtelbar, z. B. HV → UV) → [optional RCD / Gruppen-RCD] → (Stromkreis | Unterverteiler)` (unterstützt auch vorgeschaltete selektive Brandschutz-RCDs vor einer UV), **sowie RCBO (FI/LS-Kombi) direkt als eigener Stromkreistyp** ohne künstlichen RCD-Zwischenknoten (wertet intern sowohl `stromkreis`- als auch `rcd`-Prüfregeln aus). Stromkreise ohne RCD hängen direkt am Verteiler.
  - **Potentialausgleichs-Messblöcke:**
    - **Hauptpotentialausgleich (HPA / HES)** auf Objekt-/Verteiler-Ebene (HES/PAS + angeschlossene leitfähige Teile wie Wasser, Heizung, Gas, Erder, Kommunikation).
    - **Zusätzlicher Schutzpotentialausgleich (ZPA)** in medizinisch genutzten Bereichen (Gruppe 1) direkt am `Bereich` (PA-Schiene + beliebige ZPA-Messpunkte mit Messstellen-Bezeichnung und Niederohm-Messwert; Grenzwerte und Prüffrist-Hinweise ausschließlich aus dem Regelpaket).
  - **Baustellen-Ergonomie:** Duplizierfunktion mit **Auto-Inkrement** (`F1` → `F2`, Messwerte leer), **Stapel-Anlage** („+ N Stromkreise nach Preset unter diesem RCD/Verteiler“), Presets (z. B. B16 Steckdose NYM 3×1,5, B10 Licht), schnelle Tabellen-Eingabe je Verteiler, **großes eigenes Ziffernfeld mit deutschem Dezimalkomma (`,`)** inkl. **1-Tipp-Schnelltasten für typische $R_{\text{iso}}$-Messbereichsendwerte** (z. B. `> 200 MΩ`, `> 500 MΩ`, `> 999 MΩ`) und Auto-Weiter-Sprung zwischen den Messfeldern, **„Sticky Defaults“** (Verteiler-/Sitzungs-Vorbelegung für Prüfspannung, $R_{\text{iso}}$-Messart und $Z_S$-Messmodus `Standard`/`No-Trip` mit 1-Tipp-Umschaltung am Stromkreis), Status **„Zurückgestellt / Später messen“** (mit Kurznotiz, falls z. B. Abschaltung erst in der Pause möglich ist) samt **Schnellsuche und Filter („Nur offene / zurückgestellte Stromkreise“)** je Verteiler, sowie optionale Anzeige von Vorjahres-Messwerten zum Trendvergleich.
  - **Stromkreis-Stammdaten & Messgrößen** gesteuert durch `anwendbarWenn`, `pflichtmessung`, `messgroesse` und `ersatzverfahrenFuer` aus dem Regelpaket: Leitungstyp/Adernzahl/Querschnitt (`mm2`), Polzahl (`1~`/`3~`), Schutzmaßnahme (Standard: Automatische Abschaltung; optional SK II, SELV/PELV, Schutztrennung), optional Leitungslänge (`m`); Messgrößen u. a. Schutzleiterdurchgängigkeit / Potentialausgleich ($R_{LO}/R_{PE}$), HPA & ZPA, Isolationswiderstand ($R_{\text{iso}}$ mit Prüfspannung, 1-Tipp-Option für reduzierte Prüfspannung 250 V und Messart L+N gegen PE im Bestand) oder Ersatzverfahren (Differenz-/Ableitstrom mit 1-Tipp-Begründung), Schleifenimpedanz ($Z_S$, inkl. No-Trip-Kennzeichnung), Netzinnenwiderstand ($Z_I$ / $I_K$), optional Spannungsfall ($\Delta U$ in `%`), Erdungswiderstand ($R_A$ / $R_E$ auf Objekt- oder Verteiler-Ebene), Drehfeldrichtung (nur bei `3~`-Stromkreisen), Messstelle. Bei Drehstrom standardmäßig der ungünstigste Wert (Worst Case), Einzelwerte L1/L2/L3 optional aufklappbar (mit automatischer Worst-Case-Übernahme: $\max$ bei $Z_S$ und $R_{LO}$, $\min$ bei $R_{\text{iso}}$ und $I_K$). Thermografie ist ergänzende Diagnostik und ersetzt keine Messung.
  - Schutzeinrichtungen: LS-Schalter (inkl. Altbau-Charakteristiken), RCBO, Schmelzsicherungen (Diazed/Neozed/NH), SH-Schalter, Leistungsschalter (mit eingestellten Auslösewerten inkl. $I_r$ und $I_i$)/Motorschutzschalter; Stromkreisart (Endstromkreis vs. Verteilungsstromkreis). Zusätzlich AFDD (Prüftaste) und SPD (Typ, Zustandsanzeige).
  - Netzsystem, Erdungswiderstand und Errichtungsjahr können je Verteiler (bzw. Errichtungsjahr je Stromkreis) abweichend erfasst werden; die App zeigt den jeweils wirksamen Wert und seine Herkunft.
  - RCD (und RCBO-RCD-Anteil): `rcdTyp` und `zeitverhalten` getrennt (mit Hinweistexten), Auslösezeit $t_A$ (mit Prüfstrom-Multiplikator, Konvention: ungünstigste Halbwelle 0°/180°), Auslösestrom $I_A$ (Rampe), optionale DC-Prüfwerte ($t_{A,\text{DC}}$, $I_{A,\text{DC}}$ für Typ B/B+/RDC-DD), Berührungsspannung $U_B$ und **Prüftaste (Erproben) direkt am jeweiligen RCD/RCBO**.
  - **Orientierende Vor-Ort-Grenzwertwarnung** (Sollwert + Ampel-Hinweis aus Regelpaket, klar als unverbindlicher Vor-Ort-Hinweis markiert) + Plausibilitätswarnungen je Netzsystem.
- **Phase 6 – Erproben:** Checkliste (inkl. Übersicht über die an den einzelnen RCDs/RCBOs/AFDDs erfassten Prüftasten-Tests).
- **Mängel erfassen:** Beschreibung, Ort/Anlagenknoten, Fotos (optional einfache Markierung), Vorschlag der Mängelklasse durch den Prüfer (endgültig in yabs).
- **Gefahrenhinweis vor Ort:** Bei akuter Gefahr zeigt das Tablet den Gefahrenhinweis (`gefahrenhinweis_blatt` + Mangel + Fotos). Der Betreiber zeichnet gegen (Unterschrift, Name, Zeitpunkt, Ort, Inhalts-Prüfwert); ist niemand vertretungsberechtigt vor Ort oder wird die Unterschrift verweigert, dokumentiert der Prüfer dies per Auswahl („Betreiber nicht vor Ort / Unterschrift verweigert – Information telefonisch/per E-Mail dokumentiert“), ohne blockiert zu werden. **Das Tablet kann sofort eine Vorab-Kopie (PDF/Teilen/Mailen)** für den Betreiber erzeugen, deutlich gekennzeichnet als *„Vorab-Gefahrenmeldung – archiviertes Original folgt als PDF/A aus dem Prüfberichtssystem“*. Das archivierte PDF/A erzeugt yabs.
- **Unterschriften:** Canvas-Unterschrift (Prüfer Pflicht; Kenntnisnahme Betreiber **optional** mit dokumentierbarem Grund wie „Betreiber nicht vor Ort / elektronische Übermittlung“) mit Hinweis auf einfache elektronische Signatur.

---

# 5. Teil B – Prüf-Plugin (Java)

- Regelpaket-Verwaltung nach Abschnitt 2 (Import, Prüfung, RFC-8785-JCS, Diff, tabellarischer Editor als neue Version, Offene-Nachweise-Filter, Stapel-Verifizierung für `Eigene_Festlegung` sowie je Auswahlliste/Tabelle mit gemeinsamer Fundstelle, Freigabe, Push auf Bridge).
- Bridge-Verwaltung: Konfiguration (PostgreSQL oder MySQL/MariaDB, lokal im Büro-LAN oder VPS/Remote, TLS `verify-full`/`VERIFY_IDENTITY`, Modus 1 oder 2), geschützte Zugangsdaten, Verbindungstest, Online-/Offline-Status.
- Tablet-Verwaltung: anlegen (Eintrag in `bridge_devices` + ggf. DB-Login + QR-Code), Status (eingerichtet / gesperrt / letzte Verbindung), sperren.
- Objekt- & Auftragsverwaltung: Prüfliegenschaften (`pruef_objekt`) verknüpft mit openYabs-`Contact` (optional `Item`), Aufträge vorbereiten (**neu, als Folgeprüfung aus finalisiertem Vorprotokoll oder zur direkten lokalen Erfassung ohne Tablet/Bridge**), auf Bridge bereitstellen, Reservierungen anzeigen und begründet aufheben.
- **Übernahme in lokalen Safe-Storage:** Herunterladen hochgeladener Erfassungen + Fotos + Änderungsprotokolle von der Bridge, SHA-256-Prüfung gegen Manifest, transaktionale Speicherung in lokaler yabs-DB + lokalem Safe-Storage. Durchsicht und Korrektur durch den Prüfer (jede Korrektur mit Begründung im Audit-Protokoll).
- **Formel-Engine** (Abschnitt 2.2) und verbindliche rechnerische Bewertungsvorschläge (inkl. kombinierter `stromkreis`+`rcd`-Auswertung bei RCBOs). Berechnungsanzeige mit jedem angewandten Faktor und Fundstelle. Das Regelpaket bestimmt die Methode bei $Z_S$; **ein Faktor, der die Messunsicherheit bereits enthält, darf nie zusätzlich mit der Gerätemessunsicherheit verrechnet werden.**
- **Bewertungsprinzip & Stapel-Bestätigung:** Nur Vorschläge; Einzelbewertung, Mängelklasse und Gesamtergebnis bestätigt der Prüfer. Abweichung vom Vorschlag nur mit Begründung. **Praxis-Usability:** Alle rechnerisch unauffälligen (grünen) Stromkreise können nach Durchsicht gesammelt bestätigt werden („Alle rechnerisch i.O. bewerteten übernehmen“), während auffällige/rote/unklare gezielt einzeln bearbeitet werden.
- **Bestandsschutz:** Die Bewertung richtet sich nach dem wirksamen Errichtungsjahr des jeweiligen Anlagenteils und den dafür im Regelpaket hinterlegten Regeln. Fehlt eine Anforderung nur nach heutiger, aber nicht nach der Errichtungsnorm, schlägt das System **keinen Mangel** vor, sondern höchstens einen Hinweis/eine Empfehlung (sofern das Regelpaket einen entsprechenden Textbaustein vorsieht). Der Bericht weist das zugrunde gelegte Errichtungsjahr (inkl. Kennzeichnung „geschätzt“, falls zutreffend) je Anlagenteil aus.
- **Rechtsrahmen** je Auftrag aus dem Regelpaket (z. B. gewerblich nach BetrSichV/DGUV V3 oder privat/Wohngebäude nach DIN VDE 0105-100); jeder Rechtsrahmen hat sein Mängelschema, seine PDF-Hinweistextbausteine und optionale bedingte Prüffrist-Vorschläge (`prueffristVorschlaege`).
- **Prüffrist:** Nur als **empfohlene Prüffrist (Vorschlag an den Betreiber)** mit Begründung; Vorbelegung aus dem Rechtsrahmen bzw. dem kürzesten greifenden `prueffristVorschlag` (z. B. für besondere `bereich.raumart` oder Raumgruppe 1). Die Bedingungen der `prueffristVorschlaege` werden existenziell über alle Bereiche und Verteiler des Auftrags ausgewertet: Greift für mindestens einen Teilbereich ein kürzerer Vorschlag, schlägt das Plugin diesen kürzesten Richtwert mit Hinweis auf den auslösenden Bereich/Verteiler vor (der Prüfer bestätigt oder ändert begründet). Die rechtsrahmenspezifische Formulierung (z. B. Arbeitgeber-Gefährdungsbeurteilung bei gewerblichen Prüfungen vs. Empfehlung an Eigentümer bei Privatkunden) stammt aus den `pdfHinweisTextbausteinIds` des Regelpakets, nicht hart aus dem PDF-Template.
- **Vollständigkeits-Gate:** Finalisierung nur, wenn Regelpaket freigegeben, keine ungeklärte abgelaufene Kalibrierung (Ausnahme nur mit Freigabe-Dialog und Pflichtbegründung, im PDF rot markiert), alle Ausschlüsse und `n.p.` begründet, bei medizinisch genutzten Bereichen (Gruppe 0/1) die Betreiber-Raumklassifizierung dokumentiert, keine `unklar` ausgewerteten Bedingungen offen (geschätztes Errichtungsjahr mit Kurzhinweis gilt als geklärt), alle Pflichtmessungen (inkl. ZPA in Gruppe 1, sofern im Regelpaket als Pflicht definiert) vorhanden oder begründet/durch zulässiges Ersatzverfahren abgedeckt, alle Mängel klassifiziert, empfohlene Prüffrist begründet, Gesamtergebnis bestätigt. (Fehlende Betreiber-Unterschrift blockiert nicht, sofern Abwesenheit/Verweigerung dokumentiert ist.)
- **Protokollnummer** `[PRÄFIX]-[JAHR]-[LAUFNUMMER]`, lokal eindeutig in openYabs bei Finalisierung vergeben.
- **Versionierung & Nachprüfung:** Finalisierte Protokolle sind unveränderlich (`v1`); Korrekturen erzeugen `v2` mit Begründung und Verweis. Für eine **Nachprüfung nach Mängelbeseitigung** kann der Prüfer zwischen einer vollständigen neuen Version (`v2`) und einem kompakten **Nachprüfungsprotokoll** (Verweis auf Hauptprotokoll + Status und Nachmessungen der behobenen Mängel) wählen. Technisch abgesichert (DB-Trigger wo unterstützt + Hash-Kette / Sperrprüfung analog GoBD-Plugin + `LockedDocumentProvider`).
- **Audit-Protokoll:** Lückenlose Kette aus Tablet-Änderungsprotokoll, Übernahme-/Hash-Prüfung, yabs-Änderungen und Remote-Bridge-Bereinigung (wer, wann, was, warum).
- **Prüfbericht als PDF/A-3b** (DIN A4, mit eingebettetem JSON-Datensnapshot analog ZUGFeRD; begründe PDF/A-3b in Schritt 1): **Briefkopf aus openYabs-Firmeneinstellungen (`CompanyInfo`, kein fest codierter Firmenname!)**, Deckblatt, Stammdaten & Rollen (inkl. Prüfzeitraum), Rechtsrahmen, Messmittel mit Kalibrierdaten, HPA/ZPA, Sichtprüfung, Messtabelle (inkl. Leitung/Querschnitt, Schutzeinrichtung, Messwerte) mit echtem Seitenumbruch und wiederholtem Tabellenkopf, Mängelkatalog mit Fotos, Ausschlüsse, Gesamtbewertung, Unterschriften, Regelpaket-ID/`rulesVersion`/Prüfwert, „Seite X von Y“. Automatisch mit **veraPDF** validiert (in openYabs bereits über den Mustang-Validator eingebunden, siehe `mpv5.utils.export.EInvoiceValidator`; keine eigenständige veraPDF-Bibliothek in `lib/`).
- **Gefahrenhinweis** als eigenes 1-Seiten-PDF/A mit der vor Ort erfassten Unterschrift (oder dokumentiertem Hinweis bei Abwesenheit/Verweigerung).
- SHA-256 über den JSON-Snapshot als *Datei-Integritätsprüfsumme* (kein rechtlicher Manipulationsschutz).
- **Archiv & Remote-Bereinigung:** Bericht, Gefahrenhinweise, Fotos und JSON-Snapshot über die lokale **Archiv-API (Teil A)** unveränderlich mit Prüfwert ablegen; danach **alle Auftragsdaten und Foto-Chunks von der Remote-Bridge löschen** (sofern über Bridge erfasst). Konfigurierbare Aufbewahrungsfristen und Löschkonzept über openYabs `PrivacyContributor` (Fail-Closed).

---

# 6. Teil A – Erweiterung der yabs-Plugin-API

Die Plugin-API von openYabs (`ExtensionContext`) bietet heute bereits `PrivacyContributor` und `LockedDocumentProvider`, aber keine dokumentierte Schemaerweiterung, keine PDF/A-Erzeugung und keine allgemeine Archiv-Ablage. Entwirf als Erweiterung im yabs-Kern:

- **Migrations-API:** Plugins melden versionierte, dialektbezogene Migrationen an (**H2, Derby, MySQL/MariaDB, PostgreSQL** – aufbauend auf `SqlDialect`, **ohne** `DatabaseConnection.withPrefix`/`runQueries`); yabs führt sie transaktional aus (ohne Swing-EDT zu blockieren), protokolliert die Schemaversion je Plugin und verhindert den Plugin-Start bei inkompatibler Schemaversion.
- **PDF/A-API:** Allgemeine Erzeugung von **PDF/A-3b** aus Plugin-Inhalten (Text, Tabellen mit echtem Seitenumbruch und wiederholtem Tabellenkopf, Bilder, Unterschriften, Seitenzahlen „X von Y“, eingebettete Dateien) mit Schriftarten-Einbettung und sRGB-ICC-Farbprofil – **auf Basis der bereits in `openyabs/lib/` vorhandenen Bibliotheken (`fop-core-2.11` / `pdfbox-3.0.8`; Validierung mit veraPDF über den vorhandenen Mustang-Validator, wie in `EInvoiceValidator`)**, ausdrücklich **nicht** über die alte `xdocreport`/`itext-2.1.7`-Strecke.
- **Archiv-API:** Unveränderliche lokale Ablage von Dokumenten und Binäranlagen (PDF/A, Fotos, JSON-Snapshots) mit SHA-256-Prüfwert, Integritätsprüfung, Verknüpfung mit yabs-Datensätzen und sauberer Anbindung an `LockedDocumentProvider` und `PrivacyContributor`.
- Alle Erweiterungen sind allgemein nutzbar (nicht nur für das Prüf-Plugin), abwärtskompatibel zu bestehenden Plugins und haben eigene JUnit-Tests. Halte dich an die Konventionen des Repos (`CLAUDE.md`, Wiki „Writing plugins (EN)“).

---

# 7. Sicherheit

Erstelle in Schritt 1 ein **Bedrohungsmodell** mit Gegenmaßnahmen, mindestens für:
1. Verlorenes oder gestohlenes Tablet.
2. Abfotografierter QR-Code.
3. Mitgehörte Verbindung (TLS `verify-full` / `VERIFY_IDENTITY` + CA-Pinning).
4. Datenbankport im Internet (Brute-Force, Connection-Exhaustion; Gegenmaßnahme inkl. WireGuard-Empfehlung).
5. Kompromittierte Tablet-Zugangsdaten / kompromittierte Bridge in **Modus 1 vs. Modus 2** (was kann maximal gelesen/geschrieben werden? Nachweis, dass lokale yabs-Kerndaten physisch unerreichbar sind).
6. Gestohlene Bridge-Admin-Zugangsdaten am Büro-PC (Schutz statt Klartext-`.properties`).
7. Manipulierte Regelpakete.
8. Versehentliches Löschen / Dual-Backup-Drift (lokales yabs + Archiv vs. flüchtige Bridge) / Ausfall des Hosters.
9. Verwaiste personenbezogene Daten auf der Bridge nach Abbruch oder DSGVO-Löschung.

---

# 8. Tests (Pflicht)

- **Plugin (JUnit 5):** Regelpaket-Importer (alle Fehlerfälle von `pruefe_regelpaket_v1.2.py`, inkl. RFC-8785-JCS-Fließkomma-Vektoren, Ebenen-Prüfung, `code_liste`, `prueffristVorschlaege`), Formel-Parser (Grammatik, Typprüfung, Fehler, Sicherheit), Einheitenumrechnung + Dimensionsfehler, `nicht_bewertbar`, Bedingungen (inkl. `<, <=, >, >=` und `code_liste`), RCBO-Doppelauswertung (`stromkreis` + `rcd`), Freigabesperren (unverifiziert, `TODO`, leere Werte, fehlende Freigabe, abgelaufene Kalibrierung, fehlende Begründungen, Ersatzverfahren, geschätztes Errichtungsjahr), direkte lokale Erfassung ohne Bridge, Folgeprüfung & Nachprüfungsprotokoll, Unveränderlichkeit, Protokollnummern, Download→SHA-256-Verify→Local-Store→Remote-Purge, Offline-Start, Fail-Closed-`PrivacyContributor`.
- **App:** Vitest für UI-Logik, Bedingungen (inkl. `code_liste`) und orientierende Formel-Auswertung (inkl. RCBO); Rust-Tests für Verschlüsselung, `BridgeClient` (PostgreSQL + MySQL/MariaDB), Upload (Idempotenz, Zwischen-Sync, Chunk-Abbruch/Fortsetzung, Manifest), QR-Einrichtung.
- **Gemeinsame Testvektoren:** Eine geteilte Testvektor-Datei für **Bedingungen** (inkl. dreiwertiger Auswertung mit fehlenden Werten und `code_liste`), **Formeln** (inkl. Typfehler), **Auflösung der `wirksam.*`-Werte im Anlagenbaum** (inkl. RCBO und verschachtelte Verteiler mit vorgeschaltetem RCD) und **RFC-8785-JCS-Hashes** (inkl. doppelter Schlüssel und großer Ganzzahlen), von App, Plugin und Python-Prüfer genutzt.
- **Bridge-Datenbank-Tests (PostgreSQL UND MySQL/MariaDB):** Nachweis, dass ein Tablet in Modus 1 und Modus 2 keine fremden Aufträge lesen, keine Basistabellen direkt ändern/löschen und nach `revoked_at` bzw. abgelaufenem Setup-Token nicht mehr zugreifen kann.
- **PDF/A:** Automatische Validierung der erzeugten PDF/A-3b-Dateien mit veraPDF über den in openYabs vorhandenen Mustang-Validator.
- Fachliche Testfälle nur als Platzhalter in einer separaten Testvektor-JSON-Datei (`norm_test_vectors.json`, Eingaben/Ergebnisse `null`, Fundstelle `"TODO"` – ausdrücklich **kein** Bestandteil von `regelpaket-1.2.json`, da das Schema dort `additionalProperties: false` erzwingt), die der Nutzer selbst befüllt. Die Engine wird nur mit synthetischen Testpaketen getestet.

---

# 9. Vorgehen

Schreibe noch **keinen** Anwendungscode. Liefere in Schritt 1:

1. **Systemarchitektur** (Diagramm + Text) mit lokalem openYabs (System of Record), flüchtiger Remote-SQL-Brücke (PG/MySQL) und Tablet-App, inkl. vollständigem Datenfluss: Einrichtung → Vorbereiten (inkl. Folgeprüfung & direkter lokaler Erfassung) → Bridge-Push → Reservieren → Offline-Erfassung (inkl. orientierender Warnung, Zwischen-Sync & Vorab-Gefahrenhinweis) → Chunk-Upload → Download & SHA-256-Verifikation in lokales yabs-Safe-Storage → Bewertung → PDF/A-3b → lokales Archiv → **Remote-Bereinigung**.
2. **Zwei Datenbankschemata als Schnittstellenverträge:**
   - **Lokales Schema `pruef_*`** (in openYabs, dialekttauglich für H2/Derby/MySQL/PostgreSQL, inkl. Objektverwaltung & Folgeprüfungs-Verknüpfung).
   - **Remote-Bridge-Schema `pruef_bridge`** (jeweils für **PostgreSQL** und **MySQL/MariaDB**: Tabellen, Sichten, `SECURITY DEFINER`-Funktionen/Prozeduren, Modus 1 & Modus 2, Zwischen-Sync, Bereinigung).
3. **Datenmodelle** (TypeScript für die App, Java für das Plugin) und den vollständigen **Variablenkatalog 1.0** (inkl. flexiblem Anlagenbaum mit RCBO/vorgeschaltetem RCD/verschachtelten Verteilern, HPA/ZPA und allen in 2.3/4.3 genannten Stammdaten und Messgrößen).
4. **QR-Code-Format** und Einrichtungsablauf inkl. atomarer Token-/Passwort-Rotation (für PostgreSQL & MySQL/MariaDB).
5. **Spezifikation der yabs-API-Erweiterung (Teil A):** Migrations-API, PDF/A-API (FOP 2.11 / PDFBox 3 + veraPDF), Archiv-API + Integration mit `LockedDocumentProvider` und `PrivacyContributor`.
6. **Bedrohungsmodell** (Abschnitt 7) und **Hoster-Anforderungsliste** (für PostgreSQL und MySQL/MariaDB, Modus 1 vs. Modus 2, inkl. Büro-LAN-Option, WireGuard-Option und Backup-Konzept).
7. **Umsetzungsplan in 4 Meilensteinen:**
   - **M1:** Teil A (Migrations-API, PDF/A-API, Archiv-API) + lokales Schema `pruef_*` + Remote-Bridge-Schema (PG & MySQL/MariaDB) + Regelpaket-Import (Format 1.2) mit Formel-Engine + QR-Einrichtung, jeweils mit Tests.
   - **M2:** Tablet-App: Offline-Erfassung Phasen 1–6 (flexibler Anlagenbaum, Baustellen-Usability, orientierende Grenzwertwarnung, Thermografie-Import, Vorab-Gefahrenhinweis), Verschlüsselung + Biometrie, Zwischen-Sync & fortsetzbarer Chunk-Upload auf PG/MySQL-Bridge.
   - **M3:** Plugin: Folgeprüfung & direkte lokale Erfassung, Übernahme & SHA-256-geprüfte lokale Speicherung von Daten & Fotos, Durchsicht & Stapel-Bestätigung, Bewertung, Vollständigkeits-Gate, Versionierung & Nachprüfungsprotokoll, Audit, PDF/A-3b-Bericht & Gefahrenhinweis, lokales Archiv, **Remote-Bridge-Bereinigung**, DSGVO-Integration. **Ab hier ist das System produktiv nutzbar.**
   - **M4:** CSV-Import von Messgeräten (`MeasurementImporter`, z. B. Benning / Gossen Metrawatt / Fluke) und Komfortfunktionen.
8. Liste deiner **Annahmen** und **offenen Fragen**, mindestens:
   - Sicherheitsstromversorgung (SV) in Bereichen der Raumgruppe 1: im Prüfumfang (als Sichtprüfung/Erprobung aus dem Regelpaket) oder ausdrücklich ausgeschlossen?
   - Wiederverwendung der Objekte/Baustellen des Handwerk-Plugins oder eigene `pruef_objekt`-Tabelle?
   - Welcher Bridge-Betrieb ist beim Nutzer realistisch (lokale Büro-LAN-Bridge vs. eigener VPS mit WireGuard vs. Managed-Datenbank), siehe 3.2?

Warte nach Schritt 1 auf meine Prüfung und Freigabe, bevor du Code schreibst.
