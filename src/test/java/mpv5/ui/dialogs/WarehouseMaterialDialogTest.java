package mpv5.ui.dialogs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class WarehouseMaterialDialogTest {

    @Test
    void readsGermanAndEnglishQuantities() {
        assertEquals(new BigDecimal("1.5"), WarehouseMaterialDialog.parse("1,5"));
        assertEquals(new BigDecimal("1.5"), WarehouseMaterialDialog.parse("1.5"));
        assertEquals(new BigDecimal("1000.5"), WarehouseMaterialDialog.parse("1.000,5"));
        assertEquals(new BigDecimal("1000.5"), WarehouseMaterialDialog.parse("1,000.5"));
        assertEquals(new BigDecimal("12"), WarehouseMaterialDialog.parse(" 12 "));
        assertNull(WarehouseMaterialDialog.parse(""));
        assertNull(WarehouseMaterialDialog.parse("abc"));
    }
}
