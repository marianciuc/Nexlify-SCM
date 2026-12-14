package com.marianciuc.nexifly.commons.idempotency;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.marianciuc.nexifly.commons.error.NotFoundException;
import com.marianciuc.nexifly.commons.test.TestJwts;
import com.marianciuc.nexifly.commons.testapp.ContainersSupport;
import com.marianciuc.nexifly.commons.testapp.TestApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** T-CMN-07: Idempotency-Key in the real filter chain (after Spring Security), in-memory store. */
@SpringBootTest(classes = TestApplication.class)
@AutoConfigureMockMvc
@Import(IdempotencyKeyFilterTest.Config.class)
class IdempotencyKeyFilterTest extends ContainersSupport {

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {

        @Bean
        IdempotencyStore inMemoryIdempotencyStore() {
            return new InMemoryIdempotencyStore();
        }

        @Bean
        IdemController idemController() {
            return new IdemController();
        }
    }

    @RestController
    @RequestMapping("/idem")
    static class IdemController {

        final AtomicInteger calls = new AtomicInteger();

        @PostMapping("/orders")
        ResponseEntity<Map<String, Object>> create(@RequestBody Map<String, Object> body) {
            int n = calls.incrementAndGet();
            String id = UUID.randomUUID().toString();
            return ResponseEntity.created(URI.create("/idem/orders/" + id))
                    .body(Map.of("id", id, "call", n, "echo", body));
        }

        @PostMapping("/fail")
        Map<String, Object> fail() {
            calls.incrementAndGet();
            throw new IllegalStateException("boom");
        }

        @PostMapping("/missing/{id}")
        Map<String, Object> missing(@PathVariable("id") String id) {
            calls.incrementAndGet();
            throw new NotFoundException("THING_NOT_FOUND", "Thing " + id + " not found");
        }

        @GetMapping("/orders")
        Map<String, Object> list() {
            return Map.of("call", calls.incrementAndGet());
        }
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    IdemController controller;
    @Autowired
    IdempotencyStore store;

    private static MockHttpServletRequestBuilder postAs(String url, String user, String key, String json) {
        MockHttpServletRequestBuilder builder = post(url).contentType(MediaType.APPLICATION_JSON).content(json)
                .header(IdempotencyKeyFilter.HEADER, key);
        return user == null ? builder : builder.header("Authorization", TestJwts.builder().userId(user).bearer());
    }

    @Test
    void repeatWithSameKeyReplaysStoredResponse() throws Exception {
        String user = UUID.randomUUID().toString();
        String key = UUID.randomUUID().toString();
        int before = controller.calls.get();

        String first = mvc.perform(postAs("/idem/orders", user, key, "{\"qty\":1}"))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(IdempotencyKeyFilter.REPLAYED_HEADER))
                .andReturn().getResponse().getContentAsString();
        String location = mvc.perform(postAs("/idem/orders", user, key, "{\"qty\":1}"))
                .andExpect(status().isCreated())
                .andExpect(header().string(IdempotencyKeyFilter.REPLAYED_HEADER, "true"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json(first))
                .andReturn().getResponse().getHeader("Location");

        assertThat(controller.calls.get() - before).isEqualTo(1);
        assertThat(location).startsWith("/idem/orders/");
        assertThat(first).contains("\"qty\":1");
    }

    @Test
    void sameKeyDifferentBodyIs422() throws Exception {
        String user = UUID.randomUUID().toString();
        String key = UUID.randomUUID().toString();
        mvc.perform(postAs("/idem/orders", user, key, "{\"qty\":1}")).andExpect(status().isCreated());
        mvc.perform(postAs("/idem/orders", user, key, "{\"qty\":2}"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));
    }

    @Test
    void differentUsersWithSameKeyAreIndependent() throws Exception {
        String key = UUID.randomUUID().toString();
        int before = controller.calls.get();
        mvc.perform(postAs("/idem/orders", UUID.randomUUID().toString(), key, "{\"qty\":1}"))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(IdempotencyKeyFilter.REPLAYED_HEADER));
        mvc.perform(postAs("/idem/orders", UUID.randomUUID().toString(), key, "{\"qty\":2}"))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(IdempotencyKeyFilter.REPLAYED_HEADER));
        assertThat(controller.calls.get() - before).isEqualTo(2);
    }

    @Test
    void getIsUntouched() throws Exception {
        String user = UUID.randomUUID().toString();
        String key = UUID.randomUUID().toString();
        int before = controller.calls.get();
        for (int i = 0; i < 2; i++) {
            mvc.perform(get("/idem/orders").header("Authorization", TestJwts.builder().userId(user).bearer())
                            .header(IdempotencyKeyFilter.HEADER, key))
                    .andExpect(status().isOk())
                    .andExpect(header().doesNotExist(IdempotencyKeyFilter.REPLAYED_HEADER));
        }
        assertThat(controller.calls.get() - before).isEqualTo(2);
    }

    @Test
    void serverErrorIsNotStoredAndCanBeRetried() throws Exception {
        String user = UUID.randomUUID().toString();
        String key = UUID.randomUUID().toString();
        int before = controller.calls.get();
        for (int i = 0; i < 2; i++) {
            mvc.perform(postAs("/idem/fail", user, key, "{}"))
                    .andExpect(status().isInternalServerError())
                    .andExpect(header().doesNotExist(IdempotencyKeyFilter.REPLAYED_HEADER));
        }
        assertThat(controller.calls.get() - before).isEqualTo(2);
    }

    @Test
    void clientErrorIsStoredAndReplayed() throws Exception {
        String user = UUID.randomUUID().toString();
        String key = UUID.randomUUID().toString();
        int before = controller.calls.get();
        mvc.perform(postAs("/idem/missing/42", user, key, "{}")).andExpect(status().isNotFound());
        mvc.perform(postAs("/idem/missing/42", user, key, "{}"))
                .andExpect(status().isNotFound())
                .andExpect(header().string(IdempotencyKeyFilter.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.code").value("THING_NOT_FOUND"));
        assertThat(controller.calls.get() - before).isEqualTo(1);
    }

    @Test
    void inFlightDuplicateIs409() throws Exception {
        String user = UUID.randomUUID().toString();
        String key = UUID.randomUUID().toString();
        String json = "{\"qty\":1}";
        store.reserve(new IdempotencyScope(user, "POST", "/idem/orders", key),
                IdempotencyScope.sha256Hex(json.getBytes()), Duration.ofMinutes(1));
        mvc.perform(postAs("/idem/orders", user, key, json))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_IN_PROGRESS"));
    }

    @Test
    void anonymousRequestsAreNotDeduplicated() throws Exception {
        String key = UUID.randomUUID().toString();
        int before = controller.calls.get();
        for (int i = 0; i < 2; i++) {
            mvc.perform(postAs("/idem/orders", null, key, "{\"qty\":1}"))
                    .andExpect(status().isCreated())
                    .andExpect(header().doesNotExist(IdempotencyKeyFilter.REPLAYED_HEADER));
        }
        assertThat(controller.calls.get() - before).isEqualTo(2);
    }
}
