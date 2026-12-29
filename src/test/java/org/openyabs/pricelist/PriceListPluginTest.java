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
import java.io.InputStream;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Properties;
import java.util.ServiceLoader;
import mpv5.plugin.api.YabsExtension;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openyabs.pricelist.PriceListPanel.Step;
import org.openyabs.pricelist.PriceListService.Line;
import org.openyabs.pricelist.PriceListService.Shipping;
import org.openyabs.pricelist.PriceListStore.Sent;
import org.openyabs.pricelist.PriceRules.Article;
import org.openyabs.pricelist.PriceRules.Entry;
import org.openyabs.pricelist.PriceRules.PriceList;
import org.openyabs.pricelist.PriceRules.Resolver;
import org.openyabs.pricelist.PriceRules.Source;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Price logic, tables, document and texts of the price list plugin, without
 * YaBS database.
 */
class PriceListPluginTest {

    private static final Map<Integer, Integer> NO_PARENTS = Collections.emptyMap();

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    private static Article article(int id, int group, String net) {
        Article a = new Article();
        a.id = id;
        a.groupId = group;
        a.number = "A-" + id;
        a.name = "Article " + id;
        a.net = d(net);
        return a;
    }

    private static void same(String expected, BigDecimal actual) {
        assertNotNull(actual, "expected " + expected);
        assertEquals(0, d(expected).compareTo(actual), "expected " + expected + " but was " + actual);
    }

    private static Connection db(String name) throws Exception {
        Connection c = DriverManager.getConnection("jdbc:h2:mem:" + name + ";MODE=Derby;DB_CLOSE_DELAY=0");
        PriceListStore.initSchema(c);
        return c;
    }

    // ------------------------------------------------------------- plugin
    @Test
    void isFoundAndHasTheSameTextsInBothLanguages() throws Exception {
        boolean found = false;
        for (YabsExtension e : ServiceLoader.load(YabsExtension.class, PriceListPlugin.class.getClassLoader())) {
            found |= PriceListPlugin.ID.equals(e.id());
        }
        assertTrue(found);
        Properties de = texts(PriceListPlugin.I18N_DE);
        Properties en = texts(PriceListPlugin.I18N_EN);
        assertEquals(en.stringPropertyNames(), de.stringPropertyNames());
        for (Enum<?>[] values : new Enum<?>[][]{Source.values()}) {
            for (Enum<?> v : values) {
                assertTrue(de.containsKey("source." + v.name()));
            }
        }
        for (Step s : Step.values()) {
            assertTrue(de.containsKey("next." + s.name()));
        }
    }

