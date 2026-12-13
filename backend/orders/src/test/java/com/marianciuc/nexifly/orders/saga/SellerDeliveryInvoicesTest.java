package com.marianciuc.nexifly.orders.saga;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.commons.money.Money;
import com.marianciuc.nexifly.orders.checkout.CheckoutService;
import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.entity.DeliveryModes;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderLineEn;
import com.marianciuc.nexifly.orders.pricing.PricedLine;
import com.marianciuc.nexifly.orders.pricing.PricingService;
import com.marianciuc.nexifly.orders.support.Topics;

import tools.jackson.databind.json.JsonMapper;

/**
 * WS-6 §5.13 / example §14.2 (Review Focus 4): an order carried by the seller's own fleet puts the delivery on the
 * seller's goods invoice as a line without commission; no platform TRANSPORT invoice; the amounts add up exactly.
 */
class SellerDeliveryInvoicesTest {

    static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    static final BigDecimal VAT = PricingService.VAT_23;

    OutboxWriter outbox;
    SagaMessages messages;
    OrderEn order;

    @BeforeEach
    void setUp() {
        outbox = mock(OutboxWriter.class);
        messages = new SagaMessages(outbox, Clock.fixed(NOW, ZoneOffset.UTC), JsonMapper.builder().build());
        order = SagaTestOrders.order(OrderStatus.SUBMITTED, NOW);
        order.setBuyerCompanyId(java.util.UUID.randomUUID());
        order.setSellerCompanyId(java.util.UUID.randomUUID());
    }

    /** 10 × 18,00 at VAT 23 %, commission 5 %, delivery 78,48 — priced by the checkout rules (I3). */
    void example14_2(String mode) {
        BigDecimal lineNet = new BigDecimal("18.00").multiply(BigDecimal.TEN).setScale(2, RoundingMode.HALF_UP);
        BigDecimal lineVat = PricingService.vat(lineNet, VAT);
        BigDecimal commission = lineNet.multiply(new BigDecimal("5")).divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
        PricedLine priced = new PricedLine(null, 10, new BigDecimal("18.00"), "bazowa", VAT, lineNet, lineVat,
                new BigDecimal("5"), commission);
        CheckoutService.Totals t = CheckoutService.totals(List.of(priced), new BigDecimal("78.48"));

        OrderLineEn l = new OrderLineEn();
        l.setOfferId("offer-cement");
        l.setProductName("Cement CEM II 25 kg");
        l.setQuantity(10);
        l.setUnit("szt.");
        l.setUnitPriceNet(priced.unitPriceNet());
        l.setVatRate(VAT);
        l.setLineNet(lineNet);
        l.setLineVat(lineVat);
        l.setCommissionRatePct(new BigDecimal("5"));
        l.setCommissionNet(commission);
        order.addLine(l);
        order.setGoodsNet(t.goodsNet());
        order.setVatAmount(t.vat());
        order.setDeliveryPriceNet(new BigDecimal("78.48"));
        order.setTotalGross(t.totalGross());
        order.setCommissionNet(commission);
        order.setDeliveryMode(mode);
    }

