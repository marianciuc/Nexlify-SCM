package com.marianciuc.nexifly.inventory.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.marianciuc.nexifly.commons.context.CurrentUser;
import com.marianciuc.nexifly.inventory.common.JsonText;

import tools.jackson.databind.JsonNode;

/** WS-2 ruling 3: a warehouse operator without any trade role gets no trade price anywhere in a response. */
class TradePriceFieldsAdviceTest {

    private static final String BODY = "{\"netPrice\":\"10.0000\",\"lines\":[{\"lineNet\":\"20.00\",\"quantity\":2}]}";

    private final TradePriceFieldsAdvice advice = new TradePriceFieldsAdvice(JsonText.mapper());

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static void callerWith(String... roles) {
        TestingAuthenticationToken auth = new TestingAuthenticationToken(
                new CurrentUser(UUID.randomUUID(), UUID.randomUUID(), Set.of(roles), Set.of()), null);
        auth.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(auth);
    }

    private Object write(Object body) {
        return advice.beforeBodyWrite(body, null, MediaType.APPLICATION_JSON, null, null, null);
    }

    @Test
    void operatorOnlyLosesTradeKeys() throws Exception {
        callerWith("WAREHOUSE_OPERATOR");
        JsonNode body = JsonText.mapper().readTree(BODY);
        JsonNode out = (JsonNode) write(body);
        assertThat(body.has("netPrice")).as("input is not mutated").isTrue();
        assertThat(out).isEqualTo(JsonText.mapper().readTree("{\"lines\":[{\"quantity\":2}]}"));
    }

    @Test
    void operatorWhoIsAlsoSupervisorKeepsKeys() throws Exception {
        callerWith("WAREHOUSE_OPERATOR", "WAREHOUSE_SUPERVISOR");
        JsonNode body = JsonText.mapper().readTree(BODY);
        assertThat(write(body)).isSameAs(body);
        assertThat(body.has("netPrice")).isTrue();
    }

    @Test
    void salesManagerAndPurchaserKeepKeys() throws Exception {
        for (String role : new String[] {"SALES_MANAGER", "PURCHASER", "COMPANY_ADMIN", "COMPANY_FINANCE"}) {
            callerWith(role);
            JsonNode body = JsonText.mapper().readTree(BODY);
            assertThat(write(body)).as(role).isSameAs(body);
        }
    }

    @Test
    void problemDetailAndNumbersAreUntouched() {
        callerWith("WAREHOUSE_OPERATOR");
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.CONFLICT);
        problem.setProperty("netPrice", "1");
        assertThat(write(problem)).isSameAs(problem);
        assertThat(write(42)).isEqualTo(42);
        assertThat(write("text")).isEqualTo("text");
    }

    @Test
    void noSecurityContextLeavesBodyUntouched() throws Exception {
        JsonNode body = JsonText.mapper().readTree(BODY);
        assertThat(write(body)).isSameAs(body);
    }

    @Test
    void marketplaceControllersAreExcludedAndOthersAreNot() throws Exception {
        MethodParameter marketplace = new MethodParameter(
                com.marianciuc.nexifly.inventory.catalog.SellerOfferController.class.getMethods()[0], -1);
        for (java.lang.reflect.Method m : com.marianciuc.nexifly.inventory.catalog.SellerOfferController.class
                .getDeclaredMethods()) {
            assertThat(advice.supports(new MethodParameter(m, -1), null)).as(m.getName()).isFalse();
        }
        assertThat(advice.supports(marketplace, null)).isFalse();
        for (java.lang.reflect.Method m : com.marianciuc.nexifly.inventory.product.ProductController.class
                .getDeclaredMethods()) {
            assertThat(advice.supports(new MethodParameter(m, -1), null)).as(m.getName()).isTrue();
        }
    }
}
