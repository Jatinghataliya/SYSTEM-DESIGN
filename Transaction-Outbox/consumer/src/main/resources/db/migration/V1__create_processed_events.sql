CREATE TABLE processed_events (
    event_id UUID PRIMARY KEY,
    event_type VARCHAR(255) NOT NULL,
    aggregate_id VARCHAR(255) NOT NULL,
    customer_id BIGINT NOT NULL,
    payload JSONB NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    notification_status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    notification_attempts INTEGER NOT NULL DEFAULT 0,
    notification_last_error TEXT,
    notified_at TIMESTAMPTZ,
    CONSTRAINT chk_processed_events_notification_status
        CHECK (notification_status IN ('PENDING', 'SENT'))
);

CREATE INDEX idx_processed_events_status_received
    ON processed_events (notification_status, received_at);
