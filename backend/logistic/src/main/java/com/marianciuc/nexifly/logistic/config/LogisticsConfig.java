package com.marianciuc.nexifly.logistic.config;

import java.util.concurrent.Executor;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
@EnableScheduling
@EnableConfigurationProperties(LogisticsProperties.class)
public class LogisticsConfig {

    public static final String EVENTS_TOPIC = "logistics-events";
    public static final String COMMANDS_TOPIC = "logistics-commands";

    /** Planning runs are solved off the request thread (run states QUEUED → MATRIX → SOLVING are polled). */
    @Bean(name = "planningExecutor")
    public Executor planningExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(2);
        executor.setQueueCapacity(20);
        executor.setThreadNamePrefix("planning-");
        executor.initialize();
        return executor;
    }

    /** Partner runs: {@code solver-permits} threads, so that many solves at a time; the rest wait QUEUED in the queue. */
    @Bean(name = "partnerPlanningExecutor")
    public Executor partnerPlanningExecutor(LogisticsProperties props) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(props.partner().solverPermits());
        executor.setMaxPoolSize(props.partner().solverPermits());
        executor.setQueueCapacity(20);
        executor.setThreadNamePrefix("partner-planning-");
        executor.initialize();
        return executor;
    }

    @Bean
    public NewTopic logisticsEventsTopic() {
        return TopicBuilder.name(EVENTS_TOPIC).partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic logisticsCommandsTopic() {
        return TopicBuilder.name(COMMANDS_TOPIC).partitions(3).replicas(1).build();
    }
}
