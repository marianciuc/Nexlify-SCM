package com.marianciuc.nexifly.inventory.trade.sales;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.marianciuc.nexifly.inventory.trade.TradeLineFact;
import com.marianciuc.nexifly.inventory.trade.TradeLineFactRepository;

@Tag("integration")
class SalesOrderApiIT extends SalesOrderItBase {

    @Autowired
    TradeLineFactRepository facts;

    @Test
    void createDraftResolvesPriceAndSourceFromCounterpartyTier() throws Exception {
        String p = product("T-1", "10.0");
        String list = created("/api/v1/inventory/trade-price-lists",
                "{\"name\":\"Hurt\",\"items\":[{\"productId\":\"" + p + "\",\"minQty\":1,\"netPrice\":8},"
                        + "{\"productId\":\"" + p + "\",\"minQty\":10,\"netPrice\":7}]}");
        String listed = customer(",\"priceListId\":\"" + list + "\",\"paymentTermDays\":30");
        String id = created(SO, bodyFor(listed, wh, line(p, 2)));
        get(id, SALES).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.number").doesNotExist())
                .andExpect(jsonPath("$.paymentTermDays").value(30))
                .andExpect(jsonPath("$.dueDate").doesNotExist()) // the expected issue date, never computed
                .andExpect(jsonPath("$.lines[0].priceSource").value("PRICE_LIST"))
                .andExpect(jsonPath("$.lines[0].netPrice").value(8.0))
                .andExpect(jsonPath("$.lines[0].lineNet").value(16.0))
                .andExpect(jsonPath("$.lines[0].lineVat").value(3.68))
                .andExpect(jsonPath("$.lines[0].lineGross").value(19.68))
                .andExpect(jsonPath("$.totalNet").value(16.0))
                .andExpect(jsonPath("$.totalVat").value(3.68))
                .andExpect(jsonPath("$.totalGross").value(19.68));
        // the higher tier applies from 10 base units
        String big = created(SO, bodyFor(listed, wh, line(p, 12)));
        get(big, SALES).andExpect(jsonPath("$.lines[0].netPrice").value(7.0))
                .andExpect(jsonPath("$.lines[0].lineNet").value(84.0));
    }

    @Test
    void counterpartyDiscountIsAppliedOnceNotTwice() throws Exception {
        String p = product("D-1", "10.0000");
        String tenPercent = customer(",\"discountPct\":10");
        String id = created(SO, bodyFor(tenPercent, wh, line(p, 1)));
        get(id, SALES).andExpect(jsonPath("$.lines[0].priceSource").value("BASE"))
                .andExpect(jsonPath("$.lines[0].netPrice").value(9.0))
                .andExpect(jsonPath("$.lines[0].discountPct").value(0))
                .andExpect(jsonPath("$.lines[0].lineNet").value(9.0))
                .andExpect(jsonPath("$.totalNet").value(9.0));
        // an explicit line discount comes on top of the resolved price
        String withLine = created(SO, bodyFor(tenPercent, wh, line(p, null, 1, "null", "50")));
        get(withLine, SALES).andExpect(jsonPath("$.lines[0].discountPct").value(50))
                .andExpect(jsonPath("$.lines[0].lineNet").value(4.5));
    }

    @Test
    void manualPriceMarksSourceManual() throws Exception {
        String p = product("M-1", "10.0");
        String id = created(SO, body(line(p, null, 3, "4.5", "null")));
        get(id, SALES).andExpect(jsonPath("$.lines[0].priceSource").value("MANUAL"))
                .andExpect(jsonPath("$.lines[0].netPrice").value(4.5))
                .andExpect(jsonPath("$.lines[0].discountPct").value(0))
                .andExpect(jsonPath("$.lines[0].lineNet").value(13.5));
    }

    @Test
    void cartonLineStoresBaseQuantity() throws Exception {
        String p = product("C-1", "2.0");
        carton(p, 12);
        String id = created(SO, body(line(p, "karton", 3, "null", "null")));
        get(id, SALES).andExpect(jsonPath("$.lines[0].unit").value("karton"))
                .andExpect(jsonPath("$.lines[0].quantity").value(3))
                .andExpect(jsonPath("$.lines[0].baseQuantity").value(36))
                .andExpect(jsonPath("$.lines[0].netPrice").value(24.0))
                .andExpect(jsonPath("$.lines[0].lineNet").value(72.0));
    }

