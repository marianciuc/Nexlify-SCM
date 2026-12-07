package com.marianciuc.nexifly.billing.direct;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.billing.direct.DirectInvoiceEvents.LineDelta;
import com.marianciuc.nexifly.billing.invoice.Invoice;
import com.marianciuc.nexifly.billing.invoice.InvoiceKind;
import com.marianciuc.nexifly.billing.invoice.InvoiceLine;
import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The direct-invoice events as {@link DirectInvoiceEvents} builds them against {@code billing-events.schema.json}. */
class DirectInvoiceEventsContractTest {

    private final JsonMapper json = JsonMapper.builder().build();
    private final OutboxWriter outbox = mock(OutboxWriter.class);
    private final DirectInvoiceEvents events = new DirectInvoiceEvents(outbox,
            Clock.fixed(Instant.parse("2026-12-07T11:00:00Z"), ZoneOffset.UTC));
    private final UUID company = UUID.randomUUID();
    private final UUID order = UUID.randomUUID();
    private final UUID orderLine = UUID.randomUUID();

    private Invoice invoice(InvoiceKind kind, String faKind) {
        Invoice inv = new Invoice();
        inv.setId(UUID.randomUUID());
        inv.setNumber("FV/2026/12/00001");
        inv.setKind(kind);
        inv.setFaKind(faKind);
        inv.setIssuerCompanyId(company);
        inv.setSalesOrderId(order);
        inv.setSalesOrderNumber("ZS/2026/12/0001");
        inv.setBuyerCounterpartyId(UUID.randomUUID());
        inv.setIssuedAt(Instant.parse("2026-12-07T10:00:00Z"));
        inv.setNet(new BigDecimal("100.00"));
        inv.setVat(new BigDecimal("23.00"));
        inv.setGross(new BigDecimal("123.00"));
        InvoiceLine l = new InvoiceLine();
        l.setSalesOrderLineId(orderLine);
        l.setBaseQuantity(6);
        inv.addLine(l);
        return inv;
    }

    private JsonNode sent(String eventType) {
        ArgumentCaptor<Object> payload = ArgumentCaptor.forClass(Object.class);
        verify(outbox).write(eq("SalesOrder"), eq(order), eq("billing-events"), eq(eventType), eq(1), eq(company),
                payload.capture());
        return json.valueToTree(payload.getValue());
    }

    @Test
    void schemaDeclaresTheThreeEvents() throws Exception {
        DirectInvoiceEventSchema schema = DirectInvoiceEventSchema.load();
        assertThat(schema.declares("DirectInvoiceIssued")).isTrue();
        assertThat(schema.declares("DirectInvoiceCancelled")).isTrue();
        assertThat(schema.declares("InvoiceKsefStatusChanged")).isTrue();
    }

    @Test
    void issuedPayloadOfARealDirectInvoiceValidates() throws Exception {
        Invoice inv = invoice(InvoiceKind.DIRECT, "VAT");
        events.issued(inv, DirectInvoiceEvents.deltasOf(inv), false);

        JsonNode p = sent("DirectInvoiceIssued");
        assertThat(DirectInvoiceEventSchema.load().validate("DirectInvoiceIssued", p)).isEmpty();
        assertThat(p.get("faKind").asString()).isEqualTo("VAT");
        assertThat(p.get("companyId").asString()).isEqualTo(company.toString());
        assertThat(p.get("gross").get("amount").asString()).isEqualTo("123.00");
        assertThat(p.get("lines").get(0).get("orderLineId").asString()).isEqualTo(orderLine.toString());
        assertThat(p.get("lines").get(0).get("baseQuantity").asInt()).isEqualTo(6);
    }

    @Test
    void proformaCarriesNullFaKindAndNoLines() throws Exception {
        Invoice inv = invoice(InvoiceKind.PROFORMA, null);
        events.issued(inv, DirectInvoiceEvents.deltasOf(inv), false);

        JsonNode p = sent("DirectInvoiceIssued");
        assertThat(DirectInvoiceEventSchema.load().validate("DirectInvoiceIssued", p)).isEmpty();
        assertThat(p.has("faKind")).isTrue();
        assertThat(p.get("faKind").isNull()).isTrue();
        assertThat(p.get("lines")).isEmpty();
    }

