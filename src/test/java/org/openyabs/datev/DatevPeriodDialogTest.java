package org.openyabs.datev;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.text.SimpleDateFormat;
import java.time.LocalDate;
import mpv5.utils.date.vTimeframe;
import org.junit.jupiter.api.Test;

/**
 * The periods of the DATEV period dialog
 */
public class DatevPeriodDialogTest {

    private static String text(vTimeframe t) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm");
        return f.format(t.getStart()) + " – " + f.format(t.getEnd());
    }

    @Test
    public void presets() {
        LocalDate today = LocalDate.of(2026, 2, 15);
        assertEquals("2026-02-01 00:00 – 2026-02-28 23:59", text(DatevPeriodDialog.period(0, today)), "this month");
        assertEquals("2026-01-01 00:00 – 2026-01-31 23:59", text(DatevPeriodDialog.period(1, today)), "last month");
        assertEquals("2026-01-01 00:00 – 2026-03-31 23:59", text(DatevPeriodDialog.period(2, today)), "this quarter");
        assertEquals("2025-10-01 00:00 – 2025-12-31 23:59", text(DatevPeriodDialog.period(3, today)), "last quarter: the year before");
        assertEquals("2026-01-01 00:00 – 2026-12-31 23:59", text(DatevPeriodDialog.period(4, today)), "this year");
        assertEquals("2025-01-01 00:00 – 2025-12-31 23:59", text(DatevPeriodDialog.period(5, today)), "last year");
        assertEquals("2025-12-01 00:00 – 2025-12-31 23:59", text(DatevPeriodDialog.period(1, LocalDate.of(2026, 1, 10))),
                "last month in January: December");
        assertEquals(6, DatevPeriodDialog.PRESETS.length);
    }
}
