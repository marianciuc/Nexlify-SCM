package com.marianciuc.nexifly.integration.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.marianciuc.nexifly.commons.http.InternalRestClients;
import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.domain.DomainResult.Status;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/** Note 24 §5.3: PRICE → inventory offer re-price by external SKU, LOCATION → users company locations upsert. */
class HttpDomainGatewayReferenceDataTest {

    static final UUID ACTING = UUID.fromString("00000000-0000-0000-0000-000000000020");
    static final ActingCompany COMPANY = new ActingCompany(ACTING, null, null, null);
    static final String LOCATIONS = "http://users:8081/api/v1/companies/" + ACTING + "/locations";

    final RestClient.Builder systemBuilder = RestClient.builder();
    final MockRestServiceServer server = MockRestServiceServer.bindTo(systemBuilder).build();
    final RestClient.Builder userBuilder = RestClient.builder();
    final MockRestServiceServer userServer = MockRestServiceServer.bindTo(userBuilder).build();
    final HttpDomainGateway gateway = gateway();

    HttpDomainGateway gateway() {
        InternalRestClients clients = mock(InternalRestClients.class);
        when(clients.systemBuilder()).thenReturn(systemBuilder);
        when(clients.builder()).thenReturn(userBuilder);
        IntegrationProperties props = new IntegrationProperties("http://inventory:8083", "http://orders:8082",
                "http://billing:8085", "http://users:8081", null, null, null, null, null);
        return new HttpDomainGateway(props, JsonMapper.builder().build(), clients);
    }

    static Map<String, String> location(String knownId) {
        Map<String, String> n = new LinkedHashMap<>();
        n.put("externalCode", "MAG-1");
        n.put("name", "Magazyn");
        n.put("street", "ul. A 1");
        n.put("postalCode", "00-001");
        n.put("city", "Warszawa");
        n.put("lat", "52.23");
        n.put("lng", "21.01");
        n.put("liftRequired", "true");
        if (knownId != null) {
            n.put(DomainGateway.KNOWN_INTERNAL_ID, knownId);
        }
        return n;
    }

    @Test
    void priceRowUsesTheInventoryPriceEndpointOfTheExternalSku() {
        server.expect(requestTo("http://inventory:8083/api/v1/catalog/offers/by-external/ON%204471/price"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(header("X-Acting-Company-Id", ACTING.toString()))
                .andExpect(header("Idempotency-Key", "ik-1"))
                .andExpect(content().json("{\"price\":\"17.20\",\"currency\":\"PLN\",\"moq\":40}",
                        org.springframework.test.json.JsonCompareMode.STRICT))
                .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"offerId\":\"of-1\",\"outcome\":\"UPDATED\"}"));

        DomainResult r = gateway.apply("PRICE", COMPANY, "ON 4471",
                Map.of("externalSku", "ON 4471", "netPrice", "17.20", "moq", "40"), "ik-1");

        assertThat(r).isEqualTo(DomainResult.applied(200, false, "of-1"));
        server.verify();
    }

    @Test
    void unknownSkuOfAPriceRowIsReportedAsPriceOfferUnknown() {
        server.expect(requestTo("http://inventory:8083/api/v1/catalog/offers/by-external/X-1/price"))
                .andExpect(content().json("{\"price\":\"1.00\",\"currency\":\"PLN\",\"moq\":null}",
                        org.springframework.test.json.JsonCompareMode.STRICT))
                .andRespond(withStatus(HttpStatus.NOT_FOUND).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":\"OFFER_UNKNOWN\",\"detail\":\"No offer of this seller with SKU X-1\"}"));

        DomainResult r = gateway.apply("PRICE", COMPANY, "X-1", Map.of("externalSku", "X-1", "netPrice", "1.00"), "k");

