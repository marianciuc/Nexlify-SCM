package com.marianciuc.nexifly.commons.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;

import com.marianciuc.nexifly.commons.web.PageResponse;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class MoneyTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void serializesAmountAsDecimalString() {
        assertThat(mapper.writeValueAsString(Money.pln("12480")))
                .isEqualTo("{\"amount\":\"12480.00\",\"currency\":\"PLN\"}");
        assertThat(mapper.writeValueAsString(new Money(new BigDecimal("1E+3"), "EUR")))
                .isEqualTo("{\"amount\":\"1000.00\",\"currency\":\"EUR\"}");
    }

    @Test
    void deserializesFromStringOrNumber() {
        assertThat(mapper.readValue("{\"amount\":\"12.345\",\"currency\":\"PLN\"}", Money.class))
                .isEqualTo(Money.pln("12.35"));
        assertThat(mapper.readValue("{\"amount\":7.5,\"currency\":\"PLN\"}", Money.class).amount())
                .isEqualByComparingTo("7.50");
    }

    @Test
    void arithmeticKeepsCurrency() {
        assertThat(Money.pln("10.10").plus(Money.pln("0.90"))).isEqualTo(Money.pln("11"));
        assertThatThrownBy(() -> Money.pln("1").plus(Money.of("1", "EUR"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void pageEnvelopeMatchesFrontendShape() {
        String json = mapper.writeValueAsString(PageResponse.of(java.util.List.of("a"), 0, 20, 41));
        assertThat(json).isEqualTo("{\"content\":[\"a\"],\"page\":0,\"size\":20,\"totalElements\":41,\"totalPages\":3}");
    }
}
