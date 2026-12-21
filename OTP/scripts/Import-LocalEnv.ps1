param(
    [switch]$NonSecretOnly,
    [switch]$IncludeVaultAdminToken
)

$ErrorActionPreference = "Stop"

$projectRoot = Split-Path -Parent $PSScriptRoot
$environmentFile = Join-Path $projectRoot ".env"
if (-not (Test-Path -LiteralPath $environmentFile)) {
    throw "Copy .env.example to .env and configure local values first."
}

$imported = 0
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
    if ($name -eq "VAULT_DEV_ROOT_TOKEN_ID" -and -not $IncludeVaultAdminToken) {
        continue
    }
    if ($NonSecretOnly -and
            $name -match "(PASSWORD|PASSWD|SECRET|TOKEN|KEY_BASE64|USERNAME)") {
        continue
    }
    if ($value.Length -ge 2 -and
            (($value.StartsWith('"') -and $value.EndsWith('"')) -or
             ($value.StartsWith("'") -and $value.EndsWith("'")))) {
        $value = $value.Substring(1, $value.Length - 2)
    }
    if ($name -notmatch '^[A-Za-z_][A-Za-z0-9_]*$') {
        throw "Invalid environment variable name in .env."
    }

    Set-Item -Path ("Env:" + $name) -Value $value
    $imported++
}

Write-Output "Imported $imported local environment values."
