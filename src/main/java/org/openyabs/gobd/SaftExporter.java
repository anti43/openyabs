package org.openyabs.gobd;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import mpv5.db.objects.Item;
import mpv5.globals.CompanyInfo;

/**
 * Generates an OECD Standard Audit File for Tax (SAF-T 2.00 XML) covering the selected audit
 * window for tax and financial auditors alongside GoBD Z1-Z3 archives.
 */
public final class SaftExporter {

    private static final String SAFT_NS = "urn:OECD:StandardAuditFile-Tax:2.00";
    private static final DateTimeFormatter ISO_DATE = DateTimeFormatter.ISO_LOCAL_DATE;

    private SaftExporter() {
    }

    /**
     * Builds the complete UTF-8 {@code saft.xml} payload for {@code [from, to]}.
     */
    public static String buildSaftXml(Gobd gobd, LocalDate from, LocalDate to) {
        LocalDate start = from != null ? from : LocalDate.of(LocalDate.now().getYear(), 1, 1);
        LocalDate end = to != null ? to : LocalDate.of(start.getYear(), 12, 31);
        if (end.isBefore(start)) {
            LocalDate tmp = start;
            start = end;
            end = tmp;
        }
        String startStr = ISO_DATE.format(start);
        String endStr = ISO_DATE.format(end);

        StringBuilder sb = new StringBuilder(16384);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<AuditFile xmlns=\"").append(SAFT_NS).append("\">\n");
        appendHeader(sb, startStr, endStr);
        appendMasterFiles(sb, gobd);
        appendSourceDocuments(sb, gobd, startStr, endStr);
        sb.append("</AuditFile>\n");
        return sb.toString();
    }

    private static void appendHeader(StringBuilder sb, String startStr, String endStr) {
        String companyName = nonBlank(CompanyInfo.getProperty("business"),
                nonBlank(CompanyInfo.getProperty("name"), "OpenYaBS"));
        String regNumber = nonBlank(CompanyInfo.getProperty("vatid"),
                nonBlank(CompanyInfo.getProperty("account1"),
                        nonBlank(CompanyInfo.getProperty("taxnumber"), "UNKNOWN")));
        String street = nonBlank(CompanyInfo.getProperty("street"), "-");
        String city = nonBlank(CompanyInfo.getProperty("city"), "-");
        String zip = nonBlank(CompanyInfo.getProperty("zip"), "-");
        String country = EuroCompliance.sellerCountry();

        sb.append("  <Header>\n");
        elem(sb, 4, "AuditFileVersion", "2.00");
        elem(sb, 4, "CompanyID", regNumber);
        elem(sb, 4, "TaxRegistrationNumber", regNumber);
        elem(sb, 4, "TaxAccountingBasis", "I");
        elem(sb, 4, "CompanyName", companyName);
        sb.append("    <CompanyAddress>\n");
        elem(sb, 6, "StreetName", street);
        elem(sb, 6, "City", city);
        elem(sb, 6, "PostalCode", zip);
        elem(sb, 6, "Country", country);
        sb.append("    </CompanyAddress>\n");
        elem(sb, 4, "FiscalYear", startStr.substring(0, 4));
        elem(sb, 4, "StartDate", startStr);
        elem(sb, 4, "EndDate", endStr);
        elem(sb, 4, "CurrencyCode", "EUR");
        elem(sb, 4, "DateCreated", LocalDate.now().toString());
        elem(sb, 4, "TaxEntity", "Global");
        elem(sb, 4, "ProductCompanyName", "OpenYaBS");
        elem(sb, 4, "ProductID", "OpenYaBS Euro-Compliance & GoBD");
        elem(sb, 4, "ProductVersion", "2.1");
        sb.append("    <SelectionCriteria>\n");
        elem(sb, 6, "SelectionStartDate", startStr);
        elem(sb, 6, "SelectionEndDate", endStr);
        sb.append("    </SelectionCriteria>\n");
        elem(sb, 4, "HeaderComment", "Generated " + LocalDateTime.now().withNano(0));
        sb.append("  </Header>\n");
    }

    private static void appendMasterFiles(StringBuilder sb, Gobd gobd) {
        sb.append("  <MasterFiles>\n");

        Object[][] contacts = gobd.q(
                "SELECT ids, cnumber, cname, company, street, zip, city, country, taxnumber "
                + "FROM contacts WHERE COALESCE(invisible, 0) = 0 ORDER BY ids ASC");
        sb.append("    <Customers>\n");
        for (Object[] c : contacts) {
            long id = numLong(c[0]);
            String cname = GobdUtil.str(c[2]);
            String comp = GobdUtil.str(c[3]);
            String display = !comp.isEmpty() ? comp : cname;
            sb.append("      <Customer>\n");
            elem(sb, 8, "CustomerID", String.valueOf(id));
            elem(sb, 8, "AccountID", nonBlank(GobdUtil.str(c[1]), "K-" + id));
            elem(sb, 8, "CustomerTaxID", GobdUtil.str(c[8]));
            elem(sb, 8, "CompanyName", nonBlank(display, "Customer-" + id));
            sb.append("        <BillingAddress>\n");
            elem(sb, 10, "StreetName", GobdUtil.str(c[4]));
            elem(sb, 10, "City", GobdUtil.str(c[6]));
            elem(sb, 10, "PostalCode", GobdUtil.str(c[5]));
            String iso = RetentionPolicy.normalizeCountry(GobdUtil.str(c[7]));
            elem(sb, 10, "Country", iso);
            sb.append("        </BillingAddress>\n");
            elem(sb, 8, "SelfBillingIndicator", "0");
            sb.append("      </Customer>\n");
        }
        sb.append("    </Customers>\n");

        Object[][] taxes = gobd.q(
                "SELECT ids, cname, taxvalue, country, categorycode FROM tax ORDER BY ids ASC");
        sb.append("    <TaxTable>\n");
        for (Object[] t : taxes) {
            sb.append("      <TaxTableEntry>\n");
            elem(sb, 8, "TaxType", "VAT");
            sb.append("        <TaxCodeDetails>\n");
            String cat = nonBlank(GobdUtil.str(t[4]),
                    GobdUtil.dec(t[2]).signum() > 0 ? "S" : "E");
            elem(sb, 10, "TaxCode", cat + "-" + t[0]);
            elem(sb, 10, "Description", nonBlank(GobdUtil.str(t[1]), cat));
            elem(sb, 10, "TaxPercentage", GobdUtil.fmtDec(GobdUtil.dec(t[2])));
            elem(sb, 10, "Country", RetentionPolicy.normalizeCountry(GobdUtil.str(t[3])));
            sb.append("        </TaxCodeDetails>\n");
            sb.append("      </TaxTableEntry>\n");
        }
        sb.append("    </TaxTable>\n");
        sb.append("  </MasterFiles>\n");
    }

    private static void appendSourceDocuments(StringBuilder sb, Gobd gobd, String startStr, String endStr) {
        sb.append("  <SourceDocuments>\n");

        // 1. Sales Invoices (items + gobd_document_lock)
        Object[][] invRows = gobd.q(
                "SELECT i.ids, i.cnumber, i.inttype, i.intstatus, i.dateadded, i.datetodo, i.contactsids,"
                + " i.netvalue, i.taxvalue, i.discountvalue, l.sha256_hash, l.status, l.artifact_format"
                + " FROM items i LEFT JOIN gobd_document_lock l ON l.document_id = i.ids"
                + " WHERE COALESCE(i.invisible, 0) = 0 AND i.inttype IN ("
                + Item.TYPE_INVOICE + ", " + Item.TYPE_CREDIT + ", "
                + Item.TYPE_DEPOSIT + ", " + Item.TYPE_PART_PAYMENT + ")"
                + " ORDER BY i.dateadded ASC, i.ids ASC");

        Map<Long, List<Object[]>> subByItem = loadSubItems(gobd);
        int salesCount = 0;
        BigDecimal totalDebit = BigDecimal.ZERO;
        BigDecimal totalCredit = BigDecimal.ZERO;
        StringBuilder salesXml = new StringBuilder();

        for (Object[] r : invRows) {
            String dateStr = GobdUtil.fmtDate(r[4]);
            if (!inRange(dateStr, startStr, endStr)) {
                continue;
            }
            salesCount++;
            long docId = numLong(r[0]);
            int type = numInt(r[2]);
            int intStatus = numInt(r[3]);
            BigDecimal net = GobdUtil.dec(r[7]).subtract(GobdUtil.dec(r[9]));
            BigDecimal tax = GobdUtil.dec(r[8]);
            BigDecimal gross = net.add(tax);
            if (type == Item.TYPE_CREDIT || gross.signum() < 0) {
                totalDebit = totalDebit.add(gross.abs());
            } else {
                totalCredit = totalCredit.add(gross);
            }
            String saftStatus = (intStatus == Item.STATUS_CANCELLED || "CANCELLED".equals(GobdUtil.str(r[11])))
                    ? "A" : "N";
            String docNo = nonBlank(GobdUtil.str(r[1]), "DOC-" + docId);
            String serviceStr = nonBlank(GobdUtil.fmtDate(r[5]), dateStr);

            salesXml.append("      <Invoice>\n");
            elem(salesXml, 8, "InvoiceNo", docNo);
            salesXml.append("        <DocumentStatus>\n");
            elem(salesXml, 10, "InvoiceStatus", saftStatus);
            elem(salesXml, 10, "InvoiceStatusDate", dateStr + "T00:00:00");
            elem(salesXml, 10, "SourceID", nonBlank(GobdUtil.str(r[11]), "OPENYABS"));
            salesXml.append("        </DocumentStatus>\n");
            elem(salesXml, 8, "Hash", nonBlank(GobdUtil.str(r[10]), "UNFINALIZED"));
            elem(salesXml, 8, "HashControl", "GoBD-SHA256-v2");
            elem(salesXml, 8, "InvoiceDate", dateStr);
            elem(salesXml, 8, "InvoiceType", type == Item.TYPE_CREDIT ? "NC" : "FT");
            elem(salesXml, 8, "CustomerID", String.valueOf(numLong(r[6])));

            List<Object[]> subs = subByItem.getOrDefault(docId, java.util.Collections.emptyList());
            if (subs.isEmpty()) {
                salesXml.append("        <Line>\n");
                elem(salesXml, 10, "LineNumber", "1");
                elem(salesXml, 10, "Description", docNo);
                elem(salesXml, 10, "Quantity", "1.00");
                elem(salesXml, 10, "UnitPrice", GobdUtil.fmtDec(net.abs()));
                elem(salesXml, 10, "TaxPointDate", serviceStr);
                elem(salesXml, 10, type == Item.TYPE_CREDIT ? "DebitAmount" : "CreditAmount",
                        GobdUtil.fmtDec(net.abs()));
                salesXml.append("        </Line>\n");
            } else {
                int ln = 1;
                for (Object[] s : subs) {
                    BigDecimal lnet = GobdUtil.dec(s[4]);
                    BigDecimal ltaxPct = GobdUtil.dec(s[5]);
                    salesXml.append("        <Line>\n");
                    elem(salesXml, 10, "LineNumber", String.valueOf(ln++));
                    elem(salesXml, 10, "Description", nonBlank(GobdUtil.str(s[1]), "Position"));
                    elem(salesXml, 10, "Quantity", GobdUtil.fmtDec(GobdUtil.dec(s[2])));
                    elem(salesXml, 10, "UnitPrice", GobdUtil.fmtDec(GobdUtil.dec(s[3])));
                    elem(salesXml, 10, "TaxPointDate", serviceStr);
                    elem(salesXml, 10, type == Item.TYPE_CREDIT ? "DebitAmount" : "CreditAmount",
                            GobdUtil.fmtDec(lnet.abs()));
                    salesXml.append("          <Tax>\n");
                    elem(salesXml, 12, "TaxType", "VAT");
                    elem(salesXml, 12, "TaxCountryRegion", EuroCompliance.sellerCountry());
                    elem(salesXml, 12, "TaxCode", ltaxPct.signum() > 0 ? "S" : "E");
                    elem(salesXml, 12, "TaxPercentage", GobdUtil.fmtDec(ltaxPct));
                    salesXml.append("          </Tax>\n");
                    salesXml.append("        </Line>\n");
                }
            }

            salesXml.append("        <DocumentTotals>\n");
            elem(salesXml, 10, "TaxPayable", GobdUtil.fmtDec(tax));
            elem(salesXml, 10, "NetTotal", GobdUtil.fmtDec(net));
            elem(salesXml, 10, "GrossTotal", GobdUtil.fmtDec(gross));
            salesXml.append("        </DocumentTotals>\n");
            salesXml.append("      </Invoice>\n");
        }

        sb.append("    <SalesInvoices>\n");
        elem(sb, 6, "NumberOfEntries", String.valueOf(salesCount));
        elem(sb, 6, "TotalDebit", GobdUtil.fmtDec(totalDebit));
        elem(sb, 6, "TotalCredit", GobdUtil.fmtDec(totalCredit));
        sb.append(salesXml);
        sb.append("    </SalesInvoices>\n");

        // 2. Payments / Revenues (revenues + gobd_income_lock)
        Object[][] revRows = gobd.q(
                "SELECT r.ids, r.cnumber, r.cname, r.description, r.dateadded, r.netvalue, r.brutvalue, l.chain_hash"
                + " FROM revenues r LEFT JOIN gobd_income_lock l ON l.revenue_id = r.ids"
                + " WHERE COALESCE(r.invisible, 0) = 0 ORDER BY r.dateadded ASC, r.ids ASC");
        int payCount = 0;
        BigDecimal payTotalCredit = BigDecimal.ZERO;
        StringBuilder payXml = new StringBuilder();
        for (Object[] r : revRows) {
            String dateStr = GobdUtil.fmtDate(r[4]);
            if (!inRange(dateStr, startStr, endStr)) {
                continue;
            }
            payCount++;
            BigDecimal brut = GobdUtil.dec(r[6]);
            payTotalCredit = payTotalCredit.add(brut);
            payXml.append("      <Payment>\n");
            elem(payXml, 8, "PaymentRefNo", nonBlank(GobdUtil.str(r[1]), "REV-" + r[0]));
            elem(payXml, 8, "TransactionDate", dateStr);
            elem(payXml, 8, "Description", nonBlank(GobdUtil.str(r[2]), nonBlank(GobdUtil.str(r[3]), "Revenue")));
            elem(payXml, 8, "SourceID", nonBlank(GobdUtil.str(r[7]), "UNLOCKED"));
            payXml.append("        <DocumentTotals>\n");
            elem(payXml, 10, "NetTotal", GobdUtil.fmtDec(GobdUtil.dec(r[5])));
            elem(payXml, 10, "GrossTotal", GobdUtil.fmtDec(brut));
            payXml.append("        </DocumentTotals>\n");
            payXml.append("      </Payment>\n");
        }
        sb.append("    <Payments>\n");
        elem(sb, 6, "NumberOfEntries", String.valueOf(payCount));
        elem(sb, 6, "TotalDebit", "0.00");
        elem(sb, 6, "TotalCredit", GobdUtil.fmtDec(payTotalCredit));
        sb.append(payXml);
        sb.append("    </Payments>\n");

        // 3. Purchase Invoices / Expenses (expenses + gobd_receipt / expense_receipts)
        Map<Long, String> expenseHashes = loadExpenseHashes(gobd);
        Object[][] expRows = gobd.q(
                "SELECT ids, cnumber, description, dateadded, netvalue, brutvalue, taxpercentvalue"
                + " FROM expenses"
                + " WHERE COALESCE(invisible, 0) = 0 ORDER BY dateadded ASC, ids ASC");
        int purCount = 0;
        BigDecimal purTotal = BigDecimal.ZERO;
        StringBuilder purXml = new StringBuilder();
        for (Object[] r : expRows) {
            String dateStr = GobdUtil.fmtDate(r[3]);
            if (!inRange(dateStr, startStr, endStr)) {
                continue;
            }
            purCount++;
            long expId = numLong(r[0]);
            BigDecimal net = GobdUtil.dec(r[4]);
            BigDecimal brut = GobdUtil.dec(r[5]);
            BigDecimal taxAmt = brut.subtract(net);
            purTotal = purTotal.add(brut);
            purXml.append("      <PurchaseInvoice>\n");
            elem(purXml, 8, "InvoiceNo", nonBlank(GobdUtil.str(r[1]), "EXP-" + expId));
            elem(purXml, 8, "InvoiceDate", dateStr);
            elem(purXml, 8, "Description", nonBlank(GobdUtil.str(r[2]), "Expense"));
            elem(purXml, 8, "Hash", nonBlank(expenseHashes.get(expId), "UNARCHIVED"));
            purXml.append("        <DocumentTotals>\n");
            elem(purXml, 10, "TaxPayable", GobdUtil.fmtDec(taxAmt));
            elem(purXml, 10, "NetTotal", GobdUtil.fmtDec(net));
            elem(purXml, 10, "GrossTotal", GobdUtil.fmtDec(brut));
            purXml.append("        </DocumentTotals>\n");
            purXml.append("      </PurchaseInvoice>\n");
        }
        sb.append("    <PurchaseInvoices>\n");
        elem(sb, 6, "NumberOfEntries", String.valueOf(purCount));
        elem(sb, 6, "TotalDebit", GobdUtil.fmtDec(purTotal));
        elem(sb, 6, "TotalCredit", "0.00");
        sb.append(purXml);
        sb.append("    </PurchaseInvoices>\n");

        sb.append("  </SourceDocuments>\n");
    }

    private static Map<Long, String> loadExpenseHashes(Gobd gobd) {
        Map<Long, String> hashes = new LinkedHashMap<>();
        for (Object[] r : gobd.q("SELECT expensesids, sha256 FROM expense_receipts ORDER BY ids ASC")) {
            long expId = numLong(r[0]);
            String sha = GobdUtil.str(r[1]);
            if (expId > 0 && !sha.isBlank()) {
                hashes.put(expId, sha);
            }
        }
        for (Object[] r : gobd.q("SELECT expense_id, chain_hash FROM gobd_receipt ORDER BY chain_seq ASC")) {
            long expId = numLong(r[0]);
            String chainHash = GobdUtil.str(r[1]);
            if (expId > 0 && !chainHash.isBlank()) {
                hashes.put(expId, chainHash);
            }
        }
        return hashes;
    }

    private static Map<Long, List<Object[]>> loadSubItems(Gobd gobd) {
        Map<Long, List<Object[]>> map = new LinkedHashMap<>();
        Object[][] rows = gobd.q(
                "SELECT itemsids, cname, description, quantityvalue, externalvalue, totalnetvalue, taxpercentvalue"
                + " FROM subitems WHERE COALESCE(inttype, 0) <> 1 ORDER BY itemsids ASC, ids ASC");
        for (Object[] r : rows) {
            long docId = numLong(r[0]);
            List<Object[]> list = map.computeIfAbsent(docId, k -> new java.util.ArrayList<>());
            String desc = nonBlank(GobdUtil.str(r[1]), GobdUtil.str(r[2]));
            list.add(new Object[]{docId, desc, r[3], r[4], r[5], r[6]});
        }
        return map;
    }

    private static boolean inRange(String dateStr, String startStr, String endStr) {
        if (dateStr == null || dateStr.length() < 10) {
            return false;
        }
        String d = dateStr.substring(0, 10);
        return d.compareTo(startStr) >= 0 && d.compareTo(endStr) <= 0;
    }

    private static void elem(StringBuilder sb, int indent, String tag, String value) {
        for (int i = 0; i < indent; i++) {
            sb.append(' ');
        }
        sb.append('<').append(tag).append('>')
                .append(GobdUtil.escapeXml(value == null ? "" : value))
                .append("</").append(tag).append(">\n");
    }

    private static String nonBlank(String value, String fallback) {
        return value != null && !value.isBlank() ? value.trim() : fallback;
    }

    private static long numLong(Object o) {
        return o instanceof Number n ? n.longValue() : 0L;
    }

    private static int numInt(Object o) {
        return o instanceof Number n ? n.intValue() : 0;
    }
}
