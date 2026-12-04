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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.UUID;
import org.openyabs.pruefung.db.migration.JdbcMigrationService;
import org.junit.jupiter.api.Test;
import org.openyabs.pruefung.db.PruefungMigrations;
import org.openyabs.pruefung.db.PruefungRepository;
import org.openyabs.pruefung.importer.MeasurementImporter;
import org.openyabs.pruefung.importer.MeasurementImporter.ImportedMeasurement;
import org.openyabs.pruefung.importer.VendorCsvImporters;
import org.openyabs.pruefung.model.DomainModels.CaptureMode;
import org.openyabs.pruefung.model.DomainModels.InspectionObject;
import org.openyabs.pruefung.model.DomainModels.InspectionOrder;
import org.openyabs.pruefung.model.DomainModels.OrderStatus;
import org.openyabs.pruefung.model.DomainModels.PlantNodeRecord;
import org.openyabs.pruefung.util.UuidV7;

class MeasurementImporterTest {

    @Test
    void parsesBenningGossenMetrawattAndFlukeCsvWithQualifiersAndGermanDecimals() {
        String benningCsv = """
                Stromkreis;Bezeichnung;R_LO [Ohm];R_ISO [MOhm];U_ISO [V];Z_S [Ohm];I_K [A];t_A [ms]
                F1;Steckdosen Büro;< 0,05;> 500;500;0,42;540;24,5
                F2;Licht Flur;0,12;> 999;250;0,88;260;n.p.
                """;
        MeasurementImporter benning = VendorCsvImporters.detect(benningCsv);
        assertNotNull(benning);
        assertTrue(benning.vendorName().contains("Benning"));
        List<ImportedMeasurement> bRows = benning.parseCsv(benningCsv);
        assertEquals(2, bRows.size());
        assertEquals("F1", bRows.get(0).circuitNumber);
        assertEquals(0.05, bRows.get(0).rLoOhm, 1e-6);
        assertEquals("<", bRows.get(0).rLoQualifier);
        assertEquals(500.0, bRows.get(0).rIsoMOhm, 1e-6);
        assertEquals(">", bRows.get(0).rIsoQualifier);
        assertEquals(0.42, bRows.get(0).zSOhm, 1e-6);
        assertEquals(24.5, bRows.get(0).rcdTaMs, 1e-6);

        String gmcCsv = """
                ID-Nr;Bezeichnung;RLO;RISO;ZL-PE;IK;tA
                F10;PROFITEST Kreis;180 mOhm;> 200 MOhm;0,51 Ohm;0,45 kA;19 ms
                """;
        MeasurementImporter gmc = VendorCsvImporters.detect(gmcCsv);
        assertNotNull(gmc);
        assertTrue(gmc.vendorName().contains("Gossen Metrawatt"));
        List<ImportedMeasurement> gRows = gmc.parseCsv(gmcCsv);
        assertEquals(1, gRows.size());
        assertEquals(0.18, gRows.get(0).rLoOhm, 1e-6);
        assertEquals(450.0, gRows.get(0).iKA, 1e-6);

        String flukeCsv = """
                Circuit,Description,Continuity,Insulation,Loop,RCD Time
                F20,Fluke Circuit,<0.02,>500,0.63,21.0
                """;
        MeasurementImporter fluke = VendorCsvImporters.detect(flukeCsv);
        assertNotNull(fluke);
        assertTrue(fluke.vendorName().contains("Fluke"));
        List<ImportedMeasurement> fRows = fluke.parseCsv(flukeCsv);
        assertEquals(1, fRows.size());
        assertEquals("F20", fRows.get(0).circuitNumber);
        assertEquals(">", fRows.get(0).rIsoQualifier);
        assertEquals(0.63, fRows.get(0).zSOhm, 1e-6);
    }

    @Test
    void appliesImportedMeasurementsToOrderWithAuditLog() throws Exception {
        String db = "imp_" + UUID.randomUUID().toString().replace("-", "");
        try (Connection c = DriverManager.getConnection("jdbc:h2:mem:" + db + ";DB_CLOSE_DELAY=-1", "sa", "")) {
            new JdbcMigrationService(PruefungPlugin.ID, () -> c).migrate(PruefungMigrations.all());
            PruefungRepository repo = new PruefungRepository(() -> c);

            InspectionObject obj = new InspectionObject();
            obj.yabsContactId = 1;
            obj.bezeichnung = "Testobjekt";
            repo.saveObject(obj);

            InspectionOrder ord = new InspectionOrder();
            ord.orderId = UuidV7.nextId();
            ord.objektId = obj.objektId;
            ord.yabsContactId = 1;
            ord.paketUuid = "p1";
            ord.rechtsrahmenId = "rr1";
            ord.status = OrderStatus.IN_BEARBEITUNG;
            ord.erfassungsmodus = CaptureMode.LOKAL_DIREKT;
            repo.saveOrder(ord);

            PlantNodeRecord sk = new PlantNodeRecord();
            sk.orderId = ord.orderId;
            sk.ebene = "stromkreis";
            sk.nummer = "F1";
            sk.bezeichnung = "Steckdosen";
            sk.datenJson = "{}";
            repo.saveNode(sk);

            String csv = "Stromkreis;Bezeichnung;R_ISO;Z_S\nF1;Steckdosen;> 500;0,39\n";
            MeasurementImporter imp = VendorCsvImporters.detect(csv);
            int count = VendorCsvImporters.applyToOrder(repo, ord.orderId, imp.parseCsv(csv), imp.vendorName(), "Max Prüfer");
            assertEquals(1, count);
            assertTrue(repo.verifyAuditChain());
            String updatedJson = repo.loadAggregate(ord.orderId).nodes.get(0).datenJson;
            assertTrue(updatedJson.contains("500") && updatedJson.contains("0.39"));
        }
    }
}
