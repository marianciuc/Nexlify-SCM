package com.marianciuc.nexifly.inventory.trade.purchase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.lowagie.text.pdf.PdfReader;
import com.lowagie.text.pdf.parser.PdfTextExtractor;

@Tag("integration")
class PurchaseOrderApiIT extends PurchaseOrderItBase {

    @Test
    void draftHasNoNumberSendIssuesZZ_yyyy_MM_0001() throws Exception {
        String p = product("N-1");
        String id = draft(line(p, 3, "4.5"));
        get(id, BUYER).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.number").doesNotExist()).andExpect(jsonPath("$.expectedDate").doesNotExist())
                .andExpect(jsonPath("$.lines[0].netPrice").value(4.5)).andExpect(jsonPath("$.lines[0].lineNet").value(13.5))
                .andExpect(jsonPath("$.lines[0].lineVat").value(3.1)).andExpect(jsonPath("$.lines[0].lineGross").value(16.6))
                .andExpect(jsonPath("$.totalNet").value(13.5)).andExpect(jsonPath("$.totalGross").value(16.6))
                .andExpect(jsonPath("$.lines[0].receivedBase").value(0))
                .andExpect(jsonPath("$.lines[0].overReceivedBase").value(0));
        verb(id, "send").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SENT"))
                .andExpect(jsonPath("$.number").value(matchesPattern("ZZ/\\d{4}/\\d{2}/0001")));
        String second = draft(line(p, 1, "1"));
        verb(second, "send").andExpect(jsonPath("$.number").value(matchesPattern("ZZ/\\d{4}/\\d{2}/0002")));
        assertThat(jdbc.queryForObject("SELECT sent_at IS NOT NULL FROM purchase_orders WHERE id = ?::uuid", Boolean.class,
                id)).isTrue();
    }

    @Test
    void sendSnapshotsSupplier() throws Exception {
        String p = product("S-1");
        String s = created(CP, "{\"name\":\"Hurtownia Nowak\",\"isSupplier\":true,\"nip\":\"5260250995\","
                + "\"street\":\"ul. Długa 5\",\"postalCode\":\"00-001\",\"city\":\"Warszawa\"}");
        String id = created(PO, bodyFor(s, wh, line(p, 1, "2")));
        verb(id, "send").andExpect(status().isOk()).andExpect(jsonPath("$.counterpartyName").value("Hurtownia Nowak"));
        jdbc.update("UPDATE counterparties SET name = 'Zmieniona' WHERE id = ?::uuid", s);
        get(id, BUYER).andExpect(jsonPath("$.counterpartyName").value("Hurtownia Nowak"));
        assertThat(jdbc.queryForMap("SELECT cp_name, cp_nip, cp_address FROM purchase_orders WHERE id = ?::uuid", id))
                .containsEntry("cp_name", "Hurtownia Nowak").containsEntry("cp_nip", "5260250995")
                .containsEntry("cp_address", "ul. Długa 5, 00-001 Warszawa, PL");
    }

    @Test
    void sendWithMissingPriceIs422() throws Exception {
        String p = product("P-0");
        String id = draft(line(p, 1, "null"));
        get(id, BUYER).andExpect(jsonPath("$.lines[0].netPrice").doesNotExist());
        verb(id, "send").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PURCHASE_ORDER_PRICE_MISSING"));
        get(id, BUYER).andExpect(jsonPath("$.status").value("DRAFT")).andExpect(jsonPath("$.number").doesNotExist());
        mvc.perform(as(put(PO + "/" + id), company, BUYER, "").content(body(line(p, 1, "5")))).andExpect(status().isOk());
        verb(id, "send").andExpect(status().isOk());
    }

    @Test
    void sendEmptyOrderIs422ButDraftMayBeEmpty() throws Exception {
        String id = draft();
        verb(id, "send").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PURCHASE_ORDER_EMPTY"));
        create(bodyFor(supplier, wh).replace("\"lines\":[]", "\"lines\":null")).andExpect(status().isCreated());
    }

