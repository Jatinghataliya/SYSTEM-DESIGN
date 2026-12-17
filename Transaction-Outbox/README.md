# Transactional Outbox CDC Demo

This project demonstrates a transactional outbox with PostgreSQL logical decoding, Debezium, Kafka, a separate event-consumer application, and email notification.

## Event flow

1. The producer accepts an order request and writes the order and its outbox row in the same PostgreSQL transaction.
2. Debezium reads changes to `public.outbox_events` from PostgreSQL's logical WAL using `pgoutput`.
3. The outbox event router publishes events to Kafka. With the current producer, the aggregate type is `Order`, so events are routed to `Order.events`; the aggregate ID is the Kafka record key.
4. The consumer reads `Order.events`, unwraps the Kafka Connect JSON envelope if present, and stores the event in its own PostgreSQL database.
5. The consumer sends an email to the configured test recipient. In the local Compose setup, Mailpit captures the message rather than delivering it externally.

The consumer uses the event ID as a unique database key. If Kafka delivers an event again after its notification is marked `SENT`, the consumer skips sending another notification.

## Run the stack

Requirements: Docker Desktop with the Linux container engine running.

From this directory:

```powershell
docker compose up --build -d
docker compose ps
```

Compose builds and starts the producer and consumer applications, both PostgreSQL databases, Kafka, Debezium Connect, the connector-registration task, Kafbat Kafka UI, and Mailpit.

Create an order to exercise the flow:

```powershell
Invoke-RestMethod -Method Post `
  -Uri http://localhost:8080/api/orders `
  -ContentType 'application/json' `
  -Body '{"customerId":1001,"totalAmount":2500.00}'
```

The response contains the new `orderId` and `CREATED` status.

## Inspect the flow

| Component | Address |
|---|---|
| Producer API | `http://localhost:8080` |
| Producer health | `http://localhost:8080/actuator/health` |
| Debezium connector status | `http://localhost:8083/connectors/outbox-connector/status` |
| Kafbat Kafka UI | `http://localhost:8085` |
| Mailpit inbox | `http://localhost:8025` |
| Mailpit SMTP | `localhost:1025` |
| Kafka from the host | `localhost:9094` |
| Producer PostgreSQL from the host | `localhost:5432` |
| Consumer PostgreSQL from the host | `localhost:5433` |

In Kafbat Kafka UI, choose the `local` cluster and inspect the `Order.events` topic or the `order-notification-service` consumer group. Kafka Connect's source connector should report `RUNNING`.

To read topic records in a terminal:

```powershell
docker compose exec -T kafka /opt/kafka/bin/kafka-console-consumer.sh `
  --bootstrap-server kafka:9092 `
  --topic Order.events `
  --from-beginning
```

The Kafka Connect JSON converter may wrap the event in a top-level `schema` and `payload`. The consumer handles this envelope.

Check the consumer's persisted notification state:

```powershell
docker compose exec -T consumer-db psql -U consumer -d outbox_events -c `
  "SELECT event_id, aggregate_id, notification_status, notification_attempts, received_at FROM processed_events ORDER BY received_at DESC LIMIT 10;"
```

`notification_status = SENT` means the email sender completed successfully. Open Mailpit to see the captured message addressed to the configured recipient.

Useful logs:

```powershell
docker compose logs -f app event-consumer debezium
```

## Configuration

Compose provides local-development defaults. The producer database can be configured with `POSTGRES_DB`, `POSTGRES_USER`, and `POSTGRES_PASSWORD`. The consumer database uses `CONSUMER_DB_NAME`, `CONSUMER_DB_USER`, and `CONSUMER_DB_PASSWORD`. Set `NOTIFICATION_RECIPIENT` to choose the test email address.

The local notification sender points to Mailpit. To deliver real email, configure the consumer's SMTP host, port, authentication, TLS, sender, and recipient for a trusted mail provider; do not expose SMTP credentials in source control.

The Kafka UI is bound to `127.0.0.1:8085` and has no authentication. These Compose defaults are for local development, not production.

## Tests

Run the producer and consumer tests independently:

```powershell
mvn -f pom.xml test
mvn -f consumer/pom.xml test
```

## Stop the stack

```powershell
docker compose down
```

This stops containers but preserves the named data volumes. To also delete the local databases and Kafka data, use `docker compose down -v`.

## Current scope and limitations

- The Compose Kafka broker is a single-node development broker with no authentication or TLS.
- Mailpit captures email locally; it does not deliver messages to external mailboxes.
- Prometheus and Grafana are not included. The producer exposes its Actuator Prometheus endpoint, but no metrics scraper or dashboard is configured.
- The consumer stores notification attempts and status, but there is no separate retry worker or dead-letter topic configured. Check consumer logs and `processed_events` when processing fails.
- Email delivery and a database update cannot be made atomic. If an SMTP server accepts a message but the consumer fails before recording `SENT`, a redelivery can result in a duplicate email.
