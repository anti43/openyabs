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
package org.openyabs.kurzfristig.calc;

import java.math.BigInteger;
import java.time.LocalDate;
import java.util.Locale;
import org.openyabs.kurzfristig.model.Employee;

/**
 * Format and check-digit checks of identification numbers (Steuer-ID,
 * Versicherungsnummer, IBAN) and plausibility of the master data.
 */
public final class MasterDataValidator {

    private MasterDataValidator() {
    }

    /**
     * Steuerliche Identifikationsnummer: 11 digits, first digit not 0, check
     * digit according to ISO 7064 MOD 11,10.
     *
     * @param id
     * @return true if valid
     */
    public static boolean isValidTaxId(String id) {
        String s = id == null ? "" : id.replaceAll("\\s", "");
        if (!s.matches("\\d{11}") || s.charAt(0) == '0') {
            return false;
        }
        int product = 10;
        for (int i = 0; i < 10; i++) {
            int sum = (Character.digit(s.charAt(i), 10) + product) % 10;
            if (sum == 0) {
                sum = 10;
            }
            product = (sum * 2) % 11;
        }
        int check = 11 - product;
        if (check == 10) {
            check = 0;
        }
        return check == Character.digit(s.charAt(10), 10);
    }

    /**
     * Versicherungsnummer of the German pension insurance: 2 digits area, 6
     * digits birth date (TTMMJJ), initial letter of the birth name, 2 digits
     * serial number, check digit.
     *
     * @param nr
     * @return true if valid
     */
    public static boolean isValidSvNumber(String nr) {
        String s = nr == null ? "" : nr.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
        if (!s.matches("\\d{8}[A-Z]\\d{3}")) {
            return false;
        }
        int letter = s.charAt(8) - 'A' + 1;
        String digits = s.substring(0, 8) + String.format("%02d", letter) + s.substring(9, 11);
        int[] weights = {2, 1, 2, 5, 7, 1, 2, 1, 2, 1, 2, 1};
        int sum = 0;
        for (int i = 0; i < 12; i++) {
            int p = Character.digit(digits.charAt(i), 10) * weights[i];
            sum += p / 10 + p % 10;
        }
        return sum % 10 == Character.digit(s.charAt(11), 10);
    }

    /**
     * IBAN check (ISO 13616, mod 97).
     *
     * @param iban
     * @return true if valid
     */
    public static boolean isValidIban(String iban) {
        String s = iban == null ? "" : iban.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
        if (!s.matches("[A-Z]{2}\\d{2}[A-Z0-9]{10,30}")) {
            return false;
        }
        if (s.startsWith("DE") && s.length() != 22) {
            return false;
        }
        String r = s.substring(4) + s.substring(0, 4);
        StringBuilder num = new StringBuilder();
        for (char c : r.toCharArray()) {
            num.append(Character.isDigit(c) ? String.valueOf(c) : String.valueOf(c - 'A' + 10));
        }
        return new BigInteger(num.toString()).mod(BigInteger.valueOf(97)).intValue() == 1;
    }

    /**
     * BIC / SWIFT code check (ISO 9362 / pain.001 BICFIDec2014Identifier: 8 or 11 characters).
     *
     * @param bic
     * @return true if valid
     */
    public static boolean isValidBic(String bic) {
        String s = bic == null ? "" : bic.replaceAll("\\s", "").toUpperCase(Locale.ROOT);
        return s.matches("[A-Z0-9]{4}[A-Z]{2}[A-Z0-9]{2}([A-Z0-9]{3})?");
    }

