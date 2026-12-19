package org.openyabs.gobd;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import mpv5.db.objects.Item;
import org.junit.jupiter.api.Test;

class GobdSmallAmountTest {

    private static Item invoice(String net, String tax) {
        Item i = new Item();
        i.setInttype(Item.TYPE_INVOICE);
        i.setNetvalue(new BigDecimal(net));
        i.setTaxvalue(new BigDecimal(tax));
        return i;
    }

    @Test
    void kleinbetragsrechnungNeedsNoAddress() {
        assertTrue(Gobd.isSmallAmountInvoice(invoice("210.08", "39.92")), "250.00 gross: Kleinbetragsrechnung");
        assertTrue(Gobd.isSmallAmountInvoice(invoice("-100", "-19")), "a small credit note");
        assertFalse(Gobd.isSmallAmountInvoice(invoice("210.09", "39.92")), "250.01 gross: address required");
        assertFalse(Gobd.isSmallAmountInvoice(invoice("252.10", "47.90")), "300 gross");
    }
}
