package com.marianciuc.nexifly.orders.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.orders.support.FakeOfferCatalog;
import com.marianciuc.nexifly.orders.support.IntegrationTest;

/**
 * WS-6 I3: the seller-carried orders a company has accepted and not yet delivered, for the TRANSPORT switch-off guard
 * in users. They exist before logistic has any shipment for them (CreateShipments is sent only after payment).
 */
@AutoConfigureMockMvc
class SellerDeliveryUsageIT extends IntegrationTest {

    static final String PATH = "/api/v1/internal/orders/companies/{companyId}/seller-deliveries";

    @Autowired
    MockMvc mvc;

    final UUID seller = UUID.randomUUID();

    /** An order of {@code seller} in the given status and delivery mode (created by the import, then moved). */
    UUID order(String status, String deliveryMode) throws Exception {
        String body = """
                {"sellerCompanyId":"%s","externalRef":"ERP-%s","deliveryLocationId":"loc-main",
                 "lines":[{"offerId":"%s","quantity":1}]}
                """.formatted(FakeOfferCatalog.AGRO, UUID.randomUUID(), FakeOfferCatalog.NPK);
        String res = mvc.perform(post("/api/v1/orders/imports").header("Authorization", TestJwts.system())
                        .header("X-Acting-Company-Id", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(json.readTree(res).path("id").asString());
        jdbc.update("UPDATE orders.orders SET seller_company_id = ?, status = ?, delivery_mode = ? WHERE id = ?", seller,
                status, deliveryMode, id);
        return id;
    }

    long open() throws Exception {
        String res = mvc.perform(get(PATH, seller).header("Authorization", TestJwts.system()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(res).path("openSellerDeliveries").asLong();
    }

    @Test
    void countsAcceptedSellerCarriedOrdersUntilTheyAreDelivered() throws Exception {
        assertThat(open()).isZero();
        order("AWAITING_PAYMENT", "SELLER");
        order("PAID", "SELLER");
        order("IN_PROCESSING", "SELLER");
        order("SHIPPED", "SELLER");
        assertThat(open()).isEqualTo(4);
        // delivered, closed, cancelled or carried by the platform: nothing left for the seller's fleet
        order("DELIVERED", "SELLER");
        order("COMPLETED", "SELLER");
        order("CANCELLED", "SELLER");
        order("PAID", "PLATFORM");
        assertThat(open()).isEqualTo(4);
    }

    @Test
    void userTokensAreRefused() throws Exception {
        mvc.perform(get(PATH, seller).header("Authorization",
                        TestJwts.bearer(UUID.randomUUID().toString(), seller.toString(), "COMPANY_ADMIN", "SELL")))
                .andExpect(status().isForbidden());
    }
}
