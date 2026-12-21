package com.example.delivery.config;

import com.example.delivery.services.UnrecoverableDeliveryException;
import com.example.delivery.services.DeliveryInProgressException;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.util.backoff.FixedBackOff;

import java.time.Duration;
import java.time.Instant;

@Configuration
@ConditionalOnProperty(name = "delivery.kafka.enabled", havingValue = "true")
public class KafkaConsumerConfiguration {

    @Bean
    ConcurrentKafkaListenerContainerFactory<String, String> kafkaListenerContainerFactory(
            ConsumerFactory<String, String> consumerFactory,
            DefaultErrorHandler deliveryKafkaErrorHandler) {
        ConcurrentKafkaListenerContainerFactory<String, String> factory =
                new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(consumerFactory);
        factory.setCommonErrorHandler(deliveryKafkaErrorHandler);
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.RECORD);
        return factory;
    }

    @Bean
    DefaultErrorHandler deliveryKafkaErrorHandler(
            KafkaTemplate<?, ?> kafkaTemplate,
            @Value("${delivery.kafka.dead-letter-topic}") String deadLetterTopic,
            @Value("${delivery.kafka.retry-backoff-ms}") long retryBackoffMillis,
            @Value("${delivery.kafka.retry-count}") long retryCount) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                kafkaTemplate,
                (record, exception) -> new TopicPartition(deadLetterTopic, record.partition()));
        DefaultErrorHandler errorHandler = new DefaultErrorHandler(
                recoverer, new FixedBackOff(retryBackoffMillis, retryCount));
        errorHandler.addNotRetryableExceptions(UnrecoverableDeliveryException.class);
        errorHandler.setBackOffFunction((record, exception) -> {
            DeliveryInProgressException inProgress = findInProgressException(exception);
            if (inProgress == null) {
                return new FixedBackOff(retryBackoffMillis, retryCount);
            }
            long waitMillis = Math.max(1,
                    Duration.between(Instant.now(), inProgress.retryAt()).toMillis());
            return new FixedBackOff(waitMillis, retryCount);
        });
        return errorHandler;
    }

    private static DeliveryInProgressException findInProgressException(Throwable exception) {
        Throwable current = exception;
        while (current != null) {
            if (current instanceof DeliveryInProgressException inProgress) {
                return inProgress;
            }
            current = current.getCause();
        }
        return null;
    }
}
