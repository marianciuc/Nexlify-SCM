package com.marianciuc.nexifly.commons.autoconfigure;

import java.time.Clock;

import javax.sql.DataSource;

import com.marianciuc.nexifly.commons.observability.CorrelationIdRecordInterceptor;
import com.marianciuc.nexifly.commons.observability.MessagingMetrics;
import com.marianciuc.nexifly.commons.observability.MetricConventions;
import com.marianciuc.nexifly.commons.observability.OutboxGauges;
import com.marianciuc.nexifly.commons.observability.SagaMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.listener.RecordInterceptor;

/**
 * Observability conventions shared by all services (ADR-021, note 20 §2–§3, BL-43): common tags
 * {@code service}/{@code pod}, the cardinality rule (no tenant/user/order ids in tags, capped {@code uri}),
 * the HTTP server histogram, outbox backlog gauges, DLT counters (pre-registered per consumed topic), the saga metrics
 * bean and the {@code correlationId} MDC for Kafka listeners. {@code /actuator/prometheus} exposure:
 * {@code NexlifyObservabilityEnvironmentPostProcessor}. Switch: {@code nexlify.observability.enabled}.
 */
@AutoConfiguration(after = NexlifyTimeAutoConfiguration.class, afterName = {
        "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
        "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration"})
@ConditionalOnClass(MeterRegistry.class)
@ConditionalOnBooleanProperty(name = "nexlify.observability.enabled", matchIfMissing = true)
public class NexlifyObservabilityAutoConfiguration {

    @Bean
    public MeterFilter nexlifyCommonTags(@Value("${spring.application.name:unknown}") String service,
                                         @Value("${POD_NAME:local}") String pod) {
        return MetricConventions.commonTags(service, pod);
    }

    @Bean
    public MeterFilter nexlifyDropHighCardinalityTags() {
        return MetricConventions.dropHighCardinalityTags();
    }

    @Bean
    public MeterFilter nexlifyCapUriTag() {
        return MetricConventions.capUriTag();
    }

    @Bean
    public MeterFilter nexlifyHttpServerHistogram() {
        return MetricConventions.httpServerHistogram();
    }

    @Bean
    @ConditionalOnMissingBean
    public SagaMetrics nexlifySagaMetrics(ObjectProvider<MeterRegistry> registry) {
        return new SagaMetrics(registry.getIfAvailable(SimpleMeterRegistry::new));
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(JdbcTemplate.class)
    @ConditionalOnBean(DataSource.class)
    @ConditionalOnBooleanProperty(name = "nexlify.messaging.enabled", matchIfMissing = true)
    static class OutboxGaugesConfiguration {

        @Bean
        @ConditionalOnMissingBean
        public OutboxGauges nexlifyOutboxGauges(DataSource dataSource, Clock clock) {
            return new OutboxGauges(new JdbcTemplate(dataSource), clock);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({RecordInterceptor.class, KafkaListenerEndpointRegistry.class})
    static class KafkaConfiguration {

        @Bean
        @ConditionalOnMissingBean(RecordInterceptor.class)
        public CorrelationIdRecordInterceptor nexlifyCorrelationIdRecordInterceptor() {
            return new CorrelationIdRecordInterceptor();
        }

        /** {@code dlt_messages_total{topic}} = 0 for every consumed topic, so alert A5 fires on the first one. */
        @Bean
        public ApplicationListener<ApplicationReadyEvent> nexlifyDltCounterRegistration(
                ObjectProvider<KafkaListenerEndpointRegistry> endpoints, ObjectProvider<MeterRegistry> registry) {
            return event -> {
                KafkaListenerEndpointRegistry endpointRegistry = endpoints.getIfAvailable();
                MessagingMetrics metrics = MessagingMetrics.of(registry.getIfAvailable());
                if (endpointRegistry == null) {
                    return;
                }
                for (MessageListenerContainer container : endpointRegistry.getAllListenerContainers()) {
                    String[] topics = container.getContainerProperties().getTopics();
                    if (topics != null) {
                        for (String topic : topics) {
                            metrics.registerDltTopic(topic);
                        }
                    }
                }
            };
        }
    }
}
