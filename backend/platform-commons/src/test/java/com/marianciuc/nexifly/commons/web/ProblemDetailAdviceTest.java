package com.marianciuc.nexifly.commons.web;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.marianciuc.nexifly.commons.testapp.ContainersSupport;
import com.marianciuc.nexifly.commons.testapp.TestApplication;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(classes = TestApplication.class)
@AutoConfigureMockMvc
class ProblemDetailAdviceTest extends ContainersSupport {

    @Autowired
    MockMvc mvc;

    @Test
    void domainExceptionBecomesProblemDetailWithCodeAndCorrelationId() throws Exception {
        String correlationId = UUID.randomUUID().toString();
        mvc.perform(get("/test/missing").header("X-Correlation-Id", correlationId))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(header().string("X-Correlation-Id", correlationId))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.code").value("ORDER_NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("Order not found"))
                .andExpect(jsonPath("$.correlationId").value(correlationId));
    }

    @Test
    void beanValidationGivesValidationFailedWithFieldErrors() throws Exception {
        mvc.perform(post("/test/create").contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"\",\"qty\":0}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors", hasSize(2)))
                .andExpect(jsonPath("$.errors[?(@.field == 'name')].code").value("NotBlank"))
                .andExpect(jsonPath("$.errors[?(@.field == 'qty')].message").exists())
                .andExpect(jsonPath("$.correlationId").exists());
    }

    @Test
    void malformedBodyIsProblemDetailToo() throws Exception {
        mvc.perform(post("/test/create").contentType(MediaType.APPLICATION_JSON).content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.correlationId").exists());
    }

    @Test
    void optimisticLockConflictIs409ConcurrentUpdateNot500() throws Exception {
        String correlationId = UUID.randomUUID().toString();
        mvc.perform(get("/test/stale").header("X-Correlation-Id", correlationId))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("CONCURRENT_UPDATE"))
                .andExpect(jsonPath("$.detail", not(containsString("another transaction"))))
                .andExpect(jsonPath("$.correlationId").value(correlationId));
    }

    @Test
    void badRequestExceptionIs400ValidationFailed() throws Exception {
        mvc.perform(get("/test/bad-date"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.detail").value("from must be YYYY-MM-DD"));
    }

    @Test
    void unexpectedExceptionIs500WithoutLeakingMessage() throws Exception {
        mvc.perform(get("/test/boom"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail", not(containsString("secret"))));
    }

    @Test
    void invalidIncomingCorrelationIdIsReplaced() throws Exception {
        mvc.perform(get("/test/missing").header("X-Correlation-Id", "<script>"))
                .andExpect(header().string("X-Correlation-Id", not(containsString("script"))));
    }

    @Test
    void domainExceptionPropertiesAreRenderedAsTopLevelFields() throws Exception {
        mvc.perform(get("/test/with-property"))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.code").value("PLAN_LIMIT_EXCEEDED"))
                .andExpect(jsonPath("$.limit").value("USERS"));
    }
}
