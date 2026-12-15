package com.marianciuc.nexifly.commons.autoconfigure;

import java.time.Clock;
import java.util.HashMap;
import java.util.Map;

import javax.sql.DataSource;

import com.marianciuc.nexifly.commons.messaging.IdempotentConsumer;
import com.marianciuc.nexifly.commons.messaging.OutboxProperties;
import com.marianciuc.nexifly.commons.messaging.OutboxRelay;
import com.marianciuc.nexifly.commons.messaging.OutboxWriter;
import com.marianciuc.nexifly.commons.observability.MessagingMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * Outbox writer, idempotent consumer and the outbox relay (ShedLock: NexlifySchedulingAutoConfiguration). Needs the
 * commons tables: add
 * {@code classpath:db/commons} to {@code spring.flyway.locations}.
 */
@AutoConfiguration(afterName = {
        "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
        "org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration",
        "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration",
        "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
        "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration",
        "org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration"})
@ConditionalOnClass({JdbcTemplate.class, PlatformTransactionManager.class})
@ConditionalOnBean(DataSource.class)
@ConditionalOnBooleanProperty(name = "nexlify.messaging.enabled", matchIfMissing = true)
@EnableConfigurationProperties(OutboxProperties.class)
public class NexlifyMessagingAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public OutboxWriter outboxWriter(DataSource dataSource, ObjectProvider<JsonMapper> jsonMapper, Clock clock,
                                     @Value("${spring.application.name:unknown}") String producer) {
        ObjectMapper mapper = jsonMapper.getIfAvailable(() -> JsonMapper.builder().findAndAddModules().build());
        return new OutboxWriter(new JdbcTemplate(dataSource), mapper, clock, producer);
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnBean(PlatformTransactionManager.class)
    public IdempotentConsumer idempotentConsumer(DataSource dataSource, PlatformTransactionManager txManager,
                                                 ObjectProvider<MeterRegistry> meterRegistry) {
        return new IdempotentConsumer(new JdbcTemplate(dataSource), new TransactionTemplate(txManager),
                MessagingMetrics.of(meterRegistry.getIfAvailable()));
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass({KafkaTemplate.class, KafkaProperties.class})
    @ConditionalOnBean({KafkaProperties.class, PlatformTransactionManager.class})
    @ConditionalOnBooleanProperty(name = "nexlify.outbox.relay.enabled", matchIfMissing = true)
    @EnableScheduling
    static class RelayConfiguration {
        // ShedLock (lock provider + @EnableSchedulerLock) comes from NexlifySchedulingAutoConfiguration.

        /**
         * Own String/String producer (not a bean, so Boot's {@code KafkaTemplate} is untouched): services may
         * configure a JSON value serializer, which would double-encode the envelope.
         */
        @Bean
        @ConditionalOnMissingBean
        public OutboxRelay outboxRelay(DataSource dataSource, PlatformTransactionManager txManager,
                                       KafkaProperties kafkaProperties, OutboxProperties props,
                                       ObjectProvider<MeterRegistry> meterRegistry) {
            Map<String, Object> config = new HashMap<>(kafkaProperties.buildProducerProperties());
            config.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
            config.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
            config.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
            config.put(ProducerConfig.ACKS_CONFIG, "all");
            config.put(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, 5);
            config.remove(ProducerConfig.TRANSACTIONAL_ID_CONFIG);
            // The relay sends one event at a time and waits for it. With the client defaults a send blocks for 60 s
            // without metadata (longer than the relay's lock) and stays buffered for 120 s after the relay gave up.
            int sendTimeoutMs = Math.toIntExact(props.sendTimeout().toMillis());
            config.put(ProducerConfig.LINGER_MS_CONFIG, 0);
            config.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, sendTimeoutMs);
            config.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, sendTimeoutMs);
            config.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, sendTimeoutMs);
            KafkaTemplate<String, String> template = new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(config));
            return new OutboxRelay(new JdbcTemplate(dataSource), new TransactionTemplate(txManager), template, props,
                    MessagingMetrics.of(meterRegistry.getIfAvailable()));
        }
    }
}
