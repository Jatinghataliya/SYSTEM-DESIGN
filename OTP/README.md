# OTP Platform

Java 21 and Spring Boot multi-module monorepo. OTP Management and Delivery are separate executable services with independent deployable artifacts and data ownership.

## Services

- `services/otp-management-service`: tenant policy lookup, OTP challenge lifecycle, idempotency, rate limiting, and the transactional outbox.
- `services/delivery-service`: CDC/Kafka consumption, encrypted payload handling, duplicate-safe delivery state, retries, and provider adapters. The local/test provider is a stub and does not send messages.

Spring code follows the requested `controller`, `services`, and `repositories` folder convention. Other packages are limited to domain, security, configuration, and delivery adapters.

## Current API slice

`POST /api/v1/challenges` accepts an authenticated tenant JWT with the `otp.create` scope and a valid `tenant_id` UUID claim. The tenant is never accepted from the request body. Each request requires an `Idempotency-Key` header.

```json
{
  "userReference": "tenant-owned-user-reference",
  "purpose": "LOGIN",
  "channel": "SMS",
  "destination": "+14155550123"
}
```

The response contains only `challengeId` and `expiresAt`; it never returns the OTP. Challenge metadata stores keyed hashes rather than user references or destinations. The OTP and destination are envelope-encrypted before the outbox insert. The challenge, slot update, idempotency result, and outbox event commit in one PostgreSQL transaction.

`POST /api/v1/challenges/{challengeId}/verify` accepts a six-digit `code` and requires the `otp.verify` scope. The tenant comes exclusively from the authenticated JWT. Verification results report `VERIFIED`, `INVALID_CODE`, `EXPIRED`, `LOCKED`, `INVALIDATED`, or `ALREADY_VERIFIED`; wrong codes consume one attempt, and the final allowed failure locks the challenge. Challenge state is row-locked and expiry is checked using PostgreSQL time, so concurrent submissions cannot verify a challenge more than once or exceed its attempt limit.

## Delivery event flow

The `otp-delivery-contract` module owns the versioned `OtpDeliveryRequested` v1 envelope and authenticated-encryption associated data shared by both services. Delivery consumes Debezium PostgreSQL JSON change records (`op` `c` or snapshot `r`) whose `after` object contains the outbox columns; the local Connect worker uses a JSON converter with schemas disabled and Base64 encoding for binary columns. The Kafka key remains the outbox `event_id`; the consumer ignores updates and deletes, verifies event metadata against the decrypted payload, and never stores the destination or OTP in its delivery database.

Set `DELIVERY_KAFKA_ENABLED=true` to activate the listener. The local connector emits `otp.otp_management.otp_outbox`; the dead-letter topic is `otp.otp_management.otp_outbox.DLT`. Production deployments must configure their topic names and pre-create a DLT with matching partition counts. Failed transient attempts are retried; unrecoverable records and exhausted retries go to the dead-letter topic. The Delivery database records event fingerprints and processing state to suppress replays. The provider receives the event ID as its idempotency key; a production adapter must preserve this behavior where the provider supports it.

For local development, use the Compose stack and connector registration script below. The local/test decryptor and provider are not production adapters; enabling consumption in production without real key and provider adapters fails closed.

Production tenant and policy data is not seeded. An active tenant and a versioned policy for the selected purpose/channel must exist before the API can create a challenge. Policy configuration includes expiry, attempt limit, resend cooldown, and a tenant-scoped Redis creation quota; quota thresholds are intentionally not hardcoded. The local CDC smoke test seeds a dedicated development tenant and LOGIN/SMS policy.

## Run locally

The recommended local setup runs both services, their dependencies, and the complete CDC flow using the development-only Vault profile. You need JDK 21, Maven, Docker Desktop, and Windows PowerShell.

1. Create the local environment file and replace every `REPLACE_WITH_...` value with a unique development value. Keep `.env` local; it is ignored by Git.

   ```powershell
   Copy-Item .env.example .env
   ```

   HMAC, scope-hash, and KEK values must be three independently generated 32-byte Base64 keys.