    /**
     * Checks the master data of an employee.
     *
     * @param e
     * @param on the day of the check (age)
     * @return the findings
     */
    public static CheckResult check(Employee e, LocalDate on) {
        CheckResult r = new CheckResult();
        if (e.firstName == null || e.firstName.isBlank() || e.lastName == null || e.lastName.isBlank()) {
            r.add(Finding.error("MD_NAME", "Vor- und Nachname sind Pflichtangaben."));
        }
        if (e.birthDate == null) {
            r.add(Finding.error("MD_BIRTHDATE", "Das Geburtsdatum ist eine Pflichtangabe (DEÜV-Meldung)."));
        }
        if (e.street == null || e.street.isBlank() || e.zip == null || e.zip.isBlank() || e.city == null || e.city.isBlank()) {
            r.add(Finding.error("MD_ADDRESS", "Die Anschrift ist eine Pflichtangabe."));
        }
        if (e.taxId == null || e.taxId.isBlank()) {
            r.add(Finding.warning("MD_TAXID_MISSING", "Steuer-ID fehlt: für ELStAM zwingend, bei Pauschalierung für das Lohnkonto empfohlen."));
        } else if (!isValidTaxId(e.taxId)) {
            r.add(Finding.error("MD_TAXID_INVALID", "Die Steuer-ID '" + e.taxId + "' ist ungültig (11 Ziffern, Prüfziffer)."));
        }
        if (e.svNumber == null || e.svNumber.isBlank()) {
            r.add(Finding.warning("MD_SVNR_MISSING", "Versicherungsnummer fehlt: Geburtsdaten in der DEÜV-Anmeldung angeben, die Vergabe erfolgt über die Minijob-Zentrale."));
        } else if (!isValidSvNumber(e.svNumber)) {
            r.add(Finding.error("MD_SVNR_INVALID", "Die Versicherungsnummer '" + e.svNumber + "' ist ungültig (Format 12 Zeichen, Prüfziffer)."));
        } else if (e.birthDate != null) {
            String sv = e.svNumber.replaceAll("\\s", "");
            String ddmmyy = String.format("%02d%02d%02d", e.birthDate.getDayOfMonth(), e.birthDate.getMonthValue(), e.birthDate.getYear() % 100);
            String part = sv.substring(2, 8);
            //the day may be increased by 50 for a second number with the same data
            int day = Integer.parseInt(part.substring(0, 2));
            String normalized = String.format("%02d", day > 50 ? day - 50 : day) + part.substring(2);
            if (!normalized.equals(ddmmyy)) {
                r.add(Finding.warning("MD_SVNR_BIRTHDATE", "Das Geburtsdatum in der Versicherungsnummer passt nicht zum Geburtsdatum."));
            }
        }
        if (e.iban != null && !e.iban.isBlank() && !isValidIban(e.iban)) {
            r.add(Finding.error("MD_IBAN_INVALID", "Die IBAN '" + e.iban + "' ist ungültig."));
        }
        if (e.bic != null && !e.bic.isBlank() && !isValidBic(e.bic)) {
            r.add(Finding.error("MD_BIC_INVALID", "Die BIC '" + e.bic + "' ist ungültig."));
        }
        int age = e.ageOn(on);
        if (e.under18NoTraining && age >= 18) {
            r.add(Finding.error("MD_UNDER18_FLAG", "'Unter 18 ohne Berufsabschluss' ist gesetzt, die Person ist aber " + age
                    + " Jahre alt: die Ausnahme vom Mindestlohn gilt nicht."));
        }
        if (e.churchTaxLiable && (e.churchTaxRate == null || e.churchTaxRate.signum() <= 0)) {
            r.add(Finding.warning("MD_CHURCH_RATE", "Kirchensteuerpflicht ist gesetzt, aber kein Kirchensteuersatz (8 % / 9 %) hinterlegt."));
        }
        if (e.healthInsuranceType == null || e.healthInsurer == null || e.healthInsurer.isBlank()) {
            r.add(Finding.warning("MD_HEALTH_INSURANCE", "Angaben zur Krankenversicherung fehlen: seit 2022 Pflichtangabe in der Anmeldung kurzfristig Beschäftigter."));
        }
        return r;
    }
}
