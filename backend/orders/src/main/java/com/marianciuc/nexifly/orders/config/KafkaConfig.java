package com.marianciuc.nexifly.orders.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;

import com.marianciuc.nexifly.orders.messaging.Topics;

/**
 * Topics orders owns (order-events + the three command topics, note 06 §2) plus the reply topics it listens to,
 * each with a {@code .DLT}. Listener retries/DLT come from platform-commons (NexlifyKafkaErrorHandlingAutoConfiguration).
 */
@Configuration
public class KafkaConfig {

    @Bean
    public KafkaAdmin.NewTopics ordersTopics() {
        return new KafkaAdmin.NewTopics(
                topic(Topics.ORDER_EVENTS), dlt(Topics.ORDER_EVENTS),
                topic(Topics.INVENTORY_COMMANDS), dlt(Topics.INVENTORY_COMMANDS),
                topic(Topics.BILLING_COMMANDS), dlt(Topics.BILLING_COMMANDS),
                topic(Topics.LOGISTICS_COMMANDS), dlt(Topics.LOGISTICS_COMMANDS),
                topic(Topics.INVENTORY_EVENTS), topic(Topics.BILLING_EVENTS), topic(Topics.LOGISTICS_EVENTS),
                topic(Topics.ANALYTICS_EVENTS), topic(Topics.USER_EVENTS), topic(Topics.RFQ_EVENTS),
                dlt(Topics.INVENTORY_EVENTS), dlt(Topics.BILLING_EVENTS), dlt(Topics.LOGISTICS_EVENTS),
                dlt(Topics.ANALYTICS_EVENTS), dlt(Topics.USER_EVENTS), dlt(Topics.RFQ_EVENTS));
    }

    private static NewTopic topic(String name) {
        return TopicBuilder.name(name).partitions(3).replicas(1).build();
    }

    private static NewTopic dlt(String name) {
        return TopicBuilder.name(name + ".DLT").partitions(1).replicas(1).build();
    }
}
