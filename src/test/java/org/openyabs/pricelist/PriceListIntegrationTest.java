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
package org.openyabs.pricelist;

import java.io.File;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.LocalDate;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import mpv5.db.common.ConnectionTypeHandler;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseConnection;
import mpv5.db.common.DatabaseInstallation;
import mpv5.db.common.DatabaseObject;
import mpv5.db.common.QueryHandler;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Item;
import mpv5.db.objects.Product;
import mpv5.db.objects.SubItem;
import mpv5.db.objects.User;
import mpv5.globals.Constants;
import mpv5.globals.LocalSettings;
import mpv5.handler.CustomerPrices;
import mpv5.plugin.ExtensionManager;
import mpv5.utils.models.MPTableModel;
import mpv5.utils.numberformat.FormatNumber;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openyabs.pricelist.PriceRules.Entry;
import org.openyabs.pricelist.PriceRules.PriceList;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The plugin in a real YaBS database: the prices of a customer in the
 * positions of a document
 */
class PriceListIntegrationTest {

    @TempDir
    static Path tmp;

    private static ExtensionManager.Installed installed;

    @BeforeAll
    static void start() throws Exception {
        File dir = tmp.toFile();
        mpv5.Main.MPPATH = dir.getPath();
        mpv5.Main.SETTINGS_FILE = new File(dir, "settings.yabs").getPath();
        Path tmpdir = tmp.resolve("systemp");
        Files.createDirectories(tmpdir);
        System.setProperty("java.io.tmpdir", tmpdir.toString());
        String location = tmp.resolve("h2").toString();
        LocalSettings.setProperty(LocalSettings.DBPATH, location);
        LocalSettings.setProperty(LocalSettings.DBDRIVER, ConnectionTypeHandler.H2_DRIVER);
        LocalSettings.setProperty(LocalSettings.DBNAME, "yabs");
        LocalSettings.setProperty(LocalSettings.DBUSER, "");
        LocalSettings.setProperty(LocalSettings.DBPASSWORD, "");
        LocalSettings.setProperty(LocalSettings.CACHE_DIR, new File(dir, "cache").getPath());
        LocalSettings.save(0);
        DatabaseConnection conn = new DatabaseConnection();
        assertTrue(conn.connect(ConnectionTypeHandler.H2_DRIVER, "", "", location, "yabs", "", true));
        assertTrue(conn.runQueries(new DatabaseInstallation().getStructure()));
        assertTrue(conn.runQueries(new DatabaseInstallation().getInitialData()));
        QueryHandler.instanceOf();
        User admin = (User) DatabaseObject.getObject(Context.getUser(), "admin");
        User._setUser(admin);
        mpv5.handler.FirstStartSetup.prepare(admin, true, null);

        ExtensionManager m = ExtensionManager.instance();
        installed = m.register(new PriceListPlugin());
        assertTrue(mpv5.ui.dialogs.Popup.silently(() -> m.start(installed)), String.valueOf(installed.getError()));
    }

    @AfterAll
    static void stop() {
        ExtensionManager.instance().stop(installed);
        assertFalse(ExtensionManager.instance().hasPriceProviders());
    }

    private static Product product(String number, String price) {
        Product p = new Product();
        p.setInttype(Product.TYPE_PRODUCT);
        p.setCnumber(number);
        p.setCname(number);
        p.setDescription(number);
        p.setMeasure("Stk");
        p.setExternalnetvalue(new BigDecimal(price));
        assertTrue(p.save(true));
        return p;
    }

    private static Contact contact(String name) {
        Contact c = new Contact();
        c.setCname(name);
        c.setisCustomer(true);
        assertTrue(c.save(true));
        return c;
    }

    private static void price(String expected, MPTableModel model) {
        assertEquals(0, new BigDecimal(expected).compareTo(FormatNumber.getBigDecimal(model.getValueAt(0, 5))),
                expected + " but was " + model.getValueAt(0, 5));
    }

    @Test
    void theCustomerGetsTheOwnPrices() throws Exception {
        Product p = product("PL-1", "100");
        Contact own = contact("With list");
        Contact other = contact("Without list");
        Connection c = PriceListStore.connection();
        PriceList l = new PriceList();
        l.name = "Own";
        PriceListStore.save(c, l);
        PriceListStore.put(c, l.id, new Entry(p.__getIDS(), BigDecimal.ZERO, new BigDecimal("90"), null));
        PriceListStore.put(c, l.id, new Entry(p.__getIDS(), BigDecimal.TEN, new BigDecimal("80"), null));
        PriceListStore.assign(c, l.id, own.__getIDS());

        BigDecimal one = BigDecimal.ONE;
        assertEquals(0, new BigDecimal("100").compareTo(CustomerPrices.priceFor(p, own.__getIDS(), one, null)), "a draft does not count");
        PriceListService.release(c, l);
        assertEquals(0, new BigDecimal("90").compareTo(CustomerPrices.priceFor(p, own.__getIDS(), one, null)));
        assertEquals(0, new BigDecimal("100").compareTo(CustomerPrices.priceFor(p, other.__getIDS(), one, null)));
        assertEquals(0, new BigDecimal("100").compareTo(CustomerPrices.priceFor(p, own.__getIDS(), one,
                PriceListService.date(LocalDate.now().minusDays(1)))), "not yet valid");

        //the positions of a document
        SubItem s = new SubItem(p);
        s.setQuantityvalue(one);
        MPTableModel model = SubItem.toModel(new SubItem[]{s});
        CustomerPrices.Buyer buyer = new CustomerPrices.Buyer(null);
        CustomerPrices.followQuantity(model, buyer);
        price("100", model);
        assertEquals(1, CustomerPrices.changeBuyer(model, buyer, own.__getIDS()));
        price("90", model);
        model.setValueAt(BigDecimal.TEN, 0, 2);
        price("80", model);
        assertEquals(1, CustomerPrices.changeBuyer(model, buyer, other.__getIDS()));
        price("100", model);
        model.setValueAt(new BigDecimal("77"), 0, 5);
        assertEquals(0, CustomerPrices.changeBuyer(model, buyer, own.__getIDS()), "a typed price stays");
        price("77", model);
    }

