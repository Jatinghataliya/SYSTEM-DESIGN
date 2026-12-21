$ErrorActionPreference = "Stop"
. "$PSScriptRoot\Import-LocalEnv.ps1" -NonSecretOnly
. "$PSScriptRoot\Import-VaultAppRole.ps1" -Service "otp-cdc-connector"

$vaultAddress = $env:VAULT_URI.TrimEnd("/")
if ([string]::IsNullOrWhiteSpace($vaultAddress)) {
    throw "VAULT_URI must be configured."
}
try {
    $vaultLogin = Invoke-RestMethod -Uri "$vaultAddress/v1/auth/approle/login" `
        -Method Post -ContentType "application/json" -Body (@{
            role_id = $env:VAULT_ROLE_ID
            secret_id = $env:VAULT_SECRET_ID
        } | ConvertTo-Json -Compress)
    $vaultHeaders = @{ "X-Vault-Token" = $vaultLogin.auth.client_token }
    $cdcSecret = Invoke-RestMethod -Uri "$vaultAddress/v1/secret/data/local/infrastructure/postgres-cdc" `
        -Headers $vaultHeaders -Method Get
} catch {
    throw "Could not authenticate to Vault or read the CDC connector secret. Check AppRole setup and Vault availability."
}
if ([string]::IsNullOrWhiteSpace($cdcSecret.data.data.OTP_CDC_PASSWORD)) {
    throw "Vault CDC connector secret is missing its database password."
}

$privateDirectory = Join-Path (Split-Path -Parent $PSScriptRoot) "infra\local\vault\private"
$connectorSecretFile = Join-Path $privateDirectory "otp-cdc.properties"
$identity = [System.Security.Principal.WindowsIdentity]::GetCurrent().Name
& icacls.exe $privateDirectory /inheritance:r /grant:r "${identity}:(OI)(CI)F" | Out-Null
if ($LASTEXITCODE -ne 0) {
    throw "Could not restrict permissions on local connector secret directory."
}
[System.IO.File]::WriteAllText(
    $connectorSecretFile,
    "password=$($cdcSecret.data.data.OTP_CDC_PASSWORD)`n",
    (New-Object System.Text.UTF8Encoding($false)))
& icacls.exe $connectorSecretFile /inheritance:r /grant:r "${identity}:F" | Out-Null
if ($LASTEXITCODE -ne 0) {
    throw "Could not restrict permissions on the local connector secret file."
}

$connectUrl = if ([string]::IsNullOrWhiteSpace($env:KAFKA_CONNECT_URL)) {
    "http://localhost:8083"
} else {
    $env:KAFKA_CONNECT_URL.TrimEnd("/")
}
$connectorName = "otp-management-outbox"
$ready = $false
for ($attempt = 0; $attempt -lt 30; $attempt++) {
    try {
        $null = Invoke-RestMethod -Uri "$connectUrl/connectors" -Method Get
        $ready = $true
        break
    } catch {
        Start-Sleep -Seconds 2
    }
}
if (-not $ready) {
    throw "Kafka Connect did not become ready at $connectUrl."
}

$config = @{
    "connector.class" = "io.debezium.connector.postgresql.PostgresConnector"
    "database.hostname" = "postgres"
    "database.port" = "5432"
    "database.user" = "otp_cdc"
    "database.password" = '${file:/vault-secrets/otp-cdc.properties:password}'
    "database.dbname" = "otp_management"
    "topic.prefix" = "otp"
    "plugin.name" = "pgoutput"
    "slot.name" = "otp_management_outbox_slot"
    "slot.drop.on.stop" = "false"
    "publication.name" = "otp_management_outbox_publication"
    "publication.autocreate.mode" = "disabled"
    "snapshot.mode" = "initial"
    "table.include.list" = "otp_management.otp_outbox"
    "tombstones.on.delete" = "false"
    "include.schema.changes" = "false"
    "heartbeat.interval.ms" = "10000"
}
$body = $config | ConvertTo-Json -Depth 5

try {
    $null = Invoke-RestMethod -Uri "$connectUrl/connectors" `
        -Method Post -ContentType "application/json" -Body (@{
            name = $connectorName
            config = $config
        } | ConvertTo-Json -Depth 5)
} catch {
    $statusCode = 0
    if ($_.Exception.Response -and $_.Exception.Response.StatusCode) {
        $statusCode = [int]$_.Exception.Response.StatusCode
    }
    if ($statusCode -ne 409) {
        throw
    }
    $null = Invoke-RestMethod -Uri "$connectUrl/connectors/$connectorName/config" `
        -Method Put -ContentType "application/json" -Body $body
}

$connectorStatus = $null
for ($attempt = 0; $attempt -lt 60; $attempt++) {
    try {
        $connectorStatus = Invoke-RestMethod -Uri "$connectUrl/connectors/$connectorName/status" -Method Get
        if ($connectorStatus.connector.state -eq "RUNNING" -and
                $connectorStatus.tasks.Count -gt 0 -and
                $connectorStatus.tasks[0].state -eq "RUNNING") {
            break
        }
    } catch {
        Start-Sleep -Seconds 2
    }
    Start-Sleep -Seconds 2
}

if (-not $connectorStatus -or
        $connectorStatus.connector.state -ne "RUNNING" -or
        $connectorStatus.tasks.Count -eq 0 -or
        $connectorStatus.tasks[0].state -ne "RUNNING") {
    $connectorState = if ($connectorStatus) { $connectorStatus.connector.state } else { "UNKNOWN" }
    $taskState = if ($connectorStatus -and $connectorStatus.tasks.Count -gt 0) {
        $connectorStatus.tasks[0].state
    } else {
        "MISSING"
    }
    throw "Debezium connector did not start (connector=$connectorState, task=$taskState). Check Kafka Connect logs."
}

Write-Output "Debezium connector '$connectorName' and its task are RUNNING."
