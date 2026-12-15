package org.openyabs.gobd;

import com.helger.commons.error.IError;
import com.helger.commons.error.list.ErrorList;
import com.helger.commons.state.ESuccess;
import com.helger.en16931.cii2ubl.CIIToUBL21Converter;
import com.helger.en16931.cii2ubl.EUBLCreationMode;
import com.helger.ubl21.UBL21Marshaller;
import java.io.IOException;
import java.io.Serializable;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import mpv5.db.common.Context;
import mpv5.db.common.DatabaseObject;
import mpv5.db.objects.Address;
import mpv5.db.objects.Contact;
import mpv5.db.objects.Item;
import mpv5.db.objects.SubItem;
import mpv5.db.objects.Tax;
import mpv5.db.objects.ValueProperty;
import mpv5.globals.CompanyInfo;
import mpv5.plugin.api.ExtensionContext;
import mpv5.utils.export.BankAccount;
import mpv5.utils.export.EInvoiceValidator;
import mpv5.utils.export.PaymentTerms;
import mpv5.utils.export.SmallBusiness;
import mpv5.utils.export.VatCategory;
import mpv5.utils.export.ZugpferdFile;
import mpv5.utils.numberformat.InvoiceMath;
import mpv5.utils.text.Iban;
import oasis.names.specification.ubl.schema.xsd.creditnote_21.CreditNoteType;
import oasis.names.specification.ubl.schema.xsd.invoice_21.InvoiceType;
import org.mustangproject.Invoice;
import org.mustangproject.TradeParty;
import org.mustangproject.ZUGFeRD.IZUGFeRDExportableItem;
import org.mustangproject.ZUGFeRD.Profiles;
import org.mustangproject.ZUGFeRD.ZUGFeRD2PullProvider;

/**
 * Eurozone EN 16931 compliance helpers: cross-border detection, mandatory field pre-flight
 * validation, UBL 2.1 / CII / Factur-X PDF/A-3 generation helpers, and technical validation.
 */
public final class EuroCompliance {

    /**
     * Supported structured EN 16931 E-Invoice archive formats.
     */
    public enum EuroFormat {
        ZUGFERD("ZUGFERD", "ZUGFERD_PDFA3", "Factur-X / ZUGFeRD (PDF/A-3 + CII XML)", "Factur-X / ZUGFeRD (PDF/A-3 + CII XML)"),
        XRECHNUNG("XRECHNUNG", "XRECHNUNG_XML", "XRechnung (EN 16931 CII XML)", "XRechnung (EN 16931 CII XML)"),
        PEPPOL_UBL("PEPPOL_UBL", "PEPPOL_UBL_XML", "Peppol / EN 16931 (UBL 2.1 XML)", "Peppol / EN 16931 (UBL 2.1 XML)");

        private final String settingValue;
        private final String artifactFormat;
        private final String labelEn;
        private final String labelDe;

        EuroFormat(String settingValue, String artifactFormat, String labelEn, String labelDe) {
            this.settingValue = settingValue;
            this.artifactFormat = artifactFormat;
            this.labelEn = labelEn;
            this.labelDe = labelDe;
        }

        public String settingValue() {
            return settingValue;
        }

        public String artifactFormat() {
            return artifactFormat;
        }

        public String displayLabel(ExtensionContext ctx) {
            return GobdI18n.LANG_DE.equals(GobdI18n.resolveLanguage(ctx)) ? labelDe : labelEn;
        }

        public static EuroFormat fromSetting(String raw) {
            if (raw == null || raw.isBlank()) {
                return ZUGFERD;
            }
            String u = raw.trim().toUpperCase(Locale.ROOT);
            if ("XRECHNUNG".equals(u) || "XRECHNUNG_XML".equals(u) || "XRECHNUNG_CII".equals(u)) {
                return XRECHNUNG;
            }
            if ("PEPPOL_UBL".equals(u) || "PEPPOL_UBL_XML".equals(u) || "UBL".equals(u)) {
                return PEPPOL_UBL;
            }
            return ZUGFERD;
        }
    }

