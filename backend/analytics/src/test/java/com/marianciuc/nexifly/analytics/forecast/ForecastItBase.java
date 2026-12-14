package com.marianciuc.nexifly.analytics.forecast;

import java.time.Clock;
import java.time.Instant;
import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshot;
import com.marianciuc.nexifly.analytics.forecast.inventory.InventorySnapshotClient;

/**
 * Shared base of the WS-5 forecast integration tests: one Postgres container, listeners not auto-started (tests call
 * the listeners directly, as {@code ProfitMartIntegrationTest}), the forecast job off, a mutable {@code @Primary}
 * clock. Later tasks extend it, they never fork it.
 */
@SpringBootTest(properties = {
        "spring.kafka.listener.auto-startup=false",
        "nexlify.outbox.relay.enabled=false",
        "nexlify.analytics.recompute-on-startup=false",
        "nexlify.analytics.forecast.enabled=false"})
@Tag("integration")
@Import(ForecastItBase.ClockConfig.class)
public abstract class ForecastItBase {

    protected static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + "&currentSchema=analytics");
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    public static final MutableClock CLOCK =
            new MutableClock(Instant.parse("2026-12-08T10:00:00Z"), ZoneId.of("Europe/Warsaw"));

    @TestConfiguration
    static class ClockConfig {
        @Bean
        @Primary
        Clock forecastTestClock() {
            return CLOCK;
        }
    }

    @Autowired
    protected JdbcTemplate jdbc;

    /** The inventory snapshot is never fetched over HTTP in an IT (spec 5.10); tests stub it. */
    @MockitoBean
    protected InventorySnapshotClient snapshots;

    /**
     * The one-product snapshot answers like inventory's {@code ?productId=}: the company's stubbed snapshot narrowed to
     * that product, so the tests of the company-wide snapshot serve the detail and PRODUCT runs unchanged.
     */
    @org.junit.jupiter.api.BeforeEach
    void stubProductSnapshot() {
        org.mockito.Mockito.when(snapshots.snapshot(org.mockito.ArgumentMatchers.any(UUID.class),
                org.mockito.ArgumentMatchers.any(UUID.class))).thenAnswer(inv -> {
                    InventorySnapshot all = snapshots.snapshot(inv.<UUID>getArgument(0));
                    UUID product = inv.getArgument(1);
                    return all == null ? null : new InventorySnapshot(all.asOf(),
                            all.products().stream().filter(p -> product.equals(p.productId())).toList());
                });
    }

    /** A product of the snapshot with a ACTIVE status, szt. unit and no history; override what the test needs. */
    protected static InventorySnapshot.ProductStock stock(UUID productId, String sku, int available) {
        return stock(productId, sku, sku, "Group", "ACTIVE", available, available, 0, "0.00");
    }

    protected static InventorySnapshot.ProductStock stock(UUID productId, String sku, String name, String group,
                                                          String status, int onHand, int available, int onOrder,
                                                          String valueNet) {
        return new InventorySnapshot.ProductStock(productId, sku, name, "szt.", group, status, onHand, 0,
                onHand - available, available, onOrder, new BigDecimal(valueNet), null, List.of(), null, null,
                List.of(), null);
    }

    public record SaleLine(UUID productId, int quantity, String revenueNet, String costNet) {
    }

    public record PurchaseLine(UUID productId, int quantity, String amountNet) {
    }

    private static String q(String s) {
        return s == null ? "null" : "\"" + s + "\"";
    }

    private static String envelope(UUID eventId, String type, String payload) {
        return """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"occurredAt":"2026-12-08T09:00:00Z",
                 "producer":"inventory-service","aggregateType":"StockDocument","aggregateId":"%s",
                 "tenantId":null,"payload":%s}""".formatted(eventId, type, UUID.randomUUID(), payload);
    }

    /** DirectSaleIssued with the Task 1 field {@code counterpartyName}. */
    protected String saleEvent(UUID eventId, UUID company, UUID documentId, boolean reversal, Instant postedAt,
                               String counterpartyName, SaleLine... lines) {
        StringBuilder l = new StringBuilder();
        for (SaleLine s : lines) {
            if (l.length() > 0) {
                l.append(',');
            }
            l.append("{\"productId\":\"%s\",\"quantity\":%d,\"revenueNet\":%s,\"costNet\":%s}"
                    .formatted(s.productId(), s.quantity(), q(s.revenueNet()), q(s.costNet())));
        }
        String name = counterpartyName == null ? "" : ",\"counterpartyName\":" + q(counterpartyName);
        return envelope(eventId, "DirectSaleIssued", """
                {"salesOrderId":"%s","salesOrderNumber":"ZS/2026/12/0001","counterpartyId":"%s","companyId":"%s",
                 "warehouseId":"%s","documentId":"%s","documentNumber":"WZ/WAW1/2026/12/0001","reversal":%s,
                 "postedAt":"%s"%s,"lines":[%s]}""".formatted(UUID.nameUUIDFromBytes(documentId.toString().getBytes()),
                UUID.nameUUIDFromBytes("cp".getBytes()), company, UUID.nameUUIDFromBytes("wh".getBytes()), documentId,
                reversal, postedAt, name, l));
    }

    /**
     * DirectPurchaseReceived. {@code orderDate}/{@code sentAt}/{@code expectedDate} are written only when
     * {@code supplierName} is non-null (new payload); {@code supplierName == null} produces an old payload.
     */
    protected String purchaseEvent(UUID eventId, UUID company, UUID documentId, boolean reversal, Instant postedAt,
                                   String supplierName, String orderDate, String sentAt, String expectedDate,
                                   PurchaseLine... lines) {
        StringBuilder l = new StringBuilder();
        for (PurchaseLine s : lines) {
            if (l.length() > 0) {
                l.append(',');
            }
            l.append("{\"productId\":\"%s\",\"quantity\":%d,\"amountNet\":%s}"
                    .formatted(s.productId(), s.quantity(), q(s.amountNet())));
        }
        String extra = supplierName == null ? "" : ",\"counterpartyName\":%s,\"purchaseOrderDate\":%s,"
                + "\"purchaseOrderSentAt\":%s,\"expectedDate\":%s";
        if (supplierName != null) {
            extra = extra.formatted(q(supplierName), q(orderDate), q(sentAt), q(expectedDate));
        }
        return envelope(eventId, "DirectPurchaseReceived", """
                {"purchaseOrderId":"%s","purchaseOrderNumber":"ZZ/2026/12/0001","counterpartyId":"%s","companyId":"%s",
                 "warehouseId":"%s","documentId":"%s","documentNumber":"PZ/WAW1/2026/12/0001","reversal":%s,
                 "postedAt":"%s"%s,"lines":[%s]}""".formatted(UUID.nameUUIDFromBytes(documentId.toString().getBytes()),
                UUID.nameUUIDFromBytes("sup".getBytes()), company, UUID.nameUUIDFromBytes("wh".getBytes()), documentId,
                reversal, postedAt, extra, l));
    }

    protected String entitlementsEvent(UUID company, long version, String plan, List<String> features) {
        String f = String.join(",", features.stream().map(x -> "\"" + x + "\"").toList());
        return envelope(UUID.randomUUID(), "CompanyEntitlementsChanged", """
                {"companyId":"%s","version":%d,"plan":"%s","modules":["MARKET"],"features":[%s],
                 "maxWarehouses":null,"maxUsers":null,"maxDocumentsPerMonth":null}""".formatted(company, version, plan, f));
    }
}
