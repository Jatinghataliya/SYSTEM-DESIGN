# PostgreSQL CDC to Kafka and Redis

The demo reads PostgreSQL write-ahead-log (WAL) changes with Debezium, sends
them to Kafka, and applies customer inserts, updates, and deletes to Redis.
The Kafka-to-Redis sink is implemented in Spring Boot.

## Start the stack

Requirements: Docker Desktop with Compose. To run the consumer outside Docker,
use Java 25 (the current LTS release) and Maven.

```powershell
docker compose -f .\compose.yaml up -d --build
docker compose -f .\compose.yaml ps
```

Services:

- PostgreSQL on `localhost:5433`
- Kafka on `localhost:9092`
- Debezium Connect on `http://localhost:8083`
- Redis on `localhost:6379`
- Customer API on `http://localhost:8080`
- Health details on `http://localhost:8080/actuator/health`
- Prometheus metrics on `http://localhost:8080/actuator/prometheus`

The local demo exposes customer CRUD endpoints. Writes update PostgreSQL, then
Debezium streams the changes through Kafka and the sink applies them to Redis.
The API uses a controller, service, and Spring Data JPA repository. It is
unauthenticated and intended for local development only.

The Kafka consumer retries failed events three times, then publishes them to
the `cdc.public.customers.DLT` topic. Actuator endpoints and the dead-letter
topic are for local development; secure them before exposing the stack.

```powershell
# Create a customer
$customer = Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/customers `
  -ContentType "application/json" `
  -Body '{"name":"Grace Hopper","email":"grace@example.com"}'
$customer

# Read, update, and delete it using the returned ID
$id = $customer.id
Invoke-RestMethod -Uri "http://localhost:8080/api/customers/$id"
Invoke-RestMethod -Method Put -Uri "http://localhost:8080/api/customers/$id" `
  -ContentType "application/json" `
  -Body '{"name":"Grace Hopper (updated)","email":"grace@example.com"}'
Invoke-RestMethod -Method Delete -Uri "http://localhost:8080/api/customers/$id"

# Confirm the CDC sink applied the delete in Redis
docker compose -f .\compose.yaml exec -T redis redis-cli EXISTS "customer:$id"
```

Run the end-to-end check to test health/metrics, customer CRUD, CDC delivery to
Redis, and dead-letter handling:

```powershell
.\scripts\test-cdc-e2e.ps1
```

Debezium snapshots `public.customers` on its first start and streams changes to
`cdc.public.customers`. Spring Boot stores each customer as JSON at
`customer:<id>` in Redis. The listener acknowledges a Kafka event only after
the Redis operation succeeds; failed events are retried.

## Make and verify changes

The SQL script updates the seeded customer, creates and updates another
customer, then deletes that customer:

```powershell
Get-Content .\scripts\demo-data.sql | docker compose -f .\compose.yaml exec -T postgres psql -U cdc_user -d cdc_demo
```

Allow a moment for the events to flow, then inspect Redis:

```powershell
docker compose -f .\compose.yaml exec redis redis-cli GET customer:1
docker compose -f .\compose.yaml exec redis redis-cli EXISTS customer:2
```

The first command returns Ada's updated JSON record. The second returns `0`,
because the create/update/delete events for customer 2 leave no Redis key.
Captured Kafka events can be inspected with:

```powershell
docker compose -f .\compose.yaml exec kafka kafka-console-consumer --bootstrap-server kafka:9092 --topic cdc.public.customers --from-beginning
```

Run the Spring Boot unit tests locally with:

```powershell
Set-Location .\consumer
mvn test
```

Stop the stack and preserve data with `docker compose -f .\compose.yaml down`.
To reset the demo databases and start from a clean snapshot, run
`docker compose -f .\compose.yaml down -v`.

The credentials and plaintext ports in this compose file are for local
development only. Do not expose this setup to an untrusted network.