    /**
     * EU-27 ISO 3166-1 alpha-2 member country codes.
     */
    private static final Set<String> EU_COUNTRIES = Set.of(
            "AT", "BE", "BG", "CY", "CZ", "DE", "DK", "EE", "ES", "FI",
            "FR", "GR", "HR", "HU", "IE", "IT", "LT", "LU", "LV", "MT",
            "NL", "PL", "PT", "RO", "SE", "SI", "SK"
    );

    private static final List<String> REVERSE_CHARGE_MARKERS = List.of(
            "reverse charge",
            "reverse-charge",
            "steuerschuldnerschaft",
            "innergemeinschaft",
            "intra-community",
            "intracommunity",
            "vat exempt",
            "tax exempt",
            "steuerfrei",
            "art. 138",
            "art. 196",
            "13b ustg",
            "§ 13b",
            "vat reversed",
            "export delivery",
            "ausfuhrlieferung"
    );

    private EuroCompliance() {
    }

    /**
     * Outcome of the cross-border EN 16931 pre-flight check prior to finalization.
     */
    public static final class PreFlightResult {

        public final boolean valid;
        public final boolean crossBorder;
        public final String sellerCountry;
        public final String buyerCountry;
        public final List<String> errors;

        public PreFlightResult(boolean crossBorder, String sellerCountry, String buyerCountry, List<String> errors) {
            this.crossBorder = crossBorder;
            this.sellerCountry = sellerCountry == null ? "" : sellerCountry;
            this.buyerCountry = buyerCountry == null ? "" : buyerCountry;
            this.errors = Collections.unmodifiableList(new ArrayList<>(errors));
            this.valid = this.errors.isEmpty();
        }

        public String formattedMessage(ExtensionContext ctx, Item doc) {
            String docLabel = doc != null && doc.__getCnumber() != null && !doc.__getCnumber().isBlank()
                    ? doc.__getCnumber()
                    : (doc != null ? "#" + doc.__getIDS() : "?");
            StringBuilder sb = new StringBuilder();
            sb.append(GobdI18n.tr(ctx, "preflight.header", docLabel, sellerCountry, buyerCountry));
            for (String err : errors) {
                sb.append("\n- ").append(err);
            }
            return sb.toString();
        }
    }

    /**
     * Returns the seller's normalized ISO2 country code from Company Info (defaults to {@code DE}).
     */
    public static String sellerCountry() {
        String raw = CompanyInfo.getProperty("country");
        if (raw == null || raw.isBlank()) {
            return "DE";
        }
        String mapped = ZugpferdFile.toCountryCode(Address.countryName(raw));
        return mapped == null || mapped.isBlank() ? "DE" : mapped.toUpperCase(Locale.ROOT);
    }

    /**
     * Returns the buyer's normalized ISO2 country code from the billing address or contact record,
     * or empty string {@code ""} when no country is configured on the buyer.
     */
    public static String buyerCountry(Item doc) {
        if (doc == null) {
            return "";
        }
        try {
            Contact contact = doc.getContact();
            if (contact == null) {
                return "";
            }
            Address billing = contact.getInvoiceaddress();
            String raw = billing != null && billing.__getCountry() != null && !billing.__getCountry().isBlank()
                    ? billing.__getCountry()
                    : contact.__getCountry();
            if (raw == null || raw.isBlank()) {
                return "";
            }
            String mapped = ZugpferdFile.toCountryCode(Address.countryName(raw));
            return mapped == null ? "" : mapped.trim().toUpperCase(Locale.ROOT);
        } catch (Exception ignored) {
            return "";
        }
    }

    /**
     * Returns {@code true} when seller and buyer countries are both known and differ.
     */
    public static boolean isCrossBorder(Item doc) {
        String seller = sellerCountry();
        String buyer = buyerCountry(doc);
        return !seller.isEmpty() && !buyer.isEmpty() && !seller.equalsIgnoreCase(buyer);
    }

    /**
     * Returns {@code true} when {@code iso2} is an EU-27 country code.
     */
    public static boolean isEuCountry(String iso2) {
        return iso2 != null && EU_COUNTRIES.contains(iso2.trim().toUpperCase(Locale.ROOT));
    }