2. Start PostgreSQL, Redis, Kafka, Kafka Connect, Keycloak, and dev-only Vault:

   ```powershell
   docker compose --env-file .env --profile vault-dev -f infra/local/docker-compose.yml up -d
   ```

3. Configure Vault and provision the local service secrets and AppRoles:

   ```powershell
   . .\scripts\Initialize-LocalVault.ps1
   ```

   See [Development-only Vault setup](#development-only-vault-setup) for what this does and the PowerShell execution-policy note.

4. Build the project once:

   ```powershell
   mvn install -DskipTests
   ```

5. In a Management terminal, import non-secret settings and its AppRole, then start the service:

   ```powershell
   . .\scripts\Import-LocalEnv.ps1 -NonSecretOnly
   . .\scripts\Import-VaultAppRole.ps1 -Service otp-management-service
   $env:SPRING_PROFILES_ACTIVE = "vault"
   mvn -pl services/otp-management-service spring-boot:run
   ```

6. In a second terminal, start Delivery and enable its Kafka listener:

   ```powershell
   . .\scripts\Import-LocalEnv.ps1 -NonSecretOnly
   . .\scripts\Import-VaultAppRole.ps1 -Service delivery-service
   $env:SPRING_PROFILES_ACTIVE = "vault"
   $env:DELIVERY_KAFKA_ENABLED = "true"
   mvn -pl services/delivery-service spring-boot:run
   ```

7. After Management has started and applied migrations, register the connector. Once both services and the connector are running, exercise the end-to-end flow:

   ```powershell
   .\scripts\Register-OtpOutboxConnector.ps1
   .\scripts\Test-OtpCdcFlow.ps1
   ```

   The test uses a reserved fake phone number and a stub provider; it does not send an OTP.

Management listens on `http://localhost:8081` and Delivery on `http://localhost:8082`. Check readiness from PowerShell:

```powershell
Invoke-RestMethod http://localhost:8081/actuator/health
Invoke-RestMethod http://localhost:8082/actuator/health
```

Stop the local containers without deleting their data volumes:

```powershell
docker compose --env-file .env -f infra/local/docker-compose.yml down
```

## Local configuration

The local profile uses a development-only AES-GCM envelope encryptor. It is not a production KMS implementation. Select it explicitly; without a production key-provider/encryptor adapter, production startup fails closed.

Configure these environment variables outside source control:

- `OTP_DB_URL`, `OTP_DB_USERNAME`, `OTP_DB_PASSWORD`
- `OTP_FLYWAY_USERNAME`, `OTP_FLYWAY_PASSWORD` (migration role; may match the app role locally)
- `OTP_JWT_ISSUER_URI`, `OTP_JWT_JWK_SET_URI`, `OTP_JWT_AUDIENCE`
- `KEYCLOAK_ADMIN_USERNAME`, `KEYCLOAK_ADMIN_PASSWORD` for the local-only OIDC issuer
- `OTP_HMAC_KEY_ID`, `OTP_HMAC_KEY_BASE64`, `OTP_SCOPE_KEY_BASE64`
- `OTP_LOCAL_KEK_BASE64` and optionally `OTP_LOCAL_ENCRYPTION_KEY_ID` for local only
- `OTP_REDIS_HOST` and `OTP_REDIS_PORT`
- `DELIVERY_DB_URL`, `DELIVERY_DB_USERNAME`, `DELIVERY_DB_PASSWORD`
- `DELIVERY_FLYWAY_USERNAME`, `DELIVERY_FLYWAY_PASSWORD` (migration role)
- `KAFKA_BOOTSTRAP_SERVERS` and `DELIVERY_KAFKA_*` when enabling CDC consumption

HMAC, scope-hash, and local KEK values must each be independently generated 32-byte keys encoded as Base64. Do not reuse a key for multiple purposes. The local HMAC adapter holds one key only; production verification needs a versioned key provider that retains old key IDs during rotation. Keep the scope-hash key stable unless a coordinated hash migration is planned.

## Vault-backed local profile

The `vault` Spring profile uses Spring Cloud Vault Config Data and AppRole authentication. The parent Maven build imports Spring Cloud `2025.0.3`, the release train compatible with this repository's Spring Boot 3.5.x line; Spring Boot itself is not upgraded. This Spring Cloud release train is end-of-life, so plan an upgrade to a maintained compatible train before production use. Vault is mandatory in this profile: connection or authentication errors fail startup, and required database credentials have no Vault-profile fallback.

The local Compose stack provides two mutually exclusive Vault options:

- `vault-dev` is explicitly development-only, in-memory Vault with an operator token supplied through the ignored `.env`.
- `vault-persistent` uses Vault file storage, TLS, and a named data volume. It is a persistent local profile, not a production HA deployment.

### Development-only Vault setup

1. Copy `.env.example` to `.env`. Fill its local database, Keycloak, key, and Vault token placeholders. Generate unique values; do not reuse them outside this local stack.
2. Start the regular dependencies and the explicitly dev-only Vault service:

   ```powershell
   docker compose --env-file .env --profile vault-dev -f infra/local/docker-compose.yml up -d
   ```

3. Configure KV v2, audit logging, service policies, and AppRoles, then provision the local values into their service paths:

   ```powershell
   . .\scripts\Initialize-LocalVault.ps1
   ```

   The script reads provisioning values from `.env` without printing them. It writes generated Role IDs and Secret IDs beneath `infra/local/vault/private/`, which is ignored by Git and restricted to the current Windows user. It never writes the dev root token into an application credential file. Re-run provisioning after the in-memory dev Vault is recreated; its stored data is deliberately ephemeral.

4. In a Management terminal, import non-secret settings and only that service's AppRole credentials:

   ```powershell
   . .\scripts\Import-LocalEnv.ps1 -NonSecretOnly
   . .\scripts\Import-VaultAppRole.ps1 -Service otp-management-service
   $env:SPRING_PROFILES_ACTIVE = "vault"
   mvn install -DskipTests
   mvn -pl services/otp-management-service spring-boot:run
   ```

5. In another terminal, repeat for Delivery:

   ```powershell
   . .\scripts\Import-LocalEnv.ps1 -NonSecretOnly
   . .\scripts\Import-VaultAppRole.ps1 -Service delivery-service
   $env:SPRING_PROFILES_ACTIVE = "vault"
   mvn -pl services/delivery-service spring-boot:run
   ```

6. Configure the Debezium connector using its separate read-only AppRole:

   ```powershell
   .\scripts\Register-OtpOutboxConnector.ps1
   ```

   The script reads the CDC password from Vault and writes a local, ACL-restricted config-provider file. Kafka Connect stores a file reference rather than the password in its connector configuration. Do not copy that file into source control or expose the Vault root token to either service.

7. Once both services and Connect are ready, verify the flow:

   ```powershell
   .\scripts\Test-OtpCdcFlow.ps1
   ```

The script files can be blocked by restrictive PowerShell execution policy. Do not weaken the machine-wide policy to run them; use an approved signed-script setup or have an administrator review the local execution policy.

### Vault paths and access boundaries

Spring Cloud Vault imports the logical KV v2 contexts `secret/local/otp-management-service` and `secret/local/delivery-service`. Vault's KV v2 API and ACL paths include the `data` segment (for example, `secret/data/local/otp-management-service`); this is not part of the logical path used by Spring's `vault:///secret/local/otp-management-service` Config Data location. The `otp-management-service` and `delivery-service` AppRoles can read only their own context. The separate `otp-cdc-connector` AppRole can read only `secret/data/local/infrastructure/postgres-cdc`.

The local service contexts contain each service's database and Flyway credentials; Management's HMAC/scope-hash keys; and the local envelope KEK material needed by both services. The same KEK value is provisioned into each service's isolated context so each service can read only its own path. The CDC database credential and local PostgreSQL/Keycloak bootstrap credentials are in operator-only infrastructure paths. Redis and Kafka currently have no authentication configured, and no real SMS/SMTP provider credentials exist yet.

AppRole Secret IDs are bootstrap credentials and must be delivered to each process through the restricted local credential files or an approved secret-injection system. They are intentionally not stored in Vault itself. The dev root token is only for local Vault administration. `Import-LocalEnv.ps1 -NonSecretOnly` also omits usernames/passwords, key material, Secret IDs, and the dev root token so they cannot override Vault-loaded values in service processes.

Vault KV v2 retains secret versions when values are updated, but running applications do not automatically refresh already loaded configuration. Restart the affected service after a secret change. Keep old HMAC keys available for existing challenges and do not rotate the scope-hash key without a coordinated data migration. Dynamic database credentials and automated external-provider rotation are future work.

### Persistent local Vault with TLS

For a persistent local Vault, obtain a TLS certificate and private key from a trusted local CA, with SANs matching the Vault URL (`localhost` and `127.0.0.1` for the host-local setup). Place them at the ignored paths `infra/local/vault/tls/vault.crt` and `infra/local/vault/tls/vault.key`, then start only the persistent profile:

```powershell
docker compose --env-file .env --profile vault-persistent -f infra/local/docker-compose.yml up -d
```

The Vault listener uses TLS and the `file` storage backend. Initialize and unseal this server through the Vault operator workflow. Store unseal keys and the initial root token offline in an approved password manager; never save them in `.env`, scripts, application containers, or Git. Trust the issuing CA on the host for the PowerShell provisioning scripts and in the host JVM, for example with `SPRING_CLOUD_VAULT_SSL_TRUST_STORE` and `SPRING_CLOUD_VAULT_SSL_TRUST_STORE_TYPE=PEM`, and set `VAULT_URI=https://localhost:8200`. Supply an operator token only to the initialization shell when configuring Vault, then clear it before launching applications. Audit events are written to the Vault data volume; persistent/production deployments should forward audit logs to protected, monitored storage and use HA storage, backups, and an appropriate auto-unseal design.

HashiCorp Vault's current releases use the Business Source License rather than an OSI-approved open-source license. Confirm that license is acceptable for your use before distributing or deploying it.

The Compose stack provides PostgreSQL with logical WAL, Redis, Kafka, Debezium Kafka Connect, and a local-only Keycloak OIDC issuer. It initializes separate Management and Delivery databases plus an `otp_cdc` replication role. Flyway creates the outbox publication as the migration role; `otp_cdc` needs replication and read access but not database `CREATE` privileges. The local Keycloak realm provides signed JWTs with the tenant, audience, and scopes required by Management.

The smoke test creates a short-lived local test-user password in memory, seeds the dedicated tenant/policy, sends a challenge request, and waits for the corresponding Delivery row to become `DELIVERED`. The connector uses the existing publication, captures only `otp_management.otp_outbox`, and snapshots existing rows; expired snapshot events are dropped by Delivery. `docker compose logs -f connect` shows connector activity. Follow [Run locally](#run-locally) for the full startup and test sequence.

The OTP Management API listens on port 8081; Delivery is configured for port 8082. The migration roles own their respective databases; configure production roles and grants separately.

## Build and tests

```powershell
mvn clean verify
```

Tests use H2 for focused processing tests, embedded Kafka for the consumer, and Testcontainers for PostgreSQL, Redis, and Vault integration. They cover authenticated challenge creation and verification, Vault AppRole authentication and KV v2 retrieval, missing credentials, invalid authentication, Vault unavailability, service-policy isolation, event decryption and validation, delivery retries, expiry, duplicate CDC records, Kafka consumption, database deduplication, and transaction rollback. Docker-backed tests are skipped when Docker is unavailable.
