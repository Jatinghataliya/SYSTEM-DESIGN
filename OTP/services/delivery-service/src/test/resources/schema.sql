CREATE SCHEMA IF NOT EXISTS delivery;

CREATE TABLE IF NOT EXISTS delivery.delivery_events (
    event_id UUID PRIMARY KEY,
    challenge_id UUID NOT NULL,
    tenant_id UUID NOT NULL,
    event_type VARCHAR(60) NOT NULL,
    schema_version SMALLINT NOT NULL,
    channel VARCHAR(20) NOT NULL,
    event_fingerprint BINARY(32) NOT NULL,
    status VARCHAR(20) NOT NULL,
    attempts SMALLINT NOT NULL DEFAULT 0,
    processing_lease_until TIMESTAMP WITH TIME ZONE,
    provider_reference VARCHAR(255),
    failure_type VARCHAR(200),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
