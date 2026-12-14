package com.marianciuc.nexifly.orders.saga;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.marianciuc.nexifly.orders.config.OrdersProperties;
import com.marianciuc.nexifly.orders.domain.OrderStatus;
import com.marianciuc.nexifly.orders.domain.entity.OrderEn;
import com.marianciuc.nexifly.orders.domain.entity.OrderInvoiceEn;
import com.marianciuc.nexifly.orders.repository.DisputeRepository;
import com.marianciuc.nexifly.orders.repository.OrderInvoiceRepository;
import com.marianciuc.nexifly.orders.repository.OrderRepository;
import com.marianciuc.nexifly.orders.repository.OrderSagaRepository;
import com.marianciuc.nexifly.orders.repository.OrderShipmentRepository;
import com.marianciuc.nexifly.orders.sourcing.SourcingRequote;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Invoice refs follow billing's {@code invoiceStatus} (additive field of {@code InvoiceCancelled} /
 * {@code CreditNoteIssued}): a paid invoice of a cancelled order is CORRECTED by a faktura korygująca, not CANCELLED
 * (vault 11 §3); replies without the field keep the old behaviour.
 */
class BillingInvoiceStatusRepliesTest {

    static final Instant NOW = Instant.parse("2026-11-27T10:00:00Z");
    static final JsonMapper JSON = JsonMapper.builder().build();

    final Map<UUID, OrderEn> orderStore = new LinkedHashMap<>();
    final Map<UUID, OrderInvoiceEn> invoiceStore = new LinkedHashMap<>();
    OrderSagaOrchestrator orchestrator;

    @BeforeEach
    void setUp() {
        OrderRepository orders = mock(OrderRepository.class);
        OrderSagaRepository sagas = mock(OrderSagaRepository.class);
        OrderInvoiceRepository invoices = mock(OrderInvoiceRepository.class);
        DisputeRepository disputes = mock(DisputeRepository.class);
        when(orders.findById(any())).thenAnswer(i -> Optional.ofNullable(orderStore.get(i.<UUID>getArgument(0))));
        when(sagas.findById(any())).thenReturn(Optional.empty());
        when(invoices.findById(any())).thenAnswer(i -> Optional.ofNullable(invoiceStore.get(i.<UUID>getArgument(0))));
        when(disputes.findByOrderId(any())).thenReturn(Optional.empty());
        OrdersProperties props = new OrdersProperties(0, null, null, null, null, null, null, 0, null, null, null,
                null, null, null, null, false, null);
        orchestrator = new OrderSagaOrchestrator(orders, sagas, mock(OrderShipmentRepository.class), invoices, disputes,
                mock(SagaMessages.class), props, Clock.fixed(NOW, ZoneOffset.UTC), mock(SourcingRequote.class));
    }

    OrderEn order() {
        OrderEn o = SagaTestOrders.order(OrderStatus.CANCELLED, NOW.minusSeconds(3600));
        orderStore.put(o.getId(), o);
        return o;
    }

    OrderInvoiceEn invoice(OrderEn o, String status) {
        OrderInvoiceEn inv = new OrderInvoiceEn();
        inv.setInvoiceId(UUID.randomUUID());
        inv.setOrderId(o.getId());
        inv.setKind("GOODS");
        inv.setGross(new BigDecimal("1000.00"));
        inv.setPaid(new BigDecimal("1000.00"));
        inv.setStatus(status);
        invoiceStore.put(inv.getInvoiceId(), inv);
        return inv;
    }

    static JsonNode p(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return JSON.valueToTree(m);
    }

    @Test
    @DisplayName("InvoiceCancelled{invoiceStatus=CORRECTED} (partly paid invoice) → ref CORRECTED")
    void invoiceCancelledCarriesCorrected() {
        OrderEn o = order();
        OrderInvoiceEn inv = invoice(o, "PARTIALLY_PAID");
        orchestrator.onInvoiceCancelled(p("orderId", o.getId(), "invoiceId", inv.getInvoiceId(), "invoiceStatus", "CORRECTED"));
        assertThat(inv.getStatus()).isEqualTo("CORRECTED");
    }

    @Test
    @DisplayName("CreditNoteIssued{invoiceStatus=CORRECTED} (100 % FK after a paid cancel) → ref CORRECTED")
    void fullCreditNoteMarksRefCorrected() {
        OrderEn o = order();
        OrderInvoiceEn inv = invoice(o, "PAID");
        orchestrator.onCreditNoteIssued(p("orderId", o.getId(), "invoiceId", inv.getInvoiceId(),
                "creditNoteNumber", "FK/0020/2026/11/0001", "invoiceStatus", "CORRECTED"));
        assertThat(inv.getStatus()).isEqualTo("CORRECTED");
    }

    @Test
    @DisplayName("partial credit note (invoice stays PAID) or a reply without invoice fields leaves the ref alone")
    void partialOrLegacyCreditNoteKeepsRef() {
        OrderEn o = order();
        OrderInvoiceEn inv = invoice(o, "PAID");
        orchestrator.onCreditNoteIssued(p("orderId", o.getId(), "invoiceId", inv.getInvoiceId(), "invoiceStatus", "PAID"));
        orchestrator.onCreditNoteIssued(p("orderId", o.getId(), "creditNoteNumber", "FK/1"));
        orchestrator.onCreditNoteIssued(p("orderId", o.getId(), "invoiceId", UUID.randomUUID(), "invoiceStatus", "CORRECTED"));
        assertThat(inv.getStatus()).isEqualTo("PAID");
    }
}
