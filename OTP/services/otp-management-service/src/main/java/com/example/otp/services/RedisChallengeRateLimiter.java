package com.example.otp.services;

import com.example.otp.security.ScopeHashService;
import com.example.otp.services.exception.RateLimitExceededException;
import com.example.otp.services.exception.RateLimiterUnavailableException;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.util.List;
@Service
public class RedisChallengeRateLimiter implements ChallengeRateLimiter {

    private static final DefaultRedisScript<Long> INCREMENT_WITH_EXPIRY = new DefaultRedisScript<>("""
            local current = redis.call('INCR', KEYS[1])
            if current == 1 then
                redis.call('EXPIRE', KEYS[1], ARGV[1])
            end
            return current
            """, Long.class);

    private final StringRedisTemplate redisTemplate;
    private final ScopeHashService scopeHashService;

    public RedisChallengeRateLimiter(
            StringRedisTemplate redisTemplate,
            ScopeHashService scopeHashService) {
        this.redisTemplate = redisTemplate;
        this.scopeHashService = scopeHashService;
    }

    @Override
    public void checkAndIncrement(byte[] scopeHash, int maxRequests, long windowSeconds) {
        String redisKey = scopeHashService.redisKey(scopeHash);
        Long count;
        try {
            count = redisTemplate.execute(
                    INCREMENT_WITH_EXPIRY,
                    List.of(redisKey),
                    Long.toString(windowSeconds));
        } catch (DataAccessException exception) {
            throw new RateLimiterUnavailableException(exception);
        }
        if (count == null) {
            throw new RateLimiterUnavailableException(
                    new IllegalStateException("Redis did not return a rate-limit count"));
        }
        if (count > maxRequests) {
            throw new RateLimitExceededException();
        }
    }
}
