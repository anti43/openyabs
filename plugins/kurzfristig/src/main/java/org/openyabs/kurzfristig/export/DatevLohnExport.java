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
package org.openyabs.kurzfristig.export;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.Charset;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import org.openyabs.kurzfristig.model.Employee;
import org.openyabs.kurzfristig.model.EmployerSettings;
import org.openyabs.kurzfristig.model.PayrollRun;
import org.openyabs.kurzfristig.model.TaxMode;

/**
 * DATEV-Format "Buchungsstapel" (EXTF 700, category 21, version 13 – the same
 * structure as the DATEV export of YaBS) with the monthly payroll bookings of
 * short-term employees:
 * <ol>
 * <li>Aushilfslöhne (gross) to the wage liabilities</li>
 * <li>flat wage tax, solidarity surcharge and church tax: borne by the
 * employer as expense, shifted to the employee or individual taxation from
 * the wage liabilities, each to the tax liabilities</li>
 * <li>levies U1, U2, U3 to the social security liabilities</li>
 * </ol>
 * The accounts come from the {@link EmployerSettings} (SKR03 / SKR04 defaults).
 */
public final class DatevLohnExport {

    public static final Charset CHARSET = Charset.forName("windows-1252");
    public static final String CRLF = "\r\n";

    /**
     * Header values (from the settings of the DATEV plugin, keys
     * {@code datev.*}, if present).
     */
    public static final class Header {

        public int beraterNummer;
        public int mandantenNummer;
        public String wjBeginn = "";
        public int sachkontenLaenge = 4;
        public String kontenrahmen = "03";
        public String diktatKuerzel = "";
        public String exportiertVon = "";

        /**
         * Reads the settings of the DATEV plugin from the YaBS settings (same
         * keys), falling back to defaults.
         */
        public static Header fromYabsSettings(EmployerSettings s) {
            Header h = new Header();
            h.kontenrahmen = "SKR04".equalsIgnoreCase(s.chartOfAccounts) ? "04" : "03";
            try {
                h.beraterNummer = parseInt(mpv5.globals.GlobalSettings.getProperty("datev.beraternummer"));
                h.mandantenNummer = parseInt(mpv5.globals.GlobalSettings.getProperty("datev.mandantennummer"));
                String wj = mpv5.globals.GlobalSettings.getProperty("datev.wjbeginn");
                h.wjBeginn = wj == null || "null".equals(wj) ? "" : wj.trim();
                int len = parseInt(mpv5.globals.GlobalSettings.getProperty("datev.sachkontenlaenge"));
                h.sachkontenLaenge = len >= 4 && len <= 8 ? len : 4;
                String dk = mpv5.globals.GlobalSettings.getProperty("datev.diktatkuerzel");
                h.diktatKuerzel = dk == null || "null".equals(dk) ? "" : dk.trim();
            } catch (Throwable ignored) {
                //no YaBS settings (tests, plugin without database)
            }
            return h;
        }

        private static int parseInt(String s) {
            try {
                return s == null ? 0 : Integer.parseInt(s.trim());
            } catch (NumberFormatException e) {
                return 0;
            }
        }
    }

    /**
     * One booking (Soll = konto, Haben = gegenkonto).
     *
     * @param amount positive amount
     * @param konto debit account
     * @param gegenkonto credit account
     * @param date document date
     * @param belegfeld1 document number
     * @param text booking text
     */
    public record Booking(BigDecimal amount, String konto, String gegenkonto, LocalDate date, String belegfeld1, String text) {

    }

    /**
     * An employee's run for the export.
     *
     * @param employee the employee
     * @param run the run (locked runs only should be exported)
     */
    public record Entry(Employee employee, PayrollRun run) {

    }

    private DatevLohnExport() {
    }

