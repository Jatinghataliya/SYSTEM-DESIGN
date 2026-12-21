package com.example.otp.controller;

import com.example.otp.services.exception.ActiveChallengeException;
import com.example.otp.services.exception.ChallengeNotFoundException;
import com.example.otp.services.exception.ChallengePreparationExpiredException;
import com.example.otp.services.exception.IdempotencyConflictException;
import com.example.otp.services.exception.RateLimitExceededException;
import com.example.otp.services.exception.RateLimiterUnavailableException;
import com.example.otp.services.exception.TenantIdentityException;
import com.example.otp.services.exception.TenantPolicyNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.bind.MissingRequestHeaderException;

import java.net.URI;

@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ActiveChallengeException.class)
    ProblemDetail activeChallenge() {
        return problem(HttpStatus.CONFLICT, "An active challenge already exists");
    }

    @ExceptionHandler(ChallengeNotFoundException.class)
    ProblemDetail challengeNotFound() {
        return problem(HttpStatus.NOT_FOUND, "Challenge was not found");
    }

    @ExceptionHandler(IdempotencyConflictException.class)
    ProblemDetail idempotencyConflict() {
        return problem(HttpStatus.CONFLICT, "Idempotency key was already used for a different request");
    }

    @ExceptionHandler(RateLimitExceededException.class)
    ProblemDetail rateLimitExceeded() {
        return problem(HttpStatus.TOO_MANY_REQUESTS, "Request rate limit exceeded");
    }

    @ExceptionHandler(RateLimiterUnavailableException.class)
    ResponseEntity<ProblemDetail> rateLimiterUnavailable(RateLimiterUnavailableException exception) {
        LOGGER.error("OTP creation rejected because the rate-limit service is unavailable", exception);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(problem(HttpStatus.SERVICE_UNAVAILABLE, "OTP service is temporarily unavailable"));
    }

    @ExceptionHandler(ChallengePreparationExpiredException.class)
    ResponseEntity<ProblemDetail> challengePreparationExpired() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(problem(HttpStatus.SERVICE_UNAVAILABLE, "OTP service is temporarily unavailable"));
    }

    @ExceptionHandler(TenantPolicyNotFoundException.class)
    ProblemDetail policyNotFound() {
        return problem(HttpStatus.FORBIDDEN, "No active policy permits this operation");
    }

    @ExceptionHandler(TenantIdentityException.class)
    ProblemDetail invalidTenantIdentity() {
        return problem(HttpStatus.UNAUTHORIZED, "Authenticated identity is missing a valid tenant");
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, MissingRequestHeaderException.class})
    ProblemDetail invalidRequest() {
        return problem(HttpStatus.BAD_REQUEST, "Request validation failed");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalidArgument() {
        return problem(HttpStatus.BAD_REQUEST, "Request contains an invalid value");
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<ProblemDetail> databaseUnavailable(DataAccessException exception) {
        LOGGER.error("OTP persistence operation failed", exception);
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(problem(HttpStatus.SERVICE_UNAVAILABLE, "OTP service is temporarily unavailable"));
    }

    private static ProblemDetail problem(HttpStatus status, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create("about:blank"));
        return problem;
    }
}
