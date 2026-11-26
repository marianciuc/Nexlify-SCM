package com.marianciuc.nexifly.commons.messaging.dlt;

import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;

import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.serialization.Serializer;
import org.apache.kafka.common.utils.Bytes;
import tools.jackson.databind.json.JsonMapper;

/**
 * Serializer for the dead-letter producer: the failed record's key/value may be anything the consumer deserialized
 * it into. {@code byte[]}/{@link Bytes}/{@link ByteBuffer} go out unchanged (this is also what
 * {@code DeadLetterPublishingRecoverer} hands over when deserialization failed: the original bytes),
 * {@link String} as UTF-8, {@code null} as {@code null}, anything else as JSON.
 */
public class DeadLetterValueSerializer implements Serializer<Object> {

    private final JsonMapper mapper;

    public DeadLetterValueSerializer() {
        this(JsonMapper.builder().findAndAddModules().build());
    }

    public DeadLetterValueSerializer(JsonMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public byte[] serialize(String topic, Object data) {
        return switch (data) {
            case null -> null;
            case byte[] bytes -> bytes;
            case Bytes bytes -> bytes.get();
            case ByteBuffer buffer -> {
                ByteBuffer copy = buffer.duplicate();
                byte[] out = new byte[copy.remaining()];
                copy.get(out);
                yield out;
            }
            case String s -> s.getBytes(StandardCharsets.UTF_8);
            default -> {
                try {
                    yield mapper.writeValueAsBytes(data);
                } catch (RuntimeException e) {
                    throw new SerializationException("Cannot serialize " + data.getClass().getName() + " for DLT", e);
                }
            }
        };
    }
}