    @Test
    void cancelledPayloadHasNegatedLinesAndCancelledAt() throws Exception {
        Invoice inv = invoice(InvoiceKind.DIRECT, "VAT");
        events.cancelled(inv, DirectInvoiceEvents.negated(DirectInvoiceEvents.deltasOf(inv)), false);

        JsonNode p = sent("DirectInvoiceCancelled");
        assertThat(DirectInvoiceEventSchema.load().validate("DirectInvoiceCancelled", p)).isEmpty();
        assertThat(p.get("faKind").asString()).isEqualTo("VAT"); // inventory reads coverage from KOR_ZAL cancels
        assertThat(p.has("issuedAt")).isFalse();
        assertThat(p.get("cancelledAt").asString()).isEqualTo("2026-12-07T11:00:00Z");
        assertThat(p.get("lines").get(0).get("baseQuantity").asInt()).isEqualTo(-6);
    }

    @Test
    void cancelledKorZalCarriesItsFaKindAndValidates() throws Exception {
        Invoice inv = invoice(InvoiceKind.DIRECT_CORRECTION, "KOR_ZAL");
        events.cancelled(inv, List.of(), true);

        JsonNode p = sent("DirectInvoiceCancelled");
        assertThat(DirectInvoiceEventSchema.load().validate("DirectInvoiceCancelled", p)).isEmpty();
        assertThat(p.get("kind").asString()).isEqualTo("DIRECT_CORRECTION");
        assertThat(p.get("faKind").asString()).isEqualTo("KOR_ZAL");
        assertThat(p.get("coveredByAdvances").asBoolean()).isTrue();
    }

    @Test
    void deltasOfACorrectionAreLeftToTheCorrectionService() {
        // a correction row holds the state after it, not a delta
        assertThat(DirectInvoiceEvents.deltasOf(invoice(InvoiceKind.DIRECT_CORRECTION, "KOR"))).isEmpty();
        assertThat(DirectInvoiceEvents.deltasOf(invoice(InvoiceKind.ADVANCE, "ZAL"))).isEmpty();
    }

    @Test
    void noOrderIdOrBuyerKeys() {
        Invoice inv = invoice(InvoiceKind.DIRECT, "VAT");
        events.issued(inv, List.of(new LineDelta(orderLine, 6)), true);

        JsonNode p = sent("DirectInvoiceIssued");
        assertThat(p.has("orderId")).isFalse();
        assertThat(p.has("buyerCompanyId")).isFalse();
        assertThat(p.has("sellerCompanyId")).isFalse();
        assertThat(p.get("coveredByAdvances").asBoolean()).isTrue();
    }

    @Test
    void validatorRejectsMissingKeys() throws Exception {
        Invoice inv = invoice(InvoiceKind.DIRECT, "VAT");
        events.issued(inv, DirectInvoiceEvents.deltasOf(inv), false);
        tools.jackson.databind.node.ObjectNode p = (tools.jackson.databind.node.ObjectNode) sent("DirectInvoiceIssued");

        DirectInvoiceEventSchema schema = DirectInvoiceEventSchema.load();
        for (String key : List.of("invoiceId", "companyId", "salesOrderId", "gross", "coveredByAdvances", "lines", "faKind")) {
            tools.jackson.databind.node.ObjectNode copy = p.deepCopy();
            copy.remove(key);
            assertThat(schema.validate("DirectInvoiceIssued", copy)).as(key).anyMatch(e -> e.contains(key));
        }
        tools.jackson.databind.node.ObjectNode bad = p.deepCopy();
        bad.put("kind", "GOODS");
        assertThat(schema.validate("DirectInvoiceIssued", bad)).isNotEmpty();
    }

    @Test
    void ksefStatusChangedIsSchemaValid() throws Exception {
        JsonNode p = json.readTree("""
                {"invoiceId":"3f2b8c1e-0a4d-4c6e-9b7a-1d2e3f405162","invoiceNumber":"FV/2026/12/00001",
                 "kind":"DIRECT","companyId":"3f2b8c1e-0a4d-4c6e-9b7a-1d2e3f405162","salesOrderId":null,
                 "ksefStatus":"ACCEPTED","ksefNumber":null,"errorCode":null,"coveredByAdvances":null}""");
        assertThat(DirectInvoiceEventSchema.load().validate("InvoiceKsefStatusChanged", p)).isEmpty();
    }
}
