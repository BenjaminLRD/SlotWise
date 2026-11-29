<#
.SYNOPSIS
  Starts, stops or seeds SlotWise on a Windows machine WITHOUT Docker (portable PostgreSQL + the project-local JDK).

.DESCRIPTION
  Everything lives under .tools\ (git-ignored): the JDK 25 in .tools\jdk-25 is used if JAVA_HOME is not set, and a
  portable PostgreSQL 17 is downloaded once from Maven Central into .tools\pg-demo (about 25 MB) with a randomly
  generated local password. Nothing is installed system-wide and no secret is written outside .tools\.

    .\scripts\local-demo.ps1 Start    # database + application, waits until healthy, prints the URL
    .\scripts\local-demo.ps1 Seed     # demo accounts, organization, resources, bookings, a waitlist story
    .\scripts\local-demo.ps1 Status
    .\scripts\local-demo.ps1 Stop     # application, then database (data is kept)
    .\scripts\local-demo.ps1 Reset    # Stop and delete the demo database

  The normal way to run the project is Docker Compose (see README); this script is the fallback for machines where
  Docker is not available.
#>
param(
    [Parameter(Position = 0)][ValidateSet('Start', 'Stop', 'Status', 'Seed', 'Reset')][string] $Action = 'Start',
    [int] $Port = 8080,
    [int] $DbPort = 54330
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$tools = Join-Path $root '.tools'
$pgHome = Join-Path $tools 'pg-demo'
$pgBin = Join-Path $pgHome 'x\bin'
$pgData = Join-Path $pgHome 'data'
$pwFile = Join-Path $pgHome 'password.txt'
$appPid = Join-Path $pgHome 'app.pid'
$appLog = Join-Path $pgHome 'app.log'
$pgVersion = '17.12.0'

function Resolve-Jdk {
    if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) { return $env:JAVA_HOME }
    $local = Get-ChildItem $tools -Directory -Filter 'jdk-25*' -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($local) { return $local.FullName }
    throw 'JDK 25 not found: set JAVA_HOME, or place a JDK 25 under .tools\jdk-25.'
}

function Test-Port([int] $number) {
    $client = New-Object System.Net.Sockets.TcpClient
    try { $client.Connect('127.0.0.1', $number); return $true } catch { return $false } finally { $client.Dispose() }
}

function Install-Postgres {
    if (Test-Path (Join-Path $pgBin 'pg_ctl.exe')) { return }
    Write-Host "Downloading portable PostgreSQL $pgVersion (one time) ..."
    New-Item -ItemType Directory -Force $pgHome | Out-Null
    $jar = Join-Path $pgHome 'pg.zip'
    $url = "https://repo1.maven.org/maven2/io/zonky/test/postgres/embedded-postgres-binaries-windows-amd64/$pgVersion/embedded-postgres-binaries-windows-amd64-$pgVersion.jar"
    Invoke-WebRequest $url -OutFile $jar -UseBasicParsing
    $x = Join-Path $pgHome 'x'
    Expand-Archive $jar -DestinationPath $x -Force
    Push-Location $x
    try { & tar -xf (Get-ChildItem -Filter '*.txz' | Select-Object -First 1).Name } finally { Pop-Location }
    Remove-Item $jar
    if (-not (Test-Path (Join-Path $pgBin 'pg_ctl.exe'))) { throw 'The PostgreSQL archive did not unpack as expected.' }
}

function Get-DbPassword {
    if (-not (Test-Path $pwFile)) {
        # GUIDs are random (v4) and available on every PowerShell version, unlike RandomNumberGenerator.Fill
        ((New-Guid).Guid + (New-Guid).Guid).Replace('-', '') | Set-Content $pwFile -Encoding ascii
    }
    (Get-Content $pwFile -Raw).Trim()
}

function Start-Database {
    Install-Postgres
    if (-not (Test-Path (Join-Path $pgData 'PG_VERSION'))) {
        Write-Host 'Initialising the demo database ...'
        Get-DbPassword | Out-Null   # creates password.txt before initdb reads it
        & (Join-Path $pgBin 'initdb.exe') -D $pgData -U postgres "--pwfile=$pwFile" -A scram-sha-256 -E UTF8 | Out-Null
        if ($LASTEXITCODE -ne 0) { throw 'initdb failed.' }
    }
    if (Test-Port $DbPort) { Write-Host "Database already listening on port $DbPort."; return }
    Write-Host "Starting PostgreSQL on port $DbPort ..."
    Start-Process -FilePath (Join-Path $pgBin 'pg_ctl.exe') -WindowStyle Hidden `
        -ArgumentList @('-D', "`"$pgData`"", '-o', "`"-p $DbPort`"", '-l', "`"$(Join-Path $pgHome 'pg.log')`"", 'start') `
        -RedirectStandardOutput (Join-Path $pgHome 'ctl.out') -RedirectStandardError (Join-Path $pgHome 'ctl.err')
    for ($i = 0; $i -lt 40 -and -not (Test-Port $DbPort); $i++) { Start-Sleep -Milliseconds 500 }
    if (-not (Test-Port $DbPort)) { throw "PostgreSQL did not start; see $(Join-Path $pgHome 'pg.log')." }
}

