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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import org.openyabs.kurzfristig.calc.MasterDataValidator;

/**
 * SEPA credit transfer file (pain.001.001.09, category purpose SALA) for the
 * net payouts. The file is uploaded in the online banking; YaBS does not
 * contact the bank.
 */
public final class SepaCreditTransfer {

    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    /**
     * The account the payouts are made from.
     */
    public record Debtor(String name, String iban, String bic) {

    }

    /**
     * One payout.
     */
    public record Payment(String endToEndId, String name, String iban, String bic, BigDecimal amount, String remittance) {

    }

    private SepaCreditTransfer() {
    }

    /**
     * @return the problems that prevent the file, empty if it can be written
     */
    public static List<String> check(Debtor d, List<Payment> payments) {
        List<String> out = new java.util.ArrayList<>();
        if (d == null || blank(d.name()) || !MasterDataValidator.isValidIban(d.iban())) {
            out.add("Auftraggeberkonto fehlt oder IBAN ungültig (Einstellungen › Auszahlungskonto).");
        }
        if (d != null && !blank(d.bic()) && !MasterDataValidator.isValidBic(d.bic())) {
            out.add("BIC des Auftraggeberkontos ist ungültig (Einstellungen › Auszahlungskonto).");
        }
        if (payments.isEmpty()) {
            out.add("Keine Auszahlungen.");
        }
        for (Payment p : payments) {
            if (!MasterDataValidator.isValidIban(p.iban())) {
                out.add(p.name() + ": IBAN fehlt oder ist ungültig.");
            }
            if (!blank(p.bic()) && !MasterDataValidator.isValidBic(p.bic())) {
                out.add(p.name() + ": BIC ist ungültig.");
            }
            if (p.amount() == null || p.amount().signum() <= 0) {
                out.add(p.name() + ": kein Auszahlungsbetrag.");
            }
        }
        return out;
    }

    /**
     * @param d the debtor
     * @param payments the payouts
     * @param execution requested execution date
     * @param now creation time (message id)
     * @return the XML
     */
    public static String toXml(Debtor d, List<Payment> payments, LocalDate execution, LocalDateTime now) {
        if (execution == null) {
            throw new IllegalArgumentException("Ausführungsdatum fehlt.");
        }
        List<String> problems = check(d, payments);
        if (!problems.isEmpty()) {
            throw new IllegalStateException(String.join("\n", problems));
        }
        BigDecimal sum = BigDecimal.ZERO;
        for (Payment p : payments) {
            sum = sum.add(amount(p.amount()));
        }
        String msgId = id("YABS-LOHN-" + now.format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss")), 35);
        StringBuilder x = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        x.append("<Document xmlns=\"urn:iso:std:iso:20022:tech:xsd:pain.001.001.09\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">\n");
        x.append("<CstmrCdtTrfInitn>\n<GrpHdr>");
        x.append("<MsgId>").append(msgId).append("</MsgId>");
        x.append("<CreDtTm>").append(now.format(TS)).append("</CreDtTm>");
        x.append("<NbOfTxs>").append(payments.size()).append("</NbOfTxs>");
        x.append("<CtrlSum>").append(amount(sum).toPlainString()).append("</CtrlSum>");
        x.append("<InitgPty><Nm>").append(text(d.name(), 70)).append("</Nm></InitgPty>");
        x.append("</GrpHdr>\n<PmtInf>");
        x.append("<PmtInfId>").append(msgId).append("</PmtInfId>");
        x.append("<PmtMtd>TRF</PmtMtd><BtchBookg>true</BtchBookg>");
        x.append("<NbOfTxs>").append(payments.size()).append("</NbOfTxs>");
        x.append("<CtrlSum>").append(amount(sum).toPlainString()).append("</CtrlSum>");
        x.append("<PmtTpInf><SvcLvl><Cd>SEPA</Cd></SvcLvl><CtgyPurp><Cd>SALA</Cd></CtgyPurp></PmtTpInf>");
        x.append("<ReqdExctnDt><Dt>").append(execution).append("</Dt></ReqdExctnDt>");
        x.append("<Dbtr><Nm>").append(text(d.name(), 70)).append("</Nm></Dbtr>");
        x.append("<DbtrAcct><Id><IBAN>").append(iban(d.iban())).append("</IBAN></Id></DbtrAcct>");
        x.append("<DbtrAgt>").append(agent(d.bic())).append("</DbtrAgt>");
        x.append("<ChrgBr>SLEV</ChrgBr>\n");
        for (Payment p : payments) {
            x.append("<CdtTrfTxInf>");
            x.append("<PmtId><EndToEndId>").append(id(p.endToEndId(), 35)).append("</EndToEndId></PmtId>");
            x.append("<Amt><InstdAmt Ccy=\"EUR\">").append(amount(p.amount()).toPlainString()).append("</InstdAmt></Amt>");
            if (!blank(p.bic())) {
                x.append("<CdtrAgt>").append(agent(p.bic())).append("</CdtrAgt>");
            }
            x.append("<Cdtr><Nm>").append(text(p.name(), 70)).append("</Nm></Cdtr>");
            x.append("<CdtrAcct><Id><IBAN>").append(iban(p.iban())).append("</IBAN></Id></CdtrAcct>");
            x.append("<Purp><Cd>SALA</Cd></Purp>");
            x.append("<RmtInf><Ustrd>").append(text(p.remittance(), 140)).append("</Ustrd></RmtInf>");
            x.append("</CdtTrfTxInf>\n");
        }
        x.append("</PmtInf>\n</CstmrCdtTrfInitn>\n</Document>\n");
        return x.toString();
    }

    public static String fileName(int year, int month) {
        return String.format(Locale.ROOT, "SEPA_Ueberweisung_Aushilfen_%d-%02d.xml", year, month);
    }

    private static BigDecimal amount(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static String iban(String s) {
        return s.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
    }

    private static String agent(String bic) {
        String b = bic == null ? "" : bic.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
        return b.isEmpty() ? "<FinInstnId><Othr><Id>NOTPROVIDED</Id></Othr></FinInstnId>" : "<FinInstnId><BICFI>" + b + "</BICFI></FinInstnId>";
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /**
     * text in the SEPA character set (umlauts written out)
     */
    static String text(String s, int max) {
        String v = s == null ? "" : s;
        v = v.replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("Ä", "Ae").replace("Ö", "Oe").replace("Ü", "Ue")
                .replace("ß", "ss").replace("&", "+");
        v = java.text.Normalizer.normalize(v, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        v = v.replaceAll("[^A-Za-z0-9/\\-?:().,'+ ]", " ").replaceAll("\\s+", " ").trim();
        if (v.isEmpty()) {
            v = "NOTPROVIDED";
        }
        return v.length() > max ? v.substring(0, max).trim() : v;
    }

    static String id(String s, int max) {
        String v = text(s, max).replace(' ', '-');
        v = v.replaceAll("/{2,}", "/").replaceAll("^/+|/+$", "");
        return v.isEmpty() ? "NOTPROVIDED" : v;
    }
}
