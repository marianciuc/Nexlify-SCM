package com.marianciuc.nexifly.inventory.imports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.commons.error.ForbiddenException;
import com.marianciuc.nexifly.inventory.documents.DocumentDtos.StockDocInput;
import com.marianciuc.nexifly.inventory.documents.StockDocumentService;
import java.util.Set;
import org.springframework.test.web.servlet.MvcResult;

import com.marianciuc.nexifly.commons.time.NexlifyTime;
import com.marianciuc.nexifly.inventory.common.JsonText;
import com.marianciuc.nexifly.inventory.location.LocationItBase;

import tools.jackson.databind.JsonNode;

/** Opening-stock import on the real schema: every test works in its own company. */
class OpeningStockIT extends LocationItBase {

    static final String GTIN_A = "5901234123457";
    static final String GTIN_B = "4006381333931";

    /** One file row as the integration service sends it; null = empty cell. */
    private static Map<String, Object> row(int no, String sku, String name, String warehouse, String quantity) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("rowNo", no);
        r.put("sku", sku);
        r.put("name", name);
        r.put("warehouse", warehouse);
        r.put("quantity", quantity);
        return r;
    }

    private static Map<String, Object> with(Map<String, Object> row, String column, String value) {
        row.put(column, value);
        return row;
    }

    private MvcResult run(boolean dryRun, List<Map<String, Object>> rows, String roles) throws Exception {
        return run(dryRun, rows, roles, UUID.randomUUID().toString());
    }

    private MvcResult run(boolean dryRun, List<Map<String, Object>> rows, String roles, String key) throws Exception {
        return run(dryRun, rows, roles, key, USER);
    }

    /**
     * The key travels as {@code X-Opening-Stock-Key} and the path is excluded from the platform
     * {@code IdempotencyKeyFilter} (it would replay a stored 4xx), so every repeat reaches the service, whoever sends
     * it: idempotency is per company.
     */
    private MvcResult run(boolean dryRun, List<Map<String, Object>> rows, String roles, String key, UUID user)
            throws Exception {
        var request = post("/api/v1/inventory/opening-stock?dryRun=" + dryRun)
                .header("Authorization", com.marianciuc.nexifly.commons.test.TestJwts.bearer(user.toString(),
                        company.toString(), roles, ""))
                .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                .accept(org.springframework.http.MediaType.APPLICATION_JSON)
                .content(JsonText.write(Map.of("rows", rows)));
        return mvc.perform(key == null ? request : request.header("X-Opening-Stock-Key", key)).andReturn();
    }

    private static final UUID OTHER_USER = UUID.fromString("00000000-0000-0000-0000-0000000000bb");

    private JsonNode report(boolean dryRun, List<Map<String, Object>> rows, int expectedStatus) throws Exception {
        MvcResult r = run(dryRun, rows, ROLES);
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(expectedStatus);
        return JsonText.mapper().readTree(r.getResponse().getContentAsString());
    }

    private JsonNode issueOn(JsonNode report, String column) {
        for (JsonNode i : report.get("issues")) {
            if (column.equals(i.get("column").asString())) {
                return i;
            }
        }
        throw new AssertionError("no issue on " + column + " in " + report);
    }

    /** products, batches, documents, outbox rows and the document counter of the company. */
    private List<Long> counts() {
        String period = java.time.YearMonth.now(NexlifyTime.ZONE).toString();
        return List.of(
                jdbc.queryForObject("SELECT count(*) FROM products WHERE company_id = ?", Long.class, company),
                jdbc.queryForObject("SELECT count(*) FROM batches WHERE seller_company_id = ?", Long.class, company),
                jdbc.queryForObject("SELECT count(*) FROM stock_documents WHERE owner_company_id = ?", Long.class,
                        company),
                jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE tenant_id = ?", Long.class, company),
                jdbc.queryForObject("SELECT COALESCE(sum(documents), 0) FROM plan_usage WHERE company_id = ? AND period = ?",
                        Long.class, company, period));
    }

    private long onHand(String sku) {
        return jdbc.queryForObject("""
                SELECT COALESCE(sum(b.on_hand), 0) FROM batches b JOIN products p ON p.id = b.offer_id
                WHERE p.company_id = ? AND p.sku = ?""", Long.class, company, sku);
    }

    @Test
    void dryRunWritesNothing() throws Exception {
        newCompany(false);
        List<Long> before = counts();
        JsonNode r = report(true, List.of(row(2, "OS-1", "Produkt 1", whCode, "10"),
                row(3, "OS-2", "Produkt 2", null, null)), 200);
        assertThat(r.get("valid").asBoolean()).isTrue();
        assertThat(r.get("productsToCreate").asInt()).isEqualTo(2);
        assertThat(r.get("stockLines").asInt()).isEqualTo(1);
        assertThat(r.get("documentNumbers")).isEmpty();
        assertThat(counts()).isEqualTo(before);
    }

    @Test
    void applyCreatesProductsAndOnePwPerWarehouse() throws Exception {
        newCompany(true);
        String second = "S" + whCode.substring(1);
        warehouse(company, second);
        Map<String, Object> a = with(with(with(row(2, "OS-A", "Produkt A", whCode, "12,0"), "gtin", GTIN_A), "unitCost",
                "12,3456"), "batchNo", "PA-1");
        Map<String, Object> b = with(with(row(3, "OS-B", "Produkt B", second, "1 200"), "expiry", "31.12.2030"),
                "unitCost", "2");
        Map<String, Object> c = row(4, "OS-A", "Produkt A", second, "5");
        Map<String, Object> d = row(5, "OS-C", "Produkt C", null, null);
        List<Long> before = counts();

        JsonNode r = report(false, List.of(a, b, c, d), 200);

        assertThat(r.get("productsToCreate").asInt()).isEqualTo(3);
        assertThat(r.get("stockLines").asInt()).isEqualTo(3);
        assertThat(r.get("documentNumbers")).hasSize(2);
        List<Long> after = counts();
        assertThat(after.get(0) - before.get(0)).isEqualTo(3);
        assertThat(after.get(1) - before.get(1)).isEqualTo(3);
        assertThat(after.get(2) - before.get(2)).isEqualTo(2);
        assertThat(after.get(4) - before.get(4)).as("plan usage +1 per document").isEqualTo(2);
        assertThat(jdbc.queryForList("SELECT DISTINCT note || '/' || type || '/' || status FROM stock_documents "
                + "WHERE owner_company_id = ?", String.class, company)).containsExactly("Bilans otwarcia/PW/POSTED");
        assertThat(onHand("OS-A")).isEqualTo(17);
        assertThat(onHand("OS-B")).isEqualTo(1200);
        assertThat(onHand("OS-C")).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT l.price FROM stock_document_lines l JOIN products p ON p.id = l.offer_id
                WHERE p.company_id = ? AND p.sku = 'OS-A' AND l.batch_no = 'PA-1'""", BigDecimal.class, company))
                .isEqualByComparingTo("12.3456");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_events WHERE tenant_id = ? "
                + "AND event_type = 'ProductUpserted'", Long.class, company)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM batches WHERE seller_company_id = ? AND batch_no LIKE 'BO-%'",
                Long.class, company)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT expires_at FROM batches b JOIN products p ON p.id = b.offer_id "
                + "WHERE p.company_id = ? AND p.sku = 'OS-B'", LocalDate.class, company)).isEqualTo(LocalDate.of(2030, 12, 31));
    }

    @Test
    void existingSkuIsReusedNotDuplicated() throws Exception {
        newCompany(false);
        UUID existing = product("OS-EX");
        JsonNode r = report(false, List.of(row(2, "OS-EX", "Inna nazwa w pliku", whCode, "7")), 200);
        assertThat(r.get("productsToCreate").asInt()).isZero();
        assertThat(r.get("productsExisting").asInt()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM products WHERE company_id = ?", Long.class, company))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT name FROM products WHERE id = ?", String.class, existing))
                .as("an existing product is not overwritten").isEqualTo("Produkt OS-EX");
        assertThat(onHand("OS-EX")).isEqualTo(7);
    }

    @Test
    void rowWithoutQuantityCreatesOnlyProduct() throws Exception {
        newCompany(false);
        List<Long> before = counts();
        JsonNode r = report(false, List.of(row(2, "OS-P", "Tylko karta", null, null)), 200);
        assertThat(r.get("stockLines").asInt()).isZero();
        assertThat(r.get("documentNumbers")).isEmpty();
        List<Long> after = counts();
        assertThat(after.get(0) - before.get(0)).isEqualTo(1);
        assertThat(after.get(1)).isEqualTo(before.get(1));
        assertThat(after.get(2)).isEqualTo(before.get(2));
        assertThat(after.get(4)).isEqualTo(before.get(4));
    }

    @Test
    void quantityFormats() throws Exception {
        newCompany(false);
        report(false, List.of(row(2, "OS-Q1", "Q1", whCode, "12,0"), row(3, "OS-Q2", "Q2", whCode, "1 200"),
                row(4, "OS-Q3", "Q3", whCode, "12.0")), 200);
        assertThat(onHand("OS-Q1")).isEqualTo(12);
        assertThat(onHand("OS-Q2")).isEqualTo(1200);
        assertThat(onHand("OS-Q3")).isEqualTo(12);

        JsonNode fraction = report(true, List.of(row(2, "OS-Q4", "Q4", whCode, "1,5")), 422);
        assertThat(issueOn(fraction, "quantity").get("code").asString()).isEqualTo("INVALID_NUMBER");
        JsonNode negative = report(true, List.of(row(2, "OS-Q5", "Q5", whCode, "-3")), 422);
        assertThat(issueOn(negative, "quantity").get("rowNo").asInt()).isEqualTo(2);
        for (String ambiguous : List.of("1.000", "1,000", "2.000")) {
            JsonNode a = report(true, List.of(row(2, "OS-QA", "QA", whCode, ambiguous)), 422);
            assertThat(issueOn(a, "quantity").get("message").asString()).contains("bez separatorów");
        }
        for (String bad : List.of("1e3", "1".repeat(30), "12,5", "12.001", "1 20", "12,", "1 2000")) {
            report(true, List.of(row(2, "OS-QB", "QB", whCode, bad)), 422);
        }
        report(true, List.of(row(2, "OS-QC", "QC", whCode, "12.00"), row(3, "OS-QD", "QD", whCode, "12,00")), 200);
        JsonNode exponent = report(true, List.of(with(row(2, "OS-QE", "QE", whCode, "1"), "unitCost", "1e3")), 422);
        assertThat(issueOn(exponent, "unit_cost").get("code").asString()).isEqualTo("INVALID_NUMBER");
        for (String ambiguous : List.of("1.000", "1,000", "2 000,000")) {
            JsonNode a = report(true, List.of(with(row(2, "OS-QF", "QF", whCode, "1"), "unitCost", ambiguous)), 422);
            assertThat(issueOn(a, "unit_cost").get("message").asString()).contains("niejednoznaczna");
        }
        report(true, List.of(with(row(2, "OS-QG", "QG", whCode, "1"), "unitCost", "1,25"),
                with(row(3, "OS-QH", "QH", whCode, "1"), "unitCost", "1.0")), 200);
        JsonNode costNoQty = report(true, List.of(with(row(2, "OS-Q6", "Q6", whCode, "0"), "unitCost", "4,50")), 422);
        assertThat(issueOn(costNoQty, "quantity").get("code").asString()).isEqualTo("INVALID_NUMBER");
    }

    @Test
    void sameSkuTwoNamesIsIssue() throws Exception {
        newCompany(false);
        JsonNode r = report(true, List.of(row(2, "OS-D", "Nazwa jeden", whCode, "1"),
                row(3, "OS-D", "Nazwa dwa", whCode, "1")), 422);
        JsonNode issue = issueOn(r, "name");
        assertThat(issue.get("rowNo").asInt()).isEqualTo(3);
        assertThat(issue.get("code").asString()).isEqualTo("CONFLICT");
    }

    @Test
    void unknownWarehouseIsIssue() throws Exception {
        newCompany(false);
        JsonNode r = report(true, List.of(row(2, "OS-W", "W", "NIE-MA", "1")), 422);
        assertThat(issueOn(r, "warehouse").get("code").asString()).isEqualTo("UNKNOWN_WAREHOUSE");
        JsonNode missing = report(true, List.of(row(2, "OS-W", "W", null, "1")), 422);
        assertThat(issueOn(missing, "warehouse").get("code").asString()).isEqualTo("REQUIRED");
    }

    @Test
    void badGtinIsIssue() throws Exception {
        newCompany(false);
        JsonNode bad = report(true, List.of(with(row(2, "OS-G", "G", whCode, "1"), "gtin", "5901234123450")), 422);
        assertThat(issueOn(bad, "gtin").get("code").asString()).isEqualTo("GTIN_INVALID");
        // another SKU of the file, and another active product of the company, already use the GTIN
        jdbc.update("UPDATE products SET gtin = ? WHERE id = ?", GTIN_B, product("OS-HOLDER"));
        JsonNode r = report(true, List.of(with(row(2, "OS-G1", "G1", whCode, "1"), "gtin", GTIN_A),
                with(row(3, "OS-G2", "G2", whCode, "1"), "gtin", GTIN_A),
                with(row(4, "OS-G3", "G3", whCode, "1"), "gtin", GTIN_B)), 422);
        assertThat(r.get("issues")).hasSize(2);
        assertThat(r.get("issues").get(0).get("rowNo").asInt()).isEqualTo(3);
        assertThat(r.get("issues").get(1).get("rowNo").asInt()).isEqualTo(4);
    }

    @Test
    void badExpiryIsIssue() throws Exception {
        newCompany(false);
        JsonNode r = report(true, List.of(with(row(2, "OS-E", "E", whCode, "1"), "expiry", "2030-13-45")), 422);
        assertThat(issueOn(r, "expiry").get("code").asString()).isEqualTo("INVALID_DATE");
        report(true, List.of(with(row(2, "OS-E", "E", whCode, "1"), "expiry", "2030-06-30")), 200);
    }

    @Test
    void unknownUnitIsIssue() throws Exception {
        newCompany(false);
        JsonNode r = report(true, List.of(with(row(2, "OS-U", "U", whCode, "1"), "unit", "bogus")), 422);
        assertThat(issueOn(r, "unit").get("code").asString()).isEqualTo("UNKNOWN_UNIT");
        product("OS-UE"); // base unit szt
        JsonNode mismatch = report(true, List.of(with(row(2, "OS-UE", "U", whCode, "1"), "unit", "kg")), 422);
        assertThat(issueOn(mismatch, "unit").get("code").asString()).isEqualTo("UNIT_MISMATCH");
        report(true, List.of(with(row(2, "OS-U2", "U", whCode, "1"), "unit", "kg")), 200);
    }

    @Test
    void allIssuesOfTheFileAreCollected() throws Exception {
        newCompany(false);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 600; i++) {
            rows.add(row(i + 2, "OS-M" + i, "M", whCode, "x"));
        }
        JsonNode r = report(true, rows, 422);
        assertThat(r.get("issues")).hasSize(500);
        assertThat(r.get("truncated").asBoolean()).isTrue();
        assertThat(r.get("valid").asBoolean()).isFalse();
    }

    @Test
    void moreThanFiveThousandRowsIsBadRequest() throws Exception {
        newCompany(false);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 5001; i++) {
            rows.add(row(i + 2, "OS-R" + i, "R", null, null));
        }
        MvcResult r = run(true, rows, ROLES);
        assertThat(r.getResponse().getStatus()).isEqualTo(400);
        assertThat(r.getResponse().getContentAsString()).contains("VALIDATION_FAILED");
    }

    @Test
    void applyWithOneBadRowRollsBackEverything() throws Exception {
        newCompany(false);
        List<Long> before = counts();
        JsonNode r = report(false, List.of(row(2, "OS-OK", "Dobry", whCode, "5"),
                row(3, "OS-BAD", "Zły", whCode, "pięć")), 422);
        assertThat(r.get("valid").asBoolean()).isFalse();
        assertThat(counts()).isEqualTo(before);
    }

    @Test
    void failureWhilePostingSecondWarehouseRollsBackAllFive() throws Exception {
        newCompany(true);
        String second = "S" + whCode.substring(1);
        UUID secondId = warehouse(company, second);
        jdbc.execute("""
                CREATE OR REPLACE FUNCTION os_it_fail() RETURNS trigger AS $$
                BEGIN
                    IF NEW.warehouse_id = '%s'::uuid THEN RAISE EXCEPTION 'os_it_fail'; END IF;
                    RETURN NEW;
                END $$ LANGUAGE plpgsql""".formatted(secondId));
        jdbc.execute("CREATE TRIGGER os_it_fail BEFORE INSERT ON stock_documents FOR EACH ROW EXECUTE FUNCTION os_it_fail()");
        List<Long> before = counts();
        try {
            try {
                MvcResult r = run(false, List.of(row(2, "OS-F1", "F1", whCode, "5"), row(3, "OS-F2", "F2", second, "6")),
                        ROLES);
                assertThat(r.getResponse().getStatus()).isGreaterThanOrEqualTo(500);
            } catch (Exception thrown) {
                assertThat(thrown.getMessage()).contains("os_it_fail");
            }
        } finally {
            jdbc.execute("DROP TRIGGER os_it_fail ON stock_documents");
            jdbc.execute("DROP FUNCTION os_it_fail()");
        }
        assertThat(counts()).isEqualTo(before);
    }

    @Test
    void documentLimitOnStartPlan() throws Exception {
        newCompany(false);
        jdbc.update("INSERT INTO plan_usage (company_id, period, documents) VALUES (?, ?, 50)", company,
                java.time.YearMonth.now(NexlifyTime.ZONE).toString());
        List<Long> before = counts();
        MvcResult apply = run(false, List.of(row(2, "OS-L", "L", whCode, "5")), ROLES);
        assertThat(apply.getResponse().getStatus()).isEqualTo(402);
        assertThat(apply.getResponse().getContentAsString()).contains("PLAN_LIMIT_EXCEEDED");
        assertThat(counts()).isEqualTo(before);

        JsonNode dry = report(true, List.of(row(2, "OS-L", "L", whCode, "5")), 422);
        JsonNode issue = dry.get("issues").get(0);
        assertThat(issue.get("rowNo").asInt()).isZero();
        assertThat(issue.get("code").asString()).isEqualTo("PLAN_LIMIT_EXCEEDED");
        assertThat(counts()).isEqualTo(before);
        // a file that creates no document still fits
        report(false, List.of(row(2, "OS-L", "L", null, null)), 200);
    }

    @Test
    void operatorIs403() throws Exception {
        newCompany(false);
        assertThat(run(true, List.of(row(2, "OS-O", "O", whCode, "1")), "WAREHOUSE_OPERATOR").getResponse().getStatus())
                .isEqualTo(403);
        mvc.perform(as(post("/api/v1/inventory/opening-stock?dryRun=true"), company, "COMPANY_ADMIN", "")
                .content(JsonText.write(Map.of("rows", List.of(row(2, "OS-O", "O", whCode, "1"))))))
                .andExpect(status().isOk());
    }

    @Test
    void locationOnStartPlanFallsToDefault() throws Exception {
        newCompany(false);
        report(false, List.of(with(row(2, "OS-LOC", "Loc", whCode, "3"), "location", "A-01")), 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM warehouse_locations WHERE warehouse_id = ? AND code = 'A-01'",
                Long.class, whId)).isZero();
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM batches b JOIN warehouse_locations l ON l.id = b.location_id
                JOIN products p ON p.id = b.offer_id WHERE p.company_id = ? AND p.sku = 'OS-LOC' AND l.code <> 'A-01'""",
                Long.class, company)).isEqualTo(1);
    }

    @Test
    void locationOnProPlanIsCreated() throws Exception {
        newCompany(true);
        report(false, List.of(with(row(2, "OS-LOC", "Loc", whCode, "3"), "location", "A-01")), 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM warehouse_locations WHERE warehouse_id = ? AND code = 'A-01'",
                Long.class, whId)).isEqualTo(1);
    }

    @Test
    void anotherCompanysProductsAndWarehousesAreInvisible() throws Exception {
        newCompany(false);
        UUID other = company;
        String otherWh = whCode;
        product("OS-SHARED");
        newCompany(false);
        // same SKU in this company is a new product; the other company's warehouse code is unknown here
        JsonNode r = report(true, List.of(row(2, "OS-SHARED", "Mój", whCode, "1")), 200);
        assertThat(r.get("productsToCreate").asInt()).isEqualTo(1);
        JsonNode foreign = report(true, List.of(row(2, "OS-SHARED", "Mój", otherWh, "1")), 422);
        assertThat(issueOn(foreign, "warehouse").get("code").asString()).isEqualTo("UNKNOWN_WAREHOUSE");
        assertThat(other).isNotEqualTo(company);
    }

    @Test
    void sameKeyTwiceAppliesOnce() throws Exception {
        newCompany(false);
        List<Map<String, Object>> rows = List.of(row(2, "OS-K", "K", whCode, "4"));
        MvcResult first = run(false, rows, ROLES, "key-1");
        MvcResult second = run(false, rows, ROLES, "key-1");
        assertThat(first.getResponse().getStatus()).isEqualTo(200);
        assertThat(second.getResponse().getStatus()).isEqualTo(200);
        assertThat(second.getResponse().getContentAsString()).isEqualTo(first.getResponse().getContentAsString());
        assertThat(onHand("OS-K")).isEqualTo(4);
        assertThat(counts().get(2)).isEqualTo(1);
        assertThat(counts().get(4)).isEqualTo(1);
    }

    /**
     * Regression guard for the quadratic apply: every query of the receipt loop used to flush (and dirty-check) the
     * growing persistence context. Independent of wall time: the number of Hibernate flushes of a 200-line import
     * must not grow with the number of lines.
     */
    @Test
    void applyDoesNotFlushPerLine() throws Exception {
        newCompany(false);
        var stats = emf.unwrap(org.hibernate.SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            rows.add(row(i + 2, "OS-FL-" + i, "Flush " + i, whCode, "3"));
        }
        stats.clear();
        MvcResult r = run(false, rows, ROLES, "key-flush");
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
        long flushes = stats.getFlushCount();
        long statements = stats.getPrepareStatementCount();
        assertThat(flushes).as("flushes for 200 lines").isLessThan(40);
        assertThat(statements).as("JPA statements for 200 lines (linear: about 7 per line)").isLessThan(200L * 12);
        assertThat(onHand("OS-FL-199")).isEqualTo(3);
    }

    /** A failure that depends on state is not replayed: fix the cause, repeat the same key and file, it applies. */
    @Test
    void sameKeyAndFileAppliesOnceTheCauseOfAFailureIsFixed() throws Exception {
        newCompany(false);
        UUID archived = product("OS-SF");
        jdbc.update("UPDATE products SET status = 'ARCHIVED' WHERE id = ?", archived);
        List<Map<String, Object>> rows = List.of(row(2, "OS-SF", "SF", whCode, "6"));
        MvcResult failed = run(false, rows, ROLES, "key-sf");
        assertThat(failed.getResponse().getStatus()).isEqualTo(422);
        assertThat(failed.getResponse().getContentAsString()).contains("PRODUCT_ARCHIVED");
        jdbc.update("UPDATE products SET status = 'ACTIVE' WHERE id = ?", archived);
        MvcResult fixed = run(false, rows, ROLES, "key-sf");
        assertThat(fixed.getResponse().getStatus()).as(fixed.getResponse().getContentAsString()).isEqualTo(200);
        assertThat(onHand("OS-SF")).isEqualTo(6);
        MvcResult again = run(false, rows, ROLES, "key-sf");
        assertThat(again.getResponse().getContentAsString()).isEqualTo(fixed.getResponse().getContentAsString());
        assertThat(onHand("OS-SF")).isEqualTo(6);
        assertThat(counts().get(2)).isEqualTo(1);
    }

    @Test
    void defaultBatchOfAnEarlierImportIsNotSwallowed() throws Exception {
        newCompany(true);
        Map<String, Object> first = with(row(2, "OS-DB", "DB", whCode, "5"), "location", "A-01");
        Map<String, Object> second = with(row(2, "OS-DB", "DB", whCode, "7"), "location", "B-02");
        assertThat(report(false, List.of(first), 200).get("valid").asBoolean()).isTrue();
        assertThat(report(true, List.of(second), 200).get("valid").asBoolean()).isTrue();
        assertThat(report(false, List.of(second), 200).get("valid").asBoolean()).isTrue();
        assertThat(jdbc.queryForList("""
                SELECT b.batch_no || '/' || wl.code || '/' || b.on_hand FROM batches b
                JOIN warehouse_locations wl ON wl.id = b.location_id
                JOIN products p ON p.id = b.offer_id WHERE p.company_id = ? AND p.sku = 'OS-DB' ORDER BY b.batch_no
                """, String.class, company)).hasSize(2).anyMatch(v -> v.contains("-2/B-02/7")).anyMatch(v -> v.endsWith("/A-01/5"));
    }

    @Test
    void generatedBatchSuffixNeverExceedsTheColumn() throws Exception {
        newCompany(true);
        String l1 = "ZONE-" + "A".repeat(58);
        String l2 = "ZONE-" + "B".repeat(58);
        List<Map<String, Object>> first = List.of(with(row(2, "OS-LB", "LB", whCode, "5"), "location", l1),
                with(row(3, "OS-LB", "LB", whCode, "6"), "location", l2));
        List<Map<String, Object>> second = List.of(with(row(2, "OS-LB", "LB", whCode, "7"), "location", l1),
                with(row(3, "OS-LB", "LB", whCode, "8"), "location", l2));
        assertThat(report(false, first, 200).get("valid").asBoolean()).isTrue();
        assertThat(report(false, second, 200).get("valid").asBoolean()).isTrue(); // the generated names are taken: -2
        List<String> batches = jdbc.queryForList("""
                SELECT b.batch_no FROM batches b JOIN products p ON p.id = b.offer_id
                WHERE p.company_id = ? AND p.sku = 'OS-LB'""", String.class, company);
        assertThat(batches).hasSize(4).allMatch(n -> n.length() <= 64).anyMatch(n -> n.endsWith("-2"));
    }

    @Test
    void historyShowsWhoAppliedTheImport() throws Exception {
        newCompany(false);
        assertThat(run(false, List.of(row(2, "OS-WHO", "Who", whCode, "4")), ROLES, "key-who").getResponse()
                .getStatus()).isEqualTo(200);
        assertThat(jdbc.queryForObject("SELECT created_by FROM opening_stock_runs WHERE company_id = ? "
                + "AND idempotency_key = 'key-who'", String.class, company)).isEqualTo(USER.toString());
        assertThat(jdbc.queryForList("SELECT DISTINCT posted_by FROM stock_documents WHERE owner_company_id = ?",
                String.class, company)).containsExactly(USER.toString());
    }

    @Test
    void sameKeyWithAnotherFileIs409AndNothingIsApplied() throws Exception {
        newCompany(false);
        assertThat(run(false, List.of(row(2, "OS-D1", "D1", whCode, "4")), ROLES, "key-d").getResponse().getStatus())
                .isEqualTo(200);
        List<Map<String, Object>> bigger = List.of(row(2, "OS-D1", "D1", whCode, "4"), row(3, "OS-D2", "D2", whCode, "1"));
        MvcResult other = run(false, bigger, ROLES, "key-d", OTHER_USER);
        assertThat(other.getResponse().getStatus()).isEqualTo(409);
        assertThat(other.getResponse().getContentAsString()).contains("IDEMPOTENCY_CONFLICT");
        MvcResult sameUser = run(false, bigger, ROLES, "key-d");
        assertThat(sameUser.getResponse().getStatus()).isEqualTo(409);
        assertThat(sameUser.getResponse().getContentAsString()).contains("IDEMPOTENCY_CONFLICT");
        assertThat(onHand("OS-D2")).isZero();
    }

    @Test
    void keyOutsideTheAllowedAlphabetIs400() throws Exception {
        newCompany(false);
        for (String bad : List.of("with space", "klucz-\u0142", "a/b", "k".repeat(129))) {
            MvcResult r = run(false, List.of(row(2, "OS-BK", "BK", whCode, "1")), ROLES, bad);
            assertThat(r.getResponse().getStatus()).as(bad).isEqualTo(400);
        }
        assertThat(run(false, List.of(row(2, "OS-BK", "BK", whCode, "1")), ROLES, "ok_key.1:2-3").getResponse()
                .getStatus()).isEqualTo(200);
    }

    @Test
    void planWithoutLocationsDiscardsThemBeforeBatchNames() throws Exception {
        newCompany(false);
        JsonNode r = report(true, List.of(with(row(2, "OS-NL", "NL", whCode, "5"), "location", "A-01"),
                with(row(3, "OS-NL", "NL", whCode, "3"), "location", "B-02")), 422);
        assertThat(issueOn(r, "batch_no").get("code").asString()).isEqualTo("CONFLICT");
        assertThat(issueOn(r, "batch_no").get("message").asString()).contains("Plan nie obejmuje lokalizacji");
    }

    @Test
    void concurrentSameKeyAppliesOnce() throws Exception {
        newCompany(false);
        List<Map<String, Object>> rows = List.of(row(2, "OS-CK", "CK", whCode, "4"));
        var start = new java.util.concurrent.CyclicBarrier(2);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var a = pool.submit(() -> {
                start.await();
                return run(false, rows, ROLES, "key-c", USER).getResponse().getStatus();
            });
            var b = pool.submit(() -> {
                start.await();
                return run(false, rows, ROLES, "key-c", OTHER_USER).getResponse().getStatus();
            });
            assertThat(a.get()).isEqualTo(200);
            assertThat(b.get()).isEqualTo(200);
        }
        assertThat(onHand("OS-CK")).isEqualTo(4);
        assertThat(counts().get(2)).isEqualTo(1);
    }

    @Test
    void failedApplyStoresNoKeyAndMissingKeyIs400() throws Exception {
        newCompany(false);
        assertThat(run(false, List.of(row(2, "OS-FK", "FK", whCode, "x")), ROLES, "key-f").getResponse().getStatus())
                .isEqualTo(422);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM opening_stock_runs WHERE company_id = ?", Long.class,
                company)).isZero();
        // the same key works once the file is fixed
        assertThat(run(false, List.of(row(2, "OS-FK", "FK", whCode, "2")), ROLES, "key-f").getResponse()
                .getStatus()).isEqualTo(200);
        MvcResult none = run(false, List.of(row(2, "OS-NK", "NK", whCode, "2")), ROLES, null);
        assertThat(none.getResponse().getStatus()).isEqualTo(400);
        assertThat(none.getResponse().getContentAsString()).contains("VALIDATION_FAILED");
        assertThat(run(true, List.of(row(2, "OS-NK", "NK", whCode, "2")), ROLES, null).getResponse().getStatus())
                .isEqualTo(200);
    }

    @Test
    void rowsWithoutBatchInDifferentLocationsStayApart() throws Exception {
        newCompany(true);
        report(false, List.of(with(row(2, "OS-LB", "LB", whCode, "5"), "location", "A-01"),
                with(row(3, "OS-LB", "LB", whCode, "3"), "location", "B-02")), 200);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM batches b JOIN products p ON p.id = b.offer_id
                WHERE p.company_id = ? AND p.sku = 'OS-LB'""", Long.class, company)).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                SELECT l.code FROM batches b JOIN warehouse_locations l ON l.id = b.location_id
                JOIN products p ON p.id = b.offer_id WHERE p.company_id = ? AND p.sku = 'OS-LB' AND b.on_hand = 3""",
                String.class, company)).isEqualTo("B-02");
    }

    @Test
    void sameSkuWarehouseBatchTwiceIsConflict() throws Exception {
        newCompany(false);
        JsonNode r = report(true, List.of(with(row(2, "OS-CB", "CB", whCode, "5"), "batchNo", "P1"),
                with(row(3, "OS-CB", "CB", whCode, "3"), "batchNo", "P1")), 422);
        assertThat(issueOn(r, "batch_no").get("rowNo").asInt()).isEqualTo(3);
        assertThat(issueOn(r, "batch_no").get("code").asString()).isEqualTo("CONFLICT");
        JsonNode defaults = report(true, List.of(row(2, "OS-CD", "CD", whCode, "5"), row(3, "OS-CD", "CD", whCode, "3")), 422);
        assertThat(issueOn(defaults, "batch_no").get("rowNo").asInt()).isEqualTo(3);
    }

    @Test
    void valuesBeyondTheColumnsAreIssuesNotOverflows() throws Exception {
        newCompany(false);
        JsonNode cost = report(true, List.of(with(row(2, "OS-V1", "V1", whCode, "1"), "unitCost", "12345678901")), 422);
        assertThat(issueOn(cost, "unit_cost").get("code").asString()).isEqualTo("INVALID_NUMBER");
        JsonNode value = report(true, List.of(with(row(2, "OS-V2", "V2", whCode, "100000"), "unitCost", "100000000")), 422);
        assertThat(issueOn(value, "unit_cost").get("rowNo").asInt()).isEqualTo(2);
        // two rows each below the line bound, together above the document bound
        JsonNode doc = report(true, List.of(with(row(2, "OS-V3", "V3", whCode, "99999"), "unitCost", "99999999"),
                with(row(3, "OS-V4", "V4", whCode, "99999"), "unitCost", "99999999")), 422);
        assertThat(doc.get("issues").get(0).get("rowNo").asInt()).isEqualTo(3);
        report(false, List.of(with(row(2, "OS-V5", "V5", whCode, "1000"), "unitCost", "9999999999")), 200);
    }

    @Autowired
    jakarta.persistence.EntityManagerFactory emf;

    @Autowired
    StockDocumentService documents;

    @Test
    void postOpeningBalanceRefusesCallersWithoutProductWrite() {
        UUID acme = UUID.randomUUID();
        StockDocInput pw = new StockDocInput(null, "PW", "X", null, null, null, LocalDate.now(NexlifyTime.ZONE).toString(),
                null, null, "Bilans otwarcia", List.of(), List.of(), null, null);
        for (String role : List.of("WAREHOUSE_OPERATOR", "SALES_MANAGER", "COMPANY_FINANCE")) {
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                    new CurrentUser(USER, acme, Set.of(role), Set.of()), null, List.of()));
            try {
                org.assertj.core.api.Assertions.assertThatThrownBy(() -> documents.postOpeningBalance(pw))
                        .isInstanceOf(ForbiddenException.class);
            } finally {
                SecurityContextHolder.clearContext();
            }
        }
    }
}
