package mpv5.db;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.Map;
import mpv5.db.common.DatabaseConnection;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Address;
import mpv5.db.objects.Contact;
import mpv5.handler.TemplateHandler;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The address field of the demo templates: all lines from
 * contact.invoiceaddress.* (company, title, fullname, street, zip, city), the
 * delivery note from contact.deliveryaddress.*. Without an additional address
 * both fall back to the main data of the contact; an additional address of the
 * type "both" is used for invoice and delivery.
 */
class ContactAddressResolutionTest {

    @TempDir
    Path tmp;

    @BeforeEach
    void setUp() throws Exception {
        EInvoiceRoundTripTest.newInstallation(tmp);
    }

    @AfterEach
    void tearDown() {
        DatabaseConnection.shutdown();
        DatabaseObject.clearCache();
        TemplateHandler.clearCache();
    }

    private static Contact contact(String company, String title, String prename, String name) {
        Contact c = new Contact();
        c.setCompany(company);
        c.setisCompany(!company.isEmpty());
        c.setTitle(title);
        c.setPrename(prename);
        c.setCname(name);
        c.setStreet("Hauptstraße 1");
        c.setZip("10115");
        c.setCity("Berlin");
        c.setisCustomer(true);
        assertTrue(c.save());
        return c;
    }

    private static void address(Contact c, int type, String company, String title, String prename, String name, String street, String zip, String city) {
        Address a = new Address();
        a.setContactsids(c.__getIDS());
        a.setInttype(type);
        a.setCompany(company);
        a.setTitle(title);
        a.setPrename(prename);
        a.setCname(name);
        a.setStreet(street);
        a.setZip(zip);
        a.setCity(city);
        assertTrue(a.save());
    }

    private static void assertAddress(Map<String, Object> f, String prefix, String company, String title, String fullname, String street, String zip, String city) {
        assertEquals(company, String.valueOf(f.get(prefix + ".company")), prefix + ".company");
        assertEquals(title, String.valueOf(f.get(prefix + ".title")), prefix + ".title");
        assertEquals(fullname, String.valueOf(f.get(prefix + ".fullname")), prefix + ".fullname");
        assertEquals(street, String.valueOf(f.get(prefix + ".street")), prefix + ".street");
        assertEquals(zip, String.valueOf(f.get(prefix + ".zip")), prefix + ".zip");
        assertEquals(city, String.valueOf(f.get(prefix + ".city")), prefix + ".city");
    }

    @Test
    void withoutAdditionalAddressBothAreTheMainData() {
        Contact c = contact("Musterfirma GmbH", "Herr", "Max", "Mustermann");
        Map<String, Object> f = c.getFormFields("contact");
        assertAddress(f, "contact.invoiceaddress", "Musterfirma GmbH", "Herr", "Max Mustermann", "Hauptstraße 1", "10115", "Berlin");
        assertAddress(f, "contact.deliveryaddress", "Musterfirma GmbH", "Herr", "Max Mustermann", "Hauptstraße 1", "10115", "Berlin");
    }

    @Test
    void privatePersonHasNoCompany() {
        Contact c = contact("", "Frau", "Erika", "Musterfrau");
        Map<String, Object> f = c.getFormFields("contact");
        assertAddress(f, "contact.invoiceaddress", "", "Frau", "Erika Musterfrau", "Hauptstraße 1", "10115", "Berlin");
    }

    @Test
    void companyWithoutPersonInTheNameField() {
        Contact c = contact("", "", "", "Sportverein Musterheim e.V.");
        Map<String, Object> f = c.getFormFields("contact");
        assertAddress(f, "contact.invoiceaddress", "", "", "Sportverein Musterheim e.V.", "Hauptstraße 1", "10115", "Berlin");
    }

    @Test
    void separateInvoiceAndDeliveryAddress() {
        Contact c = contact("Musterfirma GmbH", "Herr", "Max", "Mustermann");
        address(c, Address.TYPE_INVOICE, "Musterfirma Holding AG", "Frau", "Anna", "Buchhaltung", "Rechnungsweg 2", "20095", "Hamburg");
        address(c, Address.TYPE_DELIVERY, "Musterfirma Lager", "", "", "Warenannahme", "Lagerstraße 3", "80331", "München");
        Map<String, Object> f = c.getFormFields("contact");
        //name and company from the same address as street and city, not from the main data
        assertAddress(f, "contact.invoiceaddress", "Musterfirma Holding AG", "Frau", "Anna Buchhaltung", "Rechnungsweg 2", "20095", "Hamburg");
        assertAddress(f, "contact.deliveryaddress", "Musterfirma Lager", "", "Warenannahme", "Lagerstraße 3", "80331", "München");
    }

    @Test
    void addressOfTypeBothIsUsedForInvoiceAndDelivery() {
        Contact c = contact("Musterfirma GmbH", "Herr", "Max", "Mustermann");
        address(c, Address.TYPE_ALL, "Musterfirma Filiale", "", "", "Empfang", "Filialweg 4", "50667", "Köln");
        Map<String, Object> f = c.getFormFields("contact");
        assertAddress(f, "contact.invoiceaddress", "Musterfirma Filiale", "", "Empfang", "Filialweg 4", "50667", "Köln");
        assertAddress(f, "contact.deliveryaddress", "Musterfirma Filiale", "", "Empfang", "Filialweg 4", "50667", "Köln");
    }

    @Test
    void onlyADeliveryAddressLeavesTheInvoiceAtTheMainData() {
        Contact c = contact("Musterfirma GmbH", "Herr", "Max", "Mustermann");
        address(c, Address.TYPE_DELIVERY, "Musterfirma Lager", "", "", "Warenannahme", "Lagerstraße 3", "80331", "München");
        Map<String, Object> f = c.getFormFields("contact");
        assertAddress(f, "contact.invoiceaddress", "Musterfirma GmbH", "Herr", "Max Mustermann", "Hauptstraße 1", "10115", "Berlin");
        assertAddress(f, "contact.deliveryaddress", "Musterfirma Lager", "", "Warenannahme", "Lagerstraße 3", "80331", "München");
    }
}
