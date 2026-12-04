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

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Core Java domain models for the Prüf-Plugin (System of Record in local openYabs).
 */
public final class DomainModels {

    private DomainModels() {
    }

    public enum OrderStatus {
        LOKAL_VORBEREITET("lokal_vorbereitet"),
        BEREITGESTELLT("bereitgestellt"),
        RESERVIERT("reserviert"),
        HOCHGELADEN("hochgeladen"),
        KONFLIKT("konflikt"),
        UEBERNOMMEN("uebernommen"),
        IN_BEARBEITUNG("in_bearbeitung"),
        FINAL("final"),
        BRIDGE_BEREINIGT("bridge_bereinigt");

        public final String dbValue;

        OrderStatus(String dbValue) {
            this.dbValue = dbValue;
        }

        public boolean isImmutable() {
            return this == FINAL || this == BRIDGE_BEREINIGT;
        }

        public static OrderStatus fromDb(String s) {
            for (OrderStatus v : values()) {
                if (v.dbValue.equalsIgnoreCase(s)) {
                    return v;
                }
            }
            return LOKAL_VORBEREITET;
        }
    }

    public enum CaptureMode {
        TABLET_BRIDGE("tablet_bridge"),
        LOKAL_DIREKT("lokal_direkt");

        public final String dbValue;

        CaptureMode(String dbValue) {
            this.dbValue = dbValue;
        }

        public static CaptureMode fromDb(String s) {
            return LOKAL_DIREKT.dbValue.equalsIgnoreCase(s) ? LOKAL_DIREKT : TABLET_BRIDGE;
        }
    }

    public enum ProtocolType {
        HAUPTPRUEFUNG("hauptpruefung"),
        FOLGEPRUEFUNG("folgepruefung"),
        NACHPRUEFUNG("nachpruefung"),
        /**
         * Visuelle Bestandsaufnahme: only visual inspection, no measurements, no testing;
         * not an inspection according to DIN VDE 0105-100 (see {@link VisualSurvey}).
         */
        BESTANDSAUFNAHME("bestandsaufnahme"),
        /**
         * Technische Kaufberatung: like {@link #BESTANDSAUFNAHME} (visual only, no
         * measurements, no testing, no inspection), for a prospective buyer.
         */
        KAUFBERATUNG("kaufberatung");

        public final String dbValue;

        ProtocolType(String dbValue) {
            this.dbValue = dbValue;
        }

        /**
         * @return true for report types without measurements (they are no inspection
         * protocol and must never be used as one)
         */
        public boolean ohneMessungen() {
            return this == BESTANDSAUFNAHME || this == KAUFBERATUNG;
        }

        public static ProtocolType fromDb(String s) {
            for (ProtocolType p : values()) {
                if (p.dbValue.equalsIgnoreCase(s)) {
                    return p;
                }
            }
            return HAUPTPRUEFUNG;
        }
    }

    public static final class RulePackageRecord {

        public String paketUuid;
        public String paketId;
        public String rulesVersion;
        public String katalogVersion;
        public String vorgaengerPaketId;
        public String titel;
        public String sha256;
        public String canonicalJson;
        public String status; // entwurf | freigegeben | archiviert
        public int unverifiedCount;
        public String releasedBy;
        public Instant releasedAt;
        public Instant createdAt;
    }

    public static final class InspectionObject {

        public String objektId;
        public int yabsContactId;
        public String bezeichnung;
        public String standortStrasse;
        public String standortPlz;
        public String standortOrt;
        public String ansprechpartnerName;
        public String ansprechpartnerTelefon;
        public String gebaeudetyp;
        public String netzsystem;
        public Double nennspannungGegenErde;
        public Double nennspannungAussenleiter;
        public Double netzfrequenz;
        public Integer errichtungsjahr;
        public boolean errichtungsjahrGeschaetzt;
        public String errichtungsnorm;
        public String hauptabsicherungArt;
        public Double hauptabsicherungNennstrom;
        public String notizen;
        public Instant createdAt;
        public Instant updatedAt;
    }

    public static final class MeasuringInstrument {

        public String instrumentId;
        public String label;
        public String manufacturer;
        public String model;
        public String serialNumber;
        public LocalDate calibrationValidUntil;
        public Double uncertaintyPercent;
        public boolean isDefault;
        public boolean active = true;
        public Instant updatedAt;

        public boolean isCalibrationExpired(LocalDate refDate) {
            if (calibrationValidUntil == null) {
                return false;
            }
            LocalDate ref = refDate == null ? LocalDate.now() : refDate;
            return calibrationValidUntil.isBefore(ref);
        }
    }

    public static final class TabletRecord {

        public String deviceId;
        public String label;
        public String authMode;
        public String dbLogin;
        public String status; // setup_offen | aktiv | gesperrt
        public Instant setupExpiresAt;
        public Instant activatedAt;
        public Instant revokedAt;
        public Instant lastSeenAt;
        public Instant createdAt;
    }

    public static final class InspectionOrder {

