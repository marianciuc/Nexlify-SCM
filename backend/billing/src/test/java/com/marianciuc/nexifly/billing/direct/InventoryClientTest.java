package com.marianciuc.nexifly.billing.direct;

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
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.http.InternalRestClients;

import tools.jackson.databind.json.JsonMapper;

/** {@code GET /api/v1/internal/inventory/sales-orders/{companyId}/{orderId}/invoice-source}. */
class InventoryClientTest {

    private static final UUID COMPANY = UUID.fromString("00000000-0000-0000-0000-000000000020");
    private static final UUID ORDER = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID LINE = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
    private static final String URL = "http://inventory:8083/api/v1/internal/inventory/sales-orders/" + COMPANY + "/"
            + ORDER + "/invoice-source";

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://inventory:8083");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final InternalRestClients clients = mock(InternalRestClients.class);

    private InventoryClient client() {
        when(clients.forServiceAsSystem(anyString())).thenReturn(builder.build());
        return new InventoryClient(new InventoryProperties("http://inventory:8083"), JsonMapper.builder().build(),
                clients);
    }

    @Test
    void mapsSnapshot() {
        InventoryClient inventory = client();
        server.expect(requestTo(URL)).andExpect(method(HttpMethod.GET)).andRespond(withSuccess("""
                {"orderId":"%s","companyId":"%s","number":"SO/2026/06/0001","status":"CONFIRMED",
                 "orderDate":"2026-06-15","dueDate":"2026-06-29","paymentTermDays":14,"customerRef":"PO-7",
                 "totalNet":"90.00","totalGross":110.70,
                 "counterparty":{"id":"%s","name":"Klient","nip":"5260250995","street":"ul. Długa 5",
                                 "postalCode":"80-001","city":"Gdańsk","country":"PL"},
                 "lines":[{"orderLineId":"%s","lineNo":1,"productId":"%s","sku":"S-1","name":"Mleko","unit":"karton",
                           "baseUnit":"szt.","quantity":2,"baseQuantity":24,"issuedBase":6,"unitNetPrice":9.0000,
                           "lineNet":216.00,"lineGross":265.68,"vatRate":"23"}],
                 "issues":[{"documentId":"%s","number":"WZ/W1/2026/06/1","postedDate":"2026-06-16",
                            "postedAt":"2026-06-16T08:30:00Z","lines":[{"orderLineId":"%s","baseQuantity":6}]}]}"""
                .formatted(ORDER, COMPANY, COMPANY, LINE, ORDER, ORDER, LINE), MediaType.APPLICATION_JSON));

        InvoiceSource s = inventory.fetch(COMPANY, ORDER);

        assertThat(s.orderId()).isEqualTo(ORDER);
        assertThat(s.number()).isEqualTo("SO/2026/06/0001");
        assertThat(s.orderDate()).isEqualTo(LocalDate.of(2026, 6, 15));
        assertThat(s.paymentTermDays()).isEqualTo(14);
        assertThat(s.totalNet()).isEqualByComparingTo("90.00");
        assertThat(s.totalGross()).isEqualByComparingTo("110.70");
        assertThat(s.counterparty().street()).isEqualTo("ul. Długa 5");
        assertThat(s.counterparty().city()).isEqualTo("Gdańsk");
        InvoiceSource.Line l = s.lines().getFirst();
        assertThat(l.orderLineId()).isEqualTo(LINE);
        assertThat(l.unit()).isEqualTo("karton");
        assertThat(l.baseUnit()).isEqualTo("szt.");
        assertThat(l.baseQuantity()).isEqualTo(24);
        assertThat(l.issuedBase()).isEqualTo(6);
        assertThat(l.unitNetPrice()).isEqualByComparingTo(new BigDecimal("9.0000"));
        assertThat(l.vatRate()).isEqualTo("23");
        InvoiceSource.Issue i = s.issues().getFirst();
        assertThat(i.postedDate()).isEqualTo(LocalDate.of(2026, 6, 16));
        assertThat(i.postedAt()).isEqualTo(Instant.parse("2026-06-16T08:30:00Z"));
        assertThat(i.lines().getFirst().baseQuantity()).isEqualTo(6);
        server.verify();
    }

    @Test
    void notFoundIsSalesOrderNotFound404() {
        InventoryClient inventory = client();
        server.expect(requestTo(URL)).andRespond(withResourceNotFound().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body("""
                        {"type":"about:blank","title":"Not Found","status":404,"code":"SALES_ORDER_NOT_FOUND",
                         "detail":"Sales order not found"}"""));

        assertThatThrownBy(() -> inventory.fetch(COMPANY, ORDER)).isInstanceOf(NotFoundException.class)
                .satisfies(e -> {
                    DomainException d = (DomainException) e;
                    assertThat(d.getCode()).isEqualTo("SALES_ORDER_NOT_FOUND");
                    assertThat(d.getHttpStatus()).isEqualTo(HttpStatus.NOT_FOUND);
                });
    }

    /** A 404 of a missing route (or any other code) means inventory is not what billing expects, not "no order". */
    @Test
    void notFoundWithoutTheOrderCodeIsDependencyUnavailable503() {
        InventoryClient inventory = client();
        server.expect(requestTo(URL)).andRespond(withResourceNotFound());
        assertUnavailable(inventory);
        server.reset();

        server.expect(requestTo(URL)).andRespond(withResourceNotFound().contentType(MediaType.APPLICATION_PROBLEM_JSON)
                .body("{\"status\":404,\"code\":\"NOT_FOUND\"}"));
        assertUnavailable(inventory);
        server.reset();

        server.expect(requestTo(URL)).andRespond(withResourceNotFound().contentType(MediaType.TEXT_HTML)
                .body("<html>no route</html>"));
        assertUnavailable(inventory);
    }

    @Test
    void serverErrorIsDependencyUnavailable503() {
        InventoryClient inventory = client();
        server.expect(requestTo(URL)).andRespond(withServerError());

        assertUnavailable(inventory);
    }

    @Test
    void otherClientErrorsAndGarbageAreDependencyUnavailable503() {
        InventoryClient inventory = client();
        server.expect(requestTo(URL)).andRespond(org.springframework.test.web.client.response
                .MockRestResponseCreators.withStatus(HttpStatus.FORBIDDEN));
        assertUnavailable(inventory);
        server.reset();

        server.expect(requestTo(URL)).andRespond(withSuccess("{oops", MediaType.APPLICATION_JSON));
        assertUnavailable(inventory);
        server.reset();

        server.expect(requestTo(URL)).andRespond(withSuccess("", MediaType.APPLICATION_JSON));
        assertUnavailable(inventory);
    }

    @Test
    void connectionRefusedIsDependencyUnavailable503() {
        InventoryClient inventory = client();
        server.expect(requestTo(URL)).andRespond(request -> {
            throw new IOException("Connection refused");
        });

        assertUnavailable(inventory);
    }

    @Test
    void usesSystemIdentity() {
        client();

        verify(clients).forServiceAsSystem("http://inventory:8083");
    }

    private static void assertUnavailable(InventoryClient inventory) {
        assertThatThrownBy(() -> inventory.fetch(COMPANY, ORDER)).isInstanceOf(DomainException.class)
                .satisfies(e -> {
                    DomainException d = (DomainException) e;
                    assertThat(d.getCode()).isEqualTo("DEPENDENCY_UNAVAILABLE");
                    assertThat(d.getHttpStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(d.getMessage()).contains("inventory is unavailable");
                });
    }
}