    /**
     * @return the bookings of the runs
     */
    public static List<Booking> bookings(List<Entry> entries, EmployerSettings s) {
        List<Booking> out = new ArrayList<>();
        for (Entry e : entries) {
            PayrollRun r = e.run();
            LocalDate date = r.periodEnd;
            String beleg = "LA" + r.periodYear + String.format("%02d", r.periodMonth) + "-" + r.employeeId + "-" + r.contractId;
            String name = e.employee().lastName + " " + e.employee().firstName;
            String per = String.format("%02d/%d", r.periodMonth, r.periodYear);
            add(out, r.grossWage, s.accountWagesTemporary, s.accountWagesPayable, date, beleg, "Aushilfslohn " + per + " " + name);
            BigDecimal tax = r.totalTax();
            if (r.taxModeUsed == TaxMode.FLAT_25_PERCENT && r.taxBorneByEmployer) {
                add(out, tax, s.accountFlatTax, s.accountTaxPayable, date, beleg, "Pauschale LSt/SolZ/KiSt § 40a " + per + " " + name);
            } else {
                add(out, tax, s.accountWagesPayable, s.accountTaxPayable, date, beleg,
                        (r.taxModeUsed == TaxMode.FLAT_25_PERCENT ? "Abgewälzte Pauschalsteuer " : "LSt/SolZ/KiSt ELStAM ") + per + " " + name);
            }
            add(out, r.totalUmlagen(), s.accountLevies, s.accountSocialPayable, date, beleg, "Umlagen U1/U2/U3 " + per + " " + name);
        }
        return out;
    }

    private static void add(List<Booking> out, BigDecimal amount, String konto, String gegen, LocalDate d, String beleg, String text) {
        if (amount != null && amount.signum() > 0) {
            out.add(new Booking(amount.setScale(2, RoundingMode.HALF_UP), konto, gegen, d, beleg, text));
        }
    }

    public static String fileName(int year, int month) {
        LocalDate from = LocalDate.of(year, month, 1);
        return "EXTF_Buchungsstapel_Lohn_" + ymd(from) + "_" + ymd(from.withDayOfMonth(from.lengthOfMonth())) + ".csv";
    }

    /**
     * @return the complete EXTF file (CRLF), to be written with
     * {@link #CHARSET}
     */
    public static String render(Header h, int year, int month, List<Booking> bookings, LocalDateTime created) {
        LocalDate from = LocalDate.of(year, month, 1);
        LocalDate to = from.withDayOfMonth(from.lengthOfMonth());
        StringBuilder sb = new StringBuilder();
        String[] f = new String[31];
        f[0] = q("EXTF");
        f[1] = "700";
        f[2] = "21";
        f[3] = q("Buchungsstapel");
        f[4] = "13";
        f[5] = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS").format(created == null ? LocalDateTime.now() : created);
        f[6] = "";
        f[7] = q("RE");
        f[8] = q(text(h.exportiertVon, 25));
        f[9] = q("");
        f[10] = h.beraterNummer > 0 ? String.valueOf(h.beraterNummer) : "";
        f[11] = h.mandantenNummer > 0 ? String.valueOf(h.mandantenNummer) : "";
        f[12] = h.wjBeginn == null || h.wjBeginn.isBlank() ? year + "0101" : h.wjBeginn;
        f[13] = String.valueOf(h.sachkontenLaenge);
        f[14] = ymd(from);
        f[15] = ymd(to);
        f[16] = q(text("Lohn Aushilfen " + String.format("%02d/%d", month, year), 30));
        f[17] = q(text(h.diktatKuerzel, 2));
        f[18] = "1";
        f[19] = "0";
        f[20] = "0";
        f[21] = q("EUR");
        f[22] = "";
        f[23] = q("");
        f[24] = "";
        f[25] = "";
        f[26] = q(h.kontenrahmen);
        f[27] = "";
        f[28] = "";
        f[29] = q("");
        f[30] = q("");
        sb.append(String.join(";", f)).append(CRLF);
        sb.append(String.join(";", COLUMNS)).append(CRLF);
        for (Booking b : bookings) {
            String[] l = new String[COLUMNS.length];
            java.util.Arrays.fill(l, "");
            l[0] = b.amount().toPlainString().replace('.', ',');
            l[1] = q("S");
            l[2] = q("EUR");
            l[6] = digits(b.konto());
            l[7] = digits(b.gegenkonto());
            l[8] = q("");
            l[9] = String.format("%02d%02d", b.date().getDayOfMonth(), b.date().getMonthValue());
            l[10] = q(belegfeld(b.belegfeld1()));
            l[13] = q(text(b.text(), 60));
            l[113] = "0";
            sb.append(String.join(";", l)).append(CRLF);
        }
        return sb.toString();
    }

