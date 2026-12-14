package com.marianciuc.nexifly.integration.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

/** Inventory answers 422 CATALOG_CATEGORY_UNKNOWN for a new product without a category. */
class HttpDomainGatewayOfferBodyTest {

    @Test
    void newProductGetsTheDefaultCategoryWhenTheFileHasNone() {
        Map<String, Object> body = HttpDomainGateway.offerBody(Map.of("externalSku", "B7-1", "offerName", "Folia",
                "gtin", "5901234567893", "netPrice", "19.90"));

        assertThat(body).containsEntry("category", HttpDomainGateway.DEFAULT_OFFER_CATEGORY).containsEntry("source", "IMPORT");
    }

    @Test
    void categoryColumnWins() {
        Map<String, Object> body = HttpDomainGateway.offerBody(Map.of("externalSku", "B7-1", "netPrice", "19.90",
                "category", "packaging-foils"));

        assertThat(body).containsEntry("category", "packaging-foils");
    }
}
