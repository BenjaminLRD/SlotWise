<#
.SYNOPSIS
  Creates ".env" from ".env.example" with a freshly generated database password. Never overwrites an existing file.

.DESCRIPTION
  The password is 32 random letters and digits from the operating system's cryptographic random number generator.
  It is written only to ".env" (git-ignored) and is never printed. To rotate it later, see docs/deployment.md.

    .\scripts\init-env.ps1             # create .env if it does not exist
    .\scripts\init-env.ps1 -Force      # replace an existing .env (the OLD password stays valid inside an existing database volume!)
    .\scripts\init-env.ps1 -Path .\prod.env
#>
param(
    [string] $Path = '',
    [switch] $Force
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
if (-not $Path) { $Path = Join-Path $root '.env' }
$template = Join-Path $root '.env.example'

if (-not (Test-Path $template)) { throw "Template not found: $template" }
if ((Test-Path $Path) -and -not $Force) {
    Write-Host "$Path already exists: left unchanged. Use -Force to replace it (a database volume created with the old password keeps the old password)."
    exit 0
}

$alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789'.ToCharArray()
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()   # works in Windows PowerShell 5.1 and PowerShell 7
$limit = 256 - (256 % $alphabet.Length)                               # reject biased values so every character is equally likely
$chars = New-Object System.Collections.Generic.List[char]
$buffer = New-Object byte[] 64
while ($chars.Count -lt 32) {
    $rng.GetBytes($buffer)
    foreach ($b in $buffer) {
        if ($b -lt $limit -and $chars.Count -lt 32) { $chars.Add($alphabet[$b % $alphabet.Length]) }
    }
}
$rng.Dispose()
$password = -join $chars

$content = (Get-Content $template -Raw) -replace '(?m)^SLOTWISE_DB_PASSWORD=.*$', "SLOTWISE_DB_PASSWORD=$password"
# no BOM: Docker Compose and Spring both read this file
[System.IO.File]::WriteAllText($Path, $content, (New-Object System.Text.UTF8Encoding($false)))

Write-Host "Created $Path with a generated database password (32 characters, not shown)."
Write-Host "Next: docker compose -f docker-compose.prod.yml up -d --build"
