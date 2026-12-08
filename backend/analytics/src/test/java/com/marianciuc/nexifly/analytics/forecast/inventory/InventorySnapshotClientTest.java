package com.marianciuc.nexifly.analytics.forecast.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.http.InternalRestClients;

import tools.jackson.databind.json.JsonMapper;

/** {@code GET /api/v1/internal/inventory/companies/{companyId}/replenishment-snapshot}. */
class InventorySnapshotClientTest {

    private static final UUID COMPANY = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
    private static final UUID PRODUCT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID WH = UUID.fromString("00000000-0000-0000-0000-0000000000b1");
    private static final UUID SUP = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
    private static final String URL =
            "http://inventory:8083/api/v1/internal/inventory/companies/" + COMPANY + "/replenishment-snapshot";

    private final RestClient.Builder builder = RestClient.builder().baseUrl("http://inventory:8083");
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
    private final InternalRestClients clients = mock(InternalRestClients.class);

    private InventorySnapshotClient client() {
        when(clients.forServiceAsSystem(anyString())).thenReturn(builder.build());
        return new InventorySnapshotClient(builder.build(), JsonMapper.builder().build());
    }

    @Test
    void mapsEveryField() {
        InventorySnapshotClient c = client();
        server.expect(requestTo(URL)).andExpect(method(HttpMethod.GET)).andRespond(withSuccess("""
                {"asOf":"2026-12-08T10:00:00Z","products":[
                 {"productId":"%s","sku":"FS-20-500","name":"Filtr","baseUnit":"szt.","groupName":"Filtry",
                  "status":"ACTIVE","onHand":120,"reserved":10,"blocked":5,"available":105,"onOrder":40,
                  "valueNet":1234.56,"avgUnitCost":10.2880,
                  "ageing":[{"bucket":"D0_30","qty":50,"valueNet":500.00},{"bucket":"D31_90","qty":70,"valueNet":734.56},
                            {"bucket":"D91_180","qty":0,"valueNet":0},{"bucket":"D181_365","qty":0,"valueNet":0},
                            {"bucket":"D365_PLUS","qty":0,"valueNet":0}],
                  "lastReceiptAt":"2026-11-20T08:00:00Z","lastIssueAt":"2026-12-07T09:30:00Z",
                  "levels":[{"warehouseId":"%s","code":"WAW1","reorderPoint":30,"maxLevel":200,"reorderQty":80}],
                  "lastSupplier":{"id":"%s","name":"Dostawca"}}]}""".formatted(PRODUCT, WH, SUP),
                MediaType.APPLICATION_JSON));

        InventorySnapshot s = c.snapshot(COMPANY);

        assertThat(s.asOf()).isEqualTo(Instant.parse("2026-12-08T10:00:00Z"));
        InventorySnapshot.ProductStock p = s.products().getFirst();
        assertThat(p.productId()).isEqualTo(PRODUCT);
        assertThat(p.sku()).isEqualTo("FS-20-500");
        assertThat(p.name()).isEqualTo("Filtr");
        assertThat(p.baseUnit()).isEqualTo("szt.");
        assertThat(p.groupName()).isEqualTo("Filtry");
        assertThat(p.status()).isEqualTo("ACTIVE");
        assertThat(p.onHand()).isEqualTo(120);
        assertThat(p.reserved()).isEqualTo(10);
        assertThat(p.blocked()).isEqualTo(5);
        assertThat(p.available()).isEqualTo(105);
        assertThat(p.onOrder()).isEqualTo(40);
        assertThat(p.valueNet()).isEqualByComparingTo("1234.56");
        assertThat(p.avgUnitCost()).isEqualByComparingTo("10.2880");
        assertThat(p.ageing()).extracting(InventorySnapshot.AgeBucket::bucket)
                .containsExactly("D0_30", "D31_90", "D91_180", "D181_365", "D365_PLUS");
        assertThat(p.ageing().get(1).qty()).isEqualTo(70);
        assertThat(p.ageing().get(1).valueNet()).isEqualByComparingTo("734.56");
        assertThat(p.lastReceiptAt()).isEqualTo(Instant.parse("2026-11-20T08:00:00Z"));
        assertThat(p.lastIssueAt()).isEqualTo(Instant.parse("2026-12-07T09:30:00Z"));
        InventorySnapshot.Level l = p.levels().getFirst();
        assertThat(l.warehouseId()).isEqualTo(WH);
        assertThat(l.code()).isEqualTo("WAW1");
        assertThat(l.reorderPoint()).isEqualTo(30);
        assertThat(l.maxLevel()).isEqualTo(200);
        assertThat(l.reorderQty()).isEqualTo(80);
        assertThat(p.lastSupplier().id()).isEqualTo(SUP);
        assertThat(p.lastSupplier().name()).isEqualTo("Dostawca");
        server.verify();
    }

