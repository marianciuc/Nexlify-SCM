package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/** Roles (spec §4.9), tenant isolation and the list of direct invoices. */
class DirectInvoiceAccessIT extends DirectInvoiceItBase {

    static final LocalDate TODAY = LocalDate.now(NexlifyTime.ZONE);

    /** One issued DIRECT invoice of a fresh order; returns its id. */
    String issuedDirect() throws Exception {
        Order o = new Order();
        UUID l = o.line("A", "szt.", 2, 2, "5.0000", "10.00", "23");
        o.wz(l, 2, TODAY).publish();
        return body(issue(o.id, "DIRECT").andExpect(status().isCreated())).get("id").asString();
    }

    List<MockHttpServletRequestBuilder> everyEndpoint(String id) {
        return List.of(
                post(BASE + "/direct-invoices").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"salesOrderId\":\"%s\",\"kind\":\"DIRECT\"}".formatted(UUID.randomUUID())),
                get(BASE + "/direct-invoices"),
                get(BASE + "/direct-invoices/{id}", id),
                post(BASE + "/direct-invoices/{id}/cancel", id),
                get(BASE + "/sales-orders/{id}/invoicing", UUID.randomUUID()));
    }

    @Test
    void operatorAndPurchaserGet403OnEveryEndpoint() throws Exception {
        String id = issuedDirect();
        for (String role : List.of("WAREHOUSE_OPERATOR", "PURCHASER")) {
            for (MockHttpServletRequestBuilder b : everyEndpoint(id)) {
                mvc.perform(as(b, seller, role)).andExpect(status().isForbidden());
            }
        }
        mvc.perform(get(BASE + "/direct-invoices")).andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("SELECT status FROM invoices WHERE id = ?::uuid", String.class, id))
                .isEqualTo("ISSUED");
    }

    @Test
    void supervisorReadsButCannotIssueOrCancel() throws Exception {
        String id = issuedDirect();
        String salesOrder = jdbc.queryForObject("SELECT sales_order_id::text FROM invoices WHERE id = ?::uuid",
                String.class, id);

        mvc.perform(as(get(BASE + "/direct-invoices"), seller, "WAREHOUSE_SUPERVISOR")).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(as(get(BASE + "/direct-invoices/{id}", id), seller, "WAREHOUSE_SUPERVISOR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.actions.canCancel").value(false));
        mvc.perform(as(get(BASE + "/sales-orders/{id}/invoicing", salesOrder), seller, "WAREHOUSE_SUPERVISOR"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.invoices.length()").value(1));
        read(id).andExpect(jsonPath("$.actions.canCancel").value(true));

        mvc.perform(as(everyEndpoint(id).getFirst(), seller, "WAREHOUSE_SUPERVISOR")).andExpect(status().isForbidden());
        mvc.perform(as(post(BASE + "/direct-invoices/{id}/cancel", id), seller, "WAREHOUSE_SUPERVISOR"))
                .andExpect(status().isForbidden());
    }

    @Test
    void otherCompanyGets404OnGetAndCancel() throws Exception {
        String id = issuedDirect();
        UUID other = UUID.randomUUID();

        mvc.perform(as(get(BASE + "/direct-invoices/{id}", id), other, "COMPANY_ADMIN"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(as(post(BASE + "/direct-invoices/{id}/cancel", id), other, "COMPANY_ADMIN"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
        mvc.perform(as(get(BASE + "/direct-invoices"), other, "COMPANY_ADMIN"))
                .andExpect(jsonPath("$.totalElements").value(0));
        assertThat(jdbc.queryForObject("SELECT status FROM invoices WHERE id = ?::uuid", String.class, id))
                .isEqualTo("ISSUED");
    }

    /** A marketplace invoice of the same company is not a direct invoice: 404 here, never listed. */
    @Test
    void marketplaceInvoiceIsNotADirectInvoice() throws Exception {
        UUID goods = DirectInvoiceRows.marketplace(jdbc, "GOODS", seller, UUID.randomUUID(), "FV/M/" + seller,
                "12.30", java.time.Instant.now(), null, null);

        mvc.perform(as(get(BASE + "/direct-invoices/{id}", goods), seller, "COMPANY_ADMIN"))
                .andExpect(status().isNotFound());
        mvc.perform(as(get(BASE + "/direct-invoices"), seller, "COMPANY_ADMIN"))
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void listIsPagedAndFiltersByOrderKindAndKsefStatus() throws Exception {
        Order a = new Order();
        a.counterparty = new com.marianciuc.nexifly.billing.direct.InvoiceSource.Counterparty(UUID.randomUUID(),
                "Sklep Żabka", null, null, null, null, "PL");
        UUID la = a.line("A", "szt.", 4, 4, "1.0000", "4.00", "23");
        a.wz(la, 1, TODAY).publish();
        issue(a.id, "PROFORMA").andExpect(status().isCreated());
        issue(a.id, "DIRECT").andExpect(status().isCreated());
        a.wz(la, 1, TODAY).publish();
        String accepted = body(issue(a.id, "DIRECT").andExpect(status().isCreated())).get("id").asString();
        jdbc.update("UPDATE invoices SET ksef_status = 'ACCEPTED' WHERE id = ?::uuid", accepted);
        Order b = new Order();
        UUID lb = b.line("B", "szt.", 1, 1, "1.0000", "1.00", "23");
        b.wz(lb, 1, TODAY).publish();
        issue(b.id, "DIRECT").andExpect(status().isCreated());

        JsonNode all = list("");
        assertThat(all.get("totalElements").asInt()).isEqualTo(4);
        JsonNode page = list("?page=1&size=3");
        assertThat(page.get("content")).hasSize(1);
        assertThat(page.get("totalPages").asInt()).isEqualTo(2);
        assertThat(page.get("page").asInt()).isEqualTo(1);

        assertThat(list("?salesOrderId=" + a.id).get("totalElements").asInt()).isEqualTo(3);
        assertThat(list("?salesOrderId=" + a.id + "&kind=DIRECT").get("totalElements").asInt()).isEqualTo(2);
        assertThat(list("?kind=proforma").get("content").get(0).get("kind").asString()).isEqualTo("PROFORMA");
        JsonNode ksef = list("?ksefStatus=ACCEPTED");
        assertThat(ksef.get("totalElements").asInt()).isEqualTo(1);
        assertThat(ksef.get("content").get(0).get("id").asString()).isEqualTo(accepted);
        assertThat(list("?q=SKLEP").get("totalElements").asInt()).isEqualTo(3); // buyer name, case-insensitive
        assertThat(list("?q=FV/").get("totalElements").asInt()).isEqualTo(3);

        mvc.perform(as(get(BASE + "/direct-invoices?kind=GOODS"), seller, "COMPANY_ADMIN"))
                .andExpect(status().isBadRequest());
        mvc.perform(as(get(BASE + "/direct-invoices?ksefStatus=LOST"), seller, "COMPANY_ADMIN"))
                .andExpect(status().isBadRequest());
    }

    JsonNode list(String query) throws Exception {
        return body(mvc.perform(as(get(BASE + "/direct-invoices" + query), seller, "SALES_MANAGER"))
                .andExpect(status().isOk()));
    }
}
