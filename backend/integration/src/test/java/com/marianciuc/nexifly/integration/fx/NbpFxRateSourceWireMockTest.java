package com.marianciuc.nexifly.integration.fx;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.LocalDate;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Contract of the NBP Web API (shape recorded from api.nbp.pl on 2026-12-14) against a WireMock stand-in. */
@WireMockTest
class NbpFxRateSourceWireMockTest {

    private static final String PATH = "/api/exchangerates/rates/A/EUR/2026-12-11/?format=json";
    private static final String BODY = """
            {"table":"A","currency":"euro","code":"EUR","rates":[{"no":"241/A/NBP/2026","effectiveDate":"2026-12-11","mid":4.4788}]}
            """;

    private NbpFxRateSource source(WireMockRuntimeInfo wm) {
        return new NbpFxRateSource(wm.getHttpBaseUrl(), Duration.ofSeconds(2), JsonMapper.builder().build());
    }

    @Test
    void parsesAPublishedRate(WireMockRuntimeInfo wm) {
        wm.getWireMock().register(get(urlEqualTo(PATH)).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json; charset=utf-8").withBody(BODY)));

        FxRate r = source(wm).fetch("EUR", LocalDate.of(2026, 12, 11)).orElseThrow();

        assertThat(r.currency()).isEqualTo("EUR");
        assertThat(r.date()).isEqualTo(LocalDate.of(2026, 12, 11));
        assertThat(r.mid()).isEqualByComparingTo("4.4788");
        assertThat(r.tableNo()).isEqualTo("241/A/NBP/2026");
        wm.getWireMock().verifyThat(1, getRequestedFor(urlEqualTo(PATH)));
        assertThat(source(wm).mode()).isEqualTo("LIVE");
    }

    @Test
    void notFoundMeansNoPublicationThatDay(WireMockRuntimeInfo wm) {
        wm.getWireMock().register(get(urlEqualTo("/api/exchangerates/rates/A/EUR/2026-12-13/?format=json"))
                .willReturn(aResponse().withStatus(404).withBody("404 NotFound - Not Found - Brak danych")));

        assertThat(source(wm).fetch("EUR", LocalDate.of(2026, 12, 13))).isEmpty();
    }

    @Test
    void serverErrorsAndBadBodiesAreUnavailable(WireMockRuntimeInfo wm) {
        NbpFxRateSource source = source(wm);
        wm.getWireMock().register(get(urlEqualTo(PATH)).willReturn(aResponse().withStatus(500)));
        assertThatThrownBy(() -> source.fetch("EUR", LocalDate.of(2026, 12, 11)))
                .isInstanceOf(FxUnavailableException.class).hasMessageContaining("500");

        wm.getWireMock().register(get(urlEqualTo(PATH)).willReturn(aResponse().withStatus(200).withBody("not json")));
        assertThatThrownBy(() -> source.fetch("EUR", LocalDate.of(2026, 12, 11)))
                .isInstanceOf(FxUnavailableException.class).hasMessageContaining("malformed");

        wm.getWireMock().register(get(urlEqualTo(PATH)).willReturn(aResponse().withStatus(200)
                .withBody("{\"code\":\"EUR\",\"rates\":[]}")));
        assertThatThrownBy(() -> source.fetch("EUR", LocalDate.of(2026, 12, 11)))
                .isInstanceOf(FxUnavailableException.class).hasMessageContaining("without a rate");

        wm.getWireMock().register(get(urlEqualTo(PATH)).willReturn(aResponse().withStatus(200)
                .withBody(BODY.replace("2026-12-11", "2026-12-10"))));
        assertThatThrownBy(() -> source.fetch("EUR", LocalDate.of(2026, 12, 11)))
                .isInstanceOf(FxUnavailableException.class).hasMessageContaining("2026-12-10");
    }

    @Test
    void slowAnswerTimesOut(WireMockRuntimeInfo wm) {
        wm.getWireMock().register(get(urlEqualTo(PATH)).willReturn(aResponse().withStatus(200).withBody(BODY)
                .withFixedDelay(1500)));
        NbpFxRateSource impatient = new NbpFxRateSource(wm.getHttpBaseUrl(), Duration.ofMillis(300),
                JsonMapper.builder().build());

        assertThatThrownBy(() -> impatient.fetch("EUR", LocalDate.of(2026, 12, 11)))
                .isInstanceOf(FxUnavailableException.class);
    }

    @Test
    void onlyHttpsOrLoopbackAndOnlyIsoCodes(WireMockRuntimeInfo wm) {
        JsonMapper json = JsonMapper.builder().build();
        assertThatThrownBy(() -> new NbpFxRateSource("http://api.nbp.pl", Duration.ofSeconds(1), json))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("HTTPS");
        assertThat(new NbpFxRateSource("https://api.nbp.pl/", Duration.ofSeconds(1), json).mode()).isEqualTo("LIVE");
        assertThatThrownBy(() -> source(wm).fetch("eur/../x", LocalDate.of(2026, 12, 11)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
