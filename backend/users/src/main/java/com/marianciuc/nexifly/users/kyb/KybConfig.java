package com.marianciuc.nexifly.users.kyb;

import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Executor for registry-check requests to integration (off the request thread, after commit). Tests switch to
 * inline dispatch ({@code nexlify.users.kyb.dispatch-async=false}) to stay deterministic.
 */
@Configuration
class KybConfig {

    @Bean
    Executor kybDispatchExecutor(@Value("${nexlify.users.kyb.dispatch-async:true}") boolean async) {
        return async ? Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("kyb-dispatch-", 0).factory())
                : Runnable::run;
    }
}
