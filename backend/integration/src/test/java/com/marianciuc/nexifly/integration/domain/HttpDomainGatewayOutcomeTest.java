package com.marianciuc.nexifly.integration.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import com.marianciuc.nexifly.commons.http.InternalRestClients;
import com.marianciuc.nexifly.integration.config.IntegrationProperties;
import com.marianciuc.nexifly.integration.domain.DomainResult.Status;
import java.net.ConnectException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * T-INT-03 (vault note 16): mapping of a domain answer to the import-row outcome (spec 24 §5 alt-branches) —
 * 2xx → APPLIED, 409 idempotency → DUPLICATE, 4xx ProblemDetail → REJECTED without retry, 5xx / 429 / bare 404 /
 * connection failure → UNAVAILABLE (retryable). Plus T-INT-09 outcome flags (LINKED / PROPOSED) and the export
 * flattening.
 */
class HttpDomainGatewayOutcomeTest {

    static final UUID ACTING = UUID.fromString("00000000-0000-0000-0000-000000000020");
    static final ActingCompany COMPANY = new ActingCompany(ACTING, UUID.randomUUID(), null, null);
    static final String OFFER_URL = "http://inventory:8083/api/v1/catalog/offers/by-external/";

    final RestClient.Builder systemBuilder = RestClient.builder();
    final RestClient.Builder userBuilder = RestClient.builder();
    final MockRestServiceServer systemServer = MockRestServiceServer.bindTo(systemBuilder).build();
    final MockRestServiceServer userServer = MockRestServiceServer.bindTo(userBuilder).build();
    final HttpDomainGateway gateway = gateway();

    HttpDomainGateway gateway() {
        InternalRestClients clients = mock(InternalRestClients.class);
        when(clients.systemBuilder()).thenReturn(systemBuilder);
        when(clients.builder()).thenReturn(userBuilder);
        IntegrationProperties props = new IntegrationProperties("http://inventory:8083", "http://orders:8084",
                "http://billing:8085", "http://users:8081", null, null, null, null, null);
        return new HttpDomainGateway(props, JsonMapper.builder().build(), clients);
    }

    DomainResult offer(HttpStatus status, String body) {
        var response = withStatus(status);
        if (body != null) {
            response = response.contentType(MediaType.APPLICATION_JSON).body(body);
        }
        systemServer.expect(requestTo(OFFER_URL + "SKU-1")).andRespond(response);
        DomainResult result = gateway.apply("OFFERS", COMPANY, "SKU-1", Map.of("netPrice", "1.00"), null);
        systemServer.verify();
        return result;
    }

    @Nested
    class ImportRouting {

        @Test
        void offerIsPutByExternalIdWithAnEncodedPathSegmentAndNoIdempotencyHeaderWhenAbsent() {
            systemServer.expect(requestTo(OFFER_URL + "SKU%201%2FA"))
                    .andExpect(method(HttpMethod.PUT))
                    .andExpect(header("X-Acting-Company-Id", ACTING.toString()))
                    .andExpect(headerDoesNotExist("Idempotency-Key"))
                    .andExpect(content().json("{\"externalSku\":\"SKU 1/A\",\"moq\":10,\"category\":\"packaging\","
                            + "\"source\":\"IMPORT\"}"))
                    .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON)
                            .body("{\"offerId\":\"of-1\",\"outcome\":\"LINKED\"}"));

            DomainResult result = gateway.apply("OFFERS", COMPANY, "SKU 1/A",
                    Map.of("externalSku", "SKU 1/A", "moq", "10"), null);

