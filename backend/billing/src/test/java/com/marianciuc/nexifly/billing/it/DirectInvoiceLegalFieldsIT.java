package com.marianciuc.nexifly.billing.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import com.marianciuc.nexifly.billing.company.CompanyProfile;
import com.marianciuc.nexifly.commons.time.NexlifyTime;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

/** Legal fields of a direct invoice: exemption basis, payment terms, structured seller address (WS-3 Task 8). */
class DirectInvoiceLegalFieldsIT extends DirectInvoiceItBase {

    static final LocalDate TODAY = LocalDate.now(NexlifyTime.ZONE);
    static final String BASIS = "art. 43 ust. 1 pkt 2 ustawy o VAT";

    ResultActions issueWith(UUID orderId, String kind, String extra) throws Exception {
        return mvc.perform(as(post(BASE + "/direct-invoices"), seller, "SALES_MANAGER")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"salesOrderId\":\"%s\",\"kind\":\"%s\"%s}".formatted(orderId, kind, extra)));
    }

    ResultActions advance(UUID orderId, String amount) throws Exception {
        return issueWith(orderId, "ADVANCE", ",\"amountGross\":\"" + amount + "\",\"paidAt\":\"" + TODAY + "\"");
    }

    ResultActions correct(String invoiceId, String body) throws Exception {
        return mvc.perform(as(post(BASE + "/direct-invoices/{id}/corrections", invoiceId), seller, "SALES_MANAGER")
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    /** 5 × 10.00 exempt (ZW) plus 1 × 100.00 at 23 %, all issued. */
    Order zwOrder() {
        Order o = new Order();
        UUID zw = o.line("Z", "szt.", 5, 5, "10.0000", "50.00", "ZW");
        UUID vat = o.line("V", "szt.", 1, 1, "100.0000", "100.00", "23");
        o.wz(zw, 5, TODAY).wz(vat, 1, TODAY).publish();
        return o;
    }

    @Test
    void zwLineWithoutExemptionBasisIs422AndConsumesNoNumber() throws Exception {
        Order o = zwOrder();

        issue(o.id, "DIRECT").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_EXEMPTION_REASON_MISSING"));
        advance(o.id, "100.00").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_EXEMPTION_REASON_MISSING"));

        assertThat(sequence("FV")).isZero();
        assertThat(sequence("FZ")).isZero();
        assertThat(invoiceRows()).isZero();
    }

    @Test
    void advanceOnlyNeedsABasisWhenItHasAZwPart() throws Exception {
        Order o = new Order();
        o.line("V", "szt.", 1, 1, "100.0000", "100.00", "23");
        o.publish();
        advance(o.id, "50.00").andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT exemption_basis_kind FROM invoices WHERE issuer_company_id = ?",
                String.class, seller)).isNull();
    }

    @Test
    void zwLineWithBasisStoresKindAndText() throws Exception {
        putSettings("PRZELEW", "USTAWA", BASIS).andExpect(status().isOk());
        Order o = zwOrder();

        JsonNode inv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        assertThat(inv.get("exemptionBasisKind").asString()).isEqualTo("USTAWA");
        assertThat(inv.get("exemptionBasisText").asString()).isEqualTo(BASIS);
        Map<String, Object> row = jdbc.queryForMap(
                "SELECT exemption_basis_kind, exemption_basis_text FROM invoices WHERE id = ?::uuid", inv.get("id").asString());
        assertThat(row.get("exemption_basis_kind")).isEqualTo("USTAWA");
        assertThat(row.get("exemption_basis_text")).isEqualTo(BASIS);
    }

    @Test
    void invoiceWithoutZwLineKeepsNoBasisEvenWhenSettingsHaveOne() throws Exception {
        putSettings("PRZELEW", "USTAWA", BASIS).andExpect(status().isOk());
        Order o = new Order();
        UUID l = o.line("V", "szt.", 1, 1, "100.0000", "100.00", "23");
        o.wz(l, 1, TODAY).publish();

        JsonNode inv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        assertThat(inv.get("exemptionBasisKind").isNull()).isTrue();
        assertThat(inv.get("exemptionBasisText").isNull()).isTrue();
    }

    @Test
    void proformaWithZwLineNeedsNoBasis() throws Exception {
        Order o = zwOrder();
        o.status = "DRAFT";
        o.publish();

        JsonNode pro = body(issue(o.id, "PROFORMA").andExpect(status().isCreated()));
        assertThat(sequence("PRO")).isEqualTo(1);
        assertThat(pro.get("exemptionBasisKind").isNull()).isTrue();
        assertThat(pro.get("exemptionBasisText").isNull()).isTrue();
    }

    @Test
    void paymentMethodDefaultsFromSettingsAndValidates422() throws Exception {
        Order o = new Order();
        UUID l = o.line("V", "szt.", 3, 3, "10.0000", "30.00", "23");
        o.wz(l, 1, TODAY).publish();
        putSettings("KARTA", null, null).andExpect(status().isOk());

        JsonNode byDefault = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(byDefault.get("paymentMethod").asString()).isEqualTo("KARTA");

        o.wz(l, 1, TODAY).publish();
        JsonNode explicit = body(issueWith(o.id, "DIRECT", ",\"paymentMethod\":\"gotowka\"").andExpect(status().isCreated()));
        assertThat(explicit.get("paymentMethod").asString()).isEqualTo("GOTOWKA");

        o.wz(l, 1, TODAY).publish();
        issueWith(o.id, "DIRECT", ",\"paymentMethod\":\"BLIK\"").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_PAYMENT_METHOD_INVALID"));
        assertThat(sequence("FV")).isEqualTo(2);
    }

    @Test
    void withoutSettingsThePaymentMethodIsPrzelew() throws Exception {
        Order o = new Order();
        UUID l = o.line("V", "szt.", 1, 1, "10.0000", "10.00", "23");
        o.wz(l, 1, TODAY).publish();
        assertThat(body(issue(o.id, "DIRECT").andExpect(status().isCreated())).get("paymentMethod").asString())
                .isEqualTo("PRZELEW");
    }

    @Test
    void splitPaymentFlagIsStored() throws Exception {
        Order o = new Order();
        UUID l = o.line("V", "szt.", 2, 2, "10.0000", "20.00", "23");
        o.wz(l, 1, TODAY).publish();

        JsonNode on = body(issueWith(o.id, "DIRECT", ",\"splitPayment\":true").andExpect(status().isCreated()));
        assertThat(on.get("splitPayment").asBoolean()).isTrue();
        assertThat(jdbc.queryForObject("SELECT split_payment FROM invoices WHERE id = ?::uuid", Boolean.class,
                on.get("id").asString())).isTrue();

        o.wz(l, 1, TODAY).publish();
        JsonNode off = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(off.get("splitPayment").asBoolean()).isFalse();
    }

    @Test
    void sellerAddressIsStoredStructured() throws Exception {
        CompanyProfile p = companies.findById(seller).orElseThrow();
        p.setStreet("ul. Zemborzycka 112");
        p.setPostalCode("20-445");
        p.setCity("Lublin");
        p.setCountry("PL");
        companies.save(p);
        Order o = new Order();
        UUID l = o.line("V", "szt.", 1, 1, "10.0000", "10.00", "23");
        o.wz(l, 1, TODAY).publish();

        JsonNode inv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        JsonNode s = inv.get("seller");
        assertThat(s.get("street").asString()).isEqualTo("ul. Zemborzycka 112");
        assertThat(s.get("postalCode").asString()).isEqualTo("20-445");
        assertThat(s.get("city").asString()).isEqualTo("Lublin");
        assertThat(s.get("country").asString()).isEqualTo("PL");
        Map<String, Object> row = jdbc.queryForMap("""
                SELECT issuer_street, issuer_postal_code, issuer_city, issuer_country, issuer_iban
                FROM invoices WHERE id = ?::uuid""", inv.get("id").asString());
        assertThat(row).containsEntry("issuer_street", "ul. Zemborzycka 112").containsEntry("issuer_postal_code", "20-445")
                .containsEntry("issuer_city", "Lublin").containsEntry("issuer_country", "PL")
                .containsEntry("issuer_iban", "PL27114020040000300201355387");
    }

    @Test
    void sellerCountryDefaultsToPl() throws Exception {
        CompanyProfile p = companies.findById(seller).orElseThrow();
        p.setStreet("ul. Zemborzycka 112");
        p.setPostalCode("20-445");
        p.setCity("Lublin");
        companies.save(p);
        Order o = new Order();
        UUID l = o.line("V", "szt.", 1, 1, "10.0000", "10.00", "23");
        o.wz(l, 1, TODAY).publish();

        JsonNode inv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        assertThat(inv.get("seller").get("country").asString()).isEqualTo("PL");
    }

    @Test
    void sellerProfileUnavailableIs503() throws Exception {
        jdbc.update("DELETE FROM company_profiles WHERE company_id = ?", seller);
        putSettings(seller, "COMPANY_ADMIN", "PRZELEW", "USTAWA", BASIS).andExpect(status().isOk());
        Order o = zwOrder();

        issue(o.id, "DIRECT").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
        advance(o.id, "100.00").andExpect(status().isServiceUnavailable());
        o.status = "DRAFT";
        o.publish();
        issue(o.id, "PROFORMA").andExpect(status().isServiceUnavailable());
        assertThat(sequence("FV")).isZero();
        assertThat(sequence("FZ")).isZero();
        assertThat(sequence("PRO")).isZero();
    }

    // ------------------------------------------------------------------------------------------ corrections

    @Test
    void clearedSettingsDoNotBlockCorrectionsOfAnInvoiceThatStoresABasis() throws Exception {
        putSettings("PRZELEW", "USTAWA", BASIS).andExpect(status().isOk());
        Order o = zwOrder();
        JsonNode fv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        String zwLine = fv.get("lines").get(0).get("id").asString();
        putSettings("PRZELEW", null, null).andExpect(status().isOk()); // the basis is cleared afterwards

        JsonNode c = body(correct(fv.get("id").asString(), """
                {"reason":"Zwrot","lines":[{"invoiceLineId":"%s","quantity":"3"}]}""".formatted(zwLine))
                .andExpect(status().isCreated()));

        assertThat(c.get("exemptionBasisKind").asString()).isEqualTo("USTAWA");
        assertThat(c.get("exemptionBasisText").asString()).isEqualTo(BASIS);
    }

    @Test
    void correctionKeepsTheOriginalsBasisWhenSettingsChangeLater() throws Exception {
        putSettings("PRZELEW", "USTAWA", BASIS).andExpect(status().isOk());
        Order o = zwOrder();
        JsonNode fv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        String zwLine = fv.get("lines").get(0).get("id").asString();
        putSettings("PRZELEW", "DYREKTYWA", "art. 135 dyrektywy 2006/112/WE").andExpect(status().isOk());

        JsonNode c = body(correct(fv.get("id").asString(), """
                {"reason":"Zwrot","lines":[{"invoiceLineId":"%s","quantity":"3"}]}""".formatted(zwLine))
                .andExpect(status().isCreated()));

        assertThat(c.get("exemptionBasisKind").asString()).isEqualTo("USTAWA");
        assertThat(c.get("exemptionBasisText").asString()).isEqualTo(BASIS);
    }

    @Test
    void zwIntroducedByACorrectionNeedsTheSettingsBasisWhenTheOriginalHasNone() throws Exception {
        Order o = new Order();
        UUID l = o.line("V", "szt.", 5, 5, "10.0000", "50.00", "23");
        o.wz(l, 5, TODAY).publish();
        JsonNode fv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        assertThat(fv.get("exemptionBasisKind").isNull()).isTrue();
        String line = fv.get("lines").get(0).get("id").asString();
        String recode = """
                {"reason":"Stawka","lines":[{"invoiceLineId":"%s","vatCode":"ZW"}]}""".formatted(line);

        correct(fv.get("id").asString(), recode).andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("INVOICE_EXEMPTION_REASON_MISSING"));
        assertThat(sequence("FK")).isZero();

        putSettings("PRZELEW", "INNA", "inna podstawa").andExpect(status().isOk());
        JsonNode c = body(correct(fv.get("id").asString(), recode).andExpect(status().isCreated()));
        assertThat(c.get("exemptionBasisKind").asString()).isEqualTo("INNA");
        assertThat(c.get("exemptionBasisText").asString()).isEqualTo("inna podstawa");
    }

    @Test
    void mixedCorrectionOfAZeroedLineAndARealChangeHasOneRow() throws Exception {
        putSettings("PRZELEW", "USTAWA", BASIS).andExpect(status().isOk());
        Order o = zwOrder();
        JsonNode fv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));
        String zwLine = fv.get("lines").get(0).get("id").asString();
        String vatLine = fv.get("lines").get(1).get("id").asString();
        correct(fv.get("id").asString(), "{\"reason\":\"Zwrot\",\"lines\":[{\"invoiceLineId\":\"" + zwLine
                + "\",\"quantity\":\"0\"}]}").andExpect(status().isCreated());

        JsonNode c = body(correct(fv.get("id").asString(), """
                {"reason":"Mix","lines":[{"invoiceLineId":"%s","unitPriceNet":"7"},
                                         {"invoiceLineId":"%s","unitPriceNet":"90"}]}""".formatted(zwLine, vatLine))
                .andExpect(status().isCreated()));

        assertThat(c.get("lines")).hasSize(1);
        assertThat(c.get("lines").get(0).get("sku").asString()).isEqualTo("V");
        assertThat(sequence("FK")).isEqualTo(2);
    }

    @Test
    void cancellingAnInvoiceLeavesItsRateTotals() throws Exception {
        Order o = new Order();
        UUID l = o.line("V", "szt.", 2, 2, "10.0000", "20.00", "23");
        o.wz(l, 2, TODAY).publish();
        JsonNode fv = body(issue(o.id, "DIRECT").andExpect(status().isCreated()));

        cancel(fv.get("id").asString()).andExpect(status().isOk());

        assertThat(jdbc.queryForObject("SELECT count(*) FROM invoice_rate_totals WHERE invoice_id = ?::uuid",
                Integer.class, fv.get("id").asString())).isEqualTo(1);
    }

    @Test
    void zwOrderWithoutBasisAndWithoutSellerProfileIs503Not422() throws Exception {
        jdbc.update("DELETE FROM company_profiles WHERE company_id = ?", seller);
        Order o = zwOrder();

        issue(o.id, "DIRECT").andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("DEPENDENCY_UNAVAILABLE"));
        assertThat(sequence("FV")).isZero();
    }
}