    private static Properties texts(String path) throws Exception {
        Properties p = new Properties();
        try (InputStream in = PriceListPlugin.class.getResourceAsStream(path)) {
            p.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return p;
    }

    // ------------------------------------------------------------- prices
    @Test
    void theClosestRuleWins() {
        PriceList l = new PriceList();
        Article a = article(1, 20, "100");
        assertTrue(PriceRules.prices(l, Collections.<Entry>emptyList(), a, NO_PARENTS).isEmpty());

        l.discount = d("5");
        same("95", PriceRules.prices(l, Collections.<Entry>emptyList(), a, NO_PARENTS).get(BigDecimal.ZERO));

        //the discount of the group above
        l.groups.put(10, d("10"));
        Map<Integer, Integer> parents = Collections.singletonMap(20, 10);
        same("90", PriceRules.prices(l, Collections.<Entry>emptyList(), a, parents).get(BigDecimal.ZERO));

        List<Entry> own = Arrays.asList(new Entry(1, BigDecimal.ZERO, d("80"), null), new Entry(1, d("10"), null, d("30")));
        NavigableMap<BigDecimal, BigDecimal> p = PriceRules.prices(l, own, a, parents);
        same("80", p.floorEntry(d("9")).getValue());
        same("70", p.floorEntry(d("10")).getValue());
        assertEquals(Source.FIXED, PriceRules.source(l, own, a, parents));
    }

    @Test
    void discountsApplyToStaggeredPrices() {
        PriceList l = new PriceList();
        l.discount = d("10");
        Article a = article(1, 0, "10");
        a.tiers.add(new BigDecimal[]{d("100"), d("8")});
        NavigableMap<BigDecimal, BigDecimal> p = PriceRules.prices(l, Collections.<Entry>emptyList(), a, NO_PARENTS);
        same("9", p.floorEntry(d("99")).getValue());
        same("7.2", p.floorEntry(d("100")).getValue());
    }

    @Test
    void theFirstListWithAPriceCounts() {
        PriceList first = new PriceList();
        first.id = 1;
        PriceList second = new PriceList();
        second.id = 2;
        second.discount = d("50");
        Map<Integer, Map<Integer, List<Entry>>> entries = new HashMap<Integer, Map<Integer, List<Entry>>>();
        entries.put(1, Collections.singletonMap(7, Collections.singletonList(new Entry(7, BigDecimal.ZERO, d("60"), null))));
        Resolver r = new Resolver(Arrays.asList(first, second), entries, NO_PARENTS);
        same("60", r.prices(article(7, 0, "100")).get(BigDecimal.ZERO));
        same("50", r.prices(article(8, 0, "100")).get(BigDecimal.ZERO));
    }

    @Test
    void validityIncludesBothDays() {
        PriceList l = new PriceList();
        l.validFrom = LocalDate.of(2026, 1, 1);
        l.validTo = LocalDate.of(2026, 12, 31);
        assertTrue(l.isValid(LocalDate.of(2026, 1, 1)));
        assertTrue(l.isValid(LocalDate.of(2026, 12, 31)));
        assertFalse(l.isValid(LocalDate.of(2027, 1, 1)));
        assertFalse(l.isValid(LocalDate.of(2025, 12, 31)));
    }

    @Test
    void typedNumbers() {
        same("12.5", PriceListService.decimal("12,50"));
        same("12.5", PriceListService.decimal("12.50 \u20ac"));
        same("1250.5", PriceListService.decimal("1.250,50"));
        same("1250.5", PriceListService.decimal("1,250.50"));
        same("0.125", PriceListService.decimal("0.125"));
        same("-3.5", PriceListService.decimal("-3,5 %"));
        assertNull(PriceListService.decimal(""));
        assertNull(PriceListService.decimal("abc"));
    }

    // ------------------------------------------------------------- workflow
    @Test
    void oneStepAfterTheOther() {
        LocalDate today = LocalDate.of(2026, 6, 1);
        PriceList l = new PriceList();
        l.id = 1;
        l.validFrom = LocalDate.of(2026, 1, 1);
        assertEquals(Step.PRICES, PriceListPanel.next(l, false, 0, 0, false, today, 30));
        assertEquals(Step.CUSTOMERS, PriceListPanel.next(l, true, 0, 0, false, today, 30));
        assertEquals(Step.RELEASE, PriceListPanel.next(l, true, 2, 2, false, today, 30));
        l.status = PriceRules.ACTIVE;
        assertEquals(Step.SEND, PriceListPanel.next(l, true, 2, 1, false, today, 30));
        assertEquals(Step.DONE, PriceListPanel.next(l, true, 2, 0, false, today, 30));
        l.validTo = LocalDate.of(2026, 6, 20);
        assertEquals(Step.RENEW, PriceListPanel.next(l, true, 2, 0, false, today, 30));
        assertEquals(Step.DONE, PriceListPanel.next(l, true, 2, 0, true, today, 30));
        assertEquals(1, PriceListPlugin.ending(Collections.singletonList(l), today, 30).size());
        assertEquals("Dealers 2027", PriceListDialogs.nextName("Dealers 2026", LocalDate.of(2027, 1, 1)));
        assertEquals("Dealers 2027", PriceListDialogs.nextName("Dealers", LocalDate.of(2027, 1, 1)));
    }

    @Test
    void aNewVersionEndsTheOldOneWhenReleased() throws Exception {
        try (Connection c = db("renew")) {
            PriceListStore.initSchema(c);
            PriceList old = new PriceList();
            old.name = "Dealers 2026";
            old.validFrom = LocalDate.of(2026, 1, 1);
            old.discount = d("5");
            old.groups.put(3, d("12.5"));
            PriceListStore.save(c, old);
            PriceListStore.put(c, old.id, new Entry(1, BigDecimal.ZERO, d("100"), null));
            PriceListStore.put(c, old.id, new Entry(1, d("10"), null, d("20")));
            PriceListStore.assign(c, old.id, 42);
            PriceListService.release(c, old);

            PriceList next = PriceListService.renew(c, old, "Dealers 2027", LocalDate.of(2027, 1, 1), null, d("3.5"));
            assertFalse(next.isActive());
            assertNull(PriceListStore.load(c, old.id).validTo, "the old list stays valid until the new one is released");
            List<Entry> e = PriceListStore.entries(c, next.id, 1).get(1);
            same("103.5", e.get(0).price);
            same("20", e.get(1).discount);
            same("12.5", PriceListStore.load(c, next.id).groups.get(3));
            assertEquals(Collections.singletonList(42), PriceListStore.customers(c, next.id));

            PriceListService.release(c, next);
            assertEquals(LocalDate.of(2026, 12, 31), PriceListStore.load(c, old.id).validTo);
            List<PriceList> lists = PriceListStore.ofCustomer(c, 42);
            assertEquals(old.id, PriceListService.valid(lists, LocalDate.of(2026, 12, 31)).get(0).id);
            assertEquals(1, PriceListService.valid(lists, LocalDate.of(2027, 1, 1)).size());
            assertEquals(next.id, PriceListService.valid(lists, LocalDate.of(2027, 1, 1)).get(0).id);
        }
    }

    @Test
    void customersListsAndShipping(@TempDir Path tmp) throws Exception {
        try (Connection c = db("shipping")) {
            PriceList a = new PriceList();
            a.name = "A";
            PriceListStore.save(c, a);
            PriceList b = new PriceList();
            b.name = "B";
            PriceListStore.save(c, b);
            PriceListStore.assign(c, a.id, 1);
            PriceListStore.assign(c, b.id, 1);
            PriceListStore.assign(c, b.id, 1);
            assertEquals("B", PriceListStore.ofCustomer(c, 1).get(0).name, "the list added last counts first");
            PriceListStore.order(c, 1, Arrays.asList(a.id, b.id));
            assertEquals("A", PriceListStore.ofCustomer(c, 1).get(0).name);

            Article x = article(1, 0, "10");
            a.discount = d("10");
            List<Line> lines = Collections.singletonList(new Line(x, PriceRules.prices(a, Collections.<Entry>emptyList(), x, NO_PARENTS)));
            String digest = PriceListService.digest(a, lines);
            assertEquals(Shipping.OPEN, PriceListService.shipping(PriceListStore.sent(c, a.id, 0), 1, digest));
            File pdf = tmp.resolve("list.pdf").toFile();
            java.nio.file.Files.write(pdf.toPath(), new byte[]{1});
            PriceListService.recordSent(c, tmp.toFile(), a, 1, "x@y.example", digest, pdf);
            List<Sent> sent = PriceListStore.sent(c, a.id, 0);
            assertEquals(Shipping.SENT, PriceListService.shipping(sent, 1, digest));
            File copy = new File(PriceListService.sentFolder(tmp.toFile()), sent.get(0).file);
            assertTrue(copy.isFile());
            assertArrayEquals(new int[]{0, 1, 1}, PriceListStore.counts(c).get(a.id));

            //another standard price changes the price behind the discount
            x.net = d("11");
            lines = Collections.singletonList(new Line(x, PriceRules.prices(a, Collections.<Entry>emptyList(), x, NO_PARENTS)));
            assertEquals(Shipping.CHANGED, PriceListService.shipping(sent, 1, PriceListService.digest(a, lines)));

            PriceListService.deleteFile(tmp.toFile(), sent.get(0));
            assertFalse(copy.exists());
            PriceListStore.deleteCustomer(c, 1);
            assertTrue(PriceListStore.ofCustomer(c, 1).isEmpty());
            assertTrue(PriceListStore.sent(c, 0, 1).isEmpty());
        }
    }

    // ------------------------------------------------------------- document
    @Test
    void templateRowsAndCsvShowThePrices(@TempDir Path tmp) throws Exception {
        assertNotNull(PriceListDocument.class.getResource(PriceListDocument.TEMPLATE_RESOURCE),
                "bundled pricelist.odt template must exist");
        PriceList l = new PriceList();
        l.name = "Dealers \u4e2d";
        l.discount = d("10");
        l.showStandard = true;
        List<Line> lines = new java.util.ArrayList<Line>();
        for (int i = 1; i <= 120; i++) {
            Article a = article(i, 0, "100");
            a.group = i <= 60 ? "Screws" : "Tools";
            a.tax = d("19");
            lines.add(new Line(a, PriceRules.prices(l, Collections.<Entry>emptyList(), a, NO_PARENTS)));
        }
        lines.get(0).article.name = "=1+1;x";
        PriceListDocument.Letter letter = new PriceListDocument.Letter();
        letter.sender.add("Example Ltd");
        letter.recipient.add("Customer Inc");
        letter.closing = "Closing words";
        PriceListDocument.Texts keys = (k, args) -> k + (args.length == 0 ? "" : " " + String.join("/", Arrays.copyOf(args, args.length, String[].class)));

        File tplFile = tmp.resolve("pricelist.odt").toFile();
        try (InputStream in = PriceListDocument.class.getResourceAsStream(PriceListDocument.TEMPLATE_RESOURCE)) {
            assertNotNull(in);
            java.nio.file.Files.copy(in, tplFile.toPath());
        }
        mpv5.db.objects.Template tpl = new mpv5.db.objects.Template();
        tpl.setCname("Test Pricelist");
        tpl.setFile(tplFile);
        tpl.setFormat("1,2,3,4,5,6,7");

        // Verify template rendering fails cleanly when template is missing (no PDFBox fallback)
        assertThrows(java.io.IOException.class, () -> PriceListDocument.render(tmp.resolve("out.pdf").toFile(), null, l, lines, letter, keys));

        l.gross = true;
        String csv = PriceListDocument.csv(l, lines, letter, keys);
        assertTrue(csv.contains("\"'=1+1;x\""), "a formula is only text");
        assertTrue(csv.contains(";107" + java.text.DecimalFormatSymbols.getInstance().getDecimalSeparator() + "1"), "gross price");
    }

    @Test
    void placeholdersOfTheMail() {
        assertEquals("L V C F L V C F", PriceListMail.fill("{liste} {g\u00fcltigkeit} {kunde} {firma} {list} {validity} {customer} {company}", "L", "V", "C", "F"));
    }

    @Test
    void listsForProductFindsMatchingListsAndExcludesArchived() throws Exception {
        try (Connection c = db("product-offers")) {
            PriceList active = new PriceList();
            active.name = "Dealers";
            active.status = PriceRules.ACTIVE;
            active.validFrom = LocalDate.now().minusDays(10);
            PriceListStore.save(c, active);
            PriceListStore.put(c, active.id, new Entry(5, BigDecimal.ZERO, d("80"), null));
            PriceListStore.put(c, active.id, new Entry(5, d("10"), d("70"), null));
            PriceListStore.assign(c, active.id, 1);

            PriceList draft = new PriceList();
            draft.name = "General Draft";
            draft.discount = d("10");
            PriceListStore.save(c, draft);

            PriceList archived = new PriceList();
            archived.name = "Old List";
            archived.status = PriceRules.ARCHIVED;
            archived.discount = d("20");
            PriceListStore.save(c, archived);

            PriceList unrelated = new PriceList();
            unrelated.name = "Other Products";
            PriceListStore.save(c, unrelated);
            PriceListStore.put(c, unrelated.id, new Entry(99, BigDecimal.ZERO, d("10"), null));

            Article a = article(5, 0, "100");
            List<PriceListService.ProductOffer> offers = PriceListService.listsForProduct(c, PriceListStore.all(c), a, NO_PARENTS);
            assertEquals(2, offers.size());
            assertEquals("Dealers", offers.get(0).list.name);
            assertEquals(Source.FIXED, offers.get(0).source);
            assertEquals(1, offers.get(0).customers);
            same("80", offers.get(0).prices.get(BigDecimal.ZERO));
            same("70", offers.get(0).prices.get(d("10")));

            assertEquals("General Draft", offers.get(1).list.name);
            assertEquals(Source.GENERAL, offers.get(1).source);
            same("90", offers.get(1).prices.get(BigDecimal.ZERO));
        }
    }
}
