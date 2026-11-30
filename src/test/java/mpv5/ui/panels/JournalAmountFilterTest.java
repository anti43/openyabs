package mpv5.ui.panels;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import javax.swing.JTable;
import javax.swing.RowFilter;
import javax.swing.table.TableModel;
import javax.swing.table.TableRowSorter;
import mpv5.handler.JournalCalc.Entry;
import mpv5.ui.panels.JournalPanel.AmountFilter;
import mpv5.utils.models.MPTableModel;
import org.junit.jupiter.api.Test;

class JournalAmountFilterTest {

    @Test
    void plainNumberMatchesGreaterThanOrEqual() {
        AmountFilter f1 = AmountFilter.parse("1", Locale.GERMANY);
        assertNotNull(f1);
        assertTrue(f1.matches(new BigDecimal("1.00")));
        assertTrue(f1.matches(new BigDecimal("10.00")));
        assertTrue(f1.matches(new BigDecimal("119.50")));
        assertFalse(f1.matches(new BigDecimal("0.99")));
        assertFalse(f1.matches(new BigDecimal("-50.00")));

        AmountFilter f100 = AmountFilter.parse("100", Locale.GERMANY);
        assertNotNull(f100);
        assertFalse(f100.matches(new BigDecimal("99.99")));
        assertTrue(f100.matches(new BigDecimal("100.00")));
        assertTrue(f100.matches(new BigDecimal("119.50")));
        assertTrue(f100.matches(new BigDecimal("2500.00")));

        AmountFilter fDe = AmountFilter.parse("119,50", Locale.GERMANY);
        assertNotNull(fDe);
        assertFalse(fDe.matches(new BigDecimal("119.49")));
        assertTrue(fDe.matches(new BigDecimal("119.50")));
        assertTrue(fDe.matches(new BigDecimal("500.00")));
    }

    @Test
    void exactAmountsDeAndEn() {
        AmountFilter fDe = AmountFilter.parse("=119,50", Locale.GERMANY);
        assertNotNull(fDe);
        assertTrue(fDe.matches(new BigDecimal("119.50")));
        assertTrue(fDe.matches(new BigDecimal("119.5")));
        assertTrue(fDe.matches(new BigDecimal("119.504")));
        assertFalse(fDe.matches(new BigDecimal("119.51")));
        assertFalse(fDe.matches(new BigDecimal("-119.50")));

        AmountFilter fEn = AmountFilter.parse("= 119.50", Locale.GERMANY);
        assertNotNull(fEn);
        assertTrue(fEn.matches(new BigDecimal("119.50")));
        assertFalse(fEn.matches(new BigDecimal("120.00")));
    }

    @Test
    void groupingSeparatorsAndCurrencySymbols() {
        AmountFilter fDe = AmountFilter.parse("=1.234,50 \u20ac", Locale.GERMANY);
        assertNotNull(fDe);
        assertTrue(fDe.matches(new BigDecimal("1234.50")));
        assertFalse(fDe.matches(new BigDecimal("1234.51")));

        AmountFilter fEn = AmountFilter.parse("=$1,234.50", Locale.US);
        assertNotNull(fEn);
        assertTrue(fEn.matches(new BigDecimal("1234.50")));

        AmountFilter fDeThousands = AmountFilter.parse("1.000", Locale.GERMANY);
        assertNotNull(fDeThousands);
        assertTrue(fDeThousands.matches(new BigDecimal("1000.00")));
        assertTrue(fDeThousands.matches(new BigDecimal("1500.00")));
        assertFalse(fDeThousands.matches(new BigDecimal("999.99")));

        AmountFilter fEnThousands = AmountFilter.parse("1,000", Locale.US);
        assertNotNull(fEnThousands);
        assertTrue(fEnThousands.matches(new BigDecimal("1000.00")));
        assertFalse(fEnThousands.matches(new BigDecimal("999.99")));

        AmountFilter fNbsp = AmountFilter.parse("=1.234,50\u00a0EUR", Locale.GERMANY);
        assertNotNull(fNbsp);
        assertTrue(fNbsp.matches(new BigDecimal("1234.50")));
    }

    @Test
    void negativeExactAndNegativeRanges() {
        AmountFilter neg = AmountFilter.parse("=-119,50", Locale.GERMANY);
        assertNotNull(neg);
        assertTrue(neg.matches(new BigDecimal("-119.50")));
        assertFalse(neg.matches(new BigDecimal("119.50")));

        AmountFilter negRange = AmountFilter.parse("-200 - -100", Locale.GERMANY);
        assertNotNull(negRange);
        assertTrue(negRange.matches(new BigDecimal("-150.00")));
        assertTrue(negRange.matches(new BigDecimal("-200.00")));
        assertTrue(negRange.matches(new BigDecimal("-100.00")));
        assertFalse(negRange.matches(new BigDecimal("-99.99")));

        AmountFilter crossZero = AmountFilter.parse("-50..50", Locale.GERMANY);
        assertNotNull(crossZero);
        assertTrue(crossZero.matches(BigDecimal.ZERO));
        assertTrue(crossZero.matches(new BigDecimal("-50.00")));
        assertTrue(crossZero.matches(new BigDecimal("50.00")));
        assertFalse(crossZero.matches(new BigDecimal("50.01")));
    }