    @Test
    void pricesOfFormerInvoices() throws Exception {
        Product p = product("PL-2", "50");
        Contact customer = contact("Former customer");
        Item invoice = (Item) DatabaseObject.getObject(mpv5.handler.ItemService.contextOf(Constants.TYPE_INVOICE));
        invoice.setInttype(Constants.TYPE_INVOICE);
        invoice.setContactsids(customer.__getIDS());
        invoice.setCname("PL-TEST-1");
        invoice.setCnumber("PL-TEST-1");
        invoice.setDateadded(new Date());
        invoice.setDatetodo(new Date());
        invoice.setDateend(new Date());
        invoice.setAccountsids(1);
        assertTrue(invoice.save(true));
        SubItem s = new SubItem(p);
        s.setItemsids(invoice.__getIDS());
        s.setQuantityvalue(BigDecimal.ONE);
        s.setExternalvalue(new BigDecimal("40"));
        s.setDiscount(new BigDecimal("10"));
        SubItem.calculate(s);
        assertTrue(s.save(true));

        Connection c = PriceListStore.connection();
        PriceList l = new PriceList();
        l.name = "Former";
        PriceListStore.save(c, l);
        PriceListStore.assign(c, l.id, customer.__getIDS());
        PriceListService.Catalog catalog = PriceListService.catalog();
        assertEquals(1, PriceListService.addLastPrices(c, l, customer.__getIDS(), catalog));
        assertEquals(0, new BigDecimal("36").compareTo(PriceListStore.entries(c, l.id, p.__getIDS()).get(p.__getIDS()).get(0).price));
        assertEquals(0, PriceListService.addLastPrices(c, l, customer.__getIDS(), catalog), "existing prices stay");

        assertTrue(PriceListService.check(invoice).isEmpty());
        PriceListService.release(c, l);
        assertTrue(PriceListService.check(invoice).isEmpty(), "40 with 10 % discount is 36");
        PriceListStore.put(c, l.id, new Entry(p.__getIDS(), BigDecimal.ZERO, new BigDecimal("35"), null));
        List<PriceListService.Deviation> d = PriceListService.check(invoice);
        assertEquals(1, d.size());
        assertEquals(0, new BigDecimal("36").compareTo(d.get(0).actual));

        List<PriceListService.Line> lines = PriceListService.lines(c, l, customer.__getIDS(), catalog);
        assertEquals(1, lines.size());
        PriceListStore.deleteCustomer(c, customer.__getIDS());
        assertEquals(Collections.emptyList(), PriceListStore.customers(c, l.id));
    }

    @Test
    void rendersPdfFromBundledOdtTemplate() throws Exception {
        Product p = product("PL-PDF", "120");
        p.setCname("Akku-Bohrschrauber 18V");
        assertTrue(p.save(true));
        Contact customer = contact("PDF Customer");

        Connection c = PriceListStore.connection();
        PriceList l = new PriceList();
        l.name = "PDF Test";
        l.discount = new BigDecimal("10");
        l.showStandard = true;
        PriceListStore.save(c, l);
        PriceListStore.assign(c, l.id, customer.__getIDS());
        PriceListService.release(c, l);

        mpv5.db.objects.Template tpl = PriceListDocument.resolveTemplate();
        assertNotNull(tpl, "default ODT template should be auto-imported");
        PriceListService.Catalog catalog = PriceListService.catalog();
        List<PriceListService.Line> lines = PriceListService.lines(c, l, customer.__getIDS(), catalog);
        assertFalse(lines.isEmpty());
        PriceListDocument.Letter letter = PriceListDocument.letter(customer, "Closing line", null);
        PriceListDocument.Texts texts = (k, args) -> k;

        File pdf = tmp.resolve("pricelist-test.pdf").toFile();
        PriceListDocument.render(pdf, tpl, l, lines, letter, texts);
        assertTrue(pdf.isFile() && pdf.length() > 0, "rendered PDF must exist and be non-empty");
        try (org.apache.pdfbox.pdmodel.PDDocument doc = org.apache.pdfbox.Loader.loadPDF(pdf)) {
            assertTrue(doc.getNumberOfPages() >= 1);
            String text = new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
            assertTrue(text.contains("Akku-Bohrschrauber 18V"), "PDF should contain product name, was: " + text);
        }
    }
}