    @Test
    void confirmIssuesNumberZS_yyyy_MM_0001AndSnapshotsCounterparty() throws Exception {
        String p = product("N-1", "10.0");
        String buyer = created(CP, "{\"name\":\"Hurtownia Kowalski\",\"isCustomer\":true,\"nip\":\"5260250995\","
                + "\"street\":\"ul. Długa 5\",\"postalCode\":\"00-001\",\"city\":\"Warszawa\"}");
        String id = created(SO, bodyFor(buyer, wh, line(p, 1)));
        verb(id, "confirm").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.number").value(matchesPattern("ZS/\\d{4}/\\d{2}/0001")))
                .andExpect(jsonPath("$.counterpartyName").value("Hurtownia Kowalski"));
        assertThat(jdbc.queryForMap("SELECT cp_name, cp_nip, cp_address, confirmed_at FROM sales_orders WHERE id = ?::uuid",
                id)).containsEntry("cp_name", "Hurtownia Kowalski").containsEntry("cp_nip", "5260250995")
                .containsEntry("cp_address", "ul. Długa 5, 00-001 Warszawa, PL");
        assertThat(jdbc.queryForObject("SELECT confirmed_at IS NOT NULL FROM sales_orders WHERE id = ?::uuid",
                Boolean.class, id)).isTrue();
    }

    @Test
    void secondConfirmSameMonthIsZS_0002AndCounterIsCompanyWide() throws Exception {
        String p = product("N-2", "10.0");
        String other = warehouse();
        String first = created(SO, bodyFor(cp, wh, line(p, 1)));
        String second = created(SO, bodyFor(cp, other, line(p, 1)));
        verb(first, "confirm").andExpect(jsonPath("$.number").value(matchesPattern("ZS/\\d{4}/\\d{2}/0001")));
        verb(second, "confirm").andExpect(jsonPath("$.number").value(matchesPattern("ZS/\\d{4}/\\d{2}/0002")));
    }

    @Test
    void confirmWithNullPriceIs422() throws Exception {
        String p = product("P-0", null);
        String id = created(SO, body(line(p, 1)));
        get(id, SALES).andExpect(jsonPath("$.lines[0].priceSource").value("MANUAL"))
                .andExpect(jsonPath("$.lines[0].netPrice").doesNotExist())
                .andExpect(jsonPath("$.lines[0].lineNet").doesNotExist());
        verb(id, "confirm").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_LINE_PRICE_MISSING"));
        // priced by hand, it confirms
        mvc.perform(as(put(SO + "/" + id), company, SALES, "").content(body(line(p, null, 1, "5", "null"))))
                .andExpect(status().isOk());
        verb(id, "confirm").andExpect(status().isOk());
    }

    @Test
    void confirmWithEmptyOrderIs422ButDraftMayBeEmpty() throws Exception {
        String id = draft();
        verb(id, "confirm").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_EMPTY"));
        create(bodyFor(cp, wh).replace("\"lines\":[]", "\"lines\":null")).andExpect(status().isCreated());
    }