            assertThat(result).isEqualTo(new DomainResult(Status.APPLIED, 200, true, "of-1", null, null));
            systemServer.verify();
        }

        @Test
        void receiptIsPostedAsPzDocumentWithTheExternalRef() {
            systemServer.expect(requestTo("http://inventory:8083/api/v1/inventory/documents"))
                    .andExpect(method(HttpMethod.POST))
                    .andExpect(header("Idempotency-Key", "ik-7"))
                    .andExpect(content().json("{\"type\":\"PZ\",\"externalRef\":\"PZ/7\",\"source\":\"IMPORT\","
                            + "\"fields\":{\"qty\":\"5\"}}"))
                    .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON)
                            .body("{\"documentId\":\"d-7\",\"outcome\":\"UNCHANGED\"}"));

            DomainResult result = gateway.apply("RECEIPTS", COMPANY, "PZ/7", Map.of("qty", "5"), "ik-7");

            assertThat(result.status()).isEqualTo(Status.APPLIED);
            assertThat(result.created()).isFalse();
            assertThat(result.internalId()).isEqualTo("d-7");
            systemServer.verify();
        }

        @Test
        void unsupportedKindIsRejectedWithoutAnyCall() {
            DomainResult result = gateway.apply("INVOICES", COMPANY, "X", Map.of(), "ik");

            assertThat(result.status()).isEqualTo(Status.REJECTED);
            assertThat(result.httpStatus()).isEqualTo(422);
            assertThat(result.code()).isEqualTo("IMPORT_KIND_UNSUPPORTED");
            systemServer.verify();
        }
    }

    @Nested
    class SuccessfulAnswers {

        @ParameterizedTest(name = "outcome {0} → created={1}")
        @CsvSource({"PROPOSED,true", "LINKED,true", "CREATED,true", "UPDATED,false"})
        void outcomeDecidesWhetherSomethingWasCreated(String outcome, boolean created) {
            DomainResult result = offer(HttpStatus.OK, "{\"id\":\"of-1\",\"outcome\":\"" + outcome + "\"}");

            assertThat(result.status()).isEqualTo(Status.APPLIED);
            assertThat(result.created()).isEqualTo(created);
        }

        @Test
        void http201IsCreatedEvenWithoutBody() {
            DomainResult result = offer(HttpStatus.CREATED, null);

            assertThat(result).isEqualTo(DomainResult.applied(201, true, null));
        }

        @Test
        void idFallsBackThroughTheKnownFieldNamesSkippingBlankAndNull() {
            DomainResult result = offer(HttpStatus.OK, "{\"id\":\"\",\"offerId\":null,\"orderId\":\"o-9\"}");

            assertThat(result.internalId()).isEqualTo("o-9");
        }

        @Test
        void nonJsonBodyIsTolerated() {
            systemServer.expect(requestTo(OFFER_URL + "SKU-1"))
                    .andRespond(withStatus(HttpStatus.ACCEPTED).contentType(MediaType.TEXT_PLAIN).body("queued"));

            DomainResult result = gateway.apply("OFFERS", COMPANY, "SKU-1", Map.of(), null);

            assertThat(result).isEqualTo(DomainResult.applied(202, false, null));
        }
    }

    @Nested
    class ErrorAnswers {

        @Test
        void conflictWithIdempotencyCodeIsDuplicate() {
            DomainResult result = offer(HttpStatus.CONFLICT,
                    "{\"code\":\"IDEMPOTENCY_KEY_REUSED\",\"detail\":\"same content\"}");

            assertThat(result).isEqualTo(new DomainResult(Status.DUPLICATE, 409, false, null,
                    "IDEMPOTENCY_KEY_REUSED", "same content"));
        }

        @Test
        void conflictWithDuplicateCodeOrNoCodeIsDuplicate() {
            assertThat(offer(HttpStatus.CONFLICT, "{\"errorCode\":\"OFFER_DUPLICATE\"}").status())
                    .isEqualTo(Status.DUPLICATE);
            systemServer.reset();
            DomainResult bare = offer(HttpStatus.CONFLICT, null);
            assertThat(bare.status()).isEqualTo(Status.DUPLICATE);
            assertThat(bare.code()).isNull();
        }

        @Test
        void conflictWithABusinessCodeIsRejected() {
            DomainResult result = offer(HttpStatus.CONFLICT,
                    "{\"title\":\"OFFER_LOCKED\",\"message\":\"offer under moderation\"}");

            assertThat(result).isEqualTo(new DomainResult(Status.REJECTED, 409, false, null, "OFFER_LOCKED",
                    "offer under moderation"));
        }

        @Test
        void problemDetailIsRejectedWithItsCodeAndNoRetry() {
            DomainResult result = offer(HttpStatus.UNPROCESSABLE_CONTENT,
                    "{\"code\":\"CATALOG_CATEGORY_UNKNOWN\",\"detail\":\"no category\"}");

            assertThat(result.status()).isEqualTo(Status.REJECTED);
            assertThat(result.code()).isEqualTo("CATALOG_CATEGORY_UNKNOWN");
            assertThat(result.detail()).isEqualTo("no category");
        }

        @Test
        void fourXxWithoutJsonKeepsTheRawTextAndAGenericCode() {
            systemServer.expect(requestTo(OFFER_URL + "SKU-1"))
                    .andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.TEXT_PLAIN).body("bad row"));

            DomainResult result = gateway.apply("OFFERS", COMPANY, "SKU-1", Map.of(), null);

            assertThat(result).isEqualTo(new DomainResult(Status.REJECTED, 400, false, null, "HTTP_400", "bad row"));
        }

        @Test
        void notFoundWithACodeIsABusinessRejection() {
            DomainResult result = offer(HttpStatus.NOT_FOUND, "{\"code\":\"WAREHOUSE_NOT_FOUND\"}");

            assertThat(result.status()).isEqualTo(Status.REJECTED);
            assertThat(result.code()).isEqualTo("WAREHOUSE_NOT_FOUND");
        }

        @ParameterizedTest(name = "HTTP {0} → UNAVAILABLE")
        @CsvSource({"500", "503", "429", "404"})
        void serverErrorsThrottlingAndBareNotFoundAreRetryable(int status) {
            DomainResult result = offer(HttpStatus.valueOf(status), null);

            assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
            assertThat(result.httpStatus()).isEqualTo(status);
            assertThat(result.code()).isEqualTo("DOMAIN_UNAVAILABLE");
            assertThat(result.detail()).isEqualTo("HTTP " + status + " z inventory");
        }

        @Test
        void connectionFailureIsUnavailableWithHostPortAndCause() {
            systemServer.expect(requestTo(OFFER_URL + "SKU-1"))
                    .andRespond(withException(new ConnectException("Connection refused")));

            DomainResult result = gateway.apply("OFFERS", COMPANY, "SKU-1", Map.of(), null);

            assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
            assertThat(result.httpStatus()).isZero();
            assertThat(result.detail()).isEqualTo("Brak połączenia z inventory:8083 (ConnectException)");
        }

        @Test
        void timeoutIsUnavailable() {
            systemServer.expect(requestTo("http://orders:8084/api/v1/orders/imports"))
                    .andRespond(withException(new java.net.http.HttpTimeoutException("request timed out")));

            DomainResult result = gateway.apply("ORDERS", COMPANY, "Z-1", Map.of(), "ik");

            assertThat(result.status()).isEqualTo(Status.UNAVAILABLE);
            assertThat(result.detail()).contains("orders:8084").contains("HttpTimeoutException");
        }
    }

    @Nested
    class Exports {

        @Test
        void ordersPageContentIsFlattenedOneLevelSkippingArraysAndBlankingNulls() {
            userServer.expect(requestTo("http://orders:8084/api/v1/orders"))
                    .andExpect(header("X-Acting-Company-Id", ACTING.toString()))
                    .andExpect(headerDoesNotExist("Idempotency-Key"))
                    .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON).body("""
                            {"content":[{"number":"ZAM/1","total":{"amount":"10.00","meta":{"x":1}},
                              "lines":[{"sku":"A"}],"note":null,"qty":3}],"totalElements":1}"""));

            List<Map<String, Object>> rows = gateway.fetch("ORDERS", COMPANY);

            Map<String, Object> expected = new LinkedHashMap<>();
            expected.put("number", "ZAM/1");
            expected.put("total.amount", "10.00");
            expected.put("note", "");
            expected.put("qty", "3");
            assertThat(rows).containsExactly(expected);
            userServer.verify();
        }

        @Test
        void stockWithAnEmptyOrNonArrayBodyGivesNoRows() {
            userServer.expect(requestTo("http://inventory:8083/api/v1/inventory/stock-levels"))
                    .andRespond(withStatus(HttpStatus.OK).contentType(MediaType.APPLICATION_JSON).body("{\"x\":1}"));
            assertThat(gateway.fetch("STOCK", COMPANY)).isEmpty();
            userServer.verify();

            userServer.reset();
            userServer.expect(requestTo("http://inventory:8083/api/v1/inventory/stock-levels"))
                    .andRespond(withStatus(HttpStatus.OK));
            assertThat(gateway.fetch("STOCK", COMPANY)).isEmpty();
            userServer.verify();
        }

        @Test
        void unknownExportKindIsAProgrammingError() {
            assertThatThrownBy(() -> gateway.fetch("PAYMENTS", COMPANY))
                    .isInstanceOf(IllegalArgumentException.class).hasMessage("PAYMENTS");
        }
    }

    @Test
    void actingCompanyCopiesAndDefaultsItsLists() {
        List<String> roles = new java.util.ArrayList<>(List.of("COMPANY_ADMIN"));
        ActingCompany acting = new ActingCompany(ACTING, null, roles, null);
        roles.add("INJECTED");

        assertThat(acting.roles()).containsExactly("COMPANY_ADMIN");
        assertThat(acting.capabilities()).isEmpty();
        assertThat(COMPANY.roles()).isEmpty();
    }

    @Test
    void offerBodyParsesMoqAndTreatsABlankCategoryAsMissing() {
        Map<String, Object> body = HttpDomainGateway.offerBody(Map.of("moq", "12", "category", "  "));

        assertThat(body).containsEntry("moq", 12).containsEntry("category", HttpDomainGateway.DEFAULT_OFFER_CATEGORY);
        assertThat(HttpDomainGateway.offerBody(Map.of())).containsEntry("moq", null);
    }
}
