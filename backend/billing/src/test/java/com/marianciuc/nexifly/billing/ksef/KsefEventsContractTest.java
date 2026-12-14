package com.marianciuc.nexifly.billing.ksef;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.marianciuc.nexifly.billing.direct.DirectInvoiceEventSchema;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.KsefStatus;
import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** {@code InvoiceKsefStatusChanged} as {@link KsefEvents} writes it, against {@code billing-events.schema.json}. */
class KsefEventsContractTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final OutboxWriter outbox = mock(OutboxWriter.class);
    private final KsefCoverage coverage = mock(KsefCoverage.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<KsefCoverage> coverages = mock(ObjectProvider.class);
    private final KsefEvents events = new KsefEvents(outbox, coverages);
    private final UUID company = UUID.randomUUID();
    private final UUID order = UUID.randomUUID();

    KsefEventsContractTest() {
        when(coverages.getIfAvailable()).thenReturn(coverage);
    }

    private Invoice invoice(InvoiceKind kind, String faKind, KsefStatus status) {
        Invoice inv = new Invoice();
        inv.setId(UUID.randomUUID());
        inv.setNumber("FZ/2026/12/0001");
        inv.setKind(kind);
        inv.setFaKind(faKind);
        inv.setIssuerCompanyId(company);
        inv.setSalesOrderId(order);
        inv.setIssuedAt(Instant.parse("2026-12-07T10:00:00Z"));
        inv.setGross(new BigDecimal("615.00"));
        inv.setKsefStatus(status);
        return inv;
    }

    private JsonNode sent(String aggregate, UUID aggregateId) {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).write(eq(aggregate), eq(aggregateId), eq("billing-events"), eq("InvoiceKsefStatusChanged"),
                eq(1), eq(company), payload.capture());
        return json.valueToTree(payload.getValue());
    }

    @Test
    void statusChangedPayloadValidatesAgainstSchema() throws Exception {
        Invoice inv = invoice(InvoiceKind.DIRECT, "VAT", KsefStatus.ACCEPTED);
        inv.setKsefNumber("7262182980-20261207-2F9D2B000000-57");

        events.statusChanged(inv, KsefStatus.SENT);

        JsonNode p = sent("SalesOrder", order); // keyed by the order: inventory needs per-order ordering
        assertThat(DirectInvoiceEventSchema.load().validate("InvoiceKsefStatusChanged", p)).isEmpty();
        assertThat(p.get("ksefStatus").asString()).isEqualTo("ACCEPTED");
        assertThat(p.get("ksefNumber").asString()).isEqualTo("7262182980-20261207-2F9D2B000000-57");
        assertThat(p.get("kind").asString()).isEqualTo("DIRECT");
        assertThat(p.get("errorCode").isNull()).isTrue();
        assertThat(p.get("coveredByAdvances").isNull()).isTrue();
        verify(coverage, never()).coverageAfter(any(), any());
    }

    @Test
    void rejectedAdvanceCarriesTheCoverageAfterIt() throws Exception {
        Invoice inv = invoice(InvoiceKind.ADVANCE, "ZAL", KsefStatus.REJECTED);
        inv.setKsefErrorCode("KSEF_450");
        when(coverage.coverageAfter(inv, new BigDecimal("1230.00"))).thenReturn(false);

        events.statusChanged(inv, KsefStatus.SENT, new BigDecimal("1230.00"));

        JsonNode p = sent("SalesOrder", order);
        assertThat(DirectInvoiceEventSchema.load().validate("InvoiceKsefStatusChanged", p)).isEmpty();
        assertThat(p.get("coveredByAdvances").asBoolean()).isFalse();
        assertThat(p.get("errorCode").asString()).isEqualTo("KSEF_450");
    }

    @Test
    void retriedKorZalCarriesTheCoverageAndAPlainAdvanceStepDoesNot() {
        Invoice korZal = invoice(InvoiceKind.DIRECT_CORRECTION, "KOR_ZAL", KsefStatus.PENDING);
        when(coverage.orderGross(company, order)).thenReturn(new BigDecimal("615.00"));
        when(coverage.coverageAfter(korZal, new BigDecimal("615.00"))).thenReturn(true);
        events.statusChanged(korZal, KsefStatus.REJECTED); // a user's retry: prepared inline, under its order lock
        assertThat(sent("SalesOrder", order).get("coveredByAdvances").asBoolean()).isTrue();

        // PENDING → SENT of an advance does not move the coverage: not asked, null
        org.mockito.Mockito.clearInvocations(outbox, coverage);
        events.statusChanged(invoice(InvoiceKind.ADVANCE, "ZAL", KsefStatus.SENT), KsefStatus.PENDING);
        assertThat(sent("SalesOrder", order).get("coveredByAdvances").isNull()).isTrue();
        verify(coverage, never()).coverageAfter(any(), any());
    }

    @Test
    void theJobMustPrepareTheCoverageOutsideItsTransaction() {
        Invoice inv = invoice(InvoiceKind.ADVANCE, "ZAL", KsefStatus.REJECTED);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> events.statusChanged(inv, KsefStatus.SENT, null))
                .isInstanceOf(KsefEvents.CoverageNotPrepared.class);
        verify(outbox, never()).write(any(), any(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), any(), any());
        verify(coverage, never()).orderGross(any(), any());
        assertThat(KsefEvents.needsCoverage(InvoiceKind.ADVANCE, "ZAL", order, KsefStatus.SENT, KsefStatus.REJECTED))
                .isTrue();
        assertThat(KsefEvents.needsCoverage(InvoiceKind.DIRECT_CORRECTION, "KOR_ZAL", order, KsefStatus.REJECTED,
                KsefStatus.PENDING)).isTrue();
        assertThat(KsefEvents.needsCoverage(InvoiceKind.ADVANCE, "ZAL", null, KsefStatus.SENT, KsefStatus.REJECTED))
                .isFalse();
        assertThat(KsefEvents.needsCoverage(InvoiceKind.DIRECT, "VAT", order, KsefStatus.SENT, KsefStatus.REJECTED))
                .isFalse();
        assertThat(KsefEvents.needsCoverage(InvoiceKind.ADVANCE, "ZAL", order, KsefStatus.SENT, KsefStatus.ACCEPTED))
                .isFalse();
    }

    @Test
    void invoiceWithoutOrderIsKeyedByItself() {
        Invoice inv = invoice(InvoiceKind.ADVANCE, "ZAL", KsefStatus.REJECTED);
        inv.setSalesOrderId(null);

        events.statusChanged(inv, KsefStatus.SENT);

        JsonNode p = sent("Invoice", inv.getId());
        assertThat(p.get("salesOrderId").isNull()).isTrue();
        assertThat(p.get("coveredByAdvances").isNull()).isTrue();
    }

    @Test
    void noCoverageImplementationMeansNull() {
        when(coverages.getIfAvailable()).thenReturn(null);
        events.statusChanged(invoice(InvoiceKind.ADVANCE, "ZAL", KsefStatus.REJECTED), KsefStatus.SENT, null);
        assertThat(sent("SalesOrder", order).get("coveredByAdvances").isNull()).isTrue();
    }
}
