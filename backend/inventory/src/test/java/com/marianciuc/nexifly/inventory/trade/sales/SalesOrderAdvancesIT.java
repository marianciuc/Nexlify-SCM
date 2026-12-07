package com.marianciuc.nexifly.inventory.trade.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import tools.jackson.databind.JsonNode;

/**
 * A sales order with live advances (WS-4 spec §5.9): {@code advance_gross} follows the billing events, the order cannot
 * be cancelled while it is above zero, and the view shows it to everybody but the warehouse operator.
 */
@Tag("integration")
class SalesOrderAdvancesIT extends SalesIssueItBase {

    @Autowired
    InvoiceEventsListener listener;

    /** A confirmed order of one line of 10 pieces. */
    String order() throws Exception {
        String p = product("ADV-" + UUID.randomUUID().toString().substring(0, 6), null);
        batch(p, 20, "B1", null, "1.00");
        return confirmed(line(p, null, 10, "100.00", "null"));
    }

    /** A billing event of an advance ({@code faKind} ZAL) or a KOR_ZAL with its gross, as Kafka carries it. */
    void event(String type, String order, String kind, String faKind, String gross) {
        listener.onMessage("""
                {"eventId":"%s","eventType":"%s","eventVersion":1,"occurredAt":"2026-12-07T10:00:00Z","producer":"billing-service",
                 "aggregateType":"SalesOrder","aggregateId":"%s","payload":{"invoiceId":"%s","invoiceNumber":"FZ/2026/12/0001",
                 "kind":"%s","faKind":"%s","companyId":"%s","salesOrderId":"%s","salesOrderNumber":null,"counterpartyId":null,
                 "issuedAt":"2026-12-07T10:00:00Z","gross":{"amount":"%s","currency":"PLN"},"coveredByAdvances":false,
                 "lines":[]}}"""
                .formatted(UUID.randomUUID(), type, order, UUID.randomUUID(), kind, faKind, company, order, gross));
    }

    @Test
    void cancelWithAdvancesIs409() throws Exception {
        String order = order();
        event("DirectInvoiceIssued", order, "ADVANCE", "ZAL", "300.00");

        verb(order, "cancel").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_HAS_ADVANCES"))
                .andExpect(jsonPath("$.detail").value(
                        "Skoryguj fakturę zaliczkową do zera lub ją anuluj; zwrot wpłaty — w rozrachunkach"));

        assertThat(orderStatus(order)).isEqualTo("CONFIRMED");
        // a KOR_ZAL that leaves part of the advance still blocks
        event("DirectInvoiceIssued", order, "DIRECT_CORRECTION", "KOR_ZAL", "-299.99");
        verb(order, "cancel").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_HAS_ADVANCES"));
    }

    @Test
    void cancelAfterAdvanceCorrectedToZeroSucceeds() throws Exception {
        String corrected = order();
        event("DirectInvoiceIssued", corrected, "ADVANCE", "ZAL", "300.00");
        event("DirectInvoiceIssued", corrected, "DIRECT_CORRECTION", "KOR_ZAL", "-300.00");

        verb(corrected, "cancel").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.advanceGross").value(0.0));

        String cancelledZal = order();
        event("DirectInvoiceIssued", cancelledZal, "ADVANCE", "ZAL", "300.00");
        event("DirectInvoiceCancelled", cancelledZal, "ADVANCE", "ZAL", "300.00");
        verb(cancelledZal, "cancel").andExpect(status().isOk());
        assertThat(orderStatus(cancelledZal)).isEqualTo("CANCELLED");
    }

    @Test
    void viewCarriesAdvanceGross() throws Exception {
        String order = order();
        get(order, SALES).andExpect(status().isOk()).andExpect(jsonPath("$.advanceGross").value(0.0));

        event("DirectInvoiceIssued", order, "ADVANCE", "ZAL", "300.00");

        get(order, SALES).andExpect(status().isOk()).andExpect(jsonPath("$.advanceGross").value(300.0));
        get(order, ADMIN).andExpect(status().isOk()).andExpect(jsonPath("$.advanceGross").value(300.0));
    }

    @Test
    void operatorDoesNotSeeAdvanceGross() throws Exception {
        String order = order();
        event("DirectInvoiceIssued", order, "ADVANCE", "ZAL", "300.00");

        JsonNode view = tree(get(order, OPERATOR).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());

        assertThat(view.has("advanceGross")).isFalse();
        assertThat(view.get("status").asString()).isEqualTo("CONFIRMED");
        JsonNode supervisor = tree(get(order, SUPERVISOR).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString());
        assertThat(supervisor.get("advanceGross").decimalValue()).isEqualByComparingTo("300.00");
    }
}
