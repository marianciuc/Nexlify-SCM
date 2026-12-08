package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;

/**
 * Who may call what (spec §5.15, plan review focus 4) for every WS-4 billing endpoint of Tasks 4–10, and that another
 * company's id is 404 on every {@code {id}} path. Task 11 adds its PDF endpoints as rows of {@link #ENDPOINTS}: the
 * table drives both tests, so a new row is checked for roles and for foreign ids at once.
 */
@Tag("integration")
class SettlementAccessIT extends SettlementItBase {

    // The role sets of spec 5.15, written out here on purpose (an oracle independent of SettlementRoles).
    private static final Set<String> READ = Set.of("COMPANY_ADMIN", "COMPANY_FINANCE", "SALES_MANAGER", "WAREHOUSE_SUPERVISOR");
    private static final Set<String> MANAGE = Set.of("COMPANY_ADMIN", "COMPANY_FINANCE");
    private static final Set<String> REOPEN = Set.of("COMPANY_ADMIN");
    private static final Set<String> PAYABLES = Set.of("COMPANY_ADMIN", "COMPANY_FINANCE", "WAREHOUSE_SUPERVISOR", "PURCHASER");
    private static final Set<String> PAYABLES_READ = Set.of("COMPANY_ADMIN", "COMPANY_FINANCE", "SALES_MANAGER",
            "WAREHOUSE_SUPERVISOR", "PURCHASER");
    private static final List<String> ROLES = List.of("COMPANY_ADMIN", "COMPANY_FINANCE", "SALES_MANAGER",
            "WAREHOUSE_SUPERVISOR", "WAREHOUSE_OPERATOR", "PURCHASER");

    /** What an {@code {id}} in a path stands for ({@code ANY_PARTY}: a counterparty id that needs no stored resource). */
    enum Kind { NONE, ANY_PARTY, REGISTER, REPORT, PAYMENT, CASH_PAYMENT, ALLOCATION, SALES_INVOICE, PURCHASE_INVOICE, COUNTERPARTY }

    /** The ids of one seller's resources and the day the bodies use. */
    record Ids(Map<Kind, String> byKind, LocalDate day) {
    }

    /**
     * One endpoint: method, path relative to the billing base ({@code {id}} = the resource of {@code kind}), the roles
     * that may call it, and a body valid for it (a valid body makes another company's id reach the lookup, not a 400).
     */
    record Endpoint(String method, String path, Kind kind, Set<String> allowed, Function<Ids, Object> body) {
        @Override
        public String toString() {
            return method + " " + path;
        }
    }

    private static Endpoint ep(String method, String path, Kind kind, Set<String> allowed) {
        return new Endpoint(method, path, kind, allowed, ids -> Map.of());
    }

    private static Endpoint ep(String method, String path, Kind kind, Set<String> allowed, Function<Ids, Object> body) {
        return new Endpoint(method, path, kind, allowed, body);
    }

