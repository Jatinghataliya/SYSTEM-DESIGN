$ErrorActionPreference = "Stop"

$projectRoot = Split-Path -Parent $PSScriptRoot
$environmentFile = Join-Path $projectRoot ".env"
$vaultDirectory = Join-Path $projectRoot "infra\local\vault"
$privateDirectory = Join-Path $vaultDirectory "private"
if (-not (Test-Path -LiteralPath $environmentFile)) {
    throw "Copy .env.example to .env and configure local values first."
}

$localValues = @{}
foreach ($line in Get-Content -LiteralPath $environmentFile) {
    $trimmed = $line.Trim()
    if (-not $trimmed -or $trimmed.StartsWith("#")) {
        continue
    }

    $separator = $trimmed.IndexOf("=")
    if ($separator -le 0) {
        throw "Invalid .env entry."
    }
    $name = $trimmed.Substring(0, $separator).Trim()
    $value = $trimmed.Substring($separator + 1).Trim()
    if ($value.Length -ge 2 -and
            (($value.StartsWith('"') -and $value.EndsWith('"')) -or
             ($value.StartsWith("'") -and $value.EndsWith("'")))) {
        $value = $value.Substring(1, $value.Length - 2)
    }
    $localValues[$name] = $value
}

$vaultAddress = if ([string]::IsNullOrWhiteSpace($env:VAULT_URI)) {
    if ([string]::IsNullOrWhiteSpace($localValues["VAULT_ADDR"])) {
        "http://localhost:8200"
    } else {
        $localValues["VAULT_ADDR"].TrimEnd("/")
    }
} else {
    $env:VAULT_URI.TrimEnd("/")
}
$adminToken = if (-not [string]::IsNullOrWhiteSpace($env:VAULT_TOKEN)) {
    $env:VAULT_TOKEN
} else {
    $localValues["VAULT_DEV_ROOT_TOKEN_ID"]
}
if ([string]::IsNullOrWhiteSpace($adminToken) -or
        $adminToken -like "REPLACE_WITH_*") {
    throw "Set VAULT_DEV_ROOT_TOKEN_ID in .env or provide an operator VAULT_TOKEN."
}

function Invoke-VaultRequest(
    [string]$Method,
    [string]$Path,
    [object]$Body = $null,
    [switch]$AllowNotFound) {
    $headers = @{ "X-Vault-Token" = $adminToken }
    $parameters = @{
        Uri = "$vaultAddress/v1/$Path"
        Method = $Method
        Headers = $headers
        TimeoutSec = 10
    }
    if ($null -ne $Body) {
        $parameters.ContentType = "application/json"
        $parameters.Body = $Body | ConvertTo-Json -Depth 20 -Compress
    }
    try {
        return Invoke-RestMethod @parameters
    } catch {
        if ($AllowNotFound -and $_.Exception.Response -and
                [int]$_.Exception.Response.StatusCode -eq 404) {
            return $null
        }
        throw "Vault request failed ($Method $Path). Check Vault status, TLS, token permissions, and configuration."
    }
}

function Protect-PrivateDirectory([string]$Path) {
    New-Item -ItemType Directory -Path $Path -Force | Out-Null
    $identity = [System.Security.Principal.WindowsIdentity]::GetCurrent().Name
    & icacls.exe $Path /inheritance:r /grant:r "${identity}:(OI)(CI)F" | Out-Null
    if ($LASTEXITCODE -ne 0) {
        throw "Could not restrict permissions on the local AppRole credential directory."
    }
}

function Write-AppRoleCredentials([string]$FileName, [string]$RoleId, [string]$SecretId) {
    $path = Join-Path $privateDirectory $FileName
    $content = "VAULT_ROLE_ID=$RoleId`nVAULT_SECRET_ID=$SecretId`n"
    [System.IO.File]::WriteAllText(
        $path, $content, (New-Object System.Text.UTF8Encoding($false)))
    $identity = [System.Security.Principal.WindowsIdentity]::GetCurrent().Name
    & icacls.exe $path /inheritance:r /grant:r "${identity}:F" | Out-Null
    if ($LASTEXITCODE -ne 0) {
        throw "Could not restrict permissions on generated AppRole credentials."
    }
}

