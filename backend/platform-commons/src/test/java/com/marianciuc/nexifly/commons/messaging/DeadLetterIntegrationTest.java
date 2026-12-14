package com.marianciuc.nexifly.commons.messaging;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.marianciuc.nexifly.commons.testapp.ContainersSupport;
import com.marianciuc.nexifly.commons.testapp.TestApplication;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.AbstractMessageListenerContainer;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.support.KafkaHeaders;

/** T-CMN-04: failure → 3 retries → <topic>.DLT with exception headers; fatal → DLT at once (Kafka 3.7). */
@SpringBootTest(classes = TestApplication.class, properties = {
        "nexlify.kafka.dlt.initial-interval=50",
        "nexlify.kafka.dlt.multiplier=2",
        "nexlify.kafka.dlt.max-retries=3",
        "spring.kafka.consumer.auto-offset-reset=earliest"})
@Import(DeadLetterIntegrationTest.Listeners.class)
class DeadLetterIntegrationTest extends ContainersSupport {

    static final String STRING_TOPIC = "dlt-it-string";
    static final String FATAL_TOPIC = "dlt-it-fatal";
    static final String JSON_TOPIC = "dlt-it-json";

    public record Payload(String orderId, int qty) {
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Listeners {

        final AtomicInteger stringAttempts = new AtomicInteger();
        final AtomicInteger fatalAttempts = new AtomicInteger();
        final AtomicInteger jsonAttempts = new AtomicInteger();

        // Source topics have 3 partitions, DLTs only 1: the recoverer must not pin the source partition.
        @Bean
        NewTopic stringTopic() {
            return new NewTopic(STRING_TOPIC, 3, (short) 1);
        }

        @Bean
        NewTopic stringDlt() {
            return new NewTopic(STRING_TOPIC + ".DLT", 1, (short) 1);
        }

        @Bean
        NewTopic fatalTopic() {
            return new NewTopic(FATAL_TOPIC, 1, (short) 1);
        }

        @Bean
        NewTopic fatalDlt() {
            return new NewTopic(FATAL_TOPIC + ".DLT", 1, (short) 1);
        }

        @Bean
        NewTopic jsonTopic() {
            return new NewTopic(JSON_TOPIC, 1, (short) 1);
        }

        @Bean
        NewTopic jsonDlt() {
            return new NewTopic(JSON_TOPIC + ".DLT", 1, (short) 1);
        }

        @KafkaListener(id = "dlt-it-string", topics = STRING_TOPIC)
        void onString(String value) {
            stringAttempts.incrementAndGet();
            throw new IllegalStateException("transient failure for " + value);
        }

        @KafkaListener(id = "dlt-it-fatal", topics = FATAL_TOPIC)
        void onFatal(String value) {
            fatalAttempts.incrementAndGet();
            throw new IllegalArgumentException("bad input " + value);
        }

        @KafkaListener(id = "dlt-it-json", topics = JSON_TOPIC, properties = {
                "value.deserializer=org.springframework.kafka.support.serializer.ErrorHandlingDeserializer",
                "spring.deserializer.value.delegate.class=org.springframework.kafka.support.serializer.JacksonJsonDeserializer",
                "spring.json.value.default.type=com.marianciuc.nexifly.commons.messaging.DeadLetterIntegrationTest$Payload",
                "spring.json.use.type.headers=false",
                "spring.json.trusted.packages=*"})
        void onJson(Payload payload) {
            jsonAttempts.incrementAndGet();
            throw new IllegalStateException("cannot handle " + payload.orderId());
        }
    }

    @Autowired
    KafkaTemplate<String, String> template;
    @Autowired
    Listeners listeners;
    @Autowired
    KafkaListenerEndpointRegistry registry;
    @Autowired
    CommonErrorHandler errorHandler;

    @Test
    void bootListenerContainersUseTheCommonsErrorHandler() {
        AbstractMessageListenerContainer<?, ?> container =
                (AbstractMessageListenerContainer<?, ?>) registry.getListenerContainer("dlt-it-string");
        assertThat(container.getCommonErrorHandler()).isSameAs(errorHandler);
    }

    @Test
    void retryableFailureLandsOnDltAfterThreeRetries() throws Exception {
        String key = UUID.randomUUID().toString();
        template.send(STRING_TOPIC, key, "hello-" + key).get();

        ConsumerRecord<String, String> dead = awaitOne(STRING_TOPIC + ".DLT", key);
        assertThat(dead.value()).isEqualTo("hello-" + key);
        assertThat(header(dead, KafkaHeaders.DLT_EXCEPTION_FQCN)).isNotBlank();
        assertThat(header(dead, KafkaHeaders.DLT_EXCEPTION_MESSAGE)).contains("transient failure");
        assertThat(header(dead, KafkaHeaders.DLT_ORIGINAL_TOPIC)).isEqualTo(STRING_TOPIC);
        assertThat(listeners.stringAttempts.get()).isEqualTo(4);
    }

    @Test
    void nonRetryableFailureGoesToDltImmediately() throws Exception {
        String key = UUID.randomUUID().toString();
        template.send(FATAL_TOPIC, key, "x-" + key).get();

        ConsumerRecord<String, String> dead = awaitOne(FATAL_TOPIC + ".DLT", key);
        assertThat(dead.value()).isEqualTo("x-" + key);
        assertThat(listeners.fatalAttempts.get()).isEqualTo(1);
    }

    @Test
    void jsonDeserializedValueIsRepublishedAsJsonAndPoisonPillAsOriginalBytes() throws Exception {
        String key = UUID.randomUUID().toString();
        template.send(JSON_TOPIC, key, "{\"orderId\":\"" + key + "\",\"qty\":3}").get();
        ConsumerRecord<String, String> dead = awaitOne(JSON_TOPIC + ".DLT", key);
        assertThat(dead.value()).contains("\"orderId\":\"" + key + "\"").contains("\"qty\":3");
        assertThat(listeners.jsonAttempts.get()).isEqualTo(4);

        String poisonKey = UUID.randomUUID().toString();
        template.send(JSON_TOPIC, poisonKey, "{not json").get();
        ConsumerRecord<String, String> poison = awaitOne(JSON_TOPIC + ".DLT", poisonKey);
        assertThat(poison.value()).isEqualTo("{not json");
        assertThat(header(poison, KafkaHeaders.DLT_EXCEPTION_FQCN)).contains("DeserializationException");
        assertThat(listeners.jsonAttempts.get()).as("listener never sees the poison pill").isEqualTo(4);
    }

    private static String header(ConsumerRecord<?, ?> record, String name) {
        var header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    private static ConsumerRecord<String, String> awaitOne(String topic, String key) {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "dlt-reader-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<ConsumerRecord<String, String>> matches = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(props)) {
            consumer.subscribe(List.of(topic));
            long deadline = System.currentTimeMillis() + 30_000;
            while (matches.isEmpty() && System.currentTimeMillis() < deadline) {
                consumer.poll(Duration.ofMillis(500)).forEach(r -> {
                    if (key.equals(r.key())) {
                        matches.add(r);
                    }
                });
            }
        }
        assertThat(matches).as("record %s on %s", key, topic).hasSize(1);
        return matches.getFirst();
    }
}