    static final List<Endpoint> ENDPOINTS = List.of(
            // cash registers and reports (Tasks 4 and 6)
            ep("GET", "/cash-registers", Kind.NONE, READ),
            ep("POST", "/cash-registers", Kind.NONE, MANAGE),
            ep("GET", "/cash-registers/{id}", Kind.REGISTER, READ),
            ep("PUT", "/cash-registers/{id}", Kind.REGISTER, MANAGE, ids -> Map.of("code", "ZZ", "name", "Kasa ZZ",
                    "openingDate", ids.day().minusDays(8).toString(), "openingBalance", "0.00")),
            ep("POST", "/cash-registers/{id}/archive", Kind.REGISTER, MANAGE),
            ep("GET", "/cash-registers/{id}/reports", Kind.REGISTER, READ),
            ep("POST", "/cash-registers/{id}/reports", Kind.REGISTER, MANAGE,
                    ids -> Map.of("periodTo", ids.day().toString())),
            ep("GET", "/cash-reports/{id}", Kind.REPORT, READ),
            ep("POST", "/cash-reports/{id}/reopen", Kind.REPORT, REOPEN, ids -> Map.of("reason", "korekta")),
            // payment journal and allocations (Tasks 4, 5, 7)
            ep("GET", "/payment-journal", Kind.NONE, READ),
            ep("POST", "/payment-journal", Kind.NONE, READ),
            ep("GET", "/payment-journal/{id}", Kind.PAYMENT, READ),
            ep("POST", "/payment-journal/{id}/cancel", Kind.PAYMENT, READ, ids -> Map.of("reason", "pomyłka")),
            ep("POST", "/payment-journal/{id}/storno", Kind.PAYMENT, MANAGE,
                    ids -> Map.of("date", ids.day().toString(), "reason", "pomyłka")),
            ep("POST", "/payment-journal/{id}/allocations", Kind.PAYMENT, READ, ids -> Map.of("autoAllocate", true)),
            ep("POST", "/payment-allocations/{id}/release", Kind.ALLOCATION, READ, ids -> Map.of("reason", "pomyłka")),
            ep("GET", "/invoices/{id}/allocations", Kind.SALES_INVOICE, READ),
            ep("GET", "/settlements/counterparties/{id}/allocation-proposal?direction=IN&amount=10.00",
                    Kind.ANY_PARTY, READ),
            // supplier invoices (Task 9)
            ep("GET", "/purchase-invoices", Kind.NONE, PAYABLES_READ),
            ep("POST", "/purchase-invoices", Kind.NONE, PAYABLES),
            ep("GET", "/purchase-invoices/{id}", Kind.PURCHASE_INVOICE, PAYABLES_READ),
            ep("PUT", "/purchase-invoices/{id}", Kind.PURCHASE_INVOICE, PAYABLES, ids -> purchaseBody(ids, "FV/EDIT/1")),
            ep("POST", "/purchase-invoices/{id}/corrections", Kind.PURCHASE_INVOICE, PAYABLES, ids -> {
                Map<String, Object> b = new LinkedHashMap<>(purchaseBody(ids, "KFV/ACC/1"));
                b.put("net", "-10.00");
                b.put("gross", "-10.00");
                b.put("reason", "Rabat");
                return b;
            }),
            ep("POST", "/purchase-invoices/{id}/cancel", Kind.PURCHASE_INVOICE, PAYABLES, ids -> Map.of("reason", "pomyłka")),
            // PDFs (Task 11): KP/KW, RK, the payment demand (nothing is overdue here: 409 for a caller who may ask)
            ep("GET", "/payment-journal/{id}/pdf", Kind.CASH_PAYMENT, READ),
            ep("GET", "/cash-reports/{id}/pdf", Kind.REPORT, READ),
            ep("GET", "/settlements/counterparties/{id}/dunning-letter?deadlineDays=7", Kind.COUNTERPARTY, READ),
            // rozrachunki and the audit log (Task 10)
            ep("GET", "/settlements/counterparties", Kind.NONE, READ),
            ep("GET", "/settlements/counterparties?format=csv", Kind.NONE, READ),
            ep("GET", "/settlements/counterparties/{id}", Kind.COUNTERPARTY, READ),
            ep("GET", "/settlements/open-items", Kind.NONE, READ),
            ep("GET", "/settlements/open-items?format=csv", Kind.NONE, READ),
            ep("GET", "/settlements/aging", Kind.NONE, READ),
            ep("GET", "/settlements/aging?format=csv", Kind.NONE, READ),
            ep("GET", "/settlements/exceptions", Kind.NONE, READ),
            ep("GET", "/finance-audit", Kind.NONE, MANAGE));

    private static Map<String, Object> purchaseBody(Ids ids, String number) {
        Map<String, Object> in = new LinkedHashMap<>();
        in.put("counterpartyId", UUID.randomUUID().toString());
        in.put("number", number);
        in.put("issueDate", ids.day().minusDays(1).toString());
        in.put("net", "100.00");
        in.put("vat", "0.00");
        in.put("gross", "100.00");
        return in;
    }

    private LocalDate today;
    private UUID buyer;
    private UUID supplier;

    @BeforeEach
    void clockAndParties() {
        today = LocalDate.now(NexlifyTime.ZONE);
        today(today);
        buyer = counterparty("Hurtownia Bałtyk sp. z o.o.", "5833012343", true, false);
        supplier = counterparty("Dostawca Pasz sp. z o.o.", "5260250995", false, true);
    }