    /**
     * Validates mandatory European EN 16931 / cross-border invoice fields before locking.
     *
     * @param ctx Active plugin context for i18n formatting (may be null)
     * @param doc Invoice candidate
     * @param requireBuyerRef Whether BT-10 Buyer Reference / Leitweg-ID is mandatory
     * @return Pre-flight validation result with localized error list
     */
    public static PreFlightResult preFlightCheck(ExtensionContext ctx, Item doc, boolean requireBuyerRef) {
        List<String> errors = new ArrayList<>();
        String seller = sellerCountry();
        String buyerRaw = buyerCountry(doc);
        String buyer = buyerRaw.isEmpty() ? seller : buyerRaw;
        boolean cross = !seller.isEmpty() && !buyerRaw.isEmpty() && !seller.equalsIgnoreCase(buyerRaw);
        boolean crossEu = cross && isEuCountry(seller) && isEuCountry(buyer);

        if (doc == null) {
            errors.add(GobdI18n.tr(ctx, "error.noInvoiceSelected"));
            return new PreFlightResult(cross, seller, buyer, errors);
        }

        String docLabel = doc.__getCnumber() != null && !doc.__getCnumber().isBlank()
                ? doc.__getCnumber()
                : "#" + doc.__getIDS();

        Contact contact = null;
        Address billing = null;
        try {
            contact = doc.getContact();
            if (contact != null) {
                billing = contact.getInvoiceaddress();
            }
        } catch (Exception ignored) {
        }
        if (contact == null) {
            errors.add(GobdI18n.tr(ctx, "mandatory.customer"));
            return new PreFlightResult(cross, seller, buyer, errors);
        }

        Function<String, String> company = ZugpferdFile.companySettings();

        // 1. Seller VAT-ID
        if (!hasValidSellerVatId(company)) {
            errors.add(GobdI18n.tr(ctx, "preflight.sellerVatMissing"));
        }

        // 2. Buyer VAT-ID (mandatory on cross-border EU B2B, malformed VAT always blocked)
        String buyerVatErr = ZugpferdFile.checkBuyerVatId(contact, billing);
        boolean hasBuyerVat = hasValidBuyerVatId(contact, billing);
        if (buyerVatErr != null) {
            errors.add(GobdI18n.tr(ctx, "preflight.buyerVatMissing", buyerVatErr));
        } else if (crossEu && !hasBuyerVat) {
            errors.add(GobdI18n.tr(ctx, "preflight.buyerVatMissing", "-"));
        }

        // 3. Company Bank Account IBAN & BIC
        BankAccount account = PaymentTerms.forContact(contact, contact.__getPayterm(),
                ZugpferdFile.PAYTERM_UNSET, company).getAccount();
        if (account == null || !Iban.isValid(account.getIban())) {
            errors.add(GobdI18n.tr(ctx, "preflight.ibanMissing"));
        }
        if (account == null || !Iban.isValidBic(account.getBic())) {
            errors.add(GobdI18n.tr(ctx, "preflight.bicMissing"));
        }

        // 4. Delivery / Performance Date (BT-72)
        if (!hasServiceDate(doc)) {
            errors.add(GobdI18n.tr(ctx, "preflight.serviceDateMissing", docLabel));
        }

        // 5. Tax breakdown & Reverse Charge / Intra-Community exemption reason for 0% lines
        if (!SmallBusiness.isEnabled() && hasUnexplainedZeroVatLine(doc, contact)) {
            errors.add(GobdI18n.tr(ctx, "preflight.reverseChargeNoteMissing", docLabel));
        }

        // 6. Buyer Reference / Leitweg-ID (BT-10)
        if (requireBuyerRef) {
            String buyerRef = ZugpferdFile.findBuyerReference(doc, contact);
            if (buyerRef == null || buyerRef.trim().isEmpty()) {
                errors.add(GobdI18n.tr(ctx, "preflight.buyerRefMissing"));
            }
        }

        // 7. EN 16931 Structural Model Check via ZugpferdFile
        try {
            ZugpferdFile.Format zfFormat = requireBuyerRef ? ZugpferdFile.Format.XRECHNUNG : ZugpferdFile.Format.ZUGFERD;
            Invoice inv = ZugpferdFile.createInvoice(doc, zfFormat);
            ensureDeliveryAddressForIc(inv);
            List<String> structural = ZugpferdFile.validate(inv, SmallBusiness.isEnabled());
            for (String p : structural) {
                errors.add(GobdI18n.tr(ctx, "preflight.en16931Structural", p));
            }
        } catch (Exception ex) {
            errors.add(GobdI18n.tr(ctx, "preflight.en16931Structural", ex.getMessage() != null ? ex.getMessage() : ex.toString()));
        }

        return new PreFlightResult(cross, seller, buyer, errors);
    }

