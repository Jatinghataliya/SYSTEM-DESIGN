package com.example.delivery.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class DeliveryConfiguration {

    @Bean
    Clock deliveryClock() {
        return Clock.systemUTC();
    }
}
