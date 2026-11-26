package com.marianciuc.nexifly.billing.config;

import com.marianciuc.nexifly.billing.messaging.BillingTopics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Topics billing writes to (note 06 §2). Consumer retries (1 s → 2 s → 4 s) and {@code <topic>.DLT} come from
 * platform-commons ({@code NexlifyKafkaErrorHandlingAutoConfiguration}).
 */
@Configuration
public class KafkaConfig {

    @Bean
    public NewTopic billingEventsTopic() {
        return TopicBuilder.name(BillingTopics.BILLING_EVENTS).partitions(3).replicas(1).build();
    }

    /** Owned by orders; declared too so billing's consumer can start on a fresh dev broker (idempotent create). */
    @Bean
    public NewTopic billingCommandsTopic() {
        return TopicBuilder.name(BillingTopics.BILLING_COMMANDS).partitions(3).replicas(1).build();
    }

    @Bean
    public NewTopic billingCommandsDlt() {
        return TopicBuilder.name(BillingTopics.BILLING_COMMANDS + ".DLT").partitions(1).replicas(1).build();
    }
}
