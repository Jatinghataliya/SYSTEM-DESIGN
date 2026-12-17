package com.example.outbox.application;

import com.example.outbox.domain.Order;
import com.example.outbox.domain.OrderStatus;
import com.example.outbox.domain.OutboxEvent;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Service
public class OrderService {
    private final OrderRepository orderRepository;
    private final OutboxRepository outboxRepository;
    private final ObjectMapper objectMapper;

    public OrderService(OrderRepository orderRepository,
                        OutboxRepository outboxRepository,
                        ObjectMapper objectMapper) {
        this.orderRepository = orderRepository;
        this.outboxRepository = outboxRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public OrderResponse createOrder(CreateOrderRequest request) {
        UUID orderId = UUID.randomUUID();
        UUID correlationId = UUID.randomUUID();
        Instant now = Instant.now();

        Order order = new Order(
                orderId,
                request.customerId(),
                request.totalAmount(),
                OrderStatus.CREATED,
                now,
                now
        );
        orderRepository.save(order);

        OrderCreatedEvent event = new OrderCreatedEvent(
                UUID.randomUUID(),
                orderId.toString(),
                "Order",
                "OrderCreated",
                1,
                now,
                correlationId,
                new OrderCreatedEvent.Payload(
                        orderId,
                        request.customerId(),
                        request.totalAmount(),
                        OrderStatus.CREATED.name()
                )
        );

        outboxRepository.save(new OutboxEvent(
                event.eventId(),
                event.aggregateType(),
                event.aggregateId(),
                event.eventType(),
                serialize(event),
                now
        ));

        return new OrderResponse(orderId, OrderStatus.CREATED.name());
    }

    private String serialize(OrderCreatedEvent event) {
        try {
            return objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Could not serialize OrderCreated event", exception);
        }
    }
}
