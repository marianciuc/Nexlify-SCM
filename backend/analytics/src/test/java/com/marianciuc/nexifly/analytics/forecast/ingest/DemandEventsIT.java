package com.marianciuc.nexifly.analytics.forecast.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.marianciuc.nexifly.analytics.forecast.ForecastItBase;
import com.marianciuc.nexifly.analytics.plan.AnalyticsEntitlements;
import com.marianciuc.nexifly.analytics.projection.AnalyticsEventListener;
import com.marianciuc.nexifly.analytics.profit.ProfitMartListener;

class DemandEventsIT extends ForecastItBase {

    static final UUID COMPANY = UUID.fromString("00000000-0000-0000-0000-0000000000c1");
    static final UUID P1 = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    static final UUID P2 = UUID.fromString("00000000-0000-0000-0000-0000000000a2");
    static final Instant POSTED = Instant.parse("2026-12-01T10:00:00Z");
    static final Instant CANCELLED = Instant.parse("2026-12-03T12:00:00Z");

    @Autowired
    DemandEventListener listener;
    @Autowired
    AnalyticsEntitlements entitlements;
    @Autowired
    AnalyticsEventListener marketplaceListener;
    @Autowired
    ProfitMartListener profitListener;

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE direct_sale_lines, direct_purchase_lines, company_entitlements, processed_events");
    }

    List<Map<String, Object>> sales(UUID doc) {
        return jdbc.queryForList("SELECT * FROM direct_sale_lines WHERE document_id = ? ORDER BY product_id", doc);
    }

    List<Map<String, Object>> purchases(UUID doc) {
        return jdbc.queryForList("SELECT * FROM direct_purchase_lines WHERE document_id = ?", doc);
    }

    static Instant ts(Object o) {
        return o == null ? null : ((Timestamp) o).toInstant();
    }

    @Test
    void directSaleStoresLines() {
        UUID doc = UUID.randomUUID();
        assertThat(listener.handle(saleEvent(UUID.randomUUID(), COMPANY, doc, false, POSTED, "Budex",
                new SaleLine(P1, 4, "28.00", "20.00"), new SaleLine(P2, 2, "10.50", null)))).isTrue();

        var rows = sales(doc);
        assertThat(rows).hasSize(2);
        var r1 = rows.get(0);
        assertThat(r1.get("company_id")).isEqualTo(COMPANY);
        assertThat(r1.get("counterparty_name")).isEqualTo("Budex");
        assertThat(r1.get("quantity")).isEqualTo(4);
        assertThat((BigDecimal) r1.get("revenue_net")).isEqualByComparingTo("28.00");
        assertThat((BigDecimal) r1.get("cost_net")).isEqualByComparingTo("20.00");
        assertThat(ts(r1.get("posted_at"))).isEqualTo(POSTED);
        assertThat(r1.get("reversed_at")).isNull();
        assertThat(r1.get("document_number")).isEqualTo("WZ/WAW1/2026/12/0001");
        assertThat(rows.get(1).get("cost_net")).isNull();
    }

    @Test
    void reversalMarksOriginalWithoutNegativeWeek() {
        UUID doc = UUID.randomUUID();
        listener.handle(saleEvent(UUID.randomUUID(), COMPANY, doc, false, POSTED, "Budex",
                new SaleLine(P1, 4, "28.00", "20.00")));
        assertThat(listener.handle(saleEvent(UUID.randomUUID(), COMPANY, doc, true, CANCELLED, "Budex",
                new SaleLine(P1, -4, "-28.00", "-20.00")))).isTrue();

        var rows = sales(doc);
        assertThat(rows).hasSize(1);
        assertThat(ts(rows.get(0).get("reversed_at"))).isEqualTo(CANCELLED);
        assertThat(rows.get(0).get("quantity")).isEqualTo(4);
        assertThat(ts(rows.get(0).get("posted_at"))).isEqualTo(POSTED);
    }

    @Test
    void reversalBeforeOriginalCreatesPlaceholderThenFilled() {
        UUID doc = UUID.randomUUID();
        listener.handle(saleEvent(UUID.randomUUID(), COMPANY, doc, true, CANCELLED, "Budex",
                new SaleLine(P1, -4, "-28.00", "-20.00")));
        var placeholder = sales(doc).get(0);
        assertThat(placeholder.get("company_id")).isNull();
        assertThat(placeholder.get("quantity")).isNull();
        assertThat(ts(placeholder.get("reversed_at"))).isEqualTo(CANCELLED);

        listener.handle(saleEvent(UUID.randomUUID(), COMPANY, doc, false, POSTED, "Budex",
                new SaleLine(P1, 4, "28.00", "20.00")));
        var rows = sales(doc);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("company_id")).isEqualTo(COMPANY);
        assertThat(rows.get(0).get("quantity")).isEqualTo(4);
        assertThat(ts(rows.get(0).get("reversed_at"))).isEqualTo(CANCELLED);
    }

    @Test
    void reversalBeforeOriginalPurchaseKeepsReversedAt() {
        UUID doc = UUID.randomUUID();
        listener.handle(purchaseEvent(UUID.randomUUID(), COMPANY, doc, true, CANCELLED, null, null, null, null,
                new PurchaseLine(P1, -10, "-50.00")));
        listener.handle(purchaseEvent(UUID.randomUUID(), COMPANY, doc, false, POSTED, "Agro", "2026-11-20",
                "2026-11-21T08:00:00Z", "2026-12-01", new PurchaseLine(P1, 10, "50.00")));
        var rows = purchases(doc);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("quantity")).isEqualTo(10);
        assertThat(ts(rows.get(0).get("reversed_at"))).isEqualTo(CANCELLED);
    }

    @Test
    void reversalOfPurchaseMarksOriginal() {
        UUID doc = UUID.randomUUID();
        listener.handle(purchaseEvent(UUID.randomUUID(), COMPANY, doc, false, POSTED, "Agro", "2026-11-20",
                null, null, new PurchaseLine(P1, 10, "50.00")));
        listener.handle(purchaseEvent(UUID.randomUUID(), COMPANY, doc, true, CANCELLED, "Agro", "2026-11-20",
                null, null, new PurchaseLine(P1, -10, "-50.00")));
        var rows = purchases(doc);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).get("quantity")).isEqualTo(10);
        assertThat(ts(rows.get(0).get("reversed_at"))).isEqualTo(CANCELLED);
    }

    @Test
    void replayedEventAppliedOnce() {
        UUID doc = UUID.randomUUID();
        String event = saleEvent(UUID.randomUUID(), COMPANY, doc, false, POSTED, "Budex",
                new SaleLine(P1, 4, "28.00", "20.00"));
        assertThat(listener.handle(event)).isTrue();
        jdbc.update("UPDATE direct_sale_lines SET quantity = 99 WHERE document_id = ?", doc);
        assertThat(listener.handle(event)).isFalse();
        assertThat(sales(doc)).hasSize(1);
        assertThat(sales(doc).get(0).get("quantity")).isEqualTo(99);
    }

    @Test
    void twoLinesOfOneProductAreSummed() {
        UUID doc = UUID.randomUUID();
        listener.handle(saleEvent(UUID.randomUUID(), COMPANY, doc, false, POSTED, "Budex",
                new SaleLine(P1, 20, "56.00", "40.00"), new SaleLine(P1, 10, "28.00", "20.00"),
                new SaleLine(P2, 1, "5.00", null), new SaleLine(P2, 1, "5.00", "2.00")));
        var rows = sales(doc);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).get("quantity")).isEqualTo(30);
        assertThat((BigDecimal) rows.get(0).get("revenue_net")).isEqualByComparingTo("84.00");
        assertThat((BigDecimal) rows.get(0).get("cost_net")).isEqualByComparingTo("60.00");
        assertThat(rows.get(1).get("quantity")).isEqualTo(2);
        assertThat(rows.get(1).get("cost_net")).isNull();

        UUID pz = UUID.randomUUID();
        listener.handle(purchaseEvent(UUID.randomUUID(), COMPANY, pz, false, POSTED, "Agro", "2026-11-20", null, null,
                new PurchaseLine(P1, 20, "100.00"), new PurchaseLine(P1, 10, "50.50")));
        var purchase = purchases(pz);
        assertThat(purchase).hasSize(1);
        assertThat(purchase.get(0).get("quantity")).isEqualTo(30);
        assertThat((BigDecimal) purchase.get(0).get("amount_net")).isEqualByComparingTo("150.50");
    }

    @Test
    void reversalOfMultiLineDocumentMarksTheSummedRow() {
        UUID doc = UUID.randomUUID();
        UUID pz = UUID.randomUUID();
        listener.handle(saleEvent(UUID.randomUUID(), COMPANY, doc, false, POSTED, "Budex",
                new SaleLine(P1, 20, "56.00", "40.00"), new SaleLine(P1, 10, "28.00", "20.00")));
        listener.handle(saleEvent(UUID.randomUUID(), COMPANY, doc, true, CANCELLED, "Budex",
                new SaleLine(P1, -20, "-56.00", "-40.00"), new SaleLine(P1, -10, "-28.00", "-20.00")));
        assertThat(sales(doc)).hasSize(1);
        assertThat(sales(doc).get(0).get("quantity")).isEqualTo(30);
        assertThat(ts(sales(doc).get(0).get("reversed_at"))).isEqualTo(CANCELLED);

        listener.handle(purchaseEvent(UUID.randomUUID(), COMPANY, pz, false, POSTED, "Agro", "2026-11-20", null, null,
                new PurchaseLine(P1, 20, "100.00"), new PurchaseLine(P1, 10, "50.00")));
        listener.handle(purchaseEvent(UUID.randomUUID(), COMPANY, pz, true, CANCELLED, "Agro", "2026-11-20", null, null,
                new PurchaseLine(P1, -20, "-100.00"), new PurchaseLine(P1, -10, "-50.00")));
        assertThat(purchases(pz)).hasSize(1);
        assertThat(ts(purchases(pz).get(0).get("reversed_at"))).isEqualTo(CANCELLED);
    }

    @Test
    void replayedMultiLineEventAppliedOnce() {
        UUID doc = UUID.randomUUID();
        String event = saleEvent(UUID.randomUUID(), COMPANY, doc, false, POSTED, "Budex",
                new SaleLine(P1, 20, "56.00", "40.00"), new SaleLine(P1, 10, "28.00", "20.00"));
        assertThat(listener.handle(event)).isTrue();
        assertThat(listener.handle(event)).isFalse();
        assertThat(sales(doc).get(0).get("quantity")).isEqualTo(30);
    }

    @Test
    void documentNumberUpTo64CharactersIsStored() {
        String number = "WZ/" + "X".repeat(61);
        UUID doc = UUID.randomUUID();
        assertThat(listener.handle(saleEvent(UUID.randomUUID(), COMPANY, doc, false, POSTED, "Budex",
                new SaleLine(P1, 1, "1.00", "0.50")).replace("WZ/WAW1/2026/12/0001", number))).isTrue();
        assertThat(sales(doc).get(0).get("document_number")).isEqualTo(number);
        UUID pz = UUID.randomUUID();
        assertThat(listener.handle(purchaseEvent(UUID.randomUUID(), COMPANY, pz, false, POSTED, null, null, null, null,
                new PurchaseLine(P1, 1, "1.00")).replace("PZ/WAW1/2026/12/0001", number))).isTrue();
        assertThat(purchases(pz).get(0).get("document_number")).isEqualTo(number);
    }

    @Test
    void purchaseWithNewFieldsAndWithout() {
        UUID withDoc = UUID.randomUUID();
        UUID oldDoc = UUID.randomUUID();
        listener.handle(purchaseEvent(UUID.randomUUID(), COMPANY, withDoc, false, POSTED, "Agro-Pol", "2026-11-20",
                "2026-11-21T08:30:00Z", "2026-12-02", new PurchaseLine(P1, 10, "52.40")));
        listener.handle(purchaseEvent(UUID.randomUUID(), COMPANY, oldDoc, false, POSTED, null, null, null, null,
                new PurchaseLine(P1, 5, "25.00")));

        var n = purchases(withDoc).get(0);
        assertThat(n.get("supplier_name")).isEqualTo("Agro-Pol");
        assertThat(n.get("order_date")).hasToString("2026-11-20");
        assertThat(ts(n.get("sent_at"))).isEqualTo(Instant.parse("2026-11-21T08:30:00Z"));
        assertThat(n.get("expected_date")).hasToString("2026-12-02");
        assertThat((BigDecimal) n.get("amount_net")).isEqualByComparingTo("52.40");
        assertThat(n.get("purchase_order_number")).isEqualTo("ZZ/2026/12/0001");

        var o = purchases(oldDoc).get(0);
        assertThat(o.get("order_date")).isNull();
        assertThat(o.get("sent_at")).isNull();
        assertThat(o.get("expected_date")).isNull();
        assertThat(o.get("supplier_name")).isNull();
        assertThat(o.get("quantity")).isEqualTo(5);
    }

    @Test
    void entitlementsEventAppliedThroughGroup() {
        UUID company = UUID.randomUUID();
        assertThat(listener.handle(entitlementsEvent(company, 4, "MAGAZYN_PRO", List.of("FORECAST")))).isTrue();
        entitlements.requireForecast(company);
        assertThat(listener.handle(entitlementsEvent(company, 3, "MAGAZYN", List.of()))).isTrue();
        entitlements.requireForecast(company);
    }

    @Test
    void otherEventTypesReturnFalse() {
        String other = """
                {"eventId":"%s","eventType":"%s","eventVersion":1,"occurredAt":"2026-12-08T09:00:00Z","payload":{}}""";
        assertThat(listener.handle(other.formatted(UUID.randomUUID(), "OrderSubmitted"))).isFalse();
        assertThat(listener.handle(other.formatted(UUID.randomUUID(), "StockReceived"))).isFalse();
        assertThat(listener.handle("not json")).isFalse();
        assertThat(listener.handle(" ")).isFalse();
        assertThat(listener.handle(null)).isFalse();
        // handled type without a payload: marked processed, nothing written
        assertThat(listener.handle("{\"eventType\":\"DirectSaleIssued\"}")).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM direct_sale_lines", Integer.class)).isZero();
        assertThat(listener.handle("""
                {"eventId":"%s","eventType":"CompanyEntitlementsChanged","payload":{"companyId":"%s","version":1,"plan":"GOLD"}}"""
                .formatted(UUID.randomUUID(), UUID.randomUUID()))).isFalse();
        assertThat(listener.handle("""
                {"eventId":"%s","eventType":"CompanyEntitlementsChanged","payload":{}}""".formatted(UUID.randomUUID())))
                .isFalse();
    }

    @Test
    void eventWithoutIdAndMalformedLinesAreHandled() {
        UUID doc = UUID.randomUUID();
        String noId = saleEvent(UUID.randomUUID(), COMPANY, doc, false, POSTED, "Budex",
                new SaleLine(P1, 1, "1.00", "0.50")).replaceFirst("\"eventId\":\"[^\"]+\",", "");
        assertThat(listener.handle(noId)).isTrue();
        assertThat(listener.handle(noId)).isFalse();
        // payload without company or lines
        assertThat(listener.handle("""
                {"eventId":"%s","eventType":"DirectSaleIssued","payload":{"documentId":"%s","postedAt":"%s","lines":[]}}"""
                .formatted(UUID.randomUUID(), UUID.randomUUID(), POSTED))).isTrue();
        assertThat(listener.handle("""
                {"eventId":"%s","eventType":"DirectSaleIssued","payload":{"companyId":"%s","documentId":"%s","postedAt":"%s",
                 "lines":[{"quantity":1}]}}""".formatted(UUID.randomUUID(), COMPANY, UUID.randomUUID(), POSTED))).isTrue();
        assertThat(sales(doc)).hasSize(1);
    }

    @Test
    void marketplaceGroupsStillIgnoreDirectEvents() {
        UUID doc = UUID.randomUUID();
        String event = saleEvent(UUID.randomUUID(), COMPANY, doc, false, POSTED, "Budex",
                new SaleLine(P1, 4, "28.00", "20.00"));
        marketplaceListener.handle("inventory-events", event);
        profitListener.handle(event);
        assertThat(sales(doc)).isEmpty();
    }
}