    @Test
    void nullableFieldsMayBeAbsent() {
        InventorySnapshotClient c = client();
        server.expect(requestTo(URL)).andRespond(withSuccess("""
                {"asOf":"2026-12-08T10:00:00Z","products":[
                 {"productId":"%s","sku":"X","name":"X","baseUnit":"szt.","groupName":null,"status":"ARCHIVED",
                  "onHand":0,"reserved":0,"blocked":0,"available":0,"onOrder":0,"valueNet":0,"avgUnitCost":null,
                  "ageing":[],"lastReceiptAt":null,"lastIssueAt":null,"levels":[],"lastSupplier":null}]}"""
                .formatted(PRODUCT), MediaType.APPLICATION_JSON));

        InventorySnapshot.ProductStock p = c.snapshot(COMPANY).products().getFirst();

        assertThat(p.avgUnitCost()).isNull();
        assertThat(p.lastSupplier()).isNull();
        assertThat(p.lastIssueAt()).isNull();
    }

    @Test
    void pathCarriesCompanyId() {
        InventorySnapshotClient c = client();
        server.expect(requestTo(URL)).andRespond(withSuccess("{\"asOf\":\"2026-12-08T10:00:00Z\",\"products\":[]}",
                MediaType.APPLICATION_JSON));

        assertThat(c.snapshot(COMPANY).products()).isEmpty();
        server.verify();
    }

    @Test
    void usesSystemIdentity() {
        when(clients.forServiceAsSystem(anyString())).thenReturn(builder.build());

        new InventorySnapshotClient(clients, "http://inventory:8083", Duration.ofSeconds(10),
                JsonMapper.builder().build());

        verify(clients).forServiceAsSystem("http://inventory:8083");
    }

    @Test
    void serverErrorIs503() {
        InventorySnapshotClient c = client();
        server.expect(requestTo(URL)).andRespond(withServerError());
        assertUnavailable(c);
    }

    @Test
    void timeoutIs503() {
        InventorySnapshotClient c = client();
        server.expect(requestTo(URL)).andRespond(request -> {
            throw new SocketTimeoutException("Read timed out");
        });
        assertUnavailable(c);
    }

    @Test
    void connectionRefusedGarbageAndEmptyAre503() {
        InventorySnapshotClient c = client();
        server.expect(requestTo(URL)).andRespond(request -> {
            throw new IOException("Connection refused");
        });
        assertUnavailable(c);
        server.reset();

        server.expect(requestTo(URL)).andRespond(withSuccess("{oops", MediaType.APPLICATION_JSON));
        assertUnavailable(c);
        server.reset();

        server.expect(requestTo(URL)).andRespond(withSuccess("", MediaType.APPLICATION_JSON));
        assertUnavailable(c);
    }

    @Test
    void jsonNullAndMissingProductsAre503() {
        InventorySnapshotClient c = client();
        server.expect(requestTo(URL)).andRespond(withSuccess("null", MediaType.APPLICATION_JSON));
        assertUnavailable(c);
        server.reset();

        server.expect(requestTo(URL)).andRespond(withSuccess("{\"asOf\":\"2026-12-08T10:00:00Z\"}",
                MediaType.APPLICATION_JSON));
        assertUnavailable(c);
    }

    private static void assertUnavailable(InventorySnapshotClient c) {
        assertThatThrownBy(() -> c.snapshot(COMPANY)).isInstanceOf(DomainException.class).satisfies(e -> {
            DomainException d = (DomainException) e;
            assertThat(d.getCode()).isEqualTo("DEPENDENCY_UNAVAILABLE");
            assertThat(d.getHttpStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
            assertThat(d.getMessage()).contains("inventory is unavailable");
        });
    }
}
