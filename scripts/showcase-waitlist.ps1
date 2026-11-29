<#
.SYNOPSIS
  Opt-in showcase data: dummy waitlist users and queues for demonstrations. Separate from the normal Seed and from start-up.

.DESCRIPTION
  Runs the application jar ONCE in a short-lived, loopback-only JVM (random port, no waitlist worker) with the explicit switch
  slotwise.showcase.waitlist.enabled=true and one command, against the database of local-demo.ps1 (or another one, see
  -DbPort / -PasswordFile). Nothing here runs automatically, and no other script calls it.

    .\scripts\showcase-waitlist.ps1 Preview                      # read-only: what Generate WOULD create (changes nothing)
    .\scripts\showcase-waitlist.ps1 Inspect                      # read-only summary and the FIFO queue of every resource
    .\scripts\showcase-waitlist.ps1 Generate                     # create the showcase users, one held slot and a queue per resource
    .\scripts\showcase-waitlist.ps1 Cleanup -ConfirmCleanup DELETE-SHOWCASE-DATA   # remove ONLY what the generator created

  Generate is safe to repeat (it finds its own users, reservations and entries and adds nothing). It never changes an existing
  user, membership, reservation or waitlist entry, never offers or accepts anything and never prints a password: passwords are
  written only to the restricted file .tools\secrets\showcase-waitlist-credentials.txt (owner-only ACL).
  Cleanup removes ONLY the 14 fictional cast accounts (exactly cast.<first>.<last>@waitlist.demo.test with the cast member name) and what they own
  (their waitlist entries, reservations, memberships, notifications) and needs the exact confirmation text. The five original showcase accounts
  (showcase.booker, showcase.waitlist1..4) share the domain but are PROTECTED and never removed. Preview lists exactly what would be removed.
#>
param(
    [Parameter(Position = 0, Mandatory)][ValidateSet('Preview', 'Inspect', 'Generate', 'Cleanup')][string] $Action,
    [string] $Jar = '',
    [int] $DbPort = 54330,
    [string] $PasswordFile = '',
    [string] $CredentialsFile = '',
    [string] $Organizations = 'tiet-patiala,demo-university,engineering-faculty',
    [string] $ConfirmCleanup = ''
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$tools = Join-Path $root '.tools'
if (-not $PasswordFile) { $PasswordFile = Join-Path $tools 'pg-demo\password.txt' }
if (-not $CredentialsFile) { $CredentialsFile = Join-Path $tools 'secrets\showcase-waitlist-credentials.txt' }
if (-not $Jar) {
    $Jar = (Get-ChildItem (Join-Path $root 'target') -Filter 'slotwise-*.jar' | Where-Object { $_.Name -notmatch 'original|sources' } | Select-Object -First 1).FullName
}
if (-not $Jar -or -not (Test-Path $Jar)) { throw 'No application jar found: pass -Jar.' }
if ($env:SLOTWISE_CAMPUS_THAPAR_DEMO_ENABLED) { throw 'SLOTWISE_CAMPUS_THAPAR_DEMO_ENABLED is set in this shell: unset it, this command must not seed anything.' }
if ($Action -eq 'Cleanup' -and $ConfirmCleanup -ne 'DELETE-SHOWCASE-DATA') { throw 'Cleanup removes data: pass -ConfirmCleanup DELETE-SHOWCASE-DATA to confirm.' }

$jdk = if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) { $env:JAVA_HOME } else { (Get-ChildItem $tools -Directory -Filter 'jdk-25*' | Select-Object -First 1).FullName }
if (-not $jdk) { throw 'JDK 25 not found.' }

if ($Action -eq 'Generate') {
    # the secrets file is created empty with an owner-only ACL BEFORE the generator can write a single password into it
    New-Item -ItemType Directory -Force (Split-Path -Parent $CredentialsFile) | Out-Null
    if (-not (Test-Path $CredentialsFile)) { New-Item -ItemType File $CredentialsFile | Out-Null }
    icacls $CredentialsFile /inheritance:r /grant:r "$($env:USERNAME):(R,W)" | Out-Null
}

$env:SLOTWISE_DB_URL = "jdbc:postgresql://127.0.0.1:$DbPort/postgres"
$env:SLOTWISE_DB_USER = 'postgres'
$env:SLOTWISE_DB_PASSWORD = (Get-Content $PasswordFile -Raw).Trim()
$out = Join-Path $tools 'pg-demo\showcase-waitlist.out'
$err = Join-Path $tools 'pg-demo\showcase-waitlist.err'
$args2 = @('-jar', "`"$Jar`"", '--server.port=0', '--server.address=127.0.0.1', '--slotwise.waitlist.worker.enabled=false',
    '--slotwise.showcase.waitlist.enabled=true', "--slotwise.showcase.waitlist.command=$($Action.ToLower())",
    "--slotwise.showcase.waitlist.organizations=$Organizations", "--slotwise.showcase.waitlist.credentials-file=`"$CredentialsFile`"")
if ($Action -eq 'Cleanup') { $args2 += "--slotwise.showcase.waitlist.confirm=$ConfirmCleanup" }
try {
    $p = Start-Process -FilePath (Join-Path $jdk 'bin\java.exe') -ArgumentList $args2 -NoNewWindow -Wait -PassThru -RedirectStandardOutput $out -RedirectStandardError $err
    # only the generator's own summary lines are shown (counts and names, never a password)
    Get-Content $out | Where-Object { $_ -like 'SHOWCASE*' }
    "exit code: $($p.ExitCode) (details: $out)"
    exit $p.ExitCode
} finally {
    Remove-Item Env:SLOTWISE_DB_URL, Env:SLOTWISE_DB_USER, Env:SLOTWISE_DB_PASSWORD -ErrorAction SilentlyContinue
}
