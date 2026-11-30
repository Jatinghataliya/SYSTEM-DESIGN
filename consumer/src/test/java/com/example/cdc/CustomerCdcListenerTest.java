package com.example.cdc;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.kafka.support.Acknowledgment;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CustomerCdcListenerTest {

    private StringRedisTemplate redisTemplate;
    private ValueOperations<String, String> values;
    private Acknowledgment acknowledgment;
    private CustomerCdcListener listener;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        redisTemplate = mock(StringRedisTemplate.class);
        values = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(values);
        acknowledgment = mock(Acknowledgment.class);
        listener = new CustomerCdcListener(new ObjectMapper(), redisTemplate);
    }

    @Test
    void upsertWritesCustomerAndAcknowledges() throws Exception {
        var record = record("""
                {"op":"u","before":{"id":7},"after":{"id":7,"name":"Ada"}}
                """);

        listener.onMessage(record, acknowledgment);

        verify(values).set("customer:7", "{\"id\":7,\"name\":\"Ada\"}");
        verify(acknowledgment).acknowledge();
    }

    @Test
    void schemaWrappedUpsertWritesCustomerAndAcknowledges() throws Exception {
        var record = record("""
                {"schema":{"type":"struct"},"payload":{"op":"r","after":{"id":7,"name":"Ada"}}}
                """);

        listener.onMessage(record, acknowledgment);

        verify(values).set("customer:7", "{\"id\":7,\"name\":\"Ada\"}");
        verify(acknowledgment).acknowledge();
    }

    @Test
    void deleteRemovesCustomerAndAcknowledges() throws Exception {
        var record = record("""
                {"op":"d","before":{"id":7},"after":null}
                """);

        listener.onMessage(record, acknowledgment);

        verify(redisTemplate).delete("customer:7");
        verify(acknowledgment).acknowledge();
    }

    @Test
    void invalidEventIsNotAcknowledged() {
        var record = record("""
                {"op":"u","after":{"name":"missing id"}}
                """);

        assertThrows(IllegalArgumentException.class,
                () -> listener.onMessage(record, acknowledgment));

        verify(acknowledgment, never()).acknowledge();
    }

    private static ConsumerRecord<String, String> record(String value) {
        return new ConsumerRecord<>("cdc.public.customers", 0, 0L, null, value);
    }
}