function Write-KvV2Secret([string]$Path, [hashtable]$Values) {
    Invoke-VaultRequest -Method POST -Path "secret/data/$Path" -Body @{ data = $Values } | Out-Null
}

function Configure-AppRole([string]$RoleName, [string]$PolicyName, [string]$CredentialFile) {
    $rolePath = "auth/approle/role/$RoleName"
    Invoke-VaultRequest -Method POST -Path $rolePath -Body @{
        token_policies = @($PolicyName)
        token_ttl = "30m"
        token_max_ttl = "2h"
        token_type = "service"
        secret_id_ttl = "24h"
        secret_id_num_uses = 0
        bind_secret_id = $true
    } | Out-Null
    $roleIdResponse = Invoke-VaultRequest -Method GET -Path "$rolePath/role-id"
    $secretIdResponse = Invoke-VaultRequest -Method POST -Path "$rolePath/secret-id" -Body @{}
    if ([string]::IsNullOrWhiteSpace($roleIdResponse.data.role_id) -or
            [string]::IsNullOrWhiteSpace($secretIdResponse.data.secret_id)) {
        throw "Vault did not return credentials for AppRole '$RoleName'."
    }
    Write-AppRoleCredentials `
        -FileName $CredentialFile `
        -RoleId $roleIdResponse.data.role_id `
        -SecretId $secretIdResponse.data.secret_id
}

$ready = $false
for ($attempt = 0; $attempt -lt 30; $attempt++) {
    try {
        $null = Invoke-RestMethod -Uri "$vaultAddress/v1/sys/health" -Method Get -TimeoutSec 5
        $ready = $true
        break
    } catch {
        Start-Sleep -Seconds 2
    }
}
if (-not $ready) {
    throw "Vault did not become available at $vaultAddress."
}

$mounts = Invoke-VaultRequest -Method GET -Path "sys/mounts"
if (-not $mounts.PSObject.Properties["secret/"]) {
    Invoke-VaultRequest -Method POST -Path "sys/mounts/secret" -Body @{
        type = "kv"
        options = @{ version = "2" }
    } | Out-Null
} elseif ($mounts.'secret/'.type -ne "kv" -or $mounts.'secret/'.options.version -ne "2") {
    throw "Vault's 'secret/' mount exists but is not KV v2."
}

$authMethods = Invoke-VaultRequest -Method GET -Path "sys/auth"
if (-not $authMethods.PSObject.Properties["approle/"]) {
    Invoke-VaultRequest -Method POST -Path "sys/auth/approle" -Body @{ type = "approle" } | Out-Null
}

$policies = @{
    "otp-management-service" = Join-Path $vaultDirectory "policies\otp-management.hcl"
    "delivery-service" = Join-Path $vaultDirectory "policies\delivery-service.hcl"
    "otp-cdc-connector" = Join-Path $vaultDirectory "policies\otp-cdc-connector.hcl"
}
foreach ($policyName in $policies.Keys) {
    $policy = Get-Content -LiteralPath $policies[$policyName] -Raw
    Invoke-VaultRequest -Method PUT -Path "sys/policies/acl/$policyName" -Body @{
        policy = $policy
    } | Out-Null
}

$auditDevices = Invoke-VaultRequest -Method GET -Path "sys/audit"
if (-not $auditDevices.PSObject.Properties["file/"]) {
    Invoke-VaultRequest -Method POST -Path "sys/audit/file" -Body @{
        type = "file"
        options = @{
            file_path = "/vault/file/audit.log"
            log_raw = "false"
        }
    } | Out-Null
}

$requiredNames = @(
    "POSTGRES_ADMIN_PASSWORD", "KEYCLOAK_ADMIN_USERNAME", "KEYCLOAK_ADMIN_PASSWORD",
    "OTP_DB_USERNAME", "OTP_DB_PASSWORD", "OTP_FLYWAY_USERNAME", "OTP_FLYWAY_PASSWORD",
    "OTP_CDC_PASSWORD", "OTP_HMAC_KEY_ID", "OTP_HMAC_KEY_BASE64", "OTP_SCOPE_KEY_BASE64",
    "OTP_LOCAL_KEK_BASE64", "OTP_LOCAL_ENCRYPTION_KEY_ID",
    "DELIVERY_DB_USERNAME", "DELIVERY_DB_PASSWORD", "DELIVERY_FLYWAY_USERNAME",
    "DELIVERY_FLYWAY_PASSWORD"
)
foreach ($name in $requiredNames) {
    if ([string]::IsNullOrWhiteSpace($localValues[$name]) -or
            $localValues[$name] -like "REPLACE_WITH_*") {
        throw "Required local provisioning value '$name' is missing or still a placeholder."
    }
}

Write-KvV2Secret -Path "local/otp-management-service" -Values @{
    OTP_DB_USERNAME = $localValues["OTP_DB_USERNAME"]
    OTP_DB_PASSWORD = $localValues["OTP_DB_PASSWORD"]
    OTP_FLYWAY_USERNAME = $localValues["OTP_FLYWAY_USERNAME"]
    OTP_FLYWAY_PASSWORD = $localValues["OTP_FLYWAY_PASSWORD"]
    OTP_HMAC_KEY_ID = $localValues["OTP_HMAC_KEY_ID"]
    OTP_HMAC_KEY_BASE64 = $localValues["OTP_HMAC_KEY_BASE64"]
    OTP_SCOPE_KEY_BASE64 = $localValues["OTP_SCOPE_KEY_BASE64"]
    OTP_LOCAL_KEK_BASE64 = $localValues["OTP_LOCAL_KEK_BASE64"]
    OTP_LOCAL_ENCRYPTION_KEY_ID = $localValues["OTP_LOCAL_ENCRYPTION_KEY_ID"]
}
Write-KvV2Secret -Path "local/delivery-service" -Values @{
    DELIVERY_DB_USERNAME = $localValues["DELIVERY_DB_USERNAME"]
    DELIVERY_DB_PASSWORD = $localValues["DELIVERY_DB_PASSWORD"]
    DELIVERY_FLYWAY_USERNAME = $localValues["DELIVERY_FLYWAY_USERNAME"]
    DELIVERY_FLYWAY_PASSWORD = $localValues["DELIVERY_FLYWAY_PASSWORD"]
    OTP_LOCAL_KEK_BASE64 = $localValues["OTP_LOCAL_KEK_BASE64"]
    OTP_LOCAL_ENCRYPTION_KEY_ID = $localValues["OTP_LOCAL_ENCRYPTION_KEY_ID"]
}
Write-KvV2Secret -Path "local/infrastructure/postgres-cdc" -Values @{
    OTP_CDC_USERNAME = "otp_cdc"
    OTP_CDC_PASSWORD = $localValues["OTP_CDC_PASSWORD"]
}
Write-KvV2Secret -Path "local/infrastructure/postgres-bootstrap" -Values @{
    POSTGRES_ADMIN_USERNAME = "postgres"
    POSTGRES_ADMIN_PASSWORD = $localValues["POSTGRES_ADMIN_PASSWORD"]
}
Write-KvV2Secret -Path "local/infrastructure/keycloak-bootstrap" -Values @{
    KEYCLOAK_ADMIN_USERNAME = $localValues["KEYCLOAK_ADMIN_USERNAME"]
    KEYCLOAK_ADMIN_PASSWORD = $localValues["KEYCLOAK_ADMIN_PASSWORD"]
}

Protect-PrivateDirectory -Path $privateDirectory
Configure-AppRole `
    -RoleName "otp-management-service" `
    -PolicyName "otp-management-service" `
    -CredentialFile "otp-management-service.env"
Configure-AppRole `
    -RoleName "delivery-service" `
    -PolicyName "delivery-service" `
    -CredentialFile "delivery-service.env"
Configure-AppRole `
    -RoleName "otp-cdc-connector" `
    -PolicyName "otp-cdc-connector" `
    -CredentialFile "otp-cdc-connector.env"

Write-Output "Vault KV v2, audit device, service policies, and AppRoles are configured."
Write-Output "Generated AppRole credentials are stored in the ignored, ACL-restricted local directory."