    /**
     * EN 16931 rule {@code BR-IC-12} requires a Deliver-to country code ({@code BT-80} / {@code BG-13})
     * whenever any line uses VAT category {@code K} (Intra-Community Supply). When no separate
     * shipping address record exists on the customer, falls back to the recipient's billing address.
     */
    public static void ensureDeliveryAddressForIc(Invoice inv) {
        if (inv == null || inv.getDeliveryAddress() != null || inv.getRecipient() == null) {
            return;
        }
        IZUGFeRDExportableItem[] items = inv.getZFItems();
        if (items == null || items.length == 0) {
            return;
        }
        boolean hasIcLine = false;
        for (IZUGFeRDExportableItem line : items) {
            if (line != null && line.getProduct() != null && "K".equals(line.getProduct().getTaxCategoryCode())) {
                hasIcLine = true;
                break;
            }
        }
        if (!hasIcLine) {
            return;
        }
        TradeParty r = inv.getRecipient();
        if (r.getCountry() == null || r.getCountry().isBlank()) {
            return;
        }
        TradeParty shipTo = new TradeParty(
                r.getName() != null ? r.getName() : "",
                r.getStreet() != null ? r.getStreet() : "",
                r.getZIP() != null ? r.getZIP() : "",
                r.getLocation() != null ? r.getLocation() : "",
                r.getCountry());
        inv.setDeliveryAddress(shipTo);
    }

    /**
     * Converts a Mustang {@link Invoice} to EN 16931 compliant UBL 2.1 XML using
     * {@link ZUGFeRD2PullProvider} ({@code EN16931}) and {@link CIIToUBL21Converter}.
     */
    public static void writeUbl21(Invoice inv, Path targetXml) throws IOException {
        if (inv == null) {
            throw new IOException("Invoice must not be null");
        }
        Path tempCii = Files.createTempFile("gobd-en16931-cii-", ".xml");
        try {
            ZUGFeRD2PullProvider pull = new ZUGFeRD2PullProvider();
            pull.setProfile(Profiles.getByName("EN16931"));
            pull.generateXML(inv);
            byte[] ciiBytes = pull.getXML();
            if (ciiBytes == null || ciiBytes.length == 0) {
                throw new IOException("Failed to generate intermediate EN 16931 CII XML");
            }
            Files.write(tempCii, ciiBytes);

            CIIToUBL21Converter converter = new CIIToUBL21Converter()
                    .setUBLCreationMode(EUBLCreationMode.AUTOMATIC)
                    .setCustomizationID("urn:cen.eu:en16931:2017");
            ErrorList errorList = new ErrorList();
            Serializable ublDoc = converter.convertCIItoUBL(tempCii.toFile(), errorList);
            if (errorList.containsAtLeastOneError()) {
                List<String> msgs = new ArrayList<>();
                for (IError err : errorList.getAllErrors()) {
                    msgs.add(err.getAsString(Locale.ENGLISH));
                }
                throw new IOException("CII to UBL 2.1 conversion failed: " + String.join("; ", msgs));
            }
            if (ublDoc == null) {
                throw new IOException("CII to UBL 2.1 conversion produced no document");
            }
            if (targetXml.getParent() != null) {
                Files.createDirectories(targetXml.getParent());
            }
            ESuccess written;
            if (ublDoc instanceof InvoiceType invoiceType) {
                written = UBL21Marshaller.invoice().setFormattedOutput(true).write(invoiceType, targetXml);
            } else if (ublDoc instanceof CreditNoteType creditNoteType) {
                written = UBL21Marshaller.creditNote().setFormattedOutput(true).write(creditNoteType, targetXml);
            } else {
                throw new IOException("Unsupported UBL 2.1 document type: " + ublDoc.getClass().getName());
            }
            if (!written.isSuccess() || !Files.isRegularFile(targetXml) || Files.size(targetXml) == 0) {
                throw new IOException("Failed to marshal UBL 2.1 XML to " + targetXml);
            }
        } finally {
            try {
                Files.deleteIfExists(tempCii);
            } catch (IOException ignored) {
            }
        }
    }

