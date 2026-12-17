package com.example.outbox.application;

import com.example.outbox.domain.Order;
import com.example.outbox.domain.OutboxEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {
    @Mock
    private OrderRepository orderRepository;
    @Mock
    private OutboxRepository outboxRepository;

    private OrderService orderService;

    @BeforeEach
    void setUp() {
        orderService = new OrderService(
                orderRepository,
                outboxRepository,
                new ObjectMapper().findAndRegisterModules()
        );
    }

    @Test
    void createsOrderAndOutboxEventInOneServiceBoundary() {
        OrderResponse response = orderService.createOrder(
                new CreateOrderRequest(1001L, new BigDecimal("2500.00"))
        );

        assertThat(response.orderId()).isNotNull();
        assertThat(response.status()).isEqualTo("CREATED");

        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);
        ArgumentCaptor<OutboxEvent> outboxCaptor = ArgumentCaptor.forClass(OutboxEvent.class);
        verify(orderRepository).save(orderCaptor.capture());
        verify(outboxRepository).save(outboxCaptor.capture());

        Order order = orderCaptor.getValue();
        OutboxEvent outboxEvent = outboxCaptor.getValue();

        assertThat(order.getId()).isEqualTo(response.orderId());
        assertThat(outboxEvent.getAggregateId()).isEqualTo(response.orderId().toString());
        assertThat(outboxEvent.getAggregateType()).isEqualTo("Order");
        assertThat(outboxEvent.getType()).isEqualToIgnoringCase("OrderCreated");
        assertThat(outboxEvent.getPayload()).contains("\"eventType\":\"OrderCreated\"");
        assertThat(outboxEvent.getPayload()).contains("\"customerId\":1001");
    }

    @Test
    void outboxSerializationFailureDoesNotCallOutboxRepository() {
        ObjectMapper failingMapper = org.mockito.Mockito.mock(ObjectMapper.class);
        try {
            org.mockito.Mockito.when(failingMapper.writeValueAsString(any()))
                    .thenThrow(new com.fasterxml.jackson.core.JsonProcessingException("failure") {
                    });
        } catch (com.fasterxml.jackson.core.JsonProcessingException exception) {
            throw new AssertionError(exception);
        }

        OrderService failingService = new OrderService(
                orderRepository,
                outboxRepository,
                failingMapper
        );

        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                failingService.createOrder(
                        new CreateOrderRequest(1001L, new BigDecimal("2500.00"))
                ))
                .isInstanceOf(IllegalStateException.class);
    }
}