    @Test
    void rangesAndComparisons() {
        AmountFilter hyphen = AmountFilter.parse("100-200", Locale.GERMANY);
        assertNotNull(hyphen);
        assertTrue(hyphen.matches(new BigDecimal("100.00")));
        assertTrue(hyphen.matches(new BigDecimal("150.25")));
        assertTrue(hyphen.matches(new BigDecimal("200.00")));
        assertFalse(hyphen.matches(new BigDecimal("99.99")));
        assertFalse(hyphen.matches(new BigDecimal("200.01")));

        AmountFilter enDash = AmountFilter.parse("100,50 \u2013 200,50", Locale.GERMANY);
        assertNotNull(enDash);
        assertTrue(enDash.matches(new BigDecimal("100.50")));
        assertTrue(enDash.matches(new BigDecimal("200.50")));
        assertFalse(enDash.matches(new BigDecimal("100.49")));

        AmountFilter openMin = AmountFilter.parse("100..", Locale.GERMANY);
        assertNotNull(openMin);
        assertTrue(openMin.matches(new BigDecimal("100.00")));
        assertTrue(openMin.matches(new BigDecimal("99999.00")));
        assertFalse(openMin.matches(new BigDecimal("99.99")));

        AmountFilter openMax = AmountFilter.parse("..200", Locale.GERMANY);
        assertNotNull(openMax);
        assertTrue(openMax.matches(new BigDecimal("200.00")));
        assertTrue(openMax.matches(new BigDecimal("-50.00")));
        assertFalse(openMax.matches(new BigDecimal("200.01")));

        AmountFilter gte = AmountFilter.parse(">= 500", Locale.GERMANY);
        assertNotNull(gte);
        assertTrue(gte.matches(new BigDecimal("500.00")));
        assertFalse(gte.matches(new BigDecimal("499.99")));

        AmountFilter gt = AmountFilter.parse("> 500", Locale.GERMANY);
        assertNotNull(gt);
        assertFalse(gt.matches(new BigDecimal("500.00")));
        assertTrue(gt.matches(new BigDecimal("500.01")));

        AmountFilter lte = AmountFilter.parse("<= 50,50", Locale.GERMANY);
        assertNotNull(lte);
        assertTrue(lte.matches(new BigDecimal("50.50")));
        assertFalse(lte.matches(new BigDecimal("50.51")));

        AmountFilter lt = AmountFilter.parse("< 50,50", Locale.GERMANY);
        assertNotNull(lt);
        assertFalse(lt.matches(new BigDecimal("50.50")));
        assertTrue(lt.matches(new BigDecimal("50.49")));
    }

    @Test
    void matchesEntryGrossAndRejectsInvalidInputs() {
        Entry e = new Entry();
        e.net = new BigDecimal("100.00");
        e.tax = new BigDecimal("19.00");
        e.gross = new BigDecimal("119.00");

        AmountFilter grossFilter = AmountFilter.parse("=119", Locale.GERMANY);
        assertNotNull(grossFilter);
        assertTrue(grossFilter.matches(e));

        AmountFilter minFilter = AmountFilter.parse("100", Locale.GERMANY);
        assertNotNull(minFilter);
        assertTrue(minFilter.matches(e));

        AmountFilter aboveGross = AmountFilter.parse("120", Locale.GERMANY);
        assertNotNull(aboveGross);
        assertFalse(aboveGross.matches(e));

        assertFalse(grossFilter.matches((Entry) null));
        assertNull(AmountFilter.parse("", Locale.GERMANY));
        assertNull(AmountFilter.parse("   ", Locale.GERMANY));
        assertNull(AmountFilter.parse("abc", Locale.GERMANY));
        assertNull(AmountFilter.parse("100-", Locale.GERMANY));
        assertNull(AmountFilter.parse("..", Locale.GERMANY));
        assertNull(AmountFilter.parse(">=", Locale.GERMANY));
        assertNull(AmountFilter.parse("100,", Locale.GERMANY));
    }

    @Test
    void rowFilterWorksWithMpTableModelAndRowSorter() {
        Entry e1 = new Entry();
        e1.number = "RE-1";
        e1.gross = new BigDecimal("59.50");
        Entry e2 = new Entry();
        e2.number = "RE-2";
        e2.gross = new BigDecimal("119.00");
        Entry e3 = new Entry();
        e3.number = "RE-3";
        e3.gross = new BigDecimal("595.00");
        List<Entry> entries = Arrays.asList(e1, e2, e3);

        JTable table = new JTable();
        table.setAutoCreateRowSorter(true);
        table.setModel(new MPTableModel(
                new Object[][]{{"RE-1", "59,50"}, {"RE-2", "119,00"}, {"RE-3", "595,00"}},
                new String[]{"Number", "Gross"},
                new Class[]{String.class, String.class}));

        @SuppressWarnings("unchecked")
        TableRowSorter<TableModel> sorter = (TableRowSorter<TableModel>) table.getRowSorter();
        AmountFilter af = AmountFilter.parse("100", Locale.GERMANY);
        sorter.setRowFilter(new RowFilter<TableModel, Object>() {
            @Override
            public boolean include(RowFilter.Entry<? extends TableModel, ? extends Object> row) {
                int idx = ((Integer) row.getIdentifier()).intValue();
                return af.matches(entries.get(idx));
            }
        });
        assertEquals(2, table.getRowCount(), "invoices >= 100 should return RE-2 and RE-3");
    }
}
