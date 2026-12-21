# API & Service Communication Contracts

The platform exposes two versioned challenge endpoints from OTP Management; Delivery has no business REST API and consumes encrypted OTP events asynchronously. The services exchange events through PostgreSQL CDC and Kafka rather than making synchronous calls to each other.

## Service Catalog

The two executable Maven services run independently from the host during local development; the Compose stack supplies third-party infrastructure. The shared contract module is a library, not a separately deployed service.

| Service | Module or image | Port | Category | Purpose and key dependencies |
|---|---|---:|---|---|
| OTP Management Service | `services/otp-management-service` | 8081 | Business service and API | Creates and verifies tenant OTP challenges; Spring MVC, Spring Security OAuth2 Resource Server, JDBC, Redis, Vault, Actuator. |
| Delivery Service | `services/delivery-service` | 8082 | Business service and event consumer | Consumes outbox events and invokes the message-provider adapter; Spring Boot MVC for Actuator, JDBC, Spring Kafka, Vault, Actuator. |
| OTP Delivery Event Contract | `contracts/otp-delivery-contract` | N/A | Shared contract library | Defines the immutable versioned event and payload types used by both services; no server or listening port. |
| PostgreSQL | `postgres:16-alpine` | 5432 | Infrastructure (third party) | Separate Management and Delivery databases; logical WAL feeds CDC. |
| Redis | `redis:7.4-alpine` | 6379 | Infrastructure (third party) | Supports Management's creation-rate limit. |
| Kafka | `apache/kafka:3.9.0` | 9092 (host), 29092 (Compose network) | Infrastructure (third party) | Carries outbox events and the dead-letter topic. |
| Kafka topics initializer | `apache/kafka:3.9.0` | N/A | Infrastructure job (third party) | One-shot Compose job that creates the local event and dead-letter topics. |
| Debezium Kafka Connect | `quay.io/debezium/connect:2.7.3.Final` | 8083 | Infrastructure (third party) | Captures the Management outbox through PostgreSQL logical replication and publishes CDC records. |
| Keycloak | `quay.io/keycloak/keycloak:26.3.5` | 8084 | Infrastructure (third party) | Local OIDC issuer for signed tenant JWTs. |
| Vault (development or persistent profile) | `hashicorp/vault:2.2.2` | 8200 | Infrastructure (third party, optional) | Local secrets service; the `vault-dev` and `vault-persistent` Compose profiles are alternatives. |

Compose port mappings have environment-variable overrides; the table lists their defaults. No API gateway or dedicated observability service is configured.

## API Endpoints Inventory

The API version is expressed in the URL path (`/api/v1`). Management endpoints require a Bearer JWT and their corresponding scope.

| Service | Method | Path | Request type | Response type and status |
|---|---|---|---|---|
| OTP Management | POST | `/api/v1/challenges` | JSON `CreateChallengeRequest`; required `Idempotency-Key` header; scope `otp.create` | `CreateChallengeResponse`; `201 Created`. |
| OTP Management | POST | `/api/v1/challenges/{challengeId}/verify` | UUID `challengeId` path parameter, JSON `VerifyChallengeRequest`; scope `otp.verify` | `VerifyChallengeResponse`; `200 OK`, with the verification outcome represented in the response. |

`tenant_id` is read from the validated JWT, not from either request body. Handled error responses use Spring `ProblemDetail`: malformed or incomplete requests return `400`; missing/invalid authentication or tenant identity returns `401`; missing policy or insufficient scope returns `403`; unknown challenge returns `404`; active-challenge or idempotency conflicts return `409`; rate limit exceeded returns `429`; and persistence, rate-limiter, or challenge-preparation failures return `503`. Verification outcomes such as `INVALID_CODE`, `EXPIRED`, `LOCKED`, `INVALIDATED`, and `ALREADY_VERIFIED` are business statuses in the `200` response, not separate HTTP status codes.

Delivery exposes no business REST endpoints. Its HTTP surface is limited to the Actuator endpoints below.

## Management & Observability Endpoints

