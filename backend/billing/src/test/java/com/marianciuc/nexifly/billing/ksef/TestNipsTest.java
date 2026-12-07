package com.marianciuc.nexifly.billing.ksef;

import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TestNipsTest {

    @RepeatedTest(50)
    void randomNipIsChecksumValidAndMatchesTheXsdPattern() {
        String nip = TestNips.random();
        assertThat(TestNips.isValid(nip)).isTrue();
        assertThat(nip).matches("[1-9]((\\d[1-9])|([1-9]\\d))\\d{7}");
    }

    @Test
    void knownChecksums() {
        // 123456785 → weighted sum mod 11 = 4
        assertThat(TestNips.isValid("1234567854")).isTrue();
        assertThat(TestNips.isValid("1234567855")).isFalse();
        // 100000016 → check digit 10, which no NIP carries
        assertThat(TestNips.isValid("1000000160")).isFalse();
        assertThat(TestNips.isValid("52658776")).isFalse();
    }
}
