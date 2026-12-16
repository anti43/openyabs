package mpv5.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import mpv5.handler.SalesStatistics.Row;
import mpv5.handler.SalesStatistics.Status;
import org.junit.jupiter.api.Test;

/**
 * The audit of sales against stock movements
 */
class SalesStatisticsTest {

    private static Row row(String sold, String outInvoices, String stock) {
        Row r = new Row();
        r.tracked = true;
        r.sold = new BigDecimal(sold);
        r.soldComparable = new BigDecimal(sold);
        r.outSales = new BigDecimal(outInvoices);
        r.stock = new BigDecimal(stock);
        return r;
    }

    @Test
    void soldAndBookedOutMatch() {
        Row r = row("5", "5.0", "10");
        assertEquals(0, r.difference().signum());
        assertEquals(Status.OK, r.status());
    }

    @Test
    void soldButNotBookedOut() {
        Row r = row("5", "2", "10");
        assertEquals(new BigDecimal("3"), r.difference());
        assertEquals(Status.MISMATCH, r.status());
    }

    @Test
    void negativeStockFirst() {
        assertEquals(Status.NEGATIVE, row("5", "2", "-1").status());
    }

    @Test
    void otherDocumentsAndCorrections() {
        Row r = row("5", "5", "10");
        r.outOther = new BigDecimal("2");
        assertEquals(Status.OTHER_DOCUMENTS, r.status());
        r.outOther = BigDecimal.ZERO;
        r.corrections = new BigDecimal("-1");
        assertEquals(Status.CORRECTED, r.status());
    }

    @Test
    void untrackedIsNoMismatch() {
        Row r = row("5", "0", "0");
        r.tracked = false;
        assertEquals(Status.UNTRACKED, r.status());
    }

    @Test
    void salesBeforeTheFirstMovementAreNotCompared() {
        Row r = row("5", "0", "10");
        r.soldComparable = BigDecimal.ZERO;
        assertEquals(Status.OK, r.status());
    }
}
