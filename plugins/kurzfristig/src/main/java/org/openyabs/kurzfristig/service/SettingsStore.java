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
package org.openyabs.kurzfristig.service;

import java.math.BigDecimal;
import java.util.List;
import org.openyabs.kurzfristig.model.EmployerSettings;

/**
 * Loads and stores the {@link EmployerSettings} in the YaBS settings of the
 * database (prefix {@code stb.}); the employer's address defaults to the
 * company data of YaBS.
 */
public final class SettingsStore {

    private static final String P = "stb.";

    private SettingsStore() {
    }

    public static EmployerSettings load() {
        EmployerSettings s = new EmployerSettings();
        try {
            s.employerName = get("employerName", company("name"));
            s.employerStreet = get("employerStreet", company("street"));
            s.employerZip = get("employerZip", company("zip"));
            s.employerCity = get("employerCity", company("city"));
            s.betriebsnummer = get("betriebsnummer", "");
            s.taxNumber = get("taxNumber", company("taxnumber"));
            s.taxOffice = get("taxOffice", "");
            s.employeeCount = parseInt(get("employeeCount", "1"), 1);
            s.privateHousehold = Boolean.parseBoolean(get("privateHousehold", "false"));
            s.churchTaxProcedure = get("churchTaxProcedure", EmployerSettings.CHURCH_SIMPLIFIED);
            s.flatChurchTaxRate = parseDecimal(get("flatChurchTaxRate", "0.05"), new BigDecimal("0.05"));
            s.bgBeitragsfuss = parseDecimal(get("bgBeitragsfuss", "0"), BigDecimal.ZERO);
            s.uvCarrierBetriebsnummer = get("uvCarrierBetriebsnummer", "");
            s.uvMembershipNumber = get("uvMembershipNumber", "");
            s.payoutAccountHolder = get("payoutAccountHolder", s.employerName);
            String[] acc = companyAccount();
            s.payoutIban = get("payoutIban", acc[0]);
            s.payoutBic = get("payoutBic", acc[1]);
            s.applyChartDefaults(get("chartOfAccounts", guessChart()));
            s.accountWagesTemporary = get("accountWagesTemporary", s.accountWagesTemporary);
            s.accountFlatTax = get("accountFlatTax", s.accountFlatTax);
            s.accountLevies = get("accountLevies", s.accountLevies);
            s.accountWagesPayable = get("accountWagesPayable", s.accountWagesPayable);
            s.accountTaxPayable = get("accountTaxPayable", s.accountTaxPayable);
            s.accountSocialPayable = get("accountSocialPayable", s.accountSocialPayable);
        } catch (Throwable ignored) {
            //no YaBS settings available: defaults
        }
        return s;
    }

    private static int parseInt(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    private static BigDecimal parseDecimal(String raw, BigDecimal fallback) {
        try {
            return new BigDecimal(raw.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    public static void save(EmployerSettings s) {
        set("employerName", s.employerName);
        set("employerStreet", s.employerStreet);
        set("employerZip", s.employerZip);
        set("employerCity", s.employerCity);
        set("betriebsnummer", s.betriebsnummer);
        set("taxNumber", s.taxNumber);
        set("taxOffice", s.taxOffice);
        set("employeeCount", String.valueOf(s.employeeCount));
        set("privateHousehold", String.valueOf(s.privateHousehold));
        set("churchTaxProcedure", s.churchTaxProcedure);
        set("flatChurchTaxRate", s.flatChurchTaxRate.toPlainString());
        set("bgBeitragsfuss", s.bgBeitragsfuss.toPlainString());
        set("uvCarrierBetriebsnummer", s.uvCarrierBetriebsnummer);
        set("uvMembershipNumber", s.uvMembershipNumber);
        set("payoutAccountHolder", s.payoutAccountHolder);
        set("payoutIban", s.payoutIban);
        set("payoutBic", s.payoutBic);
        set("chartOfAccounts", s.chartOfAccounts);
        set("accountWagesTemporary", s.accountWagesTemporary);
        set("accountFlatTax", s.accountFlatTax);
        set("accountLevies", s.accountLevies);
        set("accountWagesPayable", s.accountWagesPayable);
        set("accountTaxPayable", s.accountTaxPayable);
        set("accountSocialPayable", s.accountSocialPayable);
        set("configured", "true");
        mpv5.globals.GlobalSettings.save();
    }

    public static boolean isConfigured() {
        try {
            return Boolean.parseBoolean(get("configured", "false"));
        } catch (Throwable t) {
            return false;
        }
    }

    private static String get(String key, String fallback) {
        if (mpv5.globals.GlobalSettings.hasProperty(P + key)) {
            String v = mpv5.globals.GlobalSettings.getProperty(P + key);
            return v == null || "null".equals(v) ? fallback : v;
        }
        return fallback;
    }

    private static void set(String key, String value) {
        mpv5.globals.GlobalSettings.setProperty(P + key, value == null ? "" : value);
    }

    private static String company(String key) {
        try {
            List<String[]> l = mpv5.globals.CompanyInfo.getProperties().getList();
            for (String[] kv : l) {
                if (kv[0] != null && kv[0].equalsIgnoreCase(key) && kv[1] != null) {
                    return kv[1];
                }
            }
        } catch (Throwable ignored) {
        }
        return "";
    }

    /**
     * @return IBAN and BIC of the first bank account in the company data, or
     * empty strings
     */
    private static String[] companyAccount() {
        try {
            java.util.List<mpv5.utils.export.BankAccount> l = mpv5.utils.export.BankAccount.companyAccounts(SettingsStore::company);
            if (!l.isEmpty()) {
                return new String[]{nz(l.get(0).getIban()), nz(l.get(0).getBic())};
            }
        } catch (Throwable ignored) {
            //no company data
        }
        return new String[]{"", ""};
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String guessChart() {
        try {
            String k = mpv5.globals.GlobalSettings.getProperty("datev.kontenrahmen");
            return "04".equals(k == null ? "" : k.trim()) ? "SKR04" : "SKR03";
        } catch (Throwable t) {
            return "SKR03";
        }
    }
}
