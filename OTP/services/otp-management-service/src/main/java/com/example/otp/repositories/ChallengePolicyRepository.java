package com.example.otp.repositories;

import com.example.otp.domain.DeliveryChannel;
import com.example.otp.domain.ChallengePurpose;
import com.example.otp.services.ChallengePolicy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

@Repository
public class ChallengePolicyRepository {

    private final JdbcTemplate jdbcTemplate;

    public ChallengePolicyRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<ChallengePolicy> findEnabled(UUID tenantId, ChallengePurpose purpose, DeliveryChannel channel) {
        return jdbcTemplate.query("""
                SELECT p.policy_version, p.expiry_seconds, p.max_attempts,
                       p.resend_cooldown_seconds, p.create_rate_limit_max,
                       p.create_rate_limit_window_seconds
                FROM otp_management.otp_policies p
                JOIN otp_management.otp_tenants t ON t.tenant_id = p.tenant_id
                WHERE p.tenant_id = ?
                  AND p.purpose = ?
                  AND p.channel = ?
                  AND p.enabled = TRUE
                  AND t.status = 'ACTIVE'
                ORDER BY p.policy_version DESC
                LIMIT 1
                """, resultSet -> resultSet.next()
                ? Optional.of(mapPolicy(resultSet))
                : Optional.empty(), tenantId, purpose.name(), channel.name());
    }

    private static ChallengePolicy mapPolicy(ResultSet resultSet) throws SQLException {
        return new ChallengePolicy(
                resultSet.getInt("policy_version"),
                java.time.Duration.ofSeconds(resultSet.getLong("expiry_seconds")),
                resultSet.getInt("max_attempts"),
                java.time.Duration.ofSeconds(resultSet.getLong("resend_cooldown_seconds")),
                resultSet.getInt("create_rate_limit_max"),
                java.time.Duration.ofSeconds(resultSet.getLong("create_rate_limit_window_seconds")));
    }
}