| Service | Endpoint | Access and custom metrics |
|---|---|---|
| OTP Management | `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness` | Exposed and permitted without JWT; no custom metrics. |
| OTP Management | `/actuator/info` | Exposed and permitted without JWT; reports application information; no custom metrics. |
| Delivery | `/actuator/health`, `/actuator/health/liveness`, `/actuator/health/readiness` | Exposed; no application-level Spring Security configuration or custom metrics. |
| Delivery | `/actuator/info` | Exposed; no application-level Spring Security configuration or custom metrics. |

Only health and info are configured for web exposure. Metrics endpoints and Prometheus export are not configured. No OpenAPI/Swagger document or GraphQL API was found.

## DTOs & Contracts

There are no gateway-level aggregation DTOs. The public Management request and response types are immutable Java records: `CreateChallengeRequest`, `CreateChallengeResponse`, `VerifyChallengeRequest`, and `VerifyChallengeResponse`. The create response returns the challenge identifier and expiry; the verify response carries the boolean result, `VerificationStatus`, and remaining-attempt count. The request records redact their contents from `toString`.

Internal service contracts include `CreateChallengeCommand`, `CreateChallengeResult`, and `VerificationResult`. `OtpDeliveryOutboxEvent` and `OtpDeliveryPayloadV1` are immutable shared Java record contracts for the versioned asynchronous event; the outbox event defensively copies its byte arrays and redacts payload content from `toString`. `DeliveryMessage` is the Delivery service's provider-facing immutable record and also redacts sensitive content from `toString`. Domain types such as challenge status, purpose, and channel remain service-owned.

Spring Boot's Jackson JSON support serializes the HTTP records. Kafka Connect uses JSON without a schema envelope; binary outbox values are Base64-encoded at the connector boundary. There is no separate API schema specification.

## Communication Patterns

- **Synchronous API:** The client calls OTP Management over HTTP. The controller validates the JWT and delegates directly to the challenge services. Management validates JWT signature, issuer, and audience; maps the `tenant_id` claim to a tenant; and requires `SCOPE_otp.create` or `SCOPE_otp.verify` for the corresponding route. The `Idempotency-Key` is required for challenge creation.
- **Atomic write and asynchronous delivery:** Challenge creation persists the challenge, idempotency result, and encrypted outbox event in one database transaction. A Debezium connector captures the outbox change and publishes the event to Kafka. Delivery consumes create and snapshot records, ignores updates and deletes, decrypts and validates the event, deduplicates processing, and calls the configured provider adapter. There is no direct synchronous Management-to-Delivery request.
- **Resilience:** Management rejects creation with `503` if its rate limiter or persistence dependency is unavailable; no HTTP circuit breaker or retry policy is configured. Delivery retries transient record failures with a fixed 1-second backoff and up to three retries by default, then publishes exhausted records to the dead-letter topic. Unrecoverable event errors are not retried. A concurrent in-progress event is retried after its processing lease; the default lease is two minutes. No circuit breaker is configured.
- **Discovery and gateway:** There is no service discovery, client-side load balancing, API gateway, or gateway response composition. Services use configured database, Redis, Kafka, and OIDC endpoints.
- **Startup dependencies:** Management requires its database and rate-limit dependency and needs the configured OIDC signing keys to validate requests. Delivery needs its database and, when Kafka consumption is enabled, the broker. The local Compose stack starts the infrastructure; see the [README](../../../../../README.md) for the local run sequence.
- **Security posture:** Management business endpoints require scoped Bearer JWTs and tenant identity. Management health and info endpoints are public. Delivery has no application-level HTTP authentication; its exposed Actuator endpoints are therefore unauthenticated. The services do not configure inbound HTTPS/TLS, and local Kafka uses plaintext transport. Production transport protection must be provided by deployment infrastructure.

## Service Technology Matrix

