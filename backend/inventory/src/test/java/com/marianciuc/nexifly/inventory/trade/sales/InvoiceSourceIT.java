package com.marianciuc.nexifly.inventory.trade.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

import com.marianciuc.nexifly.commons.test.TestJwts;

import tools.jackson.databind.JsonNode;

/** {@code GET /api/v1/internal/inventory/sales-orders/{companyId}/{orderId}/invoice-source}. */
@Tag("integration")
class InvoiceSourceIT extends SalesIssueItBase {

    private static final String URL = "/api/v1/internal/inventory/sales-orders/{companyId}/{orderId}/invoice-source";

    ResultActions source(UUID forCompany, String order) throws Exception {
        return mvc.perform(get(URL, forCompany, order).header("Authorization", TestJwts.system())
                .accept(MediaType.APPLICATION_JSON));
    }

    JsonNode snapshot(String order) throws Exception {
        return tree(source(company, order).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    @Test
    void snapshotHasLinesIssuedAndPostedWzOnly() throws Exception {
        String p1 = product("IS-1", null);
        String p2 = product("IS-2", null);
        batch(p1, 50, "B1", 30, "1.00");
        batch(p2, 50, "B2", 30, "1.00");
        String order = confirmed(line(p1, null, 10, "10.0000", "null"), line(p2, null, 5, "20.0000", "null"));
        java.util.List<String> ol = orderLines(order);

        String wz1 = issued(order);
        postDraft(wz1, 6, 0);
        String wz2 = issued(order);
        postDraft(wz2, 2, 0);
        storno(wz2, SUPERVISOR).andExpect(status().isNoContent());
        String wz3 = issued(order); // stays a draft

        JsonNode s = snapshot(order);

        assertThat(s.get("lines")).hasSize(2);
        JsonNode first = s.get("lines").get(0);
        assertThat(first.get("orderLineId").asString()).isEqualTo(ol.get(0));
        assertThat(first.get("sku").asString()).isEqualTo("IS-1");
        assertThat(first.get("baseQuantity").asInt()).isEqualTo(10);
        assertThat(first.get("issuedBase").asInt()).isEqualTo(6);
        assertThat(s.get("lines").get(1).get("issuedBase").asInt()).isZero();
        assertThat(s.get("issues")).hasSize(1);
        JsonNode issue = s.get("issues").get(0);
        assertThat(issue.get("documentId").asString()).isEqualTo(wz1);
        assertThat(issue.get("number").asString()).isNotBlank();
        assertThat(issue.get("postedDate").asString()).isNotBlank();
        assertThat(issue.get("lines")).hasSize(1);
        assertThat(issue.get("lines").get(0).get("orderLineId").asString()).isEqualTo(ol.get(0));
        assertThat(issue.get("lines").get(0).get("baseQuantity").asInt()).isEqualTo(6);
        assertThat(wz3).isNotEqualTo(wz1);
    }

    @Test
    void unitNetPriceIsAfterLineDiscountScale4() throws Exception {
        String p = product("IS-3", null);
        String order = draft(line(p, null, 3, "10.0000", "10"));

        JsonNode l = snapshot(order).get("lines").get(0);

        assertThat(l.get("unitNetPrice").decimalValue()).isEqualByComparingTo("9.0000");
        assertThat(l.get("lineNet").decimalValue()).isEqualByComparingTo("27.00");
        assertThat(l.get("vatRate").asString()).isNotBlank();
    }

    @Test
    void counterpartyAddressComesSeparated() throws Exception {
        String customer = customer(",\"nip\":\"5260250995\",\"street\":\"ul. Długa 5\",\"postalCode\":\"80-001\","
                + "\"city\":\"Gdańsk\",\"country\":\"PL\"");
        String p = product("IS-4", "10.00");
        String order = created(SO, bodyFor(customer, wh, line(p, 1)));

        JsonNode c = snapshot(order).get("counterparty");

        assertThat(c.get("id").asString()).isEqualTo(customer);
        assertThat(c.get("nip").asString()).isEqualTo("5260250995");
        assertThat(c.get("street").asString()).isEqualTo("ul. Długa 5");
        assertThat(c.get("postalCode").asString()).isEqualTo("80-001");
        assertThat(c.get("city").asString()).isEqualTo("Gdańsk");
        assertThat(c.get("country").asString()).isEqualTo("PL");
    }

    /** The rows are looked up by id AND company: a counterparty or product of another company never leaks. */
    @Test
    void counterpartyAndProductOfAnotherCompanyAreNeverReturned() throws Exception {
        String customer = customer(",\"nip\":\"5260250995\",\"street\":\"ul. Obca 1\"");
        String p = product("IS-9", "10.00");
        String order = created(SO, bodyFor(customer, wh, line(p, 1)));
        UUID other = UUID.randomUUID();
        jdbc.update("UPDATE counterparties SET company_id = ? WHERE id = ?::uuid", other, customer);
        jdbc.update("UPDATE products SET company_id = ? WHERE id = ?::uuid", other, p);

        JsonNode s = snapshot(order);

        assertThat(s.hasNonNull("counterparty")).isFalse();
        JsonNode l = s.get("lines").get(0);
        assertThat(l.hasNonNull("sku")).isFalse();
        assertThat(l.hasNonNull("name")).isFalse();
        assertThat(l.hasNonNull("baseUnit")).isFalse();
    }

    @Test
    void draftOrderHasNullNumber() throws Exception {
        String order = draft(line(product("IS-5", null), 2));

        JsonNode s = snapshot(order);

        assertThat(s.get("number").isNull()).isTrue();
        assertThat(s.get("status").asString()).isEqualTo("DRAFT");
        assertThat(s.get("orderId").asString()).isEqualTo(order);
        assertThat(s.get("companyId").asString()).isEqualTo(company.toString());
        assertThat(s.get("issues")).isEmpty();
    }

    @Test
    void foreignCompanyIs404() throws Exception {
        String order = draft(line(product("IS-6", null), 2));

        source(UUID.randomUUID(), order).andExpect(status().isNotFound())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
                        .jsonPath("$.code").value("SALES_ORDER_NOT_FOUND"));
    }

    @Test
    void userTokenIs403() throws Exception {
        String order = draft(line(product("IS-7", null), 2));

        mvc.perform(as(get(URL, company, order), company, "COMPANY_ADMIN", "SELL")).andExpect(status().isForbidden());
    }

    @Test
    void systemCallerGetsPriceKeys() throws Exception {
        String order = draft(line(product("IS-8", null), null, 4, "5.0000", "null"));

        JsonNode s = snapshot(order);

        JsonNode l = s.get("lines").get(0);
        assertThat(l.has("unitNetPrice")).isTrue();
        assertThat(l.get("unitNetPrice").decimalValue()).isEqualByComparingTo("5.0000");
        assertThat(l.get("lineNet").decimalValue()).isEqualByComparingTo("20.00");
        assertThat(s.get("totalNet").decimalValue()).isEqualByComparingTo("20.00");
    }
}