    public static byte[] encode(String csv) {
        return csv.getBytes(CHARSET);
    }

    private static String ymd(LocalDate d) {
        return DateTimeFormatter.BASIC_ISO_DATE.format(d);
    }

    static String belegfeld(String s) {
        String b = (s == null ? "" : s).replaceAll("[^A-Za-z0-9$&%*+\\-/]", "");
        return b.length() > 36 ? b.substring(0, 36) : b;
    }

    private static String digits(String s) {
        return s == null ? "" : s.replaceAll("\\D", "");
    }

    private static String q(String s) {
        return "\"" + (s == null ? "" : s).replace("\"", "\"\"") + "\"";
    }

    /**
     * Text for DATEV: NFC, characters outside Windows-1252 transliterated or
     * dropped, control characters removed, cut to the length.
     */
    static String text(String s, int max) {
        String n = Normalizer.normalize(s == null ? "" : s, Normalizer.Form.NFC);
        StringBuilder sb = new StringBuilder();
        var enc = CHARSET.newEncoder();
        for (int i = 0; i < n.length(); i++) {
            char ch = n.charAt(i);
            if (Character.isISOControl(ch)) {
                continue;
            }
            if (enc.canEncode(ch)) {
                sb.append(ch);
            } else {
                String base = Normalizer.normalize(String.valueOf(ch), Normalizer.Form.NFD).replaceAll("\\p{M}", "");
                if (!base.isEmpty() && enc.canEncode(base)) {
                    sb.append(base);
                }
            }
        }
        String out = sb.toString().trim();
        return out.length() > max ? out.substring(0, max) : out;
    }

