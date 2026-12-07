package com.marianciuc.nexifly.billing.settlement;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withResourceNotFound;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.util.UUID;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.marianciuc.nexifly.billing.settlement.InventoryRefsClient.CounterpartyData;
import com.marianciuc.nexifly.billing.settlement.InventoryRefsClient.PurchaseOrderData;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.http.InternalRestClients;

/** The two internal reads of inventory used by settlements (counterparty and purchase-order references). */
class InventoryRefsClientTest {

    private static final UUID COMPANY = UUID.fromString("00000000-0000-0000-0000-000000000020");
    private static final UUID CP = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
    private static final UUID PO = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
    private static final String CP_URL = "http://inventory:8083/api/v1/internal/inventory/counterparties/" + COMPANY
            + "/" + CP;
    private static final String PO_URL = "http://inventory:8083/api/v1/internal/inventory/purchase-orders/" + COMPANY
            + "/" + PO + "/ref";

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://inventory:8083");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final InternalRestClients clients = mock(InternalRestClients.class);

    private InventoryRefsClient client() {
        when(clients.forServiceAsSystem(anyString())).thenReturn(builder.build());
        return new InventoryRefsClient(clients, "http://inventory:8083");
    }

    @Test
    void mapsCounterparty() {
        InventoryRefsClient refs = client();
        server.expect(requestTo(CP_URL)).andExpect(method(HttpMethod.GET)).andRespond(withSuccess("""
                {"id":"%s","name":"Hurt Sp. z o.o.","shortName":"Hurt","nip":"5260250995","street":"ul. Długa 5",
                 "postalCode":"80-001","city":"Gdańsk","country":"PL","isCustomer":true,"isSupplier":false,
                 "status":"ARCHIVED","paymentTermDays":21,"somethingNew":1}""".formatted(CP),
                MediaType.APPLICATION_JSON));

        CounterpartyData c = refs.counterparty(COMPANY, CP).orElseThrow();

        assertThat(c.id()).isEqualTo(CP);
        assertThat(c.name()).isEqualTo("Hurt Sp. z o.o.");
        assertThat(c.shortName()).isEqualTo("Hurt");
        assertThat(c.nip()).isEqualTo("5260250995");
        assertThat(c.street()).isEqualTo("ul. Długa 5");
        assertThat(c.postalCode()).isEqualTo("80-001");
        assertThat(c.city()).isEqualTo("Gdańsk");
        assertThat(c.country()).isEqualTo("PL");
        assertThat(c.isCustomer()).isTrue();
        assertThat(c.isSupplier()).isFalse();
        assertThat(c.status()).isEqualTo("ARCHIVED");
        assertThat(c.paymentTermDays()).isEqualTo(21);
        server.verify();
    }

    @Test
    void mapsPurchaseOrder() {
        InventoryRefsClient refs = client();
        server.expect(requestTo(PO_URL)).andExpect(method(HttpMethod.GET)).andRespond(withSuccess("""
                {"id":"%s","number":"ZZ/2026/06/0001","counterpartyId":"%s","status":"SENT","totalGross":1230.50}"""
                .formatted(PO, CP), MediaType.APPLICATION_JSON));

        PurchaseOrderData o = refs.purchaseOrder(COMPANY, PO).orElseThrow();

        assertThat(o.id()).isEqualTo(PO);
        assertThat(o.number()).isEqualTo("ZZ/2026/06/0001");
        assertThat(o.counterpartyId()).isEqualTo(CP);
        assertThat(o.status()).isEqualTo("SENT");
        assertThat(o.totalGross()).isEqualByComparingTo("1230.50");
        server.verify();
    }

    @Test
    void notFoundIsEmpty() {
        InventoryRefsClient refs = client();
        server.expect(requestTo(CP_URL)).andRespond(problem404("COUNTERPARTY_NOT_FOUND"));
        server.expect(requestTo(PO_URL)).andRespond(problem404("PURCHASE_ORDER_NOT_FOUND"));

        assertThat(refs.counterparty(COMPANY, CP)).isEmpty();
        assertThat(refs.purchaseOrder(COMPANY, PO)).isEmpty();
        server.verify();
    }

    /** A 404 of a missing route (or any other code) means inventory is not what billing expects, not "no row". */
    @Test
    void notFoundWithoutTheRowCodeIsDependencyUnavailable503() {
        InventoryRefsClient refs = client();
        server.expect(requestTo(CP_URL)).andRespond(withResourceNotFound());
        assertUnavailable(() -> refs.counterparty(COMPANY, CP));
        server.reset();

        server.expect(requestTo(CP_URL)).andRespond(problem404("NOT_FOUND"));
        assertUnavailable(() -> refs.counterparty(COMPANY, CP));
        server.reset();

        server.expect(requestTo(PO_URL)).andRespond(problem404("COUNTERPARTY_NOT_FOUND"));
        assertUnavailable(() -> refs.purchaseOrder(COMPANY, PO));
        server.reset();

        server.expect(requestTo(PO_URL)).andRespond(withResourceNotFound().contentType(MediaType.TEXT_HTML)
                .body("<html>no route</html>"));
        assertUnavailable(() -> refs.purchaseOrder(COMPANY, PO));
    }

    @Test
    void serverErrorIsDependencyUnavailable503() {
        InventoryRefsClient refs = client();
        server.expect(requestTo(CP_URL)).andRespond(withServerError());
        assertUnavailable(() -> refs.counterparty(COMPANY, CP));
        server.reset();

        server.expect(requestTo(PO_URL)).andRespond(withServerError());
        assertUnavailable(() -> refs.purchaseOrder(COMPANY, PO));
    }

    @Test
    void otherClientErrorsAndGarbageAreDependencyUnavailable503() {
        InventoryRefsClient refs = client();
        server.expect(requestTo(CP_URL)).andRespond(withStatus(HttpStatus.FORBIDDEN));
        assertUnavailable(() -> refs.counterparty(COMPANY, CP));
        server.reset();

        server.expect(requestTo(CP_URL)).andRespond(withSuccess("{oops", MediaType.APPLICATION_JSON));
        assertUnavailable(() -> refs.counterparty(COMPANY, CP));
        server.reset();

        server.expect(requestTo(PO_URL)).andRespond(withSuccess("", MediaType.APPLICATION_JSON));
        assertUnavailable(() -> refs.purchaseOrder(COMPANY, PO));
    }

    @Test
    void connectionRefusedIsDependencyUnavailable503() {
        InventoryRefsClient refs = client();
        server.expect(requestTo(CP_URL)).andRespond(request -> {
            throw new IOException("Connection refused");
        });
        assertUnavailable(() -> refs.counterparty(COMPANY, CP));
        server.reset();

        server.expect(requestTo(PO_URL)).andRespond(request -> {
            throw new IOException("Connection refused");
        });
        assertUnavailable(() -> refs.purchaseOrder(COMPANY, PO));
    }

    @Test
    void usesSystemIdentity() {
        client();

        verify(clients).forServiceAsSystem("http://inventory:8083");
    }

    private static org.springframework.test.web.client.ResponseCreator problem404(String code) {
        return withResourceNotFound().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body("{\"status\":404,\"code\":\"" + code + "\",\"detail\":\"not found\"}");
    }

    private static void assertUnavailable(Supplier<?> call) {
        assertThatThrownBy(call::get).isInstanceOf(DomainException.class).satisfies(e -> {
            DomainException d = (DomainException) e;
            assertThat(d.getCode()).isEqualTo("DEPENDENCY_UNAVAILABLE");
            assertThat(d.getHttpStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(d.getMessage()).contains("inventory is unavailable");
        });
    }
}