    @SuppressWarnings("unchecked")
    Map<String, Object> issued() {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).write(eq(SagaMessages.AGGREGATE), eq(order.getId()), eq(Topics.BILLING_COMMANDS),
                eq("IssueInvoices"), anyInt(), any(), payload.capture());
        return (Map<String, Object>) payload.getValue();
    }

    static BigDecimal amount(Object money) {
        return ((Money) money).amount();
    }

    @Test
    @DisplayName("§14.2: goods invoice netto 258,48, VAT 59,45, brutto 317,93, commission 9,00, delivery line 0 %")
    void example14_2SellerDeliveryInvoice() {
        example14_2(DeliveryModes.SELLER);
        assertThat(order.getTotalGross()).isEqualByComparingTo("317.93");
        assertThat(order.getVatAmount()).isEqualByComparingTo("59.45");

        messages.issueInvoices(order, OrderSagaOrchestrator.expectedInvoiceKinds(order));
        Map<String, Object> p = issued();

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> lines = (List<Map<String, Object>>) p.get("lines");
        assertThat(lines).hasSize(2);
        Map<String, Object> delivery = lines.get(1);
        assertThat(delivery.get("name")).isEqualTo("Dostawa transportem sprzedawcy — zamówienie ZAM/2026/11/0001");
        assertThat(delivery.get("qty")).isEqualTo(1);
        assertThat(delivery.get("unit")).isEqualTo("usł.");
        assertThat(amount(delivery.get("unitPriceNet"))).isEqualByComparingTo("78.48");
        assertThat((BigDecimal) delivery.get("vatRate")).isEqualByComparingTo("23");
        assertThat((BigDecimal) delivery.get("commissionRatePct")).isEqualByComparingTo("0");
        assertThat(amount(delivery.get("commissionNet"))).isEqualByComparingTo("0.00");
        assertThat(amount(((Map<String, Object>) p.get("delivery")).get("priceNet"))).isEqualByComparingTo("0.00");

        // the goods invoice billing builds from these lines: VAT per rate on the summed nets (InvoiceCalculator)
        BigDecimal net = lines.stream().map(x -> amount(x.get("lineNet"))).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal vat = PricingService.vat(net, VAT);
        BigDecimal lineVatSum = lines.stream().map(x -> amount(x.get("lineVat"))).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(net).isEqualByComparingTo("258.48");
        assertThat(vat).isEqualByComparingTo("59.45");
        assertThat(lineVatSum).isEqualByComparingTo("59.45");
        assertThat(net.add(vat)).isEqualByComparingTo("317.93");
        assertThat(amount(p.get("totalGross"))).isEqualByComparingTo("317.93");
        assertThat(amount(p.get("vat"))).isEqualByComparingTo("59.45");

        // commission only on the goods: 5 % × 180,00 = 9,00; the delivery line adds nothing
        assertThat(amount(((Map<String, Object>) p.get("commission")).get("net"))).isEqualByComparingTo("9.00");
        BigDecimal lineCommission = lines.stream()
                .map(x -> amount(x.get("lineNet")).multiply((BigDecimal) x.get("commissionRatePct"))
                        .divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(lineCommission).isEqualByComparingTo("9.00");
        assertThat(p.get("expectedInvoiceKinds")).isEqualTo(List.of("GOODS"));
    }

    @Test
    @DisplayName("SELLER → only a GOODS invoice is expected, even with a delivery price")
    void sellerDeliveryExpectsGoodsOnly() {
        example14_2(DeliveryModes.SELLER);
        assertThat(OrderSagaOrchestrator.expectedInvoiceKinds(order)).containsExactly("GOODS");
    }

    @Test
    @DisplayName("PLATFORM: GOODS + TRANSPORT, goods lines only, delivery priced on the TRANSPORT invoice")
    void platformDeliveryUnchanged() {
        example14_2(DeliveryModes.PLATFORM);
        assertThat(OrderSagaOrchestrator.expectedInvoiceKinds(order)).containsExactly("GOODS", "TRANSPORT");

        messages.issueInvoices(order, OrderSagaOrchestrator.expectedInvoiceKinds(order));
        Map<String, Object> p = issued();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> lines = (List<Map<String, Object>>) p.get("lines");
        assertThat(lines).hasSize(1);
        assertThat(lines.getFirst().get("offerId")).isEqualTo("offer-cement");
        @SuppressWarnings("unchecked")
        Map<String, Object> delivery = (Map<String, Object>) p.get("delivery");
        assertThat(amount(delivery.get("priceNet"))).isEqualByComparingTo("78.48");
        assertThat(delivery.get("vatRate")).isEqualTo(23);
        assertThat(p.get("expectedInvoiceKinds")).isEqualTo(List.of("GOODS", "TRANSPORT"));
        assertThat(amount(p.get("totalGross"))).isEqualByComparingTo("317.93");
    }

    @Test
    @DisplayName("no delivery price on the platform fleet → GOODS only (unchanged)")
    void freePlatformDeliveryIsGoodsOnly() {
        example14_2(DeliveryModes.PLATFORM);
        order.setDeliveryPriceNet(BigDecimal.ZERO);
        assertThat(OrderSagaOrchestrator.expectedInvoiceKinds(order)).containsExactly("GOODS");
    }
}
