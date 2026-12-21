INSERT INTO otp_management.otp_tenants (tenant_id, tenant_name, status)
VALUES ('11111111-1111-4111-8111-111111111111', 'Local CDC E2E Tenant', 'ACTIVE')
ON CONFLICT (tenant_id) DO UPDATE
SET tenant_name = EXCLUDED.tenant_name,
    status = EXCLUDED.status;

INSERT INTO otp_management.otp_policies (
    policy_id,
    tenant_id,
    purpose,
    channel,
    expiry_seconds,
    max_attempts,
    resend_cooldown_seconds,
    create_rate_limit_max,
    create_rate_limit_window_seconds,
    policy_version,
    enabled
)
VALUES (
    '22222222-2222-4222-8222-222222222222',
    '11111111-1111-4111-8111-111111111111',
    'LOGIN',
    'SMS',
    300,
    5,
    60,
    100,
    60,
    1,
    TRUE
)
ON CONFLICT (tenant_id, purpose, channel, policy_version) DO UPDATE
SET expiry_seconds = EXCLUDED.expiry_seconds,
    max_attempts = EXCLUDED.max_attempts,
    resend_cooldown_seconds = EXCLUDED.resend_cooldown_seconds,
    create_rate_limit_max = EXCLUDED.create_rate_limit_max,
    create_rate_limit_window_seconds = EXCLUDED.create_rate_limit_window_seconds,
    enabled = EXCLUDED.enabled;
