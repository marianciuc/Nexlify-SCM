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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
    final HttpDomainGateway gateway = gateway();

    HttpDomainGateway gateway() {
        InternalRestClients clients = mock(InternalRestClients.class);
        when(clients.systemBuilder()).thenReturn(systemBuilder);
        when(clients.builder()).thenReturn(RestClient.builder());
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
    void priceRowRepricesTheOfferThroughTheByExternalUpsertWithoutCatalogFields() {
        server.expect(requestTo("http://inventory:8083/api/v1/catalog/offers/by-external/ON-4471"))
                .andExpect(method(HttpMethod.PUT))
                .andExpect(header("Idempotency-Key", "ik-1"))
                .andExpect(content().json("{\"externalSku\":\"ON-4471\",\"netPrice\":\"17.20\",\"moq\":40,"
                        + "\"source\":\"IMPORT\"}", org.springframework.test.json.JsonCompareMode.STRICT))
                .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"offerId\":\"of-1\",\"outcome\":\"UPDATED\"}"));

        DomainResult r = gateway.apply("PRICE", COMPANY, "ON-4471",
                Map.of("externalSku", "ON-4471", "netPrice", "17.20", "moq", "40"), "ik-1");

        assertThat(r).isEqualTo(DomainResult.applied(200, false, "of-1"));
        server.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GTIN_INVALID", "CATALOG_CATEGORY_UNKNOWN", "PROPOSAL_NAME_REQUIRED", "GTIN_EXISTS"})
    void unknownSkuOfAPriceRowIsReportedAsPriceOfferUnknown(String inventoryCode) {
        server.expect(requestTo("http://inventory:8083/api/v1/catalog/offers/by-external/X-1"))
                .andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT).contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":\"" + inventoryCode + "\",\"detail\":\"…\"}"));

        DomainResult r = gateway.apply("PRICE", COMPANY, "X-1", Map.of("externalSku", "X-1", "netPrice", "1.00"), "k");

        assertThat(r.status()).isEqualTo(Status.REJECTED);
        assertThat(r.code()).isEqualTo("PRICE_OFFER_UNKNOWN");
        assertThat(r.detail()).isNull();
    }

    @Test
    void otherPriceRejectionsAndOutagesPassThrough() {
        DomainResult margin = new DomainResult(Status.REJECTED, 422, false, null, "MARGIN_BELOW_MIN", "[…]");
        assertThat(HttpDomainGateway.priceOutcome(margin)).isSameAs(margin);
        DomainResult noCode = new DomainResult(Status.REJECTED, 422, false, null, null, "x");
        assertThat(HttpDomainGateway.priceOutcome(noCode)).isSameAs(noCode);
        DomainResult down = DomainResult.unavailable(503, "HTTP 503");
        assertThat(HttpDomainGateway.priceOutcome(down)).isSameAs(down);
        // a 201 from the upsert never counts as "created" for a price change
        assertThat(HttpDomainGateway.priceOutcome(DomainResult.applied(201, true, "of")).created()).isFalse();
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
}
