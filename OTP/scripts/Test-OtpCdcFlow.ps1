$ErrorActionPreference = "Stop"
. "$PSScriptRoot\Import-LocalEnv.ps1"

$projectRoot = Split-Path -Parent $PSScriptRoot
$composeFile = Join-Path $projectRoot "infra\local\docker-compose.yml"
$seedFile = Join-Path $projectRoot "infra\local\postgres\seed-local-tenant.sql"
$composeArgs = @(
    "compose", "--env-file", (Join-Path $projectRoot ".env"),
    "-f", $composeFile
)
$keycloakBase = if ([string]::IsNullOrWhiteSpace($env:KEYCLOAK_URL)) {
    "http://localhost:8084"
} else {
    $env:KEYCLOAK_URL.TrimEnd("/")
}
$issuer = "$keycloakBase/realms/otp-local"
$testUsername = "otp-local-test"
$tenantId = "11111111-1111-4111-8111-111111111111"

function Wait-ForEndpoint([string]$Uri, [int]$Attempts = 60) {
    for ($attempt = 0; $attempt -lt $Attempts; $attempt++) {
        try {
            return Invoke-RestMethod -Uri $Uri -Method Get
        } catch {
            Start-Sleep -Seconds 2
        }
    }
    throw "Endpoint did not become ready: $Uri"
}

function Invoke-LocalSql([string]$Database, [string]$Query) {
    $arguments = $composeArgs + @(
        "exec", "-T", "postgres", "psql",
        "-v", "ON_ERROR_STOP=1", "-U", "postgres", "-d", $Database,
        "-t", "-A", "-c", $Query
    )
    $result = & docker @arguments
    if ($LASTEXITCODE -ne 0) {
        throw "PostgreSQL query failed for database '$Database'."
    }
    return ($result -join "").Trim()
}

$null = Wait-ForEndpoint "$issuer/.well-known/openid-configuration"
$null = Wait-ForEndpoint "http://localhost:8081/actuator/health"
$null = Wait-ForEndpoint "http://localhost:8082/actuator/health"
$connector = Invoke-RestMethod -Uri "http://localhost:8083/connectors/otp-management-outbox/status"
if ($connector.connector.state -ne "RUNNING" -or
        $connector.tasks.Count -eq 0 -or
        $connector.tasks[0].state -ne "RUNNING") {
    throw "The otp-management-outbox connector and its task must be RUNNING."
}

$seedArgs = $composeArgs + @(
    "exec", "-T", "postgres", "psql",
    "-v", "ON_ERROR_STOP=1", "-U", "postgres", "-d", "otp_management"
)
Get-Content -LiteralPath $seedFile -Raw | & docker @seedArgs
if ($LASTEXITCODE -ne 0) {
    throw "Could not seed the local tenant and OTP policy."
}

$adminToken = Invoke-RestMethod `
    -Uri "$keycloakBase/realms/master/protocol/openid-connect/token" `
    -Method Post `
    -ContentType "application/x-www-form-urlencoded" `
    -Body @{
        grant_type = "password"
        client_id = "admin-cli"
        username = $env:KEYCLOAK_ADMIN_USERNAME
        password = $env:KEYCLOAK_ADMIN_PASSWORD
    }
$adminHeaders = @{ Authorization = "Bearer $($adminToken.access_token)" }
$clients = Invoke-RestMethod `
    -Uri "$keycloakBase/admin/realms/otp-local/clients?clientId=otp-local-cli" `
    -Headers $adminHeaders -Method Get
$client = $null
foreach ($candidate in $clients) {
    if ($candidate.clientId -eq "otp-local-cli") {
        $client = $candidate
        break
    }
}
if (-not $client) {
    throw "The otp-local-cli client is missing from the local realm."
}

