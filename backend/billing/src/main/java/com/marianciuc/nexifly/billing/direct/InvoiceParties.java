package com.marianciuc.nexifly.billing.direct;

import java.util.ArrayList;
import java.util.List;

import com.marianciuc.nexifly.billing.ksef.fa3.Fa3Schema;
import com.marianciuc.nexifly.commons.error.FieldViolation;

/**
 * The party data an invoice needs for its FA(3) document, checked before a number is taken so that a gap in the
 * company profile or the customer's master data is reported field by field (422) instead of as XSD output. Pure.
 *
 * <ul>
 *   <li>Seller: name; NIP of 10 digits with a valid check digit (after dropping spaces, dashes and a {@code PL}
 *       prefix); an address (street, or the profile's one-line address — FA(3) {@code AdresL1}); a country FA(3)
 *       knows.</li>
 *   <li>Buyer: name; a NIP, when there is one, of the form FA(3) accepts for a Polish NIP; a country, when there is
 *       one, that FA(3) knows (case-insensitive).</li>
 * </ul>
 */
final class InvoiceParties {

    private static final int[] NIP_WEIGHTS = {6, 5, 7, 2, 3, 4, 5, 6, 7};
    /** {@code etd:TNrNIP}. */
    private static final String NIP_PATTERN = "[1-9]((\\d[1-9])|([1-9]\\d))\\d{7}";

    private InvoiceParties() {
    }

    static void checkSeller(String name, String nip, String street, String oneLineAddress, String country) {
        List<FieldViolation> errors = new ArrayList<>();
        String code = DirectInvoiceErrors.SELLER_DATA_INVALID;
        if (blank(name)) {
            errors.add(new FieldViolation("seller.name", code, "The company profile has no name"));
        }
        String digits = Fa3Mapper.nip(nip);
        if (digits == null) {
            errors.add(new FieldViolation("seller.nip", code, "The company profile has no NIP"));
        } else if (!validNip(digits)) {
            errors.add(new FieldViolation("seller.nip", code, "The company's NIP " + nip
                    + " is not a valid Polish NIP (10 digits with a valid check digit)"));
        }
        if (blank(street) && blank(oneLineAddress)) {
            errors.add(new FieldViolation("seller.street", code, "The company profile has no address"));
        }
        if (!knownCountry(country)) {
            errors.add(new FieldViolation("seller.country", code, "Country code " + country
                    + " is not an ISO 3166-1 alpha-2 code FA(3) accepts"));
        }
        if (!errors.isEmpty()) {
            throw DirectInvoiceErrors.sellerDataInvalid(errors);
        }
    }

    static void checkBuyer(String name, String nip, String country) {
        List<FieldViolation> errors = new ArrayList<>();
        String code = DirectInvoiceErrors.BUYER_DATA_INVALID;
        if (blank(name)) {
            errors.add(new FieldViolation("buyer.name", code, "The customer has no name"));
        }
        String digits = Fa3Mapper.nip(nip);
        if (digits != null && !digits.matches(NIP_PATTERN)) {
            errors.add(new FieldViolation("buyer.nip", code, "The customer's NIP " + nip
                    + " is not a Polish NIP of 10 digits"));
        }
        if (!knownCountry(country)) {
            errors.add(new FieldViolation("buyer.country", code, "Country code " + country
                    + " is not an ISO 3166-1 alpha-2 code FA(3) accepts"));
        }
        if (!errors.isEmpty()) {
            throw DirectInvoiceErrors.buyerDataInvalid(errors);
        }
    }

    /** 10 digits matching {@code TNrNIP}, check digit = Σ weight × digit mod 11 (10 is never issued). */
    static boolean validNip(String digits) {
        if (digits == null || !digits.matches(NIP_PATTERN)) {
            return false;
        }
        int sum = 0;
        for (int i = 0; i < 9; i++) {
            sum += NIP_WEIGHTS[i] * (digits.charAt(i) - '0');
        }
        return sum % 11 == digits.charAt(9) - '0';
    }

    /** Blank means "not given" (the builder then writes {@code PL} for an address); otherwise it must be known. */
    private static boolean knownCountry(String country) {
        String c = Fa3Mapper.country(country);
        return c == null || Fa3Schema.countryCodes().contains(c);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