    @Test
    void editAfterSendIs409AndSecondSendBurnsNoNumber() throws Exception {
        String p = product("E-1");
        String id = draft(line(p, 1, "1"));
        mvc.perform(as(put(PO + "/" + id), company, BUYER, "").content(body(line(p, 2, "1")))).andExpect(status().isOk())
                .andExpect(jsonPath("$.lines.length()").value(1)).andExpect(jsonPath("$.lines[0].quantity").value(2));
        verb(id, "send").andExpect(jsonPath("$.number").value(matchesPattern("ZZ/\\d{4}/\\d{2}/0001")));
        mvc.perform(as(put(PO + "/" + id), company, BUYER, "").content(body(line(p, 3, "1"))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PURCHASE_ORDER_NOT_EDITABLE"));
        verb(id, "send").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_ORDER_INVALID_TRANSITION"));
        verb(draft(line(p, 1, "1")), "send").andExpect(jsonPath("$.number").value(matchesPattern("ZZ/\\d{4}/\\d{2}/0002")));
    }

    @Test
    void cancelFromDraftAndSentOnly() throws Exception {
        String p = product("X-1");
        String draft = draft(line(p, 1, "1"));
        verb(draft, "cancel").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        verb(draft, "cancel").andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_ORDER_INVALID_TRANSITION"));
        verb(draft, "send").andExpect(status().isConflict());
        String sent = draft(line(p, 1, "1"));
        verb(sent, "send").andExpect(status().isOk());
        verb(sent, "cancel").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        String partial = draft(line(p, 1, "1"));
        verb(partial, "send").andExpect(status().isOk());
        jdbc.update("UPDATE purchase_orders SET status = 'PARTIALLY_RECEIVED' WHERE id = ?::uuid", partial);
        verb(partial, "cancel").andExpect(status().isConflict());
    }

    @Test
    void closeOnlyFromPartiallyReceived() throws Exception {
        String p = product("CL-1");
        String id = draft(line(p, 1, "1"));
        verb(id, "close").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PURCHASE_ORDER_INVALID_TRANSITION"));
        verb(id, "send").andExpect(status().isOk());
        verb(id, "close").andExpect(status().isConflict());
        jdbc.update("UPDATE purchase_orders SET status = 'PARTIALLY_RECEIVED' WHERE id = ?::uuid", id);
        verb(id, "close").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CLOSED"));
        assertThat(jdbc.queryForObject("SELECT closed_at IS NOT NULL FROM purchase_orders WHERE id = ?::uuid",
                Boolean.class, id)).isTrue();
    }

    @Test
    void cancelAndCloseWithOpenReceiptDocumentIs409() throws Exception {
        String p = product("OD-1");
        String id = draft(line(p, 1, "1"));
        verb(id, "send").andExpect(status().isOk());
        UUID doc = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO stock_documents (id, owner_company_id, type, status, warehouse_id, doc_date, created_by,
                                             created_at, purchase_order_id)
                VALUES (?, ?, 'PZ', 'DRAFT', ?::uuid, current_date, 'test', now(), ?::uuid)""", doc, company, wh, id);
        verb(id, "cancel").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PURCHASE_ORDER_OPEN_DOCUMENT"));
        jdbc.update("UPDATE purchase_orders SET status = 'PARTIALLY_RECEIVED' WHERE id = ?::uuid", id);
        verb(id, "close").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PURCHASE_ORDER_OPEN_DOCUMENT"));
        get(id, BUYER).andExpect(jsonPath("$.documents[0].id").value(doc.toString()))
                .andExpect(jsonPath("$.documents[0].type").value("PZ"))
                .andExpect(jsonPath("$.documents[0].status").value("DRAFT"));
        jdbc.update("UPDATE stock_documents SET status = 'CANCELLED' WHERE id = ?", doc);
        verb(id, "close").andExpect(status().isOk());
    }

    @Test
    void customerOnlyCounterpartyIsRefused() throws Exception {
        String p = product("C-1");
        String customer = created(CP, "{\"name\":\"Klient\",\"isCustomer\":true}");
        create(bodyFor(customer, wh, line(p, 1, "1"))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_ROLE_REQUIRED"));
        String flipped = supplier("");
        String id = created(PO, bodyFor(flipped, wh, line(p, 1, "1")));
        jdbc.update("UPDATE counterparties SET is_customer = true, is_supplier = false WHERE id = ?::uuid", flipped);
        verb(id, "send").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_ROLE_REQUIRED"));
        String archived = supplier("");
        String other = created(PO, bodyFor(archived, wh, line(p, 1, "1")));
        mvc.perform(as(post(CP + "/" + archived + "/archive"), company, ADMIN, "")).andExpect(status().isOk());
        verb(other, "send").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("COUNTERPARTY_ARCHIVED"));
    }

    @Test
    void foreignOrderIs404() throws Exception {
        String p = product("F-1");
        String id = draft(line(p, 1, "1"));
        UUID stranger = UUID.randomUUID();
        for (String verb : new String[] {"send", "cancel", "close"}) {
            mvc.perform(as(post(PO + "/" + id + "/" + verb), stranger, BUYER, "")).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("PURCHASE_ORDER_NOT_FOUND"));
        }
        mvc.perform(as(get(PO + "/" + id), stranger, BUYER, "")).andExpect(status().isNotFound());
        mvc.perform(pdf(id, stranger, BUYER)).andExpect(status().isNotFound());
        mvc.perform(as(put(PO + "/" + id), stranger, BUYER, "").content(body(line(p, 1, "1"))))
                .andExpect(status().isNotFound());
        mvc.perform(as(get(PO + "/not-a-uuid"), company, BUYER, "")).andExpect(status().isNotFound());
        mvc.perform(as(get(PO), stranger, BUYER, "")).andExpect(jsonPath("$.totalElements").value(0));
    }

    @Test
    void pagedList() throws Exception {
        String p = product("L-1");
        String other = supplier("");
        String a = created(PO, bodyFor(supplier, wh, line(p, 1, "10")));
        created(PO, bodyFor(supplier, wh, line(p, 1, "10")).replace("2026-06-15", "2026-05-01"));
        created(PO, bodyFor(other, wh, line(p, 1, "10")));
        verb(a, "send").andExpect(status().isOk());
        mvc.perform(as(get(PO), company, BUYER, "")).andExpect(jsonPath("$.totalElements").value(3));
        mvc.perform(as(get(PO + "?size=2&page=1"), company, BUYER, ""))
                .andExpect(jsonPath("$.content.length()").value(1)).andExpect(jsonPath("$.totalPages").value(2));
        mvc.perform(as(get(PO + "?counterpartyId=" + supplier + "&from=2026-06-01&to=2026-06-30"), company, BUYER, ""))
                .andExpect(jsonPath("$.totalElements").value(1)).andExpect(jsonPath("$.content[0].status").value("SENT"))
                .andExpect(jsonPath("$.content[0].number").value(matchesPattern("ZZ/.*")))
                .andExpect(jsonPath("$.content[0].lineCount").value(1)).andExpect(jsonPath("$.content[0].totalNet").value(10.0));
        mvc.perform(as(get(PO + "?status=sent"), company, BUYER, "")).andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(as(get(PO + "?status=NOPE"), company, BUYER, "")).andExpect(status().isBadRequest());
        mvc.perform(as(get(PO + "?from=garbage"), company, BUYER, "")).andExpect(status().isBadRequest());
        mvc.perform(as(get(PO + "?from=+999999999-01-01"), company, BUYER, "")).andExpect(status().isBadRequest());
        mvc.perform(as(get(PO + "?to=1900-01-01"), company, BUYER, "")).andExpect(status().isBadRequest());
    }

    @Test
    void hostileInputIsAlwaysA4xx() throws Exception {
        String p = product("H-1");
        carton(p, 12);
        create(bodyFor(null, wh, line(p, 1, "1"))).andExpect(status().isBadRequest());
        create(bodyFor(supplier, null, line(p, 1, "1"))).andExpect(status().isBadRequest());
        create("{\"counterpartyId\":\"" + supplier + "\",\"warehouseId\":\"" + wh + "\",\"lines\":[null]}")
                .andExpect(status().isBadRequest());
        create(bodyFor(supplier, warehouse(UUID.randomUUID()), line(p, 1, "1"))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WAREHOUSE_NOT_FOUND"));
        create(bodyFor(UUID.randomUUID().toString(), wh, line(p, 1, "1"))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_NOT_FOUND"));
        create(body(line(UUID.randomUUID().toString(), 1, "1"))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
        create(body(line(p, 0, "1"))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PRICE_QUANTITY_INVALID"));
        create(body(line(p, -3, "1"))).andExpect(status().isUnprocessableContent());
        create(body(line(p, null, "null", "1"))).andExpect(status().isUnprocessableContent());
        create(body(line(p, "karton", 200000000, "1"))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("UNIT_CONVERSION_INVALID"));
        create(body(line(p, 1, "-1"))).andExpect(status().isUnprocessableContent());
        create(body(line(p, 1, "1000000000000"))).andExpect(status().isUnprocessableContent());
        create(body(line(p, 2000000000, "99999999999"))).andExpect(status().isUnprocessableContent());
        create(body(line(p, 1, "1e999999999"))).andExpect(status().is4xxClientError());
        for (String bad : new String[] {"+999999999-12-31", "-999999999-01-01", "1999-12-31", "2101-01-01"}) {
            create(body().replace("2026-06-15", bad)).andExpect(status().isUnprocessableContent())
                    .andExpect(jsonPath("$.code").value("PRICE_PERIOD_INVALID"));
            create(body().replace("\"orderDate\"", "\"expectedDate\":\"" + bad + "\",\"orderDate\""))
                    .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PRICE_PERIOD_INVALID"));
        }
        create(body().replace("\"orderDate\":\"2026-06-15\"", "\"orderDate\":\"2026-06-15\",\"expectedDate\":\"2026-06-01\""))
                .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("PRICE_PERIOD_INVALID"));
        create(body().replace("\"orderDate\"", "\"supplierRef\":\"" + "x".repeat(65) + "\",\"orderDate\""))
                .andExpect(status().isBadRequest());
        List<String> many = new ArrayList<>();
        for (int i = 0; i < 2001; i++) {
            many.add(line(p, 1, "1"));
        }
        create(body(many.toArray(String[]::new))).andExpect(status().isBadRequest());
        create(body(many.subList(0, 2000).toArray(String[]::new))).andExpect(status().isCreated());
        // an order amount that does not fit numeric(15,2) is a validation error, not a database error
        create(body(line(p, 1000, "99999999999"), line(p, 1000, "99999999999"))).andExpect(status().isUnprocessableContent());
    }

    @Test
    void expectedDateIsStoredAsGivenAndMayEqualOrderDate() throws Exception {
        String p = product("ED-1");
        String id = created(PO, body(line(p, 1, "1")).replace("\"orderDate\"", "\"expectedDate\":\"2026-06-20\",\"orderDate\""));
        get(id, BUYER).andExpect(jsonPath("$.expectedDate").value("2026-06-20"));
        create(body(line(p, 1, "1")).replace("\"orderDate\"", "\"expectedDate\":\"2026-06-15\",\"orderDate\""))
                .andExpect(status().isCreated());
    }

    @Test
    void archivedProductIsRefusedOnSaveAndSend() throws Exception {
        String p = product("AR-1");
        String id = draft(line(p, 1, "1"));
        mvc.perform(as(post("/api/v1/inventory/products/" + p + "/archive"), company, ADMIN, ""))
                .andExpect(status().is2xxSuccessful());
        create(body(line(p, 1, "1"))).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PURCHASE_ORDER_PRODUCT_ARCHIVED"));
        verb(id, "send").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("PURCHASE_ORDER_PRODUCT_ARCHIVED"));
        get(id, BUYER).andExpect(jsonPath("$.status").value("DRAFT")).andExpect(jsonPath("$.number").doesNotExist());
    }

    @Test
    void operatorGetsPurchaseOrderWithoutPrices() throws Exception {
        String p = product("V-1");
        String id = draft(line(p, 2, "3"));
        get(id, BUYER).andExpect(jsonPath("$.lines[0].netPrice").value(3.0));
        String operator = get(id, "WAREHOUSE_OPERATOR").andExpect(status().isOk())
                .andExpect(jsonPath("$.lines[0].baseQuantity").value(2)).andReturn().getResponse().getContentAsString();
        assertThat(operator).doesNotContain("netPrice", "lineNet", "lineVat", "lineGross", "totalNet", "totalVat",
                "totalGross");
        String list = mvc.perform(as(get(PO), company, "WAREHOUSE_OPERATOR", "")).andExpect(status().isOk()).andReturn()
                .getResponse().getContentAsString();
        assertThat(list).doesNotContain("totalNet", "totalGross");
        mvc.perform(as(post(PO), company, "WAREHOUSE_OPERATOR", "").content(body(line(p, 1, "1"))))
                .andExpect(status().isForbidden());
        mvc.perform(as(post(PO), company, "SALES_MANAGER", "").content(body(line(p, 1, "1"))))
                .andExpect(status().isForbidden());
        mvc.perform(as(get(PO), company, "PLATFORM_ADMIN", "")).andExpect(status().isForbidden());
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder pdf(String id, UUID co, String roles) {
        return as(get(PO + "/" + id + "/pdf"), co, roles, "").accept(org.springframework.http.MediaType.APPLICATION_PDF,
                org.springframework.http.MediaType.APPLICATION_JSON);
    }

    @Test
    void operatorCannotGetPdf403() throws Exception {
        String p = product("V-2");
        String id = draft(line(p, 1, "1"));
        verb(id, "send").andExpect(status().isOk());
        mvc.perform(pdf(id, company, "WAREHOUSE_OPERATOR")).andExpect(status().isForbidden());
    }

    @Test
    void pdfOfNumberedOrderOnlyAndDraftIs409() throws Exception {
        String p = product("PDF-1");
        String id = draft(line(p, 2, "3.5"));
        mvc.perform(pdf(id, company, BUYER)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PURCHASE_ORDER_INVALID_TRANSITION"));
        verb(id, "send").andExpect(status().isOk());
        byte[] pdf = mvc.perform(pdf(id, company, "COMPANY_FINANCE"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        String number = jdbc.queryForObject("SELECT number FROM purchase_orders WHERE id = ?::uuid", String.class, id);
        assertThat(new String(pdf, 0, 5, java.nio.charset.StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
        String text = new PdfTextExtractor(new PdfReader(pdf)).getTextFromPage(1);
        assertThat(text).contains(number, "Zamówienie do dostawcy", "Dostawca", "P PDF-1", "7.00");
    }

    @Test
    void recordsOfAnotherCompanyAreNotFound() throws Exception {
        UUID other = UUID.randomUUID();
        String foreignWh = warehouse(other);
        String foreignSupplier = mvcCreate(other, CP, "{\"name\":\"Obcy\",\"isSupplier\":true}");
        String foreignProduct = mvcCreate(other, "/api/v1/inventory/products", "{\"sku\":\"FP-1\",\"name\":\"Obcy\"}");
        String ownProduct = product("OWN-1");
        create(bodyFor(foreignSupplier, wh, line(ownProduct, 1, "1"))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("COUNTERPARTY_NOT_FOUND"));
        create(bodyFor(supplier, foreignWh, line(ownProduct, 1, "1"))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("WAREHOUSE_NOT_FOUND"));
        create(body(line(foreignProduct, 1, "1"))).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
    }

    private String mvcCreate(UUID owner, String url, String body) throws Exception {
        String res = mvc.perform(as(post(url), owner, ADMIN, "SELL").content(body)).andExpect(status().is2xxSuccessful())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(res).get("id").asString();
    }

    @Test
    void tooLongNoteIs4xx() throws Exception {
        String p = product("NT-1");
        create(body(line(p, 1, "1")).replace("\"orderDate\"", "\"note\":\"" + "x".repeat(2001) + "\",\"orderDate\""))
                .andExpect(status().isBadRequest());
    }

    @Test
    void pdfOfCancelledOrderIsMarkedAndOrderingCompanyIsPrintedWhenKnown() throws Exception {
        String p = product("PDF-2");
        String id = draft(line(p, 1, "2"));
        verb(id, "send").andExpect(status().isOk());
        assertThat(pdfText(id)).doesNotContain("ANULOWANE", "Zamawiający");
        jdbc.update("INSERT INTO seller_profiles (company_id, name, nip) VALUES (?, 'Kupiec Testowy', '5260250995')",
                company);
        verb(id, "cancel").andExpect(status().isOk());
        assertThat(pdfText(id)).contains("ANULOWANE", "Zamawiający", "Kupiec Testowy", "NIP: 5260250995");
    }

    private String pdfText(String id) throws Exception {
        byte[] pdf = mvc.perform(pdf(id, company, BUYER)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsByteArray();
        return new PdfTextExtractor(new PdfReader(pdf)).getTextFromPage(1);
    }
}
