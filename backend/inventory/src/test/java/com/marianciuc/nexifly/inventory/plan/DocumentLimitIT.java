package com.marianciuc.nexifly.inventory.plan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.IntegrationTestBase;
import com.marianciuc.nexifly.inventory.documents.StockDocumentService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.support.TransactionTemplate;

class DocumentLimitIT extends IntegrationTestBase {

    @Autowired
    EntitlementsListener listener;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    PlanUsage planUsage;
    @Autowired
    StockDocumentService documents;
    @Autowired
    TransactionTemplate tx;

    /** A company with one warehouse and one offer; {@code plan_usage} for this month starts at {@code used}. */
    private record Seller(UUID company, String warehouse, String product, UUID offer) {
    }

    private Seller seller(int used) throws Exception {
        UUID company = UUID.randomUUID();
        String code = "DL" + company.toString().substring(0, 6).toUpperCase();
        mvc.perform(as(post("/api/v1/warehouses"), company, "COMPANY_ADMIN", "SELL")
                        .content("{\"code\":\"%s\",\"name\":\"Magazyn %s\",\"address\":\"ul. Testowa 1\"}".formatted(code, code)))
                .andExpect(status().is2xxSuccessful());
        UUID master = PlanTestOffers.master(jdbc);
        UUID offer = PlanTestOffers.offer(jdbc, master, company, "ACTIVE");
        String product = jdbc.queryForObject("SELECT name FROM master_products WHERE id = ?", String.class, master);
        setUsed(company, used);
        return new Seller(company, code, product, offer);
    }

    private void setUsed(UUID company, int used) {
        jdbc.update("""
                INSERT INTO plan_usage (company_id, period, documents) VALUES (?, ?, ?)
                ON CONFLICT (company_id, period) DO UPDATE SET documents = EXCLUDED.documents
                """, company, PlanUsage.period(java.time.Clock.system(NexlifyTime.ZONE)), used);
    }

    private int used(UUID company) {
        return planUsage.documentsThisMonth(company);
    }

    private ResultActions postPz(Seller s) throws Exception {
        String body = """
                {"type":"PZ","warehouseCode":"%s","date":"%s","supplierName":"Dostawca","supplierDocNo":"FV 1",
                 "lines":[{"id":"l1","productName":"%s","unit":"szt.","batchNo":"B-%s","quantity":5,"price":"10.00",
                 "weightKgPerUnit":1.0}],"costs":[]}
                """.formatted(s.warehouse(), LocalDate.now(NexlifyTime.ZONE), s.product(),
                UUID.randomUUID().toString().substring(0, 8));
        return mvc.perform(as(post("/api/v1/inventory/documents"), s.company(), "WAREHOUSE_SUPERVISOR", "SELL")
                .content(body));
    }

    @Test
    void fiftiethDocumentPasses_fiftyFirstIs402() throws Exception {
        Seller s = seller(48);
        postPz(s).andExpect(status().isOk());
        assertThat(used(s.company())).isEqualTo(49);
        postPz(s).andExpect(status().isOk());
        assertThat(used(s.company())).isEqualTo(50);
        postPz(s).andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("PLAN_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.limit").value("DOCUMENTS_PER_MONTH"))
                .andExpect(jsonPath("$.max").value(50))
                .andExpect(jsonPath("$.current").value(50));
    }

    @Test
    void rejectedDocument_doesNotIncrementCounter() throws Exception {
        Seller s = seller(50);
        postPz(s).andExpect(status().isPaymentRequired());
        assertThat(used(s.company())).isEqualTo(50);
    }

    @Test
    void failedDocument_doesNotConsumeQuota() throws Exception {
        Seller s = seller(10);
        String body = """
                {"type":"PZ","warehouseCode":"%s","date":"%s","lines":[{"id":"l1","productName":"Nieznany produkt",
                 "unit":"szt.","batchNo":"B1","quantity":5,"price":"10.00","weightKgPerUnit":1.0}],"costs":[]}
                """.formatted(s.warehouse(), LocalDate.now(NexlifyTime.ZONE));
        mvc.perform(as(post("/api/v1/inventory/documents"), s.company(), "WAREHOUSE_SUPERVISOR", "SELL")
                .content(body)).andExpect(status().is4xxClientError());
        assertThat(used(s.company())).isEqualTo(10);
    }

    @Test
    void numberedDraft_countsOnce_postingDoesNotCountAgain() throws Exception {
        Seller s = seller(0);
        UUID warehouseId = jdbc.queryForObject("SELECT id FROM warehouses WHERE owner_company_id = ?", UUID.class,
                s.company());
        String number = documents.createInitialReceiptDraft(s.company(), s.offer(), warehouseId, 7, "B-INIT", null,
                null, null);
        assertThat(used(s.company())).isEqualTo(1);

        String body = """
                {"id":"%s","type":"PZ","warehouseCode":"%s","date":"%s","supplierName":"Stan początkowy",
                 "lines":[{"id":"l1","productName":"%s","unit":"szt.","batchNo":"B-INIT","quantity":7,"price":"0.00",
                 "weightKgPerUnit":1.0}],"costs":[]}
                """.formatted(number, s.warehouse(), LocalDate.now(NexlifyTime.ZONE), s.product());
        mvc.perform(as(post("/api/v1/inventory/documents"), s.company(), "WAREHOUSE_SUPERVISOR", "SELL")
                .content(body)).andExpect(status().isOk());
        assertThat(used(s.company())).isEqualTo(1);
    }

    @Test
    void sagaDocument_isCountedButNeverBlocked() {
        UUID company = UUID.randomUUID();
        setUsed(company, 50);
        tx.executeWithoutResult(t -> planUsage.countSystemDocument(company));
        assertThat(used(company)).isEqualTo(51);
    }

    @Test
    void userDocument_overLimit_throwsAndRollsBack() {
        UUID company = UUID.randomUUID();
        setUsed(company, 50);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> tx.executeWithoutResult(t -> planUsage.countUserDocument(company)))
                .hasMessageContaining("DOCUMENTS_PER_MONTH");
        assertThat(used(company)).isEqualTo(50);
    }

    @Test
    void magazyn_isUnlimited() throws Exception {
        Seller s = seller(500);
        listener.onMessage(PlanEvents.magazyn(s.company(), 1, List.of("MARKET")));
        postPz(s).andExpect(status().isOk());
        assertThat(used(s.company())).isEqualTo(501);
    }

    @Test
    void twoParallelDocuments_atLimitMinusOne_onlyOnePasses() throws Exception {
        Seller s = seller(49);
        CountDownLatch go = new CountDownLatch(1);
        List<Callable<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            calls.add(() -> {
                go.await();
                return postPz(s).andReturn().getResponse().getStatus();
            });
        }
        List<Integer> statuses = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            List<Future<Integer>> futures = calls.stream().map(pool::submit).toList();
            go.countDown();
            for (Future<Integer> f : futures) {
                statuses.add(f.get());
            }
        }
        assertThat(statuses).containsExactlyInAnyOrder(200, 402);
        assertThat(used(s.company())).isEqualTo(50);
    }

    @Test
    void planUsage_showsDocumentsThisMonth() throws Exception {
        Seller s = seller(7);
        mvc.perform(as(get("/api/v1/inventory/plan-usage"), s.company(), "WAREHOUSE_SUPERVISOR", "SELL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documentsThisMonth").value(7))
                .andExpect(jsonPath("$.maxDocumentsPerMonth").value(50));
    }
}
