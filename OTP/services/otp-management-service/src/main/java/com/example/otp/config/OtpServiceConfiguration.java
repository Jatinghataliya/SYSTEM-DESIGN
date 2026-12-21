package com.example.otp.config;

import com.example.otp.services.OtpCodeGenerator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OtpServiceConfiguration {

    @Bean
    OtpCodeGenerator otpCodeGenerator() {
        return new OtpCodeGenerator();
    }
}
