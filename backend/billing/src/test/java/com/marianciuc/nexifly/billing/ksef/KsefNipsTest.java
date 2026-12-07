package com.marianciuc.nexifly.billing.ksef;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class KsefNipsTest {

    @Test
    void digitsDropsSeparatorsAndPlPrefix() {
        assertThat(KsefNips.digits("PL 712-290-34-51")).isEqualTo("7122903451");
        assertThat(KsefNips.digits(" 7122903451 ")).isEqualTo("7122903451");
        assertThat(KsefNips.digits("  ")).isNull();
        assertThat(KsefNips.digits(null)).isNull();
    }

    @Test
    void validChecksOnlyRealNips() {
        String nip = TestNips.random();
        assertThat(KsefNips.valid(nip)).isTrue();
        String wrong = nip.substring(0, 9) + (nip.charAt(9) == '0' ? '1' : '0');
        assertThat(KsefNips.valid(wrong)).isFalse();
        assertThat(KsefNips.valid("123")).isFalse();
        assertThat(KsefNips.valid("1000000000")).isFalse();
        assertThat(KsefNips.valid(null)).isFalse();
    }
}
