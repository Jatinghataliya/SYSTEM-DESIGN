CREATE SCHEMA IF NOT EXISTS delivery;

CREATE TABLE delivery.delivery_events (
    event_id UUID PRIMARY KEY,
    challenge_id UUID NOT NULL,
    tenant_id UUID NOT NULL,
    event_type VARCHAR(60) NOT NULL,
    schema_version SMALLINT NOT NULL CHECK (schema_version > 0),
    channel VARCHAR(20) NOT NULL CHECK (channel IN ('SMS', 'EMAIL')),
    event_fingerprint BYTEA NOT NULL CHECK (octet_length(event_fingerprint) = 32),
    status VARCHAR(20) NOT NULL
        CHECK (status IN ('NEW', 'PROCESSING', 'DELIVERED', 'EXPIRED', 'FAILED')),
    attempts SMALLINT NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    processing_lease_until TIMESTAMPTZ,
    provider_reference VARCHAR(255),
    failure_type VARCHAR(200),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);

CREATE INDEX idx_delivery_events_status_updated
    ON delivery.delivery_events (status, updated_at);

GRANT USAGE ON SCHEMA delivery TO ${deliveryAppRole};
GRANT SELECT, INSERT, UPDATE ON delivery.delivery_events TO ${deliveryAppRole};
