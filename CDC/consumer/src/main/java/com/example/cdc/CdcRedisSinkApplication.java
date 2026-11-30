package com.example.cdc;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.kafka.annotation.EnableKafka;

@EnableKafka
@SpringBootApplication
public class CdcRedisSinkApplication {

    public static void main(String[] args) {
        SpringApplication.run(CdcRedisSinkApplication.class, args);
    }
}