    @Test
    void confirmWithShortStockStillSucceeds() throws Exception {
        String p = product("S-1", "10.0");
        stock(p, wh, 2, null, false);
        String id = created(SO, body(line(p, 5)));
        verb(id, "confirm").andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].availableNow").value(2))
                .andExpect(jsonPath("$.lines[0].availableAfterOtherOrders").value(2))
                .andExpect(jsonPath("$.lines[0].shortage").value(true));
    }

    @Test
    void confirmForArchivedOrSupplierOnlyCounterpartyIsRefused() throws Exception {
        String p = product("A-1", "10.0");
        String archived = customer("");
        String id = created(SO, bodyFor(archived, wh, line(p, 1)));
        mvc.perform(as(post(CP + "/" + archived + "/archive"), company, ADMIN, "")).andExpect(status().isOk());
        verb(id, "confirm").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("COUNTERPARTY_ARCHIVED"));
        // a new draft for it is refused as well
        create(bodyFor(archived, wh, line(p, 1))).andExpect(status().isConflict());

        String supplierOnly = created(CP, "{\"name\":\"Dostawca\",\"isSupplier\":true}");
        create(bodyFor(supplierOnly, wh, line(p, 1))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_ROLE_REQUIRED"));
        String flipped = customer("");
        String flippedOrder = created(SO, bodyFor(flipped, wh, line(p, 1)));
        jdbc.update("UPDATE counterparties SET is_customer = false, is_supplier = true WHERE id = ?::uuid", flipped);
        verb(flippedOrder, "confirm").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_ROLE_REQUIRED"));
    }

    @Test
    void editAfterConfirmIs409() throws Exception {
        String p = product("E-1", "10.0");
        String id = created(SO, body(line(p, 1)));
        mvc.perform(as(put(SO + "/" + id), company, SALES, "").content(body(line(p, 2)))).andExpect(status().isOk())
                .andExpect(jsonPath("$.lines.length()").value(1)).andExpect(jsonPath("$.lines[0].quantity").value(2));
        verb(id, "confirm").andExpect(status().isOk());
        mvc.perform(as(put(SO + "/" + id), company, SALES, "").content(body(line(p, 3))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SALES_ORDER_NOT_EDITABLE"));
        verb(id, "confirm").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_INVALID_TRANSITION"));
    }

    @Test
    void cancelFromDraftAndConfirmedOnly() throws Exception {
        String p = product("X-1", "10.0");
        String draft = created(SO, body(line(p, 1)));
        verb(draft, "cancel").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        verb(draft, "cancel").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_INVALID_TRANSITION"));
        verb(draft, "confirm").andExpect(status().isConflict());
        String confirmed = created(SO, body(line(p, 1)));
        verb(confirmed, "confirm").andExpect(status().isOk());
        verb(confirmed, "cancel").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        String partial = created(SO, body(line(p, 1)));
        verb(partial, "confirm").andExpect(status().isOk());
        jdbc.update("UPDATE sales_orders SET status = 'PARTIALLY_ISSUED' WHERE id = ?::uuid", partial);
        verb(partial, "cancel").andExpect(status().isConflict());
    }

    @Test
    void cancelWithOpenIssueDocumentIs409() throws Exception {
        String p = product("X-2", "10.0");
        String id = created(SO, body(line(p, 1)));
        verb(id, "confirm").andExpect(status().isOk());
        UUID doc = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO stock_documents (id, owner_company_id, type, status, warehouse_id, doc_date, created_by,
                                             created_at, sales_order_id)
                VALUES (?, ?, 'WZ', 'DRAFT', ?::uuid, current_date, 'test', now(), ?::uuid)""", doc, company, wh, id);
        verb(id, "cancel").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SALES_ORDER_OPEN_DOCUMENT"));
        get(id, SALES).andExpect(jsonPath("$.documents[0].id").value(doc.toString()))
                .andExpect(jsonPath("$.documents[0].type").value("WZ"))
                .andExpect(jsonPath("$.documents[0].status").value("DRAFT"));
        jdbc.update("UPDATE stock_documents SET status = 'CANCELLED' WHERE id = ?", doc);
        verb(id, "cancel").andExpect(status().isOk());
    }

    @Test
    void closeOnlyFromPartiallyIssued() throws Exception {
        String p = product("CL-1", "10.0");
        String id = created(SO, body(line(p, 1)));
        verb(id, "close").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("SALES_ORDER_INVALID_TRANSITION"));
        verb(id, "confirm").andExpect(status().isOk());
        verb(id, "close").andExpect(status().isConflict());
        jdbc.update("UPDATE sales_orders SET status = 'PARTIALLY_ISSUED' WHERE id = ?::uuid", id);
        verb(id, "close").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CLOSED"));
        assertThat(jdbc.queryForObject("SELECT closed_at IS NOT NULL FROM sales_orders WHERE id = ?::uuid", Boolean.class,
                id)).isTrue();
    }

    @Test
    void foreignOrderIs404OnEveryVerb() throws Exception {
        String p = product("F-1", "10.0");
        String id = created(SO, body(line(p, 1)));
        UUID stranger = UUID.randomUUID();
        for (String verb : new String[] {"confirm", "cancel", "close"}) {
            mvc.perform(as(post(SO + "/" + id + "/" + verb), stranger, SALES, "")).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("SALES_ORDER_NOT_FOUND"));
        }
        mvc.perform(as(get(SO + "/" + id), stranger, SALES, "")).andExpect(status().isNotFound());
        mvc.perform(as(put(SO + "/" + id), stranger, SALES, "").content(body(line(p, 1)))).andExpect(status().isNotFound());
        mvc.perform(as(get(SO + "/not-a-uuid"), company, SALES, "")).andExpect(status().isNotFound());
        mvc.perform(as(get(SO), stranger, SALES, "")).andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void listPagedAndFilteredByCounterpartyAndDates() throws Exception {
        String p = product("L-1", "10.0");
        String other = customer("");
        String a = created(SO, bodyFor(cp, wh, line(p, 1)));
        created(SO, bodyFor(cp, wh, line(p, 1)).replace("2026-06-15", "2026-05-01"));
        created(SO, bodyFor(other, wh, line(p, 1)));
        verb(a, "confirm").andExpect(status().isOk());
        mvc.perform(as(get(SO), company, SALES, "")).andExpect(jsonPath("$.totalElements").value(3));
        mvc.perform(as(get(SO + "?size=2&page=1"), company, SALES, ""))
                .andExpect(jsonPath("$.content.length()").value(1)).andExpect(jsonPath("$.totalPages").value(2));
        mvc.perform(as(get(SO + "?counterpartyId=" + cp), company, SALES, ""))
                .andExpect(jsonPath("$.totalElements").value(2));
        mvc.perform(as(get(SO + "?counterpartyId=" + cp + "&from=2026-06-01&to=2026-06-30"), company, SALES, ""))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].status").value("CONFIRMED"))
                .andExpect(jsonPath("$.content[0].number").value(matchesPattern("ZS/.*")))
                .andExpect(jsonPath("$.content[0].lineCount").value(1))
                .andExpect(jsonPath("$.content[0].totalNet").value(10.0));
        mvc.perform(as(get(SO + "?status=confirmed"), company, SALES, "")).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(as(get(SO + "?status=NOPE"), company, SALES, "")).andExpect(status().isBadRequest());
        mvc.perform(as(get(SO + "?from=garbage"), company, SALES, "")).andExpect(status().isBadRequest());
    }

    @Test
    void duplicateProductLinesStaySeparate() throws Exception {
        String p = product("DUP-1", "10.0");
        String id = created(SO, body(line(p, 1), line(p, 2)));
        get(id, SALES).andExpect(jsonPath("$.lines.length()").value(2)).andExpect(jsonPath("$.lines[1].lineNo").value(2))
                .andExpect(jsonPath("$.totalNet").value(30.0));
    }

    @Test
    void hostileInputIsAlwaysA4xx() throws Exception {
        String p = product("H-1", "10.0");
        carton(p, 12);
        create(bodyFor(null, wh, line(p, 1))).andExpect(status().isBadRequest());
        create(bodyFor(cp, null, line(p, 1))).andExpect(status().isBadRequest());
        create("{\"counterpartyId\":\"" + cp + "\",\"warehouseId\":\"" + wh + "\",\"lines\":[null]}")
                .andExpect(status().isBadRequest());
        create(bodyFor(cp, UUID.randomUUID().toString(), line(p, 1))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WAREHOUSE_NOT_FOUND"));
        create(bodyFor(cp, warehouseOfAnotherCompany(), line(p, 1))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WAREHOUSE_NOT_FOUND"));
        create(bodyFor(UUID.randomUUID().toString(), wh, line(p, 1))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_NOT_FOUND"));
        create(body(line(UUID.randomUUID().toString(), 1))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
        create(body(line(p, 0))).andExpect(status().isUnprocessableContent());
        create(body(line(p, -3))).andExpect(status().isUnprocessableContent());
        create(body(line(p, null, "null", "null", "null"))).andExpect(status().isUnprocessableContent());
        create(body(line(p, "karton", 200000000, "null", "null"))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("UNIT_CONVERSION_INVALID"));
        create(body(line(p, null, 1, "-1", "null"))).andExpect(status().isUnprocessableContent());
        create(body(line(p, null, 1, "1000000000000", "null"))).andExpect(status().isUnprocessableContent());
        create(body(line(p, null, 2000000000, "99999999999", "null"))).andExpect(status().isUnprocessableContent());
        create(body(line(p, null, 1, "1e999999999", "null"))).andExpect(status().is4xxClientError());
        create(body(line(p, null, 1, "1E-999999999", "null"))).andExpect(status().is4xxClientError());
        create(body(line(p, null, 1, "5", "100.01"))).andExpect(status().isBadRequest());
        create(body(line(p, null, 1, "5", "-1"))).andExpect(status().isBadRequest());
        for (String bad : new String[] {"+999999999-12-31", "-999999999-01-01", "1999-12-31", "2101-01-01"}) {
            create(body().replace("2026-06-15", bad)).andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("PRICE_PERIOD_INVALID"));
            create(body().replace("\"orderDate\"", "\"dueDate\":\"" + bad + "\",\"orderDate\""))
                    .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PRICE_PERIOD_INVALID"));
        }
        create(body(line(p, null, 1, "5", "1e999999999"))).andExpect(status().is4xxClientError());
        create(body().replace("\"orderDate\":\"2026-06-15\"", "\"orderDate\":\"2026-06-15\",\"dueDate\":\"2026-06-01\""))
                .andExpect(status().isUnprocessableContent());
        create(body().replace("\"orderDate\"", "\"paymentTermDays\":-1,\"orderDate\"")).andExpect(status().isBadRequest());
        create(body().replace("\"orderDate\"", "\"customerRef\":\"" + "x".repeat(65) + "\",\"orderDate\""))
                .andExpect(status().isBadRequest());
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 2001; i++) {
            many.add(line(p, 1));
        }
        create(body(many.toArray(String[]::new))).andExpect(status().isBadRequest());
        // 2000 lines are fine
        create(body(many.subList(0, 2000).toArray(String[]::new))).andExpect(status().isCreated());
    }

    @Test
    void archivedProductIsRefused() throws Exception {
        String p = product("AR-1", "10.0");
        String id = created(SO, body(line(p, 1)));
        mvc.perform(as(post("/api/v1/inventory/products/" + p + "/archive"), company, ADMIN, "")).andExpect(status().is2xxSuccessful());
        create(body(line(p, 1))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_PRODUCT_ARCHIVED"));
        mvc.perform(as(put(SO + "/" + id), company, SALES, "").content(body(line(p, 1))))
                .andExpect(status().isUnprocessableContent());
    }

    @Test
    void rolesAndVisibility() throws Exception {
        String p = product("V-1", "2.0");
        jdbc.update("UPDATE products SET unit_cost = 3 WHERE id = ?::uuid", p);
        String id = created(SO, body(line(p, 1)));
        create(body(line(p, 1))).andExpect(status().isCreated());
        // cost roles see the cost and the below-cost flag
        get(id, SALES).andExpect(jsonPath("$.lines[0].unitCost").value(3.0)).andExpect(jsonPath("$.lines[0].belowCost").value(true))
                .andExpect(jsonPath("$.lines[0].marginPct").value(-50.0));
        // a buyer reads prices but no cost
        String buyerBody = get(id, "PURCHASER").andExpect(status().isOk()).andExpect(jsonPath("$.lines[0].netPrice").value(2.0))
                .andReturn().getResponse().getContentAsString();
        assertThat(buyerBody).doesNotContain("unitCost", "marginPct", "belowCost");
        // a pure operator reads the order without any money
        String operator = get(id, "WAREHOUSE_OPERATOR").andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].baseQuantity").value(1)).andReturn().getResponse().getContentAsString();
        assertThat(operator).doesNotContain("netPrice", "lineNet", "totalNet", "totalGross", "priceSource", "discountPct",
                "unitCost");
        String list = mvc.perform(as(get(SO), company, "WAREHOUSE_OPERATOR", "")).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        assertThat(list).doesNotContain("totalNet", "totalGross");
        // writes are for sales roles only
        mvc.perform(as(post(SO), company, "WAREHOUSE_OPERATOR", "").content(body(line(p, 1)))).andExpect(status().isForbidden());
        mvc.perform(as(post(SO), company, "PURCHASER", "").content(body(line(p, 1)))).andExpect(status().isForbidden());
        mvc.perform(as(get(SO), company, "PLATFORM_ADMIN", "")).andExpect(status().isForbidden());
    }

    @Test
    void tradeLineFactTableIsMapped() {
        UUID line = UUID.randomUUID();
        TradeLineFact f = new TradeLineFact();
        f.setDocumentLineId(line);
        f.setKind(TradeLineFact.SALE);
        f.setCompanyId(company);
        f.setOrderId(UUID.randomUUID());
        f.setOrderLineId(UUID.randomUUID());
        f.setProductId(UUID.randomUUID());
        f.setCounterpartyId(UUID.randomUUID());
        f.setWarehouseId(UUID.randomUUID());
        f.setPostedAt(java.time.Instant.now());
        f.setBaseQuantity(3);
        f.setAmountNet(new java.math.BigDecimal("12.50"));
        facts.saveAndFlush(f);
        assertThat(facts.findByOrderLineId(f.getOrderLineId())).hasSize(1);
        jdbc.update("DELETE FROM trade_line_facts WHERE document_line_id = ?", line);
    }

    @Test
    void dueDateIsTheExpectedIssueDateAndStaysAsGiven() throws Exception {
        String p = product("DD-1", "10.0");
        String id = created(SO, body(line(p, 1)).replace("\"orderDate\"", "\"dueDate\":\"2026-06-20\",\"orderDate\""));
        get(id, SALES).andExpect(jsonPath("$.dueDate").value("2026-06-20"));
        create(body(line(p, 1)).replace("\"orderDate\"", "\"dueDate\":\"2026-06-15\",\"orderDate\""))
                .andExpect(status().isCreated());
    }

    @Test
    void confirmWithArchivedProductIs422() throws Exception {
        String p = product("AR-2", "10.0");
        String id = created(SO, body(line(p, 1)));
        mvc.perform(as(post("/api/v1/inventory/products/" + p + "/archive"), company, ADMIN, ""))
                .andExpect(status().is2xxSuccessful());
        verb(id, "confirm").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_PRODUCT_ARCHIVED"));
        get(id, SALES).andExpect(jsonPath("$.status").value("DRAFT")).andExpect(jsonPath("$.number").doesNotExist());
    }

    @Test
    void listDatesAreBoundedAndForeignCounterpartyIsEmpty() throws Exception {
        String p = product("LF-1", "10.0");
        created(SO, body(line(p, 1)));
        mvc.perform(as(get(SO + "?from=+999999999-01-01"), company, SALES, "")).andExpect(status().isBadRequest());
        mvc.perform(as(get(SO + "?to=1900-01-01"), company, SALES, "")).andExpect(status().isBadRequest());
        mvc.perform(as(get(SO + "?counterpartyId=" + UUID.randomUUID()), company, SALES, ""))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0));
        UUID stranger = UUID.randomUUID();
        String res = mvc.perform(as(post(CP), stranger, ADMIN, "").content("{\"name\":\"Obcy\",\"isCustomer\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String foreign = json.readTree(res).get("id").asString();
        mvc.perform(as(get(SO + "?counterpartyId=" + foreign), company, SALES, ""))
                .andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void secondConfirmIs409AndNumberIsNotBurnt() throws Exception {
        String p = product("SC-1", "10.0");
        String first = created(SO, body(line(p, 1)));
        verb(first, "confirm").andExpect(jsonPath("$.number").value(matchesPattern("ZS/\\d{4}/\\d{2}/0001")));
        verb(first, "confirm").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SALES_ORDER_INVALID_TRANSITION"));
        String next = created(SO, body(line(p, 1)));
        verb(next, "confirm").andExpect(jsonPath("$.number").value(matchesPattern("ZS/\\d{4}/\\d{2}/0002")));
    }

    private String warehouseOfAnotherCompany() {
        return warehouse(UUID.randomUUID());
    }
}
