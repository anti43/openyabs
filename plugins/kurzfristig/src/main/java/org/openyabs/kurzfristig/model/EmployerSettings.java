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
package org.openyabs.kurzfristig.model;

import java.math.BigDecimal;

/**
 * Employer settings of the plugin (stored in the YaBS settings of the database,
 * prefix {@code stb.}).
 */
public final class EmployerSettings {

    public static final String CHURCH_SIMPLIFIED = "SIMPLIFIED";
    public static final String CHURCH_PROOF = "PROOF";

    public String employerName = "";
    public String employerStreet = "";
    public String employerZip = "";
    public String employerCity = "";
    /**
     * Betriebsnummer of the employer (8 digits, Bundesagentur für Arbeit)
     */
    public String betriebsnummer = "";
    /**
     * Steuernummer of the Betriebsstätte (Lohnsteuer-Anmeldung)
     */
    public String taxNumber = "";
    public String taxOffice = "";
    /**
     * employees for the U1 procedure (at most 30)
     */
    public int employeeCount = 1;
    /**
     * private household: no Insolvenzgeldumlage
     */
    public boolean privateHousehold;
    /**
     * church tax for the flat tax: simplified procedure (all employees,
     * reduced rate of the state) or proof procedure (only members, full rate)
     */
    public String churchTaxProcedure = CHURCH_SIMPLIFIED;
    /**
     * rate of the flat church tax in the simplified procedure (depends on the
     * state, e.g. 0.05 – 0.07)
     */
    public BigDecimal flatChurchTaxRate = new BigDecimal("0.05");
    /**
     * Beitragsfuß of the Berufsgenossenschaft for the estimate
     */
    public BigDecimal bgBeitragsfuss = BigDecimal.ZERO;
    /**
     * Betriebsnummer of the accident insurer (Berufsgenossenschaft), for the
     * annual UV report
     */
    public String uvCarrierBetriebsnummer = "";
    /**
     * membership number (Unternehmernummer / Mitgliedsnummer) at the accident
     * insurer
     */
    public String uvMembershipNumber = "";
    /**
     * account the net payouts are transferred from (SEPA credit transfer)
     */
    public String payoutAccountHolder = "";
    public String payoutIban = "";
    public String payoutBic = "";
    /**
     * SKR03 or SKR04
     */
    public String chartOfAccounts = "SKR03";
    public String accountWagesTemporary = "4190";
    public String accountFlatTax = "4199";
    public String accountLevies = "4130";
    public String accountWagesPayable = "1740";
    public String accountTaxPayable = "1741";
    public String accountSocialPayable = "1742";

    /**
     * Sets the default accounts of the chart.
     *
     * @param chart SKR03 or SKR04
     */
    public void applyChartDefaults(String chart) {
        if ("SKR04".equalsIgnoreCase(chart)) {
            chartOfAccounts = "SKR04";
            accountWagesTemporary = "6030";
            accountFlatTax = "6040";
            accountLevies = "6110";
            accountWagesPayable = "3720";
            accountTaxPayable = "3730";
            accountSocialPayable = "3740";
        } else {
            chartOfAccounts = "SKR03";
            accountWagesTemporary = "4190";
            accountFlatTax = "4199";
            accountLevies = "4130";
            accountWagesPayable = "1740";
            accountTaxPayable = "1741";
            accountSocialPayable = "1742";
        }
    }

    public boolean simplifiedChurchTax() {
        return !CHURCH_PROOF.equalsIgnoreCase(churchTaxProcedure);
    }
}