function Start-App {
    if (Test-Port $Port) { Write-Host "Something is already listening on port $Port."; return }
    $jdk = Resolve-Jdk
    $jar = Get-ChildItem (Join-Path $root 'target') -Filter 'slotwise-*.jar' -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -notmatch 'original|sources' } | Select-Object -First 1
    if (-not $jar) {
        Write-Host 'Building the application (first run only) ...'
        $env:JAVA_HOME = $jdk
        Push-Location $root
        try { & .\mvnw.cmd -q -DskipTests package } finally { Pop-Location }
        $jar = Get-ChildItem (Join-Path $root 'target') -Filter 'slotwise-*.jar' | Where-Object { $_.Name -notmatch 'original|sources' } | Select-Object -First 1
        if (-not $jar) { throw 'The build did not produce target\slotwise-*.jar.' }
    }
    $env:SLOTWISE_DB_URL = "jdbc:postgresql://localhost:$DbPort/postgres"
    $env:SLOTWISE_DB_USER = 'postgres'
    $env:SLOTWISE_DB_PASSWORD = Get-DbPassword
    $env:SLOTWISE_PORT = "$Port"
    # Showcase: serve this computer only (loopback). Spring Boot reads SERVER_ADDRESS (server.address). To open the demo to
    # other devices deliberately, set $env:SERVER_ADDRESS = '0.0.0.0' before Start. The database is unaffected (it is loopback only).
    if (-not $env:SERVER_ADDRESS) { $env:SERVER_ADDRESS = '127.0.0.1' }
    Write-Host "Starting SlotWise on $($env:SERVER_ADDRESS):$Port ..."
    $process = Start-Process -FilePath (Join-Path $jdk 'bin\java.exe') -ArgumentList @('-jar', "`"$($jar.FullName)`"") `
        -WindowStyle Hidden -PassThru -RedirectStandardOutput $appLog -RedirectStandardError "$appLog.err"
    $process.Id | Set-Content $appPid
    for ($i = 0; $i -lt 90; $i++) {
        try {
            # Windows PowerShell 5.1 resolves 'localhost' to ::1 first and then times out when the server listens on 127.0.0.1 only
            # (proven in scratch), so probe the address the server is actually bound to.
            $probeHost = if ($env:SERVER_ADDRESS -in @('0.0.0.0', '::', '')) { 'localhost' } else { $env:SERVER_ADDRESS }
            if ((Invoke-WebRequest "http://${probeHost}:$Port/actuator/health" -UseBasicParsing -TimeoutSec 2).StatusCode -eq 200) { return }
        } catch { Start-Sleep -Seconds 1 }
        if ($process.HasExited) { throw "The application exited; see $appLog." }
    }
    throw "The application did not become healthy; see $appLog."
}

function Stop-App {
    if (Test-Path $appPid) {
        $id = [int](Get-Content $appPid)
        Stop-Process -Id $id -ErrorAction SilentlyContinue
        Remove-Item $appPid
    }
}

function Stop-Database {
    if (Test-Path (Join-Path $pgData 'PG_VERSION')) {
        & (Join-Path $pgBin 'pg_ctl.exe') -D $pgData stop -m fast 2>$null | Out-Null
    }
}

switch ($Action) {
    'Start' {
        Start-Database
        Start-App
        Write-Host "SlotWise is running: http://localhost:$Port/  (run '.\scripts\local-demo.ps1 Seed' for demo data)" -ForegroundColor Green
    }
    'Seed' { & (Join-Path $PSScriptRoot 'demo-seed.ps1') -BaseUrl "http://$(if ($env:SERVER_ADDRESS) { $env:SERVER_ADDRESS } else { '127.0.0.1' }):$Port" }
    'Status' {
        Write-Host ("Database (port {0}): {1}" -f $DbPort, $(if (Test-Port $DbPort) { 'up' } else { 'down' }))
        Write-Host ("Application (port {0}): {1}" -f $Port, $(if (Test-Port $Port) { 'up' } else { 'down' }))
    }
    'Stop' { Stop-App; Stop-Database; Write-Host 'Stopped.' }
    'Reset' {
        Stop-App; Stop-Database
        if (Test-Path $pgData) { Remove-Item -Recurse -Force $pgData }
        Write-Host 'Demo database deleted (the downloaded binaries are kept).'
    }
}
