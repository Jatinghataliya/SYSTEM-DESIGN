param(
    [Parameter(Mandatory = $true)]
    [ValidateSet("otp-management-service", "delivery-service", "otp-cdc-connector")]
    [string]$Service
)

$ErrorActionPreference = "Stop"
$projectRoot = Split-Path -Parent $PSScriptRoot
$credentialsFile = Join-Path $projectRoot "infra\local\vault\private\$Service.env"
if (-not (Test-Path -LiteralPath $credentialsFile)) {
    throw "Run Initialize-LocalVault.ps1 before importing the service AppRole."
}

$credentials = @{}
foreach ($line in Get-Content -LiteralPath $credentialsFile) {
    $separator = $line.IndexOf("=")
    if ($separator -le 0) {
        throw "Invalid local AppRole credential file."
    }
    $credentials[$line.Substring(0, $separator)] = $line.Substring($separator + 1)
}
foreach ($name in @("VAULT_ROLE_ID", "VAULT_SECRET_ID")) {
    if ([string]::IsNullOrWhiteSpace($credentials[$name])) {
        throw "Local AppRole credential file is missing required values."
    }
    Set-Item -Path ("Env:" + $name) -Value $credentials[$name]
}

if ([string]::IsNullOrWhiteSpace($env:VAULT_URI)) {
    if ([string]::IsNullOrWhiteSpace($env:VAULT_ADDR)) {
        $env:VAULT_URI = "http://localhost:8200"
    } else {
        $env:VAULT_URI = $env:VAULT_ADDR
    }
}
Write-Output "Imported AppRole credentials for '$Service' into this PowerShell process."
