package com.marianciuc.nexifly.inventory;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;

class ContextIT extends IntegrationTestBase {

    @Test
    void contextLoadsAndRejectsAnonymous() throws Exception {
        mvc.perform(get("/api/v1/seller/offers")).andExpect(status().is4xxClientError());
    }
}