        public String orderId;
        public String objektId;
        public int yabsContactId;
        public Integer yabsItemId;
        public String vorprotokollId;
        public String hauptprotokollId;
        public ProtocolType protokollTyp = ProtocolType.HAUPTPRUEFUNG;
        public int versionNr = 1;
        public String versionGrund;
        public String protokollnummer;
        public String paketUuid;
        public String rechtsrahmenId;
        public OrderStatus status = OrderStatus.LOKAL_VORBEREITET;
        public CaptureMode erfassungsmodus = CaptureMode.TABLET_BRIDGE;
        public String assignedDeviceId;
        public LocalDate pruefbeginn;
        public LocalDate pruefende;
        public String stammdatenSnapshotJson;
        public String rollenJson;
        public String pflichtabfrageJson;
        public String ausschluesseJson;
        public String bewertungJson;
        public Integer empfohleneFristMonate;
        public String fristBegruendung;
        public String gesamtergebnis;
        public boolean gesamtergebnisBestaetigt;
        public String kalibrierungAusnahmeGrund;
        public String pdfArchiveId;
        public String gefahrenhinweisArchiveId;
        public String snapshotArchiveId;
        public String snapshotSha256;
        public Instant bridgePurgedAt;
        public Instant finalizedAt;
        public String finalizedBy;
        public Instant createdAt;
        public Instant updatedAt;
    }

    public static final class PlantNodeRecord {

        public String nodeId;
        public String orderId;
        public String parentNodeId;
        public int sortOrder;
        public String ebene; // objekt | bereich | verteiler | rcd | stromkreis
        public String bezeichnung;
        public String nummer;
        public boolean istRcbo;
        public boolean ausgeschlossen;
        public String ausschlussGrund;
        public boolean zurueckgestellt;
        public String zurueckgestelltNotiz;
        public String datenJson;
        public String vorjahrJson;
        public String bewertungJson;
    }

    public static final class PaPointRecord {

        public String pointId;
        public String orderId;
        public String nodeId;
        public String art; // HPA | ZPA
        public String bezeichnung;
        public Double messwertOhm;
        public String qualifikator; // = | > | <
        public String instrumentId;
        public String status;
        public String notiz;
    }

    public static final class ChecklistAnswerRecord {

        public String answerId;
        public String orderId;
        public String nodeId;
        public String checklisteId;
        public String punktId;
        public String status; // offen | io | mangel | nz | np
        public String begruendung;
        public String bemerkung;
        public Instant updatedAt;
    }

    public static final class DefectRecord {

        public String defectId;
        public String orderId;
        public String nodeId;
        public String checklistePunktId;
        public String vorprotokollDefectId;
        public String altmangelStatus; // neu | behoben | weiterhin_offen
        public String titel;
        public String beschreibung;
        public String ortText;
        public String klasseVorschlagTablet;
        public String klasseFinal;
        public String abweichungBegruendung;
        public boolean erzeugtGefahrenhinweis;
        public String gefahrenhinweisJson;
        public Instant createdAt;
    }

    public static final class AttachmentRecord {

        public String attachmentId;
        public String orderId;
        public String nodeId;
        public String defectId;
        public String checklistePunktId;
        public String kind; // photo | thermography | signature | vorab_pdf
        public String mimeType;
        public String sha256;
        public String archiveId;
        public String metaJson;
        public Instant createdAt;
    }

    public static final class SignatureRecord {

        public String signatureId;
        public String orderId;
        public String rolle; // pruefer | betreiber | gefahrenhinweis_betreiber
        public String signerName;
        public Instant signedAt;
        public String ort;
        public boolean abwesendOderVerweigert;
        public String grund;
        public String contentSha256;
        public String attachmentId;
    }

    public static final class AuditLogEntry {

        public String auditId;
        public long chainSeq;
        public String orderId;
        public String source; // tablet | plugin | bridge_sync | bridge_purge
        public String actor;
        public Instant occurredAt;
        public String entityType;
        public String entityId;
        public String action;
        public String fieldName;
        public String oldValue;
        public String newValue;
        public String reason;
        public String prevHash;
        public String rowHash;
    }

    public static final class OrderRoles {

        public String anlagenbetreiber = "";
        public String prueferName = "";
        public String prueferQualifikation = "";
        public boolean arbeitsverantwortlicherIstPruefer = true;
        public String arbeitsverantwortlicherName = "";
        public boolean anlagenverantwortungUebertragen = true;
        public String anlagenverantwortlicherName = "";
        public String anlagenverantwortlicherQualifikation = "";
        public String vefkName = "";
    }

    public static final class OrderAggregate {

        public InspectionOrder order;
        public InspectionObject object;
        public RulePackageRecord rulePackage;
        public List<PlantNodeRecord> nodes = new ArrayList<PlantNodeRecord>();
        public List<PaPointRecord> paPoints = new ArrayList<PaPointRecord>();
        public List<ChecklistAnswerRecord> checklistAnswers = new ArrayList<ChecklistAnswerRecord>();
        public List<DefectRecord> defects = new ArrayList<DefectRecord>();
        public List<AttachmentRecord> attachments = new ArrayList<AttachmentRecord>();
        public List<SignatureRecord> signatures = new ArrayList<SignatureRecord>();
        public Map<String, MeasuringInstrument> instrumentsById = new LinkedHashMap<String, MeasuringInstrument>();
    }
}