| Service | Web | Data access | Discovery | Gateway | Actuator | Cache | Metrics |
|---|---|---|---|---|---|---|---|
| OTP Management Service | Spring MVC REST | JDBC and PostgreSQL; Redis rate limiting | None | No | Health and info | No response cache | No custom/exported metrics |
| Delivery Service | Spring MVC for Actuator only | JDBC and PostgreSQL | None | No | Health and info | No | No custom/exported metrics |
| OTP Delivery Event Contract | None | None | None | No | No | No | None |

## Service Communication Sequence

<!-- mermaid-checked: every participant uses `participant Id as "Label"`, no \n in aliases/messages/notes, every alt/opt/loop closed by end, no `:` inside any alias -->
```mermaid
sequenceDiagram
    participant Client as "API Client"
    participant IdP as "OIDC Provider"
    participant Mgmt as "Management API"
    participant Challenge as "Challenge Service"
    participant Quota as "Rate Limit Guard"
    participant Mdb as "Management Database and Outbox"
    participant Connect as "Debezium Connect"
    participant Kafka as "Kafka"
    participant Delivery as "Delivery Consumer"
    participant Ddb as "Delivery Database"
    participant Provider as "Stub Message Provider"

    Client->>IdP: Obtain token with tenant and scopes
    IdP-->>Client: Signed JWT
    Client->>Mgmt: POST /api/v1/challenges with JWT and Idempotency-Key
    Mgmt->>Mgmt: Validate signature, issuer, audience, scope, and tenant
    Mgmt->>Challenge: CreateChallengeCommand
    Challenge->>Mdb: Check idempotency and load active policy
    Mdb-->>Challenge: New request and active policy
    Challenge->>Quota: Check and increment request quota
    alt Rate limit exceeded
        Quota-->>Challenge: RateLimitExceededException
        Challenge-->>Mgmt: Propagate rate-limit failure
        Mgmt-->>Client: 429 ProblemDetail
    else Rate limiter unavailable
        Quota-->>Challenge: RateLimiterUnavailableException
        Challenge-->>Mgmt: Propagate dependency failure
        Mgmt-->>Client: 503 ProblemDetail
    else Request allowed
        Quota-->>Challenge: Continue
        Challenge->>Mdb: Commit challenge, idempotency, and encrypted outbox
        Mdb-->>Challenge: Challenge ID and expiry
        Challenge-->>Mgmt: CreateChallengeResult
        Mgmt-->>Client: 201 CreateChallengeResponse
        Connect->>Mdb: Read committed changes through logical replication
        Mdb-->>Connect: Outbox record
        Connect-)Kafka: Publish OtpDeliveryRequested v1
        Kafka-)Delivery: Consume create or snapshot event
        Delivery->>Ddb: Claim event and check prior processing
        alt Event already delivered or expired
            Ddb-->>Delivery: Skip duplicate delivery
        else Existing processing lease is active
            Ddb-->>Delivery: Return retry time
            Delivery->>Delivery: Retry after lease expiry
        else Claim acquired
            Ddb-->>Delivery: Claim acquired
            Delivery->>Delivery: Decrypt and validate payload
            alt Payload has expired
                Delivery->>Ddb: Mark event expired
            else Payload is current
                Delivery->>Provider: Send OTP with event ID
                alt Provider accepts
                    Provider-->>Delivery: Provider reference
                    Delivery->>Ddb: Mark delivered
                else Temporary provider failure
                    Provider-->>Delivery: Retryable failure
                    Delivery->>Ddb: Record failed attempt
                    loop Retry while needed, up to three times
                        Delivery->>Delivery: Wait for fixed backoff
                        Delivery->>Ddb: Reclaim failed event
                        Ddb-->>Delivery: Claim acquired
                        Delivery->>Provider: Retry delivery
                        alt Provider accepts retry
                            Provider-->>Delivery: Provider reference
                            Delivery->>Ddb: Mark delivered
                        else Retry fails
                            Provider-->>Delivery: Retryable failure
                            Delivery->>Ddb: Record failed attempt
                        end
                    end
                    opt Retry budget exhausted
                        Delivery-)Kafka: Publish event to dead-letter topic
                    end
                end
            end
        end
    end
```
