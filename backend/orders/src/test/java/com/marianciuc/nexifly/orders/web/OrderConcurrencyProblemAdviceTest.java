package com.marianciuc.nexifly.orders.web;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.marianciuc.nexifly.commons.web.FallbackProblemAdvice;
import com.marianciuc.nexifly.commons.web.OptimisticLockProblemAdvice;
import com.marianciuc.nexifly.commons.web.ProblemDetailAdvice;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/** Note 08 I5: a lost {@code @Version} race on an order is 409 ORDER_CONCURRENT_UPDATE, not 500 / generic code. */
class OrderConcurrencyProblemAdviceTest {

    @RestController
    static class RacingController {
        @PostMapping("/orders/o-1/cancel")
        void cancel() {
            throw new ObjectOptimisticLockingFailureException("com.marianciuc.nexifly.orders.domain.Order", "o-1");
        }
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new RacingController())
            .setControllerAdvice(new FallbackProblemAdvice(), new OptimisticLockProblemAdvice(), new ProblemDetailAdvice(),
                    new OrderConcurrencyProblemAdvice())
            .build();

    @Test
    void optimisticLockFailureIs409OrderConcurrentUpdate() throws Exception {
        mvc.perform(post("/orders/o-1/cancel"))
                .andExpect(status().isConflict())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("ORDER_CONCURRENT_UPDATE"))
                .andExpect(jsonPath("$.status").value(409));
    }
}
