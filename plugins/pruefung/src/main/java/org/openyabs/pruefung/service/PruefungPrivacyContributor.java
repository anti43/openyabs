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
package org.openyabs.pruefung.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import mpv5.db.objects.Contact;
import mpv5.plugin.api.PrivacyContributor;
import org.openyabs.pruefung.archive.ArchiveService;
import org.openyabs.pruefung.bridge.BridgeAdminClient;
import org.openyabs.pruefung.db.PruefungRepository;
import org.openyabs.pruefung.model.DomainModels.CaptureMode;
import org.openyabs.pruefung.model.DomainModels.InspectionOrder;
import org.openyabs.pruefung.model.DomainModels.OrderStatus;

/**
 * Fail-Closed GDPR {@link PrivacyContributor} for the Prüf-Plugin (Section 3.4).
 * <p>
 * If a contact has any bridge-captured orders whose remote purge has not yet
 * been verified, and the Remote-Bridge is unreachable or still holds unpurged
 * data, permanent deletion is strictly refused (Fail-Closed) until the bridge
 * has been checked and cleaned.
 * <p>
 * Uses only the existing core hook {@link #retentionUntil(Contact)}: while deletion
 * is blocked it reports a retention date of tomorrow, so openYabs keeps (blocks) the
 * contact instead of deleting it and checks again on its next retention run.
 * {@link mpv5.handler.Privacy#deleteFinally(Contact)} re-runs that check right
 * before deleting, so no contact is deleted while bridge data may still exist. The
 * hook never throws: the core ignores exceptions from it, which would fail open.
 */
public final class PruefungPrivacyContributor implements PrivacyContributor {

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT);

    private final PruefungRepository repo;
    private final ArchiveService archiveService;
    private final Supplier<BridgeAdminClient> bridgeSupplier;

    public PruefungPrivacyContributor(PruefungRepository repo, ArchiveService archiveService,
            Supplier<BridgeAdminClient> bridgeSupplier) {
        this.repo = repo;
        this.archiveService = archiveService;
        this.bridgeSupplier = bridgeSupplier;
    }

    @Override
    public Date retentionUntil(Contact contact) {
        if (contact == null || contact.__getIDS() <= 0) {
            return null;
        }
        LocalDate latest;
        String blocked;
        try {
            latest = archiveService.latestRetentionForContact(contact.__getIDS());
            blocked = deletionBlockedReason(contact);
        } catch (RuntimeException e) {
            latest = null;
            blocked = "DSGVO-Löschung gesperrt (Fail-Closed): Prüfdaten konnten nicht geprüft werden (" + e.getMessage() + ").";
        }
        if (blocked != null) {
            mpv5.logging.Log.Debug(PruefungPrivacyContributor.class, blocked);
            LocalDate tomorrow = LocalDate.now().plusDays(1);
            if (latest == null || latest.isBefore(tomorrow)) {
                latest = tomorrow;
            }
        }
        if (latest == null) {
            return null;
        }
        return Date.from(latest.atStartOfDay(ZoneId.systemDefault()).toInstant());
    }

    /**
     * @return why permanent deletion of the contact must be refused (Fail-Closed), or
     * {@code null}; feeds {@link #retentionUntil(Contact)}
     */
    public String deletionBlockedReason(Contact contact) {
        if (contact == null || contact.__getIDS() <= 0) {
            return null;
        }
        try {
            List<String> unverifiedBridgeOrderIds = findUnpurgedBridgeOrderIds(contact.__getIDS());
            if (unverifiedBridgeOrderIds.isEmpty()) {
                return null;
            }
            BridgeAdminClient bridge = bridgeSupplier == null ? null : bridgeSupplier.get();
            if (bridge == null) {
                return "DSGVO-Löschung gesperrt (Fail-Closed): " + unverifiedBridgeOrderIds.size()
                        + " Bridge-Aufträge sind lokal nicht als bereinigt markiert und keine Bridge konfiguriert.";
            }
            try {
                boolean hasRemote = bridge.hasUnpurgedOrders(unverifiedBridgeOrderIds);
                if (hasRemote) {
                    return "DSGVO-Löschung gesperrt (Fail-Closed): Auf der Remote-Bridge liegen noch unbereinigte "
                            + "Auftragsdaten dieses Kontakts. Bitte Bridge zuerst bereinigen.";
                }
                return null;
            } catch (SQLException unreachable) {
                return "DSGVO-Löschung gesperrt (Fail-Closed): Remote-Bridge nicht erreichbar ("
                        + unreachable.getMessage() + ") – unbereinigte Auftragsdaten können nicht ausgeschlossen werden.";
            }
        } catch (SQLException e) {
            return "DSGVO-Löschung gesperrt (Fail-Closed): Lokale Prüfdaten konnten nicht geprüft werden ("
                    + e.getMessage() + ").";
        }
    }

    @Override
    public Map<String, String> exportData(Contact contact) {
        if (contact == null || contact.__getIDS() <= 0) {
            return Map.of();
        }
        try {
            List<InspectionOrder> orders = repo.listOrdersByContact(contact.__getIDS());
            if (orders.isEmpty()) {
                return Map.of();
            }
            List<Map<String, Object>> list = new ArrayList<Map<String, Object>>();
            for (InspectionOrder o : orders) {
                Map<String, Object> m = new LinkedHashMap<String, Object>();
                m.put("orderId", o.orderId);
                m.put("protokollnummer", o.protokollnummer);
                m.put("protokollTyp", o.protokollTyp.dbValue);
                m.put("status", o.status.dbValue);
                m.put("pruefbeginn", o.pruefbeginn != null ? o.pruefbeginn.toString() : null);
                m.put("pruefende", o.pruefende != null ? o.pruefende.toString() : null);
                m.put("gesamtergebnis", o.gesamtergebnis);
                m.put("empfohleneFristMonate", o.empfohleneFristMonate);
                m.put("bridgePurgedAt", o.bridgePurgedAt != null ? o.bridgePurgedAt.toString() : null);
                list.add(m);
            }
            return Map.of("pruef_system_auftraege.json", MAPPER.writeValueAsString(list));
        } catch (Exception e) {
            throw new IllegalStateException("Art. 15/20 Export für Prüf-System fehlgeschlagen: " + e.getMessage(), e);
        }
    }

    @Override
    public void onDeleteFinally(Contact contact) {
        if (contact == null || contact.__getIDS() <= 0) {
            return;
        }
        String blocked = deletionBlockedReason(contact);
        if (blocked != null) {
            throw new IllegalStateException(blocked);
        }
        try {
            archiveService.purgeExpiredByContact(contact.__getIDS(), LocalDate.now());
            repo.deleteContactData(contact.__getIDS());
        } catch (SQLException e) {
            throw new IllegalStateException("Lokale Prüfdaten konnten nicht gelöscht werden: " + e.getMessage(), e);
        }
    }

    private List<String> findUnpurgedBridgeOrderIds(int contactId) throws SQLException {
        List<String> ids = new ArrayList<String>();
        for (InspectionOrder o : repo.listOrdersByContact(contactId)) {
            if (o.erfassungsmodus == CaptureMode.TABLET_BRIDGE
                    && o.status != OrderStatus.BRIDGE_BEREINIGT
                    && o.status != OrderStatus.LOKAL_VORBEREITET) {
                ids.add(o.orderId);
            }
        }
        return ids;
    }
}