    /** One resource of every kind in the seller's company. */
    private Ids resources() throws Exception {
        Map<Kind, String> ids = new LinkedHashMap<>();
        String register = cashRegister("K1", today.minusDays(5), "1000.00");
        ids.put(Kind.REGISTER, register);
        ids.put(Kind.REPORT, body(send(post(BASE + "/cash-registers/{id}/reports", register),
                Map.of("periodTo", today.minusDays(1).toString()), FINANCE)).get("id").asString());
        JsonNode invoice = fv615(buyer);
        ids.put(Kind.SALES_INVOICE, invoice.get("id").asString());
        Map<String, Object> in = transfer("IN", buyer, "100.00", today);
        in.put("allocations", List.of(row("SALES_INVOICE", invoice.get("id").asString(), "100.00")));
        JsonNode payment = paid(in);
        ids.put(Kind.PAYMENT, payment.get("id").asString());
        ids.put(Kind.CASH_PAYMENT, paid(cash("IN", register, "10.00", today)).get("id").asString());
        ids.put(Kind.ALLOCATION, payment.get("allocations").get(0).get("id").asString());
        ids.put(Kind.COUNTERPARTY, buyer.toString());
        ids.put(Kind.ANY_PARTY, buyer.toString());
        Map<String, Object> purchase = purchaseBody(new Ids(Map.of(), today), "FV/ACC/1");
        purchase.put("counterpartyId", supplier.toString());
        ids.put(Kind.PURCHASE_INVOICE, body(send(post(BASE + "/purchase-invoices"), purchase, FINANCE))
                .get("id").asString());
        ids.forEach((k, v) -> assertThat(v).as("resource " + k).isNotBlank());
        return new Ids(ids, today);
    }

    private MockHttpServletRequestBuilder request(Endpoint e, Ids ids) {
        String path = BASE + (e.kind() == Kind.NONE ? e.path() : e.path().replace("{id}", ids.byKind().get(e.kind())));
        return switch (e.method()) {
            case "GET" -> get(path);
            case "POST" -> post(path);
            case "PUT" -> put(path);
            default -> throw new IllegalArgumentException(e.method());
        };
    }

    private int status(Endpoint e, Ids ids, UUID company, String roles) throws Exception {
        MockHttpServletRequestBuilder b = as(request(e, ids), company, roles);
        if (!e.method().equals("GET")) {
            b.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(e.body().apply(ids)));
        }
        return mvc.perform(b).andReturn().getResponse().getStatus();
    }

    @Test
    void everyEndpointMatchesTheRoleMatrix() throws Exception {
        Ids ids = resources();
        List<String> wrong = new ArrayList<>();
        int checked = 0;
        for (Endpoint e : ENDPOINTS) {
            for (String role : ROLES) {
                int status = status(e, ids, seller, role);
                boolean allowed = e.allowed().contains(role);
                boolean ok = allowed ? status != 403 && status != 401 && status < 500 : status == 403;
                if (!ok) {
                    wrong.add(e + " as " + role + " → " + status + (allowed ? " (expected allowed)" : " (expected 403)"));
                }
                checked++;
            }
        }
        assertThat(wrong).as("role matrix violations").isEmpty();
        assertThat(checked).isEqualTo(ENDPOINTS.size() * ROLES.size());
        // the matrix is not vacuous: GETs of an allowed role really answer 200
        for (Endpoint e : ENDPOINTS) {
            // a proposal for a party without documents is empty, a demand with nothing overdue is 409 (both are not 200 here)
            if (e.method().equals("GET") && !e.path().contains("allocation-proposal")
                    && !e.path().contains("dunning-letter")) {
                assertThat(status(e, ids, seller, "COMPANY_ADMIN")).as(e.toString()).isEqualTo(200);
            }
        }
    }

    @Test
    void foreignIdsAre404Everywhere() throws Exception {
        Ids ids = resources();
        UUID other = UUID.randomUUID();
        List<String> wrong = new ArrayList<>();
        int checked = 0;
        for (Endpoint e : ENDPOINTS) {
            // ANY_PARTY: a counterparty id is no stored resource, a proposal for an id without documents is just empty
            if (e.kind() == Kind.NONE || e.kind() == Kind.ANY_PARTY) {
                continue;
            }
            int status = status(e, ids, other, "COMPANY_ADMIN");
            if (status != 404) {
                wrong.add(e + " → " + status);
            }
            // an id that exists nowhere is 404 as well
            Ids random = new Ids(Map.of(e.kind(), UUID.randomUUID().toString()), today);
            int missing = status(e, random, seller, "COMPANY_ADMIN");
            if (missing != 404) {
                wrong.add(e + " (unknown id) → " + missing);
            }
            checked++;
        }
        assertThat(wrong).as("another company's id must be 404").isEmpty();
        assertThat(checked).isGreaterThanOrEqualTo(15);
        // and the same ids are reachable by their own company
        assertThat(status(ENDPOINTS.stream().filter(e -> e.path().equals("/payment-journal/{id}")).findFirst()
                .orElseThrow(), ids, seller, "COMPANY_ADMIN")).isEqualTo(200);
    }
}
