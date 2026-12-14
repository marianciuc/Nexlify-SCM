package com.marianciuc.nexifly.rfq.service;

import com.marianciuc.nexifly.commons.http.InternalHttpProperties;
import com.marianciuc.nexifly.commons.http.InternalRestClients;
import com.marianciuc.nexifly.commons.http.InternalTokenProvider;
import com.marianciuc.nexifly.rfq.domain.Bid;
import com.marianciuc.nexifly.rfq.domain.Cents;
import com.marianciuc.nexifly.rfq.domain.DeliveryEstimator;
import com.marianciuc.nexifly.rfq.domain.Directory.Company;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static com.marianciuc.nexifly.rfq.service.RfqFixtures.A;
import static com.marianciuc.nexifly.rfq.service.RfqFixtures.BUYER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * Note 23 §4.1: bid delivery quoted by logistic {@code POST /api/v1/logistics/quotes}; timeout / error / no price →
 * {@link DeliveryEstimator} flagged {@code estimated}.
 */
class DeliveryQuotesTest {

    static final String QUOTES = "http://logistic/api/v1/logistics/quotes";
    static final String LOC = "6f1d1f6e-1111-4b4b-9c9c-000000000001";

    final RestClient.Builder builder = RestClient.builder().baseUrl("http://logistic");
    final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    HttpServer http;

    @AfterEach
    void stop() {
        if (http != null) {
            http.stop(0);
        }
    }

    static Company seller() {
        return new Company(A, "Agro-Pol", "Agro-Pol sp. z o.o.", "Szczecin", null, false, true, true, false, 80.0,
                null, null, null, true, List.of(), null, null, null, null);
    }

    static Company buyer() {
        return new Company(BUYER, "Polfarm", "Polfarm S.A.", "Warszawa", null, true, false, true, false, null,
                null, null, null, true, List.of(), LOC, "Magazyn", "ul. Portowa 1", "Gdynia");
    }

    static DeliveryQuotes.Request request(String locationId) {
        // 6 800.00 + 1 836.00 PLN of goods → 2 pallets
        return new DeliveryQuotes.Request(seller(), buyer(), "wh-1", locationId, List.of(
                new DeliveryQuotes.Line("L1", "offer-1", BigDecimal.valueOf(400), 680_000),
                new DeliveryQuotes.Line("L2", "offer-2", BigDecimal.valueOf(120), 183_600)));
    }

    static Bid.Delivery estimate() {
        return DeliveryEstimator.quote("Szczecin", "Gdynia", List.of(new DeliveryEstimator.LineValue("L1", 680_000),
                new DeliveryEstimator.LineValue("L2", 183_600)));
    }

    @Test
    void logisticQuoteIsTheBidDeliveryWithItsIdAndSplit() {
        server.expect(requestTo(QUOTES)).andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.sellerCompanyId").value(A.toString()))
                .andExpect(jsonPath("$.buyerCompanyId").value(BUYER.toString()))
                .andExpect(jsonPath("$.pickupWarehouseId").value("wh-1"))
                .andExpect(jsonPath("$.dropOff.locationId").value(LOC))
                .andExpect(jsonPath("$.dropOff.address").value("ul. Portowa 1, Gdynia"))
                .andExpect(jsonPath("$.lines[0].offerId").value("offer-1"))
                .andExpect(jsonPath("$.lines[1].qty").value(120))
                .andExpect(jsonPath("$.totalWeightKg").value(1200.0))
                .andRespond(withSuccess("""
                        {"quoteId":"q-91","priceNet":"412.37","soloCostNet":"428.40","km":371,
                         "quoteSource":"GRAPHHOPPER","vehicleType":"SOLO_7T"}""", MediaType.APPLICATION_JSON));

        Bid.Delivery d = new DeliveryQuotes(builder.build()).quote(request(null));
        server.verify();

        assertThat(d.estimated()).isFalse();
        assertThat(d.quoteId()).isEqualTo("q-91");
        assertThat(d.source()).isEqualTo("GRAPHHOPPER");
        assertThat(d.total()).isEqualTo("412.37");
        assertThat(d.transport()).isEqualTo("412.37");
        assertThat(d.fuelSurcharge()).isEqualTo("0.00");
        assertThat(d.windowFee()).isEqualTo("0.00");
        assertThat(d.distanceKm()).isEqualTo(371);
        assertThat(d.pallets()).isEqualTo(2);
        assertThat(d.base()).isEqualTo("247.42");
        long split = Cents.of(d.base()) + d.perLine().values().stream().mapToLong(Cents::of).sum();
        assertThat(split).isEqualTo(41_237L);
    }

