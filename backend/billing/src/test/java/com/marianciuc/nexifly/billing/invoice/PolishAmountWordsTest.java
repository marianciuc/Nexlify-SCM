package com.marianciuc.nexifly.billing.invoice;

import java.math.BigDecimal;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;

class PolishAmountWordsTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "0.50|zero złotych 50/100",
            "1.00|jeden złoty 00/100",
            "2.00|dwa złote 00/100",
            "5.00|pięć złotych 00/100",
            "12.00|dwanaście złotych 00/100",
            "22.10|dwadzieścia dwa złote 10/100",
            "101.00|sto jeden złotych 00/100",
            "1000.00|tysiąc złotych 00/100",
            "2287.80|dwa tysiące dwieście osiemdziesiąt siedem złotych 80/100",
            "15867.00|piętnaście tysięcy osiemset sześćdziesiąt siedem złotych 00/100",
            "1234567.89|milion dwieście trzydzieści cztery tysiące pięćset sześćdziesiąt siedem złotych 89/100",
            "-94.71|minus dziewięćdziesiąt cztery złote 71/100"})
    void spellsAmounts(String amount, String words) {
        assertThat(PolishAmountWords.of(new BigDecimal(amount))).isEqualTo(words);
    }
}
