package com.marianciuc.nexifly.inventory.partner;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class NipTest {

    private static final int[] WEIGHTS = {6, 5, 7, 2, 3, 4, 5, 6, 7};

    /** Nine digits plus the check digit computed with the NIP weights; null when the check digit would be 10. */
    static String withCheckDigit(String nine) {
        int sum = 0;
        for (int i = 0; i < 9; i++) {
            sum += (nine.charAt(i) - '0') * WEIGHTS[i];
        }
        int check = sum % 11;
        return check == 10 ? null : nine + check;
    }

    @Test
    void validChecksumAccepted() {
        int accepted = 0;
        for (int n = 100_000_000; n < 100_000_200; n++) {
            String nip = withCheckDigit(Integer.toString(n));
            if (nip != null) {
                assertThat(Nip.isValid(nip)).as(nip).isTrue();
                accepted++;
            }
        }
        assertThat(accepted).isGreaterThan(150);
        assertThat(Nip.isValid("7122903451")).isTrue(); // the seeded Agro-Pol
    }

    @Test
    void invalidChecksumRejected() {
        String nip = withCheckDigit("712290345");
        assertThat(nip).isNotNull();
        char wrong = (char) ('0' + (nip.charAt(9) - '0' + 1) % 10);
        assertThat(Nip.isValid(nip.substring(0, 9) + wrong)).isFalse();
    }

    @Test
    void checkDigitTenRejected() {
        String nine = null;
        for (int n = 100_000_000; n < 100_001_000 && nine == null; n++) {
            String candidate = Integer.toString(n);
            if (withCheckDigit(candidate) == null) {
                nine = candidate;
            }
        }
        assertThat(nine).isNotNull();
        for (char last = '0'; last <= '9'; last++) {
            assertThat(Nip.isValid(nine + last)).isFalse();
        }
    }

    @Test
    void tenDigitsOnly() {
        assertThat(Nip.isValid(null)).isFalse();
        assertThat(Nip.isValid("")).isFalse();
        assertThat(Nip.isValid("712290345")).isFalse();
        assertThat(Nip.isValid("71229034510")).isFalse();
        assertThat(Nip.isValid("712290345a")).isFalse();
        assertThat(Nip.isValid("712-290-34-51")).isFalse();
    }

    @Test
    void normalizeStripsPrefixAndSeparators() {
        assertThat(Nip.normalize(" PL 712-290-34-51 ")).isEqualTo("7122903451");
        assertThat(Nip.normalize("7122903451")).isEqualTo("7122903451");
        assertThat(Nip.normalize("  ")).isNull();
        assertThat(Nip.normalize(null)).isNull();
        assertThat(Nip.normalize("PL")).isNull();
    }
}
