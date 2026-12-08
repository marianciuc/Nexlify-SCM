package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import tools.jackson.databind.JsonNode;

/** Cash registers (spec §5.3, §7.1) through the API on the real schema. */
@Tag("integration")
class CashRegisterIT extends SettlementItBase {

    private static final LocalDate D1 = LocalDate.of(2026, 12, 1);

    @BeforeEach
    void clockOnTheSeventh() {
        today(LocalDate.of(2026, 12, 7));
    }

    private static Map<String, Object> input(String code, String name, LocalDate openingDate, String openingBalance,
                                             String note) {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("code", code);
        in.put("name", name);
        in.put("openingDate", openingDate == null ? null : openingDate.toString());
        in.put("openingBalance", openingBalance);
        in.put("note", note);
        return in;
    }

    @Test
    void createListGetUpdate() throws Exception {
        JsonNode created = body(send(post(BASE + "/cash-registers"), input("K1", " Kasa główna ", D1, "1000", "Sklep"),
                FINANCE).andExpect(status().isCreated()));
        String id = created.get("id").asString();
        assertThat(created.get("code").asString()).isEqualTo("K1");
        assertThat(created.get("name").asString()).isEqualTo("Kasa główna");
        assertThat(created.get("status").asString()).isEqualTo("ACTIVE");
        assertThat(created.get("currency").asString()).isEqualTo("PLN");
        assertThat(created.get("openingDate").asString()).isEqualTo("2026-12-01");
        assertThat(created.get("openingBalance").asString()).isEqualTo("1000.00");
        assertThat(created.get("balance").asString()).isEqualTo("1000.00");
        assertThat(created.get("openFrom").asString()).isEqualTo("2026-12-01");
        assertThat(created.get("lastReport").isNull()).isTrue();
        assertThat(created.get("today").get("in").asString()).isEqualTo("0.00");
        assertThat(created.get("documentCount").asLong()).isZero();
        assertThat(created.get("actions").get("canOperate").asBoolean()).isTrue();
        assertThat(created.get("note").asString()).isEqualTo("Sklep"); // the view carries the note, so an edit can keep it
        assertThat(created.get("actions").get("canArchive").asBoolean()).isFalse(); // balance 1000.00

        paid(cash("IN", id, "250.00", LocalDate.of(2026, 12, 7)));
        JsonNode list = body(send(get(BASE + "/cash-registers"), null, "SALES_MANAGER").andExpect(status().isOk()));
        assertThat(list).hasSize(1);
        assertThat(list.get(0).get("balance").asString()).isEqualTo("1250.00");
        assertThat(list.get(0).get("today").get("in").asString()).isEqualTo("250.00");
        assertThat(list.get(0).get("today").get("out").asString()).isEqualTo("0.00");
        assertThat(list.get(0).get("documentCount").asLong()).isEqualTo(1);
        assertThat(list.get(0).get("actions").get("canEdit").asBoolean()).isFalse(); // a sales manager does not manage
        assertThat(body(send(get(BASE + "/cash-registers?status=ARCHIVED"), null, FINANCE))).isEmpty();
        send(get(BASE + "/cash-registers?status=GONE"), null, FINANCE).andExpect(status().isBadRequest());

        send(put(BASE + "/cash-registers/{id}", id), input("K1", "Kasa sklepowa", D1, "1000.00", null), FINANCE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Kasa sklepowa"));
        JsonNode got = body(send(get(BASE + "/cash-registers/{id}", id), null, "WAREHOUSE_SUPERVISOR")
                .andExpect(status().isOk()));
        assertThat(got.get("name").asString()).isEqualTo("Kasa sklepowa");
        assertThat(got.get("balance").asString()).isEqualTo("1250.00");
        assertThat(auditActions()).containsExactly("PAYMENT_POSTED", "REGISTER_CREATED", "REGISTER_UPDATED");
        String details = jdbc.queryForObject("SELECT details::text FROM finance_audit WHERE company_id = ? AND action = "
                + "'REGISTER_UPDATED'", String.class, seller);
        assertThat(details).contains("\"before\"").contains("Kasa główna").contains("Kasa sklepowa");
    }

    @Test
    void codeRules() throws Exception {
        send(post(BASE + "/cash-registers"), input("k1", "Kasa", D1, "0", null), FINANCE)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CASH_REGISTER_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("code"));
        send(post(BASE + "/cash-registers"), input("K1234567", "Kasa", D1, "0", null), FINANCE)
                .andExpect(status().isUnprocessableContent());
        String id = cashRegister("K1", D1, "0");
        send(post(BASE + "/cash-registers"), input("K1", "Druga", D1, "0", null), FINANCE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_REGISTER_CODE_TAKEN"));
        send(put(BASE + "/cash-registers/{id}", id), input("K2", "Kasa", D1, "0", null), FINANCE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_REGISTER_CODE_IMMUTABLE"));
        send(put(BASE + "/cash-registers/{id}", id), input("K1", "Kasa 1", D1, "0", null), FINANCE)
                .andExpect(status().isOk());
        send(put(BASE + "/cash-registers/{id}", id), input(null, "Kasa 1", D1, "0", null), FINANCE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("K1"));
        // another company may use the same code
        UUID other = UUID.randomUUID();
        mvc.perform(as(post(BASE + "/cash-registers"), other, FINANCE).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(input("K1", "Kasa", D1, "0", null)))).andExpect(status().isCreated());
    }

    @Test
    void openingEditableOnlyWithoutDocuments() throws Exception {
        String id = cashRegister("K1", D1, "100.00");
        send(put(BASE + "/cash-registers/{id}", id), input("K1", "Kasa", LocalDate.of(2026, 12, 2), "300.00", null),
                FINANCE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openingBalance").value("300.00"))
                .andExpect(jsonPath("$.balance").value("300.00"))
                .andExpect(jsonPath("$.openingDate").value("2026-12-02"));
        paid(cash("IN", id, "10.00", LocalDate.of(2026, 12, 3)));
        send(put(BASE + "/cash-registers/{id}", id), input("K1", "Kasa", LocalDate.of(2026, 12, 2), "400.00", null),
                FINANCE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_REGISTER_OPENING_LOCKED"));
        send(put(BASE + "/cash-registers/{id}", id), input("K1", "Kasa", D1, "300.00", null), FINANCE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_REGISTER_OPENING_LOCKED"));
        send(put(BASE + "/cash-registers/{id}", id), input("K1", "Kasa nowa", LocalDate.of(2026, 12, 2), "300", "x"),
                FINANCE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value("310.00"));
        send(put(BASE + "/cash-registers/{id}", id), input("K1", "", LocalDate.of(2026, 12, 2), "300", null), FINANCE)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CASH_REGISTER_INVALID"));
    }

    @Test
    void archiveRules() throws Exception {
        String full = cashRegister("K1", D1, "100.00");
        send(post(BASE + "/cash-registers/{id}/archive", full), null, FINANCE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_REGISTER_HAS_BALANCE"));

        String used = cashRegister("K2", D1, "0.00");
        paid(cash("IN", used, "50.00", LocalDate.of(2026, 12, 2)));
        paid(cash("OUT", used, "50.00", LocalDate.of(2026, 12, 3)));
        send(post(BASE + "/cash-registers/{id}/archive", used), null, FINANCE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_REGISTER_PERIOD_OPEN"));

        String fresh = cashRegister("K3", D1, "0.00");
        JsonNode view = body(send(get(BASE + "/cash-registers/{id}", fresh), null, FINANCE));
        assertThat(view.get("actions").get("canArchive").asBoolean()).isTrue();
        send(post(BASE + "/cash-registers/{id}/archive", fresh), null, FINANCE)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ARCHIVED"))
                .andExpect(jsonPath("$.actions.canOperate").value(false));
        send(post(BASE + "/cash-registers/{id}/archive", fresh), null, FINANCE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_REGISTER_ARCHIVED"));
        send(put(BASE + "/cash-registers/{id}", fresh), input("K3", "Kasa", D1, "0.00", null), FINANCE)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_REGISTER_ARCHIVED"));
        assertThat(body(send(get(BASE + "/cash-registers?status=ARCHIVED"), null, FINANCE))).hasSize(1);
        assertThat(auditActions()).contains("REGISTER_ARCHIVED");
    }

    @Test
    void archivedRegisterRefusesDocuments() throws Exception {
        String id = cashRegister("K1", D1, "0.00");
        send(post(BASE + "/cash-registers/{id}/archive", id), null, FINANCE).andExpect(status().isOk());
        pay(cash("IN", id, "10.00", LocalDate.of(2026, 12, 7)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CASH_REGISTER_ARCHIVED"));
        assertThat(paymentRows()).isZero();
        assertThat(settlementSequences()).isZero();
    }

    @Test
    void negativeOpeningBalanceIs422() throws Exception {
        send(post(BASE + "/cash-registers"), input("K1", "Kasa", D1, "-5", null), FINANCE)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("CASH_REGISTER_INVALID"))
                .andExpect(jsonPath("$.errors[0].field").value("openingBalance"));
        send(post(BASE + "/cash-registers"), input("K1", "Kasa", D1, "1e3", null), FINANCE)
                .andExpect(status().isBadRequest());
        send(post(BASE + "/cash-registers"), input("K1", "Kasa", LocalDate.of(2026, 12, 8), "0", null), FINANCE)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors[0].field").value("openingDate"));
        send(post(BASE + "/cash-registers"), input("K1", "Kasa", null, null, "n".repeat(256)), FINANCE)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.errors.length()").value(3));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM cash_registers WHERE company_id = ?", Integer.class, seller))
                .isZero();
    }

    @Test
    void salesManagerCannotCreate403() throws Exception {
        send(post(BASE + "/cash-registers"), input("K1", "Kasa", D1, "0", null), "SALES_MANAGER")
                .andExpect(status().isForbidden());
        String id = cashRegister("K1", D1, "0");
        send(put(BASE + "/cash-registers/{id}", id), input("K1", "Kasa", D1, "0", null), "WAREHOUSE_SUPERVISOR")
                .andExpect(status().isForbidden());
        send(post(BASE + "/cash-registers/{id}/archive", id), null, "SALES_MANAGER").andExpect(status().isForbidden());
        send(get(BASE + "/cash-registers"), null, "SALES_MANAGER").andExpect(status().isOk());
        send(post(BASE + "/cash-registers"), input("K2", "Kasa", D1, "0", null), "COMPANY_ADMIN")
                .andExpect(status().isCreated());
    }
}
