CREATE TABLE otp_tenants (
    tenant_id UUID PRIMARY KEY,
    tenant_name VARCHAR(150) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE'
        CHECK (status IN ('ACTIVE', 'SUSPENDED', 'DISABLED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE TABLE otp_policies (
    policy_id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES otp_tenants (tenant_id),
    purpose VARCHAR(40) NOT NULL
        CHECK (purpose IN ('LOGIN', 'REGISTRATION', 'TRANSACTION', 'PASSWORD_RESET')),
    channel VARCHAR(20) NOT NULL CHECK (channel IN ('SMS', 'EMAIL')),
    expiry_seconds INT NOT NULL CHECK (expiry_seconds BETWEEN 30 AND 900),
    max_attempts SMALLINT NOT NULL CHECK (max_attempts BETWEEN 1 AND 10),
    resend_cooldown_seconds INT NOT NULL CHECK (resend_cooldown_seconds >= 30),
    create_rate_limit_max INT NOT NULL CHECK (create_rate_limit_max > 0),
    create_rate_limit_window_seconds INT NOT NULL CHECK (create_rate_limit_window_seconds > 0),
    policy_version INT NOT NULL CHECK (policy_version > 0),
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (tenant_id, purpose, channel, policy_version)
);

CREATE INDEX idx_otp_policies_enabled
    ON otp_policies (tenant_id, purpose, channel, policy_version DESC)
    WHERE enabled = TRUE;

CREATE TABLE otp_challenges (
    challenge_id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES otp_tenants (tenant_id),
    scope_hash BYTEA NOT NULL CHECK (octet_length(scope_hash) = 32),
    purpose VARCHAR(40) NOT NULL
        CHECK (purpose IN ('LOGIN', 'REGISTRATION', 'TRANSACTION', 'PASSWORD_RESET')),
    channel VARCHAR(20) NOT NULL CHECK (channel IN ('SMS', 'EMAIL')),
    destination_hash BYTEA NOT NULL CHECK (octet_length(destination_hash) = 32),
    otp_hmac BYTEA NOT NULL CHECK (octet_length(otp_hmac) = 32),
    hmac_key_id VARCHAR(100) NOT NULL,
    policy_version INT NOT NULL,
    status VARCHAR(20) NOT NULL
        CHECK (status IN ('ACTIVE', 'VERIFIED', 'EXPIRED', 'LOCKED', 'INVALIDATED')),
    attempts SMALLINT NOT NULL DEFAULT 0,
    max_attempts SMALLINT NOT NULL CHECK (max_attempts BETWEEN 1 AND 10),
    CHECK (attempts BETWEEN 0 AND max_attempts),
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE (tenant_id, challenge_id),
    UNIQUE (tenant_id, challenge_id, scope_hash),
    FOREIGN KEY (tenant_id, purpose, channel, policy_version)
        REFERENCES otp_policies (tenant_id, purpose, channel, policy_version)
);

CREATE UNIQUE INDEX uq_otp_active_scope
    ON otp_challenges (tenant_id, scope_hash)
    WHERE status = 'ACTIVE';

CREATE INDEX idx_otp_challenge_expiry
    ON otp_challenges (expires_at)
    WHERE status = 'ACTIVE';

CREATE TABLE otp_challenge_slots (
    tenant_id UUID NOT NULL REFERENCES otp_tenants (tenant_id),
    scope_hash BYTEA NOT NULL CHECK (octet_length(scope_hash) = 32),
    current_challenge_id UUID,
    current_expires_at TIMESTAMPTZ,
    last_issued_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (tenant_id, scope_hash),
    FOREIGN KEY (tenant_id, current_challenge_id, scope_hash)
        REFERENCES otp_challenges (tenant_id, challenge_id, scope_hash)
);

CREATE INDEX idx_otp_challenge_user_scope_history
    ON otp_challenges (tenant_id, scope_hash, created_at DESC);

CREATE TABLE otp_idempotency (
    tenant_id UUID NOT NULL REFERENCES otp_tenants (tenant_id),
    idempotency_key VARCHAR(150) NOT NULL CHECK (length(idempotency_key) BETWEEN 1 AND 150),
    request_hash BYTEA NOT NULL CHECK (octet_length(request_hash) = 32),
    challenge_id UUID,
    state VARCHAR(20) NOT NULL CHECK (state IN ('PROCESSING', 'COMPLETED')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    expires_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (tenant_id, idempotency_key),
    FOREIGN KEY (tenant_id, challenge_id)
        REFERENCES otp_challenges (tenant_id, challenge_id)
);

CREATE INDEX idx_otp_idempotency_expiry
    ON otp_idempotency (expires_at);

CREATE TABLE otp_outbox (
    event_id UUID PRIMARY KEY,
    aggregate_id UUID NOT NULL,
    tenant_id UUID NOT NULL REFERENCES otp_tenants (tenant_id),
    event_type VARCHAR(60) NOT NULL,
    schema_version SMALLINT NOT NULL CHECK (schema_version > 0),
    channel VARCHAR(20) NOT NULL CHECK (channel IN ('SMS', 'EMAIL')),
    encryption_algorithm VARCHAR(40) NOT NULL,
    encryption_key_id VARCHAR(150) NOT NULL,
    payload_nonce BYTEA NOT NULL,
    payload_ciphertext BYTEA NOT NULL,
    wrapped_dek BYTEA NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    FOREIGN KEY (tenant_id, aggregate_id)
        REFERENCES otp_challenges (tenant_id, challenge_id)
);

CREATE INDEX idx_otp_outbox_created
    ON otp_outbox (created_at);

GRANT USAGE ON SCHEMA otp_management TO ${otpAppRole};
GRANT SELECT ON otp_tenants, otp_policies TO ${otpAppRole};
GRANT SELECT, INSERT, UPDATE ON otp_challenges, otp_challenge_slots TO ${otpAppRole};
GRANT SELECT, INSERT, UPDATE, DELETE ON otp_idempotency TO ${otpAppRole};
GRANT INSERT, SELECT ON otp_outbox TO ${otpAppRole};
GRANT USAGE ON SCHEMA otp_management TO ${otpCdcRole};
GRANT SELECT ON otp_outbox TO ${otpCdcRole};