        assertThat(r.status()).isEqualTo(Status.REJECTED);
        assertThat(r.code()).isEqualTo("PRICE_OFFER_UNKNOWN");
        assertThat(r.detail()).isNull();
        server.verify();
    }

    @Test
    void marginBelowMinimumKeepsItsCodeWithTheMinimumPrice() {
        server.expect(requestTo("http://inventory:8083/api/v1/catalog/offers/by-external/A-1/price"))
                .andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":\"MARGIN_BELOW_MIN\",\"detail\":\"[{\\\"offerId\\\":\\\"o\\\",\\\"marginPct\\\":2.1,"
                                + "\\\"minPrice\\\":\\\"18.10\\\"}]\"}"));

        DomainResult r = gateway.apply("PRICE", COMPANY, "A-1", Map.of("externalSku", "A-1", "netPrice", "17.20"), "k");

        assertThat(r.code()).isEqualTo("MARGIN_BELOW_MIN");
        assertThat(r.detail()).isEqualTo("18.10");
        server.verify();
    }

    @Test
    void otherPriceRejectionsAndOutagesPassThrough() {
        DomainResult invalid = new DomainResult(Status.REJECTED, 400, false, null, "VALIDATION_FAILED", "price");
        assertThat(HttpDomainGateway.priceOutcome(invalid)).isSameAs(invalid);
        DomainResult margin = new DomainResult(Status.REJECTED, 422, false, null, "MARGIN_BELOW_MIN", null);
        assertThat(HttpDomainGateway.priceOutcome(margin).detail()).isNull();
        DomainResult down = DomainResult.unavailable(503, "HTTP 503");
        assertThat(HttpDomainGateway.priceOutcome(down)).isSameAs(down);
        assertThat(HttpDomainGateway.priceOutcome(DomainResult.applied(201, true, "of")).created()).isFalse();
    }

    @Test
    void gtinLookupAsksInventoryForOffersOfTheSeller() {
        String seller = "2d8e4c0a-0000-4000-8000-000000000002";
        userServer.expect(requestTo("http://inventory:8083/api/v1/catalog/offers/by-gtin/5901234123457?sellerId="
                        + seller))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Acting-Company-Id", ACTING.toString()))
                .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON)
                        .body("[{\"id\":\"of-1\",\"sellerId\":\"" + seller + "\",\"status\":\"ACTIVE\"}]"));
        userServer.expect(requestTo("http://inventory:8083/api/v1/catalog/offers/by-gtin/5901234123457"))
                .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON).body("[]"));

        assertThat(gateway.offersByGtin(COMPANY, "5901234123457", seller))
                .containsExactly(Map.of("id", "of-1", "sellerId", seller, "status", "ACTIVE"));
        assertThat(gateway.offersByGtin(COMPANY, "5901234123457", null)).isEmpty();
        userServer.verify();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> gateway.offersByGtin(COMPANY, "59x", null))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> gateway.offersByGtin(COMPANY, "5901234123457", "x"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void newLocationIsPostedToTheActingCompanyAndCountsAsCreated() {
        server.expect(requestTo(LOCATIONS))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Acting-Company-Id", ACTING.toString()))
                .andExpect(content().json("{\"id\":null,\"name\":\"Magazyn\",\"street\":\"ul. A 1\","
                        + "\"postalCode\":\"00-001\",\"city\":\"Warszawa\",\"contact\":null,\"window\":null,"
                        + "\"liftRequired\":true,\"geo\":{\"lat\":52.23,\"lng\":21.01},\"externalCode\":\"MAG-1\","
                        + "\"source\":\"IMPORT\"}", org.springframework.test.json.JsonCompareMode.STRICT))
                .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"id\":\"loc-1\",\"name\":\"Magazyn\"}"));

        DomainResult r = gateway.apply("LOCATION", COMPANY, "MAG-1", location(null), "ik");

        assertThat(r).isEqualTo(DomainResult.applied(200, true, "loc-1"));
        server.verify();
    }

    @Test
    void knownLocationIsUpsertedByIdAndCountsAsUpdated() {
        server.expect(requestTo(LOCATIONS))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"id\":\"loc-1\",\"externalCode\":\"MAG-1\"}"))
                .andRespond(withStatus(HttpStatus.OK));

        DomainResult r = gateway.apply("LOCATION", COMPANY, "MAG-1", location("loc-1"), "ik");

        assertThat(r).isEqualTo(DomainResult.applied(200, false, "loc-1"));
        server.verify();
    }

    @Test
    void locationRejectionIsKept() {
        server.expect(requestTo(LOCATIONS))
                .andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":\"POSTAL_CODE_INVALID\",\"detail\":\"Postal code must be NN-NNN\"}"));

        DomainResult r = gateway.apply("LOCATION", COMPANY, "MAG-1", location(null), "ik");

        assertThat(r.status()).isEqualTo(Status.REJECTED);
        assertThat(r.code()).isEqualTo("POSTAL_CODE_INVALID");
    }

    @Test
    void ordersStillGoToTheOrdersImportEndpoint() {
        server.expect(requestTo("http://orders:8082/api/v1/orders/imports"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(content().json("{\"externalId\":\"ZAM-1\",\"source\":\"IMPORT\",\"fields\":{\"nr\":\"ZAM-1\"}}"))
                .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"orderId\":\"o-1\",\"outcome\":\"CREATED\"}"));

        DomainResult r = gateway.apply("ORDERS", COMPANY, "ZAM-1", Map.of("nr", "ZAM-1"), "ik");

        assertThat(r).isEqualTo(DomainResult.applied(201, true, "o-1"));
        server.verify();
    }

    @Test
    void contractPriceIsPostedAsOrdersPriceAgreement() {
        server.expect(requestTo("http://orders:8082/api/v1/orders/price-agreements"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-Acting-Company-Id", ACTING.toString()))
                .andExpect(content().json("{\"buyerCompanyId\":\"b-1\",\"offerId\":\"of-1\",\"agreedPriceNet\":\"16.10\","
                        + "\"minQty\":10,\"validFrom\":\"2026-12-01\",\"validTo\":\"2026-12-31\","
                        + "\"externalRef\":\"ON-4471@5260250995\"}", org.springframework.test.json.JsonCompareMode.STRICT))
                .andRespond(withStatus(HttpStatus.CREATED).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"outcome\":\"CREATED\",\"agreement\":{\"id\":\"pa-1\"},\"superseded\":[]}"));
        Map<String, String> n = new LinkedHashMap<>(Map.of("externalSku", "ON-4471", "netPrice", "16.10",
                "contractor", "5260250995", "validFrom", "2026-12-01", "validTo", "2026-12-31", "minQty", "10"));
        n.put(DomainGateway.KNOWN_BUYER_ID, "b-1");
        n.put(DomainGateway.KNOWN_OFFER_ID, "of-1");

        DomainResult r = gateway.apply("PRICE", COMPANY, "ON-4471@5260250995", n, "ik");

        assertThat(r.status()).isEqualTo(Status.APPLIED);
        assertThat(r.created()).isTrue();
        server.verify();
    }

    @Test
    void agreementDefaultsAndUnknownOfferMapping() {
        Map<String, String> n = Map.of("netPrice", "1.00", DomainGateway.KNOWN_BUYER_ID, "b",
                DomainGateway.KNOWN_OFFER_ID, "o");
        assertThat(HttpDomainGateway.agreementBody("X", n)).containsEntry("minQty", 1)
                .doesNotContainKeys("validFrom", "validTo");
        DomainResult unknown = new DomainResult(Status.REJECTED, 422, false, null, "CATALOG_OFFER_UNKNOWN", "x");
        assertThat(HttpDomainGateway.postOutcome("PRICE_AGREEMENT", n, unknown).code()).isEqualTo("PRICE_OFFER_UNKNOWN");
        DomainResult overlap = new DomainResult(Status.REJECTED, 409, false, null, "PRICE_AGREEMENT_OVERLAP", "x");
        assertThat(HttpDomainGateway.postOutcome("PRICE_AGREEMENT", n, overlap)).isSameAs(overlap);
        assertThat(HttpDomainGateway.postOutcome("ORDERS", n, unknown)).isSameAs(unknown);
        assertThat(HttpDomainGateway.route("PRICE", Map.of())).isEqualTo("PRICE");
    }

    @Test
    void lookupsOfCompanyByNipAndOfferBySkuReturnOneRow() {
        userServer.expect(requestTo("http://users:8081/api/v1/companies/by-nip/5260250995"))
                .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"companyId\":\"b-1\",\"name\":\"Alfa\",\"blocked\":false}"));
        userServer.expect(requestTo("http://inventory:8083/api/v1/catalog/offers/by-external/ON%204471%2F2"))
                .andExpect(header("X-Acting-Company-Id", ACTING.toString()))
                .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"id\":\"of-1\",\"sku\":\"ON 4471/2\"}"));

        assertThat(gateway.companyByNip(COMPANY, "5260250995")).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("companyId", "b-1"));
        assertThat(gateway.offerByExternal(COMPANY, "ON 4471/2")).singleElement()
                .satisfies(row -> assertThat(row).containsEntry("id", "of-1"));
        userServer.verify();
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> gateway.companyByNip(COMPANY, "12"))
                .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> gateway.fetch("NOPE:1", COMPANY))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
