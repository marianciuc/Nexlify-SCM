package com.marianciuc.nexifly.inventory.trade.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Documents the finding of WS-2 ruling 4: a company whose only user is a COMPANY_ADMIN can create and confirm a sales
 * order, but cannot issue it (Roles.STOCK_DOC_WRITE: operator, supervisor). With WAREHOUSE_SUPERVISOR added to the
 * same user the whole path works. The test asserts current behaviour; it is not a requirement.
 */
@Tag("integration")
class SoleOwnerPathIT extends SalesIssueItBase {

    @Test
    void companyAdminAloneCreatesAndConfirmsButCannotPostWz() throws Exception {
        String p = product("SO-1", null);
        batch(p, 10, "B1", null, "1.00");
        String order = mvcCreate("COMPANY_ADMIN", line(p, null, 5, "5.00", "null"));
        mvc.perform(as(post(SO + "/" + order + "/confirm"), company, "COMPANY_ADMIN", "")).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        issue(order, company, "COMPANY_ADMIN").andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM stock_documents WHERE sales_order_id = ?::uuid",
                Integer.class, order)).isZero();

        // the same owner who also holds the supervisor role walks the whole path
        issue(order, company, "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR").andExpect(status().isCreated());
        String doc = jdbc.queryForObject("SELECT id::text FROM stock_documents WHERE sales_order_id = ?::uuid",
                String.class, order);
        postWz(wzBody(doc, 5), "COMPANY_ADMIN,WAREHOUSE_SUPERVISOR").andExpect(status().isOk());
        assertThat(orderStatus(order)).isEqualTo("ISSUED");
        // and the admin alone cannot post the WZ either
        String p2 = product("SO-2", null);
        batch(p2, 10, "B2", null, "1.00");
        String order2 = confirmed(line(p2, null, 5, "5.00", "null"));
        String doc2 = issued(order2);
        postWz(wzBody(doc2, 5), "COMPANY_ADMIN").andExpect(status().isForbidden());
    }

    private String mvcCreate(String roles, String line) throws Exception {
        String res = mvc.perform(as(post(SO), company, roles, "").content(body(line))).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("id").asString();
    }
}
