$ErrorActionPreference = 'Stop'
$composeFile = [System.IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..\compose.yaml'))

function Get-RedisCustomer {
    param([long]$CustomerId)

    $result = & docker compose -f $composeFile exec -T redis redis-cli --raw GET "customer:$CustomerId"
    if ($LASTEXITCODE -ne 0) {
        throw "Could not read customer:$CustomerId from Redis."
    }

    $json = [string]::Join("`n", @($result)).Trim()
    if ([string]::IsNullOrWhiteSpace($json)) {
        return $null
    }
    return $json | ConvertFrom-Json
}

function Wait-ForRedisCustomer {
    param(
        [long]$CustomerId,
        [string]$ExpectedName
    )

    $deadline = (Get-Date).AddSeconds(30)
    while ((Get-Date) -lt $deadline) {
        $customer = Get-RedisCustomer -CustomerId $CustomerId
        if ($customer -and $customer.name -eq $ExpectedName) {
            return
        }
        Start-Sleep -Seconds 1
    }
    throw "CDC did not update customer:$CustomerId in Redis to '$ExpectedName' within 30 seconds."
}

function Wait-ForRedisDeletion {
    param([long]$CustomerId)

    $deadline = (Get-Date).AddSeconds(30)
    while ((Get-Date) -lt $deadline) {
        $result = & docker compose -f $composeFile exec -T redis redis-cli EXISTS "customer:$CustomerId"
        if ($LASTEXITCODE -ne 0) {
            throw "Could not check customer:$CustomerId in Redis."
        }
        if ([string]::Join('', @($result)).Trim() -eq '0') {
            return
        }
        Start-Sleep -Seconds 1
    }
    throw "CDC did not delete customer:$CustomerId from Redis within 30 seconds."
}

$health = Invoke-RestMethod -Uri 'http://localhost:8080/actuator/health' -TimeoutSec 10
if ($health.status -ne 'UP') {
    throw "Application health is '$($health.status)', expected 'UP'."
}

$prometheus = Invoke-WebRequest -Uri 'http://localhost:8080/actuator/prometheus' -TimeoutSec 10
if ($prometheus.StatusCode -ne 200 -or $prometheus.Content -notmatch 'jvm_memory_used_bytes') {
    throw 'Prometheus metrics endpoint did not return JVM metrics.'
}

$runId = [guid]::NewGuid().ToString('N')
$email = "cdc-e2e-$runId@example.com"
$customerId = $null
$deleteRequested = $false

try {
    $created = Invoke-RestMethod -Method Post `
        -Uri 'http://localhost:8080/api/customers' `
        -ContentType 'application/json' `
        -Body (@{ name = 'CDC E2E created'; email = $email } | ConvertTo-Json)
    $customerId = [long]$created.id

    $read = Invoke-RestMethod -Uri "http://localhost:8080/api/customers/$customerId"
    if ($read.email -ne $email) {
        throw 'Customer API read-back did not match the created customer.'
    }
    Wait-ForRedisCustomer -CustomerId $customerId -ExpectedName 'CDC E2E created'

    $updated = Invoke-RestMethod -Method Put `
        -Uri "http://localhost:8080/api/customers/$customerId" `
        -ContentType 'application/json' `
        -Body (@{ name = 'CDC E2E updated'; email = $email } | ConvertTo-Json)
    if ($updated.name -ne 'CDC E2E updated') {
        throw 'Customer API did not return the updated customer.'
    }
    Wait-ForRedisCustomer -CustomerId $customerId -ExpectedName 'CDC E2E updated'

    Invoke-RestMethod -Method Delete -Uri "http://localhost:8080/api/customers/$customerId" | Out-Null
    $deleteRequested = $true
    Wait-ForRedisDeletion -CustomerId $customerId
}
finally {
    if ($customerId -and -not $deleteRequested) {
        Invoke-RestMethod -Method Delete -Uri "http://localhost:8080/api/customers/$customerId" | Out-Null
    }
}

$poisonRecord = "{`"testId`":`"$runId`"}"
$poisonRecord | docker compose -f $composeFile exec -T kafka kafka-console-producer `
    --bootstrap-server kafka:9092 `
    --topic cdc.public.customers
if ($LASTEXITCODE -ne 0) {
    throw 'Could not publish the poison event for the dead-letter test.'
}

$dltDeadline = (Get-Date).AddSeconds(30)
$dltFound = $false
while ((Get-Date) -lt $dltDeadline -and -not $dltFound) {
    $messages = & docker compose -f $composeFile exec -T kafka kafka-console-consumer `
        --bootstrap-server kafka:9092 `
        --topic cdc.public.customers.DLT `
        --from-beginning `
        --timeout-ms 2000 2>$null
    if ($LASTEXITCODE -ne 0) {
        throw 'Could not read the dead-letter topic.'
    }
    $dltFound = [string]::Join("`n", @($messages)).Contains($runId)
}
if (-not $dltFound) {
    throw 'The poison event was not published to the dead-letter topic within 30 seconds.'
}

Write-Output 'PASS: health, Prometheus metrics, customer CRUD, CDC-to-Redis, and dead-letter handling.'
