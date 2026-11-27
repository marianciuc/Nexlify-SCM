package com.marianciuc.nexifly.commons.autoconfigure;

import java.util.HashMap;
import java.util.Map;

import com.marianciuc.nexifly.commons.error.DomainException;
import com.marianciuc.nexifly.commons.messaging.dlt.DeadLetterProperties;
import com.marianciuc.nexifly.commons.messaging.dlt.DeadLetterValueSerializer;
import com.marianciuc.nexifly.commons.observability.MessagingMetrics;
import io.micrometer.core.instrument.MeterRegistry;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.kafka.support.serializer.DeserializationException;
import org.springframework.util.ClassUtils;

/**
 * Default Kafka consumer error handling (vault note 29 §2.3): {@link DefaultErrorHandler} retrying 3 times with
 * 1 s → 2 s → 4 s back-off, then {@link DeadLetterPublishingRecoverer} to {@code <topic>.DLT} (with Spring Kafka's
 * exception/original-offset headers). Business/validation errors ({@link DomainException} incl. commons
 * {@code ValidationException}, {@link IllegalArgumentException}, {@code jakarta.validation.ValidationException}) and
 * deserialization failures go to the DLT without retries.
 *
 * <p>The recoverer uses its own producer (not the service's {@code KafkaTemplate}) with
 * {@link DeadLetterValueSerializer}, so String, JSON-object and raw-byte records are all publishable. The DLT
 * partition is left to the producer (partition -1 → by key), so the DLT may have fewer partitions than the source
 * topic; the topic must exist or broker auto-creation must be on. Boot's
 * {@code ConcurrentKafkaListenerContainerFactory} picks the {@link CommonErrorHandler} bean up automatically. A
 * service-defined {@code CommonErrorHandler} wins; disable with {@code nexlify.kafka.dlt.enabled=false}.
 */
@AutoConfiguration(afterName = "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration")
@ConditionalOnClass({KafkaTemplate.class, KafkaProperties.class, DefaultErrorHandler.class})
@ConditionalOnBean(KafkaProperties.class)
@ConditionalOnBooleanProperty(name = "nexlify.kafka.dlt.enabled", matchIfMissing = true)
@EnableConfigurationProperties(DeadLetterProperties.class)
public class NexlifyKafkaErrorHandlingAutoConfiguration {

    private static final Logger log = LoggerFactory.getLogger(NexlifyKafkaErrorHandlingAutoConfiguration.class);

    /**
     * Owns the dead-letter producer. Deliberately not a {@code ProducerFactory}/{@code KafkaTemplate} bean, which
     * would switch off Boot's own ones ({@code @ConditionalOnMissingBean}); closed with the context.
     */
    public static final class DeadLetterPublisher implements DisposableBean {

        private final DefaultKafkaProducerFactory<Object, Object> producerFactory;
        private final KafkaTemplate<Object, Object> template;

        DeadLetterPublisher(KafkaProperties kafkaProperties) {
            Map<String, Object> config = new HashMap<>(kafkaProperties.buildProducerProperties());
            config.remove(ProducerConfig.TRANSACTIONAL_ID_CONFIG);
            this.producerFactory = new DefaultKafkaProducerFactory<>(config,
                    new DeadLetterValueSerializer(), new DeadLetterValueSerializer());
            this.template = new KafkaTemplate<>(producerFactory);
        }

        public KafkaTemplate<Object, Object> template() {
            return template;
        }

        @Override
        public void destroy() {
            producerFactory.destroy();
        }
    }

    @Bean
    @ConditionalOnMissingBean(CommonErrorHandler.class)
    public DeadLetterPublisher nexlifyDeadLetterPublisher(KafkaProperties kafkaProperties) {
        return new DeadLetterPublisher(kafkaProperties);
    }

    @Bean
    @ConditionalOnMissingBean(CommonErrorHandler.class)
    public DefaultErrorHandler nexlifyKafkaErrorHandler(DeadLetterPublisher publisher, DeadLetterProperties props,
                                                        ObjectProvider<MeterRegistry> meterRegistry) {
        MessagingMetrics metrics = MessagingMetrics.of(meterRegistry.getIfAvailable());
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(publisher.template(),
                (record, ex) -> {
                    metrics.deadLettered(record.topic());
                    log.error("Kafka record {}-{}@{} failed, publishing to {}{}", record.topic(), record.partition(),
                            record.offset(), record.topic(), props.suffix(), ex);
                    return new TopicPartition(record.topic() + props.suffix(), -1);
                });

        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(props.maxRetries());
        backOff.setInitialInterval(props.initialInterval());
        backOff.setMultiplier(props.multiplier());
        backOff.setMaxInterval((long) (props.initialInterval()
                * Math.pow(props.multiplier(), Math.max(0, props.maxRetries() - 1))));

        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(DeserializationException.class, DomainException.class,
                IllegalArgumentException.class);
        notRetryableIfPresent(handler, "jakarta.validation.ValidationException");
        return handler;
    }

    @SuppressWarnings("unchecked")
    private static void notRetryableIfPresent(DefaultErrorHandler handler, String className) {
        ClassLoader loader = NexlifyKafkaErrorHandlingAutoConfiguration.class.getClassLoader();
        if (ClassUtils.isPresent(className, loader)) {
            handler.addNotRetryableExceptions(
                    (Class<? extends Exception>) ClassUtils.resolveClassName(className, loader));
        }
    }
}
