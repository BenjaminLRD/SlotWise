<#
.SYNOPSIS
  Opt-in: brings an existing Thapar demonstration database to two illustrative guest rooms in each of the 16 map hostels.

.DESCRIPTION
  Runs the application jar ONCE in a short-lived, loopback-only JVM (random port, no waitlist worker) with the explicit switch
  slotwise.campus.hostel-rooms.enabled=true. It is not the Seed command and never runs at start-up.

    .\scripts\hostel-rooms.ps1 Inspect      # read-only: rooms found per hostel
    .\scripts\hostel-rooms.ps1 Provision    # create only the missing hostel guest rooms; safe to repeat

  It only creates missing resources of the category "Hostel guest room" (each with its schedule, booking policy and the hostel
  office's manager assignment). Existing rooms (Hostels I and N), every other resource, user, membership, reservation and
  waitlist entry are not touched, and nothing is booked, queued or cancelled. See docs/thapar-campus-inventory.md.
#>
param(
    [Parameter(Position = 0, Mandatory)][ValidateSet('Inspect', 'Provision')][string] $Action,
    [string] $Jar = '',
    [int] $DbPort = 54330,
    [string] $PasswordFile = ''
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$tools = Join-Path $root '.tools'
if (-not $PasswordFile) { $PasswordFile = Join-Path $tools 'pg-demo\password.txt' }
if (-not $Jar) { $Jar = (Get-ChildItem (Join-Path $root 'target') -Filter 'slotwise-*.jar' | Where-Object { $_.Name -notmatch 'original|sources' } | Select-Object -First 1).FullName }
if (-not $Jar -or -not (Test-Path $Jar)) { throw 'No application jar found: pass -Jar.' }
if ($env:SLOTWISE_CAMPUS_THAPAR_DEMO_ENABLED) { throw 'SLOTWISE_CAMPUS_THAPAR_DEMO_ENABLED is set in this shell: unset it, this command must not seed anything.' }
$jdk = if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) { $env:JAVA_HOME } else { (Get-ChildItem $tools -Directory -Filter 'jdk-25*' | Select-Object -First 1).FullName }
if (-not $jdk) { throw 'JDK 25 not found.' }

$env:SLOTWISE_DB_URL = "jdbc:postgresql://127.0.0.1:$DbPort/postgres"
$env:SLOTWISE_DB_USER = 'postgres'
$env:SLOTWISE_DB_PASSWORD = (Get-Content $PasswordFile -Raw).Trim()
$out = Join-Path $tools 'pg-demo\hostel-rooms.out'
$err = Join-Path $tools 'pg-demo\hostel-rooms.err'
$args2 = @('-jar', "`"$Jar`"", '--server.port=0', '--server.address=127.0.0.1', '--slotwise.waitlist.worker.enabled=false',
    '--slotwise.campus.hostel-rooms.enabled=true', "--slotwise.campus.hostel-rooms.command=$($Action.ToLower())")
try {
    $p = Start-Process -FilePath (Join-Path $jdk 'bin\java.exe') -ArgumentList $args2 -NoNewWindow -Wait -PassThru -RedirectStandardOutput $out -RedirectStandardError $err
    Get-Content $out | Where-Object { $_ -like 'HOSTELROOMS*' }
    "exit code: $($p.ExitCode) (details: $out)"
    exit $p.ExitCode
} finally {
    Remove-Item Env:SLOTWISE_DB_URL, Env:SLOTWISE_DB_USER, Env:SLOTWISE_DB_PASSWORD -ErrorAction SilentlyContinue
}