    @Test
    void tenderLocationWinsOverTheBuyerDefaultAndLegacyPlaceholderIsNotSent() {
        assertThat(DeliveryQuotes.body(request("loc-tender"), List.of()).get("dropOff"))
                .asString().contains("locationId=loc-tender");
        assertThat(DeliveryQuotes.body(request(BuyerRfqService.LEGACY_LOCATION), List.of()).get("dropOff"))
                .asString().contains("locationId=" + LOC);
    }

    @Test
    void logisticErrorFallsBackToTheEstimate() {
        server.expect(requestTo(QUOTES)).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE));
        Bid.Delivery d = new DeliveryQuotes(builder.build()).quote(request(null));
        server.verify();
        assertThat(d.estimated()).isTrue();
        assertThat(d.quoteId()).isNull();
        assertThat(d.source()).isEqualTo(DeliveryEstimator.SOURCE);
        assertThat(d).isEqualTo(estimate());
    }

    @Test
    void answerWithoutPriceFallsBackToTheEstimate() {
        server.expect(requestTo(QUOTES)).andRespond(withSuccess("{\"quoteId\":\"q-1\"}", MediaType.APPLICATION_JSON));
        Bid.Delivery d = new DeliveryQuotes(builder.build()).quote(request(null));
        assertThat(d.estimated()).isTrue();
        assertThat(d.total()).isEqualTo(estimate().total());
    }

    @Test
    void disabledOrNoLinesNeverCallsLogistic() {
        InternalRestClients clients = mock(InternalRestClients.class);
        DeliveryQuotes off = new DeliveryQuotes(clients, "http://logistic", false, Duration.ofSeconds(2));
        verify(clients, never()).builder();
        assertThat(off.quote(request(null)).estimated()).isTrue();
        assertThat(new DeliveryQuotes(builder.build()).quote(new DeliveryQuotes.Request(seller(), buyer(), "", null,
                List.of())).estimated()).isTrue();
        server.verify();
    }

    InternalRestClients realClients() {
        InternalTokenProvider tokens = mock(InternalTokenProvider.class);
        when(tokens.accessToken()).thenReturn("system-token");
        return new InternalRestClients(RestClient::builder, tokens,
                new InternalHttpProperties(Duration.ofSeconds(5), Duration.ofSeconds(5)));
    }

    String start(int delayMs, AtomicReference<String> auth) throws Exception {
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/api/v1/logistics/quotes", ex -> {
            auth.set(ex.getRequestHeaders().getFirst("Authorization"));
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] body = "{\"quoteId\":\"q-7\",\"priceNet\":\"300.00\",\"km\":120,\"quoteSource\":\"HAVERSINE\"}"
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            try {
                ex.sendResponseHeaders(200, body.length);
                ex.getResponseBody().write(body);
            } catch (java.io.IOException ignored) {
                // client gave up (timeout test)
            }
            ex.close();
        });
        http.start();
        return "http://127.0.0.1:" + http.getAddress().getPort();
    }

    @Test
    void realClientSendsTheSystemTokenOutsideARequest() throws Exception {
        AtomicReference<String> auth = new AtomicReference<>();
        String url = start(0, auth);
        Bid.Delivery d = new DeliveryQuotes(realClients(), url, true, Duration.ofSeconds(2)).quote(request(null));
        assertThat(d.estimated()).isFalse();
        assertThat(d.quoteId()).isEqualTo("q-7");
        assertThat(d.total()).isEqualTo("300.00");
        assertThat(auth.get()).isEqualTo("Bearer system-token");
    }

    @Test
    void slowLogisticTimesOutIntoTheEstimate() throws Exception {
        String url = start(1_500, new AtomicReference<>());
        long t0 = System.nanoTime();
        Bid.Delivery d = new DeliveryQuotes(realClients(), url, true, Duration.ofMillis(200)).quote(request(null));
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertThat(d.estimated()).isTrue();
        assertThat(d).isEqualTo(estimate());
        assertThat(ms).isLessThan(1_200);
    }

    @Test
    void bidStoredBeforeTheLogisticQuoteReadsAsEstimated() {
        Bid.Delivery legacy = JsonMapper.builder().build().readValue("""
                {"pallets":2,"distanceKm":371,"transport":"148.72","fuelSurchargePct":9,"fuelSurcharge":"13.38",
                 "window":"8:00–12:00","windowFee":"43.92","total":"206.02","base":"123.61","perLine":{"L1":"82.41"}}""",
                Bid.Delivery.class);
        assertThat(legacy.estimated()).isTrue();
        assertThat(legacy.source()).isEqualTo(DeliveryEstimator.SOURCE);
        assertThat(legacy.quoteId()).isNull();
    }
}
