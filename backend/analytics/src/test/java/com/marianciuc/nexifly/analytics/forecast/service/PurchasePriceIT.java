package com.marianciuc.nexifly.analytics.forecast.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.marianciuc.nexifly.analytics.forecast.ingest.DemandEventListener;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.PriceRow;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.ProductPrices;
import com.marianciuc.nexifly.analytics.forecast.web.ForecastDtos.PurchasePriceList;
import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.error.ErrorCodes;

/** Purchase price history from the PZ lines of purchase orders (spec §5.15), on every plan. */
class PurchasePriceIT extends ForecastServiceItBase {

    static final UUID S1 = UUID.fromString("00000000-0000-0000-0000-0000000000d1");
    static final UUID S2 = UUID.fromString("00000000-0000-0000-0000-0000000000d2");
    static final UUID P3 = UUID.fromString("00000000-0000-0000-0000-0000000000a3");

    @Autowired
    PurchasePriceService service;
    @Autowired
    DemandEventListener listener;

    /** A live PZ line of a purchase order: {@code qty} pieces for {@code amount} net. */
    UUID pz(UUID company, UUID product, UUID supplier, String supplierName, UUID order, Instant sentAt,
            Instant postedAt, int qty, String amount, boolean reversed) {
        UUID doc = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO direct_purchase_lines (document_id, product_id, company_id, supplier_id, supplier_name,
                    warehouse_id, document_number, purchase_order_id, purchase_order_number, order_date, sent_at,
                    posted_at, quantity, amount_net, reversed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", doc, product, company, supplier,
                supplierName, UUID.nameUUIDFromBytes("wh".getBytes()), "PZ/" + doc.toString().substring(0, 4), order,
                "ZZ/" + order.toString().substring(0, 4), java.sql.Date.valueOf(LocalDate.ofInstant(sentAt,
                        com.marianciuc.nexifly.commons.time.NexlifyTime.ZONE)),
                Timestamp.from(sentAt), Timestamp.from(postedAt), qty, new BigDecimal(amount),
                reversed ? Timestamp.from(postedAt.plusSeconds(60)) : null);
        return doc;
    }

    UUID pz(UUID product, UUID supplier, Instant postedAt, int qty, String amount) {
        return pz(A, product, supplier, "Supplier " + supplier.toString().substring(35), UUID.randomUUID(),
                postedAt.minusSeconds(5 * 86400), postedAt, qty, amount, false);
    }

    static Instant at(String date) {
        return Instant.parse(date + "T10:00:00Z");
    }

    PriceRow row(PurchasePriceList l, UUID product) {
        return l.items().stream().filter(i -> i.productId().equals(product.toString())).findFirst().orElseThrow();
    }

    @Test
    void example14_6ThroughEvents() {
        productDim(A, P1);
        listener.handle(purchaseEvent(UUID.randomUUID(), A, UUID.randomUUID(), false, at("2026-11-10"), "Hurtownia",
                "2026-11-03", "2026-11-03T09:00:00Z", "2026-11-10", new PurchaseLine(P1, 40, "498.00")));
        listener.handle(purchaseEvent(UUID.randomUUID(), A, UUID.randomUUID(), false, at("2026-11-20"), "Hurtownia",
                "2026-11-13", "2026-11-13T09:00:00Z", "2026-11-20", new PurchaseLine(P1, 60, "780.00")));

        PurchasePriceList l = service.list(A, null, null, null);

        assertThat(l.to()).isEqualTo("2026-12-08");
        assertThat(l.from()).isEqualTo("2026-09-10");
        assertThat(l.items()).hasSize(1);
        PriceRow r = l.items().get(0);
        assertThat(r.lastPrice()).isEqualTo("13.0000");
        assertThat(r.avgPrice()).isEqualTo("12.7800");
        assertThat(r.minPrice()).isEqualTo("12.4500");
        assertThat(r.maxPrice()).isEqualTo("13.0000");
        assertThat(r.changePct()).isEqualTo(0.0442);
        assertThat(r.receipts()).isEqualTo(2);
        assertThat(r.lastSupplier().name()).isEqualTo("Hurtownia");
        assertThat(r.prevAvgPrice()).isNull();
        assertThat(r.sku()).isEqualTo("SKU");
    }

    @Test
    void prevAvgOverThePrecedingPeriodOfEqualLength() {
        pz(P1, S1, at("2026-10-15"), 10, "100.00");      // previous period 10.0000
        pz(P1, S1, at("2026-10-20"), 10, "120.00");      // previous period avg 11.0000
        pz(P1, S1, at("2026-11-10"), 10, "130.00");      // period 13.0000
        pz(P1, S1, at("2026-09-01"), 10, "999.00");      // before both periods

        PurchasePriceList l = service.list(A, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), null);