$clientScopesUri = "$keycloakBase/admin/realms/otp-local/client-scopes"
$clientScopes = Invoke-RestMethod -Uri $clientScopesUri -Headers $adminHeaders -Method Get
foreach ($scopeName in @("otp.create", "otp.verify")) {
    $scope = $null
    foreach ($candidate in $clientScopes) {
        if ($candidate.name -eq $scopeName) {
            $scope = $candidate
            break
        }
    }
    if (-not $scope) {
        $newScope = @{
            name = $scopeName
            protocol = "openid-connect"
            attributes = @{
                "consent.screen.text" = ""
                "display.on.consent.screen" = "false"
                "include.in.token.scope" = "true"
            }
        }
        Invoke-RestMethod -Uri $clientScopesUri -Headers $adminHeaders -Method Post `
            -ContentType "application/json" -Body ($newScope | ConvertTo-Json -Depth 5) | Out-Null
        $clientScopes = Invoke-RestMethod -Uri $clientScopesUri -Headers $adminHeaders -Method Get
        foreach ($candidate in $clientScopes) {
            if ($candidate.name -eq $scopeName) {
                $scope = $candidate
                break
            }
        }
    }
    if (-not $scope) {
        throw "Could not create or locate OIDC scope '$scopeName'."
    }

    $defaultScopesUri = "$keycloakBase/admin/realms/otp-local/clients/$($client.id)/default-client-scopes"
    $defaultScopes = Invoke-RestMethod -Uri $defaultScopesUri -Headers $adminHeaders -Method Get
    $scopeAttached = $false
    foreach ($candidate in $defaultScopes) {
        if ($candidate.id -eq $scope.id) {
            $scopeAttached = $true
            break
        }
    }
    if (-not $scopeAttached) {
        Invoke-RestMethod `
            -Uri "$defaultScopesUri/$($scope.id)" `
            -Headers $adminHeaders -Method Put | Out-Null
    }
}

$profileUri = "$keycloakBase/admin/realms/otp-local/users/profile"
$userProfile = Invoke-RestMethod -Uri $profileUri -Headers $adminHeaders -Method Get
$tenantAttributeExists = $false
foreach ($attribute in $userProfile.attributes) {
    if ($attribute.name -eq "tenant_id") {
        $tenantAttributeExists = $true
        break
    }
}
if (-not $tenantAttributeExists) {
    $tenantAttribute = @{
        name = "tenant_id"
        displayName = "Tenant ID"
        validations = @{ length = @{ min = 36; max = 36 } }
        permissions = @{ view = @("admin"); edit = @("admin") }
        multivalued = $false
    }
    $userProfile.attributes = @($userProfile.attributes) + @($tenantAttribute)
    Invoke-RestMethod -Uri $profileUri -Headers $adminHeaders -Method Put `
        -ContentType "application/json" -Body ($userProfile | ConvertTo-Json -Depth 20) | Out-Null
}

$usersUri = "$keycloakBase/admin/realms/otp-local/users?username=$testUsername&exact=true"
$users = Invoke-RestMethod -Uri $usersUri -Headers $adminHeaders -Method Get
$user = $null
foreach ($candidate in $users) {
    if ($candidate.username -eq $testUsername) {
        $user = $candidate
        break
    }
}
if (-not $user) {
    $newUser = @{
        username = $testUsername
        enabled = $true
        email = "otp-local-test@example.invalid"
        emailVerified = $true
        firstName = "Local"
        lastName = "CDC Test"
        attributes = @{ tenant_id = @($tenantId) }
    }
    Invoke-RestMethod -Uri "$keycloakBase/admin/realms/otp-local/users" `
        -Headers $adminHeaders -Method Post -ContentType "application/json" `
        -Body ($newUser | ConvertTo-Json -Depth 5) | Out-Null
    $users = Invoke-RestMethod -Uri $usersUri -Headers $adminHeaders -Method Get
    foreach ($candidate in $users) {
        if ($candidate.username -eq $testUsername) {
            $user = $candidate
            break
        }
    }
}
if (-not $user) {
    throw "Could not create or locate the local OIDC test user."
}

$userUpdate = @{
    enabled = $true
    email = "otp-local-test@example.invalid"
    emailVerified = $true
    firstName = "Local"
    lastName = "CDC Test"
    attributes = @{ tenant_id = @($tenantId) }
}
Invoke-RestMethod -Uri "$keycloakBase/admin/realms/otp-local/users/$($user.id)" `
    -Headers $adminHeaders -Method Put -ContentType "application/json" `
    -Body ($userUpdate | ConvertTo-Json -Depth 5) | Out-Null

$randomBytes = New-Object byte[] 32
$randomGenerator = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try {
    $randomGenerator.GetBytes($randomBytes)
} finally {
    $randomGenerator.Dispose()
}
$testPassword = [Convert]::ToBase64String($randomBytes).TrimEnd("=").Replace("+", "X").Replace("/", "Y")
$credential = @{
    type = "password"
    value = $testPassword
    temporary = $false
}
Invoke-RestMethod -Uri "$keycloakBase/admin/realms/otp-local/users/$($user.id)/reset-password" `
    -Headers $adminHeaders -Method Put -ContentType "application/json" `
    -Body ($credential | ConvertTo-Json -Depth 3) | Out-Null

$userToken = Invoke-RestMethod `
    -Uri "$issuer/protocol/openid-connect/token" `
    -Method Post `
    -ContentType "application/x-www-form-urlencoded" `
    -Body @{
        grant_type = "password"
        client_id = "otp-local-cli"
        username = $testUsername
        password = $testPassword
    }

$idempotencyKey = [Guid]::NewGuid().ToString()
$request = @{
    userReference = "local-cdc-" + [Guid]::NewGuid().ToString()
    purpose = "LOGIN"
    channel = "SMS"
    destination = "+15555550199"
}
$challenge = Invoke-RestMethod `
    -Uri "http://localhost:8081/api/v1/challenges" `
    -Method Post `
    -Headers @{
        Authorization = "Bearer $($userToken.access_token)"
        "Idempotency-Key" = $idempotencyKey
    } `
    -ContentType "application/json" `
    -Body ($request | ConvertTo-Json -Depth 3)

$eventId = ""
$outboxQuery = "SELECT event_id FROM otp_management.otp_outbox WHERE aggregate_id = '$($challenge.challengeId)'::uuid"
for ($attempt = 0; $attempt -lt 30 -and -not $eventId; $attempt++) {
    $eventId = Invoke-LocalSql "otp_management" $outboxQuery
    if (-not $eventId) {
        Start-Sleep -Seconds 1
    }
}
if (-not $eventId) {
    throw "Challenge $($challenge.challengeId) did not create an outbox event."
}

$deliveryStatus = ""
$deliveryQuery = "SELECT status FROM delivery.delivery_events WHERE event_id = '$eventId'::uuid"
for ($attempt = 0; $attempt -lt 90; $attempt++) {
    $deliveryStatus = Invoke-LocalSql "otp_delivery" $deliveryQuery
    if ($deliveryStatus -eq "DELIVERED") {
        break
    }
    if ($deliveryStatus -eq "FAILED") {
        throw "Delivery recorded the outbox event as FAILED."
    }
    Start-Sleep -Seconds 1
}
if ($deliveryStatus -ne "DELIVERED") {
    throw "Outbox event $eventId did not reach DELIVERED state (status='$deliveryStatus')."
}

Write-Output "CDC flow passed: challenge=$($challenge.challengeId), event=$eventId, delivery=$deliveryStatus."