    /**
     * The 125 column headers of Buchungsstapel format version 13 (as in the
     * DATEV plugin of YaBS).
     */
    public static final String[] COLUMNS = {
        "Umsatz (ohne Soll/Haben-Kz)",          // 1
        "Soll/Haben-Kennzeichen",               // 2
        "WKZ Umsatz",                           // 3
        "Kurs",                                 // 4
        "Basis-Umsatz",                         // 5
        "WKZ Basis-Umsatz",                     // 6
        "Konto",                                // 7
        "Gegenkonto (ohne BU-Schlüssel)",       // 8
        "BU-Schlüssel",                         // 9
        "Belegdatum",                           // 10
        "Belegfeld 1",                          // 11
        "Belegfeld 2",                          // 12
        "Skonto",                               // 13
        "Buchungstext",                         // 14
        "Postensperre",                         // 15
        "Diverse Adressnummer",                 // 16
        "Geschäftspartnerbank",                 // 17
        "Sachverhalt",                          // 18
        "Zinssperre",                           // 19
        "Beleglink",                            // 20
        "Beleginfo - Art 1",                    // 21
        "Beleginfo - Inhalt 1",                 // 22
        "Beleginfo - Art 2",                    // 23
        "Beleginfo - Inhalt 2",                 // 24
        "Beleginfo - Art 3",                    // 25
        "Beleginfo - Inhalt 3",                 // 26
        "Beleginfo - Art 4",                    // 27
        "Beleginfo - Inhalt 4",                 // 28
        "Beleginfo - Art 5",                    // 29
        "Beleginfo - Inhalt 5",                 // 30
        "Beleginfo - Art 6",                    // 31
        "Beleginfo - Inhalt 6",                 // 32
        "Beleginfo - Art 7",                    // 33
        "Beleginfo - Inhalt 7",                 // 34
        "Beleginfo - Art 8",                    // 35
        "Beleginfo - Inhalt 8",                 // 36
        "KOST1 - Kostenstelle",                 // 37
        "KOST2 - Kostenstelle",                 // 38
        "Kost-Menge",                           // 39
        "EU-Land u. UStID (Bestimmung)",        // 40
        "EU-Steuersatz (Bestimmung)",           // 41
        "Abw. Versteuerungsart",                // 42
        "Sachverhalt L+L",                      // 43
        "Funktionsergänzung L+L",               // 44
        "BU 49 Hauptfunktionstyp",              // 45
        "BU 49 Hauptfunktionsnummer",           // 46
        "BU 49 Funktionsergänzung",             // 47
        "Zusatzinformation - Art 1",            // 48
        "Zusatzinformation- Inhalt 1",          // 49
        "Zusatzinformation - Art 2",            // 50
        "Zusatzinformation- Inhalt 2",          // 51
        "Zusatzinformation - Art 3",            // 52
        "Zusatzinformation- Inhalt 3",          // 53
        "Zusatzinformation - Art 4",            // 54
        "Zusatzinformation- Inhalt 4",          // 55
        "Zusatzinformation - Art 5",            // 56
        "Zusatzinformation- Inhalt 5",          // 57
        "Zusatzinformation - Art 6",            // 58
        "Zusatzinformation- Inhalt 6",          // 59
        "Zusatzinformation - Art 7",            // 60
        "Zusatzinformation- Inhalt 7",          // 61
        "Zusatzinformation - Art 8",            // 62
        "Zusatzinformation- Inhalt 8",          // 63
        "Zusatzinformation - Art 9",            // 64
        "Zusatzinformation- Inhalt 9",          // 65
        "Zusatzinformation - Art 10",           // 66
        "Zusatzinformation- Inhalt 10",         // 67
        "Zusatzinformation - Art 11",           // 68
        "Zusatzinformation- Inhalt 11",         // 69
        "Zusatzinformation - Art 12",           // 70
        "Zusatzinformation- Inhalt 12",         // 71
        "Zusatzinformation - Art 13",           // 72
        "Zusatzinformation- Inhalt 13",         // 73
        "Zusatzinformation - Art 14",           // 74
        "Zusatzinformation- Inhalt 14",         // 75
        "Zusatzinformation - Art 15",           // 76
        "Zusatzinformation- Inhalt 15",         // 77
        "Zusatzinformation - Art 16",           // 78
        "Zusatzinformation- Inhalt 16",         // 79
        "Zusatzinformation - Art 17",           // 80
        "Zusatzinformation- Inhalt 17",         // 81
        "Zusatzinformation - Art 18",           // 82
        "Zusatzinformation- Inhalt 18",         // 83
        "Zusatzinformation - Art 19",           // 84
        "Zusatzinformation- Inhalt 19",         // 85
        "Zusatzinformation - Art 20",           // 86
        "Zusatzinformation- Inhalt 20",         // 87
        "Stück",                                // 88
        "Gewicht",                              // 89
        "Zahlweise",                            // 90
        "Forderungsart",                        // 91
        "Veranlagungsjahr",                     // 92
        "Zugeordnete Fälligkeit",               // 93
        "Skontotyp",                            // 94
        "Auftragsnummer",                       // 95
        "Buchungstyp",                          // 96
        "USt-Schlüssel (Anzahlungen)",          // 97
        "EU-Land (Anzahlungen)",                // 98
        "Sachverhalt L+L (Anzahlungen)",        // 99
        "EU-Steuersatz (Anzahlungen)",          // 100
        "Erlöskonto (Anzahlungen)",             // 101
        "Herkunft-Kz",                          // 102
        "Buchungs GUID",                        // 103
        "KOST-Datum",                           // 104
        "SEPA-Mandatsreferenz",                 // 105
        "Skontosperre",                         // 106
        "Gesellschaftername",                   // 107
        "Beteiligtennummer",                    // 108
        "Identifikationsnummer",                // 109
        "Zeichnernummer",                       // 110
        "Postensperre bis",                     // 111
        "Bezeichnung SoBil-Sachverhalt",        // 112
        "Kennzeichen SoBil-Buchung",            // 113
        "Festschreibung",                       // 114
        "Leistungsdatum",                       // 115
        "Datum Zuord. Steuerperiode",           // 116
        "Fälligkeit",                           // 117
        "Generalumkehr (GU)",                   // 118
        "Steuersatz",                           // 119
        "Land",                                 // 120
        "Abrechnungsreferenz",                  // 121
        "BVV-Position",                         // 122
        "EU-Land u. UStID (Ursprung)",          // 123
        "EU-Steuersatz (Ursprung)",             // 124
        "Abw. Skontokonto"                      // 125
    };
}