        PriceRow r = row(l, P1);
        assertThat(r.avgPrice()).isEqualTo("13.0000");
        assertThat(r.prevAvgPrice()).isEqualTo("11.0000");
        assertThat(r.receipts()).isEqualTo(1);
        assertThat(r.changePct()).isNull();   // one receipt in the period: nothing to compare
        assertThat(l.from()).isEqualTo("2026-11-01");
    }

    @Test
    void reversedReceiptExcluded() {
        UUID po = UUID.randomUUID();
        pz(A, P1, S1, "S1", po, at("2026-11-01"), at("2026-11-05"), 10, "100.00", false);
        pz(A, P1, S1, "S1", UUID.randomUUID(), at("2026-11-10"), at("2026-11-12"), 10, "900.00", true);
        // a PZ without a purchase order (opening balance) is not a purchase price either
        jdbc.update("""
                INSERT INTO direct_purchase_lines (document_id, product_id, company_id, posted_at, quantity,
                                                   amount_net)
                VALUES (?, ?, ?, ?, 10, 5000.00)""", UUID.randomUUID(), P1, A, Timestamp.from(at("2026-11-15")));

        PriceRow r = row(service.list(A, null, null, null), P1);

        assertThat(r.receipts()).isEqualTo(1);
        assertThat(r.lastPrice()).isEqualTo("10.0000");
        assertThat(r.avgPrice()).isEqualTo("10.0000");
        ProductPrices p = service.product(A, P1);
        assertThat(p.receipts()).hasSize(1);
    }

    @Test
    void cheapestNeedsTwoReceipts() {
        pz(P1, S1, at("2026-10-01"), 10, "100.00");
        pz(P1, S1, at("2026-11-01"), 10, "120.00");     // S1: 11.0000 over 2 receipts
        pz(P1, S2, at("2026-11-05"), 10, "50.00");      // S2: 5.0000 but one receipt

        ProductPrices p = service.product(A, P1);

        assertThat(p.cheapestSupplierId()).isEqualTo(S1.toString());
        assertThat(p.suppliers()).hasSize(2);
        assertThat(p.suppliers()).filteredOn(s -> s.supplierId().equals(S2.toString())).singleElement()
                .satisfies(s -> {
                    assertThat(s.avgPrice()).isEqualTo("5.0000");
                    assertThat(s.lastPrice()).isEqualTo("5.0000");
                    assertThat(s.receipts()).isEqualTo(1);
                });

        pz(P1, S2, at("2026-11-20"), 10, "60.00");       // S2 now 5.5000 over 2 receipts
        assertThat(service.product(A, P1).cheapestSupplierId()).isEqualTo(S2.toString());

        // receipts older than 365 days do not count for "cheapest"
        pz(P3, S1, at("2025-01-10"), 10, "10.00");
        pz(P3, S1, at("2025-01-20"), 10, "10.00");
        pz(P3, S2, at("2026-11-05"), 10, "100.00");
        pz(P3, S2, at("2026-11-06"), 10, "100.00");
        assertThat(service.product(A, P3).cheapestSupplierId()).isEqualTo(S2.toString());
        assertThat(service.product(A, UUID.randomUUID()).cheapestSupplierId()).isNull();
    }

    @Test
    void receiptsNewestFirstWithLeadTimeOfTheFirstPzOfTheOrder() {
        UUID po = UUID.randomUUID();
        pz(A, P1, S1, "S1", po, at("2026-11-01"), at("2026-11-08"), 10, "100.00", false);   // 7 days
        pz(A, P1, S1, "S1", po, at("2026-11-01"), at("2026-11-12"), 5, "52.50", false);     // same order: still 7
        UUID po2 = UUID.randomUUID();
        pz(A, P1, S1, "S1", po2, at("2026-11-20"), at("2026-11-24"), 4, "48.00", false);    // 4 days

        ProductPrices p = service.product(A, P1);

        assertThat(p.receipts()).extracting("postedAt").containsExactly("2026-11-24T10:00:00Z", "2026-11-12T10:00:00Z",
                "2026-11-08T10:00:00Z");
        assertThat(p.receipts()).extracting("leadTimeDays").containsExactly(4, 7, 7);
        assertThat(p.receipts().get(1).unitPrice()).isEqualTo("10.5000");
        assertThat(p.receipts().get(1).amountNet()).isEqualTo("52.50");
        assertThat(p.receipts().get(1).quantity()).isEqualTo(5);
        assertThat(p.receipts().get(0).supplierName()).isEqualTo("S1");
        assertThat(p.suppliers()).singleElement().satisfies(s -> {
            assertThat(s.receipts()).isEqualTo(3);
            assertThat(s.avgLeadTimeDays()).isEqualTo(5.5);   // two orders: 7 and 4
            assertThat(s.name()).isEqualTo("S1");
            assertThat(s.lastPrice()).isEqualTo("12.0000");
        });
    }

    @Test
    void spendByMonthAndSupplier() {
        pz(P1, S1, at("2026-10-05"), 10, "100.00");
        pz(P2, S1, at("2026-10-06"), 5, "40.00");
        pz(P1, S2, at("2026-10-07"), 1, "500.00");
        // 23:30 UTC on 31 October is already 1 November in Warsaw
        pz(P1, S1, Instant.parse("2026-10-31T23:30:00Z"), 3, "30.00");
        pz(P1, S1, at("2026-11-20"), 2, "25.00");

        PurchasePriceList l = service.list(A, null, null, null);

        assertThat(l.spendByMonth()).extracting("month", "supplierId", "amountNet").containsExactly(
                org.assertj.core.groups.Tuple.tuple("2026-10", S2.toString(), "500.00"),
                org.assertj.core.groups.Tuple.tuple("2026-10", S1.toString(), "140.00"),
                org.assertj.core.groups.Tuple.tuple("2026-11", S1.toString(), "55.00"));
        assertThat(l.spendByMonth().get(0).supplierName()).isEqualTo("Supplier 2");

        PurchasePriceList only = service.list(A, null, null, S1);
        assertThat(only.spendByMonth()).extracting("supplierId").containsOnly(S1.toString());
        assertThat(only.items()).hasSize(2);   // P1 and P2 bought from S1
        assertThat(row(only, P1).receipts()).isEqualTo(3);
    }

    @Test
    void topIncreasesOrdered() {
        // +10 %, +5 %, -3 % and a single-receipt product
        pz(P1, S1, at("2026-10-01"), 10, "100.00");
        pz(P1, S1, at("2026-11-01"), 10, "110.00");
        pz(P2, S1, at("2026-10-01"), 10, "200.00");
        pz(P2, S1, at("2026-11-01"), 10, "210.00");
        pz(P3, S1, at("2026-10-01"), 10, "100.00");
        pz(P3, S1, at("2026-11-01"), 10, "97.00");
        UUID p4 = UUID.fromString("00000000-0000-0000-0000-0000000000a4");
        pz(p4, S1, at("2026-11-01"), 10, "10.00");

        PurchasePriceList l = service.list(A, null, null, null);

        assertThat(l.topIncreases()).extracting("productId").containsExactly(P1.toString(), P2.toString());
        assertThat(l.topIncreases()).extracting("changePct").containsExactly(0.1, 0.05);
        assertThat(row(l, P3).changePct()).isEqualTo(-0.03);
        assertThat(l.items()).hasSize(4);
    }

    @Test
    void topIncreasesAreAtMostTen() {
        for (int i = 0; i < 12; i++) {
            UUID p = UUID.nameUUIDFromBytes(("p" + i).getBytes());
            pz(p, S1, at("2026-10-01"), 10, "100.00");
            pz(p, S1, at("2026-11-01"), 10, new BigDecimal(101 + i).toPlainString() + ".00");
        }
        PurchasePriceList l = service.list(A, null, null, null);
        assertThat(l.topIncreases()).hasSize(10);
        assertThat(l.topIncreases().get(0).changePct()).isEqualTo(0.12);
    }

    @Test
    void otherCompaniesLinesAreInvisible() {
        pz(B, P1, S1, "S1", UUID.randomUUID(), at("2026-10-01"), at("2026-11-01"), 10, "100.00", false);
        assertThat(service.list(A, null, null, null).items()).isEmpty();
        assertThat(service.list(A, null, null, null).spendByMonth()).isEmpty();
        assertThat(service.product(A, P1).receipts()).isEmpty();
        assertThat(service.product(B, P1).receipts()).hasSize(1);
    }

    @Test
    void rangeOver3YearsIs400() {
        assertBad(() -> service.list(A, LocalDate.of(2023, 12, 1), LocalDate.of(2026, 12, 8), null));
        assertThat(service.list(A, LocalDate.of(2023, 12, 8), LocalDate.of(2026, 12, 8), null).from())
                .isEqualTo("2023-12-08");
        assertBad(() -> service.list(A, LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 1), null));
        // one bound given: the other defaults and the same checks apply
        assertBad(() -> service.list(A, LocalDate.of(2020, 1, 1), null, null));
    }

    @Test
    void badDateIs400() {
        assertBad(() -> AnalysisRange.parse("2026-13-45"));
        assertBad(() -> AnalysisRange.parse("yesterday"));
        assertThat(AnalysisRange.parse(null)).isNull();
        assertThat(AnalysisRange.parse(" ")).isNull();
        assertThat(AnalysisRange.parse("2026-02-28")).isEqualTo(LocalDate.of(2026, 2, 28));
    }

    static void assertBad(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOf(DomainException.class)
                .extracting(e -> ((DomainException) e).getCode()).isEqualTo(ErrorCodes.VALIDATION_FAILED);
    }
}