    /**
     * Runs technical validation against EN 16931 / XRechnung / ZUGFeRD PDF/A-3 via {@link EInvoiceValidator}.
     */
    public static EInvoiceValidator.Result validateArtifact(Path file) throws IOException {
        return EInvoiceValidator.validate(file.toFile());
    }

    private static boolean hasValidSellerVatId(Function<String, String> company) {
        String[] candidates = {
            company.apply("vatid"),
            company.apply("ustid"),
            company.apply("account1"),
            company.apply("taxnumber")
        };
        for (String c : candidates) {
            if (c != null && ZugpferdFile.isValidVatId(c)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasValidBuyerVatId(Contact contact, Address billing) {
        if (billing != null && ZugpferdFile.isValidVatId(billing.__getTaxnumber())) {
            return true;
        }
        if (contact != null && ZugpferdFile.isValidVatId(contact.__getTaxnumber())) {
            return true;
        }
        if (contact != null) {
            try {
                if (ValueProperty.hasProperty(contact, "einvoice.vatid")) {
                    Object val = ValueProperty.getProperty(contact, "einvoice.vatid").getValue();
                    if (val != null && ZugpferdFile.isValidVatId(val.toString())) {
                        return true;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    private static boolean hasServiceDate(Item doc) {
        if (doc.__getDatetodo() != null) {
            return true;
        }
        SubItem[] subs = doc.getSubitems();
        if (subs != null) {
            for (SubItem s : subs) {
                if (s != null && s.getInttype() != SubItem.TYPE_TEXT && s.__getDatedelivery() != null) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasUnexplainedZeroVatLine(Item doc, Contact contact) {
        SubItem[] subs = doc.getSubitems();
        if (subs == null || subs.length == 0) {
            return false;
        }
        List<Tax> taxes = loadTaxes();
        Function<SubItem, Tax> resolver = ZugpferdFile.taxRates(contact, taxes);
        boolean docHasMarker = containsReverseChargeMarker(doc.__getDescription());

        for (SubItem s : subs) {
            if (s == null || s.getInttype() == SubItem.TYPE_TEXT) {
                continue;
            }
            BigDecimal qty = s.__getQuantityvalue() == null ? BigDecimal.ZERO : s.__getQuantityvalue();
            if (qty.signum() == 0) {
                continue;
            }
            BigDecimal rate = InvoiceMath.rate(s.__getTaxpercentvalue());
            if (rate.signum() == 0) {
                Tax matched = resolver.apply(s);
                boolean hasCategoryReason = matched != null && (
                        matched.category() == VatCategory.AE
                        || matched.category() == VatCategory.K
                        || matched.category() == VatCategory.G
                        || matched.category() == VatCategory.Z
                        || (matched.__getExemptionnote() != null && !matched.__getExemptionnote().trim().isEmpty())
                );
                boolean lineHasMarker = containsReverseChargeMarker(s.__getDescription())
                        || containsReverseChargeMarker(s.__getCname());
                if (!hasCategoryReason && !docHasMarker && !lineHasMarker) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean containsReverseChargeMarker(String text) {
        if (text == null || text.isBlank()) {
            return false;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        for (String marker : REVERSE_CHARGE_MARKERS) {
            if (lower.contains(marker)) {
                return true;
            }
        }
        return false;
    }

    private static List<Tax> loadTaxes() {
        List<Tax> list = new ArrayList<>();
        try {
            for (DatabaseObject o : DatabaseObject.getObjects(Context.getTaxes())) {
                if (o instanceof Tax t) {
                    list.add(t);
                }
            }
        } catch (Exception ignored) {
        }
        return list;
    }
}
