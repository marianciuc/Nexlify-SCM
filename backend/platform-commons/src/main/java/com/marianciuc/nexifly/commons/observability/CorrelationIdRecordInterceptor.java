package com.marianciuc.nexifly.commons.observability;

import java.nio.charset.StandardCharsets;

import com.marianciuc.nexifly.commons.context.CorrelationId;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.MDC;
import org.springframework.kafka.listener.RecordInterceptor;

/**
 * Puts the {@code correlationId} Kafka header (set by the outbox relay from the envelope) into the MDC while a
 * {@code @KafkaListener} handles the record, so consumer logs carry the same id as the HTTP request that caused the
 * event (ADR-021). Boot's listener container factory picks a single {@link RecordInterceptor} bean up.
 */
public class CorrelationIdRecordInterceptor implements RecordInterceptor<Object, Object> {

    @Override
    public ConsumerRecord<Object, Object> intercept(ConsumerRecord<Object, Object> record,
                                                    Consumer<Object, Object> consumer) {
        Header header = record.headers().lastHeader("correlationId");
        if (header != null && header.value() != null) {
            MDC.put(CorrelationId.MDC_KEY, new String(header.value(), StandardCharsets.UTF_8));
        }
        return record;
    }

    @Override
    public void afterRecord(ConsumerRecord<Object, Object> record, Consumer<Object, Object> consumer) {
        MDC.remove(CorrelationId.MDC_KEY);
    }
}
