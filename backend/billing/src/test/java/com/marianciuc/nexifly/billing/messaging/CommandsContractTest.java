package com.marianciuc.nexifly.billing.messaging;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

/** Payloads exactly as in docs/contracts/events/billing-commands.md and order-events.md (orders lane). */
class CommandsContractTest {

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void issueInvoicesAsPublishedByOrders() {
        JsonNode p = json.readTree("""
                {"orderId":"00000000-0000-0000-00a0-202611000150","orderNumber":"ZAM/2026/11/0150",
                 "seller":{"companyId":"00000000-0000-0000-0000-000000000020"},"buyer":{"companyId":"00000000-0000-0000-0000-000000000030"},
                 "lines":[{"offerId":"off-1","productId":null,"sku":null,"name":"Folia stretch","qty":10,"unit":"szt.",
                           "unitPriceNet":{"amount":"21.90","currency":"PLN"},"vatRate":23,
                           "lineNet":{"amount":"219.00","currency":"PLN"},"lineVat":{"amount":"50.37","currency":"PLN"}}],
                 "delivery":{"priceNet":{"amount":"0.00","currency":"PLN"},"vatRate":23},
                 "goodsNet":{"amount":"219.00","currency":"PLN"},"vat":{"amount":"50.37","currency":"PLN"},
                 "totalGross":{"amount":"269.37","currency":"PLN"},"commission":{"ratePct":3.5,"net":{"amount":"7.67","currency":"PLN"}},
                 "saleDate":"2026-11-28","paymentDueAt":"2026-11-28T10:00:00Z","expectedInvoiceKinds":["GOODS"],"unknownField":1}
                """);
        Commands.IssueInvoices c = Commands.issueInvoices(p);
        assertThat(c.seller().companyId()).hasToString("00000000-0000-0000-0000-000000000020");
        assertThat(c.seller().complete()).isFalse(); // ids only → users billing-profile / snapshot
        assertThat(c.lines()).singleElement().satisfies(l -> {
            assertThat(l.sku()).isEqualTo("off-1");
            assertThat(l.quantity()).isEqualByComparingTo("10");
            assertThat(l.unitPriceNet()).isEqualByComparingTo("21.90");
        });
        assertThat(c.commissionNet()).isEqualByComparingTo("7.67");
        assertThat(c.commissionRatePct()).isEqualByComparingTo("3.5");
        assertThat(c.expectedInvoiceKinds()).containsExactly("GOODS");
        assertThat(c.expectsTransport()).isFalse();
        assertThat(c.totalGross()).isEqualByComparingTo("269.37");
        assertThat(c.paymentDueAt()).hasToString("2026-11-28T10:00:00Z");
    }

    @Test
    void creditNoteAndRefundNaturalKeys() {
        Commands.IssueCreditNote dispute = Commands.issueCreditNote(json.readTree("""
                {"orderId":"00000000-0000-0000-00a0-202611000150","invoiceKind":"GOODS",
                 "amountGross":{"amount":"50.00","currency":"PLN"},"reason":"DISPUTE_CREDIT","disputeId":"7f1c0d1e-0000-4000-8000-000000000001"}"""));
        assertThat(dispute.naturalKey()).isEqualTo("DISPUTE:7f1c0d1e-0000-4000-8000-000000000001");
        Commands.IssueCreditNote cancel = Commands.issueCreditNote(json.readTree("""
                {"orderId":"00000000-0000-0000-00a0-202611000150","invoiceKind":"GOODS",
                 "amountGross":{"amount":"50.00","currency":"PLN"},"reason":"ORDER_CANCELLED"}"""));
        assertThat(cancel.naturalKey()).isEqualTo("REASON:ORDER_CANCELLED");
        Commands.RefundPayment refund = Commands.refundPayment(json.readTree("""
                {"orderId":"00000000-0000-0000-00a0-202611000150","amount":{"amount":"269.37","currency":"PLN"},"reason":"PAYMENT_TIMEOUT"}"""));
        assertThat(refund.amount()).isEqualByComparingTo("269.37");
        assertThat(refund.reason()).isEqualTo("PAYMENT_TIMEOUT");
    }

    @Test
    void orderCompletedAsPublished() {
        Commands.OrderCompleted c = Commands.orderCompleted(json.readTree("""
                {"orderId":"00000000-0000-0000-00a0-202611000150","buyerCompanyId":"00000000-0000-0000-0000-000000000030",
                 "sellerCompanyId":"00000000-0000-0000-0000-000000000020","completedAt":"2026-11-30T10:00:00Z","onTime":true,
                 "inFull":true,"leadTimeHours":52,"goodsNet":{"amount":"219.00","currency":"PLN"},
                 "commissionNet":{"amount":"7.67","currency":"PLN"}}"""));
        assertThat(c.goodsNet()).isEqualByComparingTo("219.00");
        assertThat(c.commissionNet()).isEqualByComparingTo("7.67");
        assertThat(c.orderNumber()).isNull();
    }
}
