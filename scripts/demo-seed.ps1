<#
.SYNOPSIS
  Creates a small demo data set through SlotWise's public REST API (no database access, no code paths of its own).

.DESCRIPTION
  Needs a running application (default http://localhost:8080). Safe to run twice: existing accounts and organizations
  are reused. It registers four demo accounts, creates the organization "Demo University" with three resources and
  schedules, books a few future slots, lets two people queue for an occupied slot, cancels the booking so the first
  waiter receives an offer, and has that waiter accept it.

  Fictional, local-only demo accounts (all get the SAME password, which you supply; there is no built-in default):
    admin@demo.test (organization administrator), alice@demo.test, bob@demo.test, carol@demo.test

  The password is required: pass -Password or set the environment variable SLOTWISE_DEMO_PASSWORD (10 to 72 bytes, the application's
  password rule). Existing accounts keep THEIR passwords: the script signs in to them with the password you supply and never changes one.

  Analytics only sees dates it is asked about: bookings are in the future, so open the analytics page with
  period=CUSTOM covering the next two weeks (the script prints the link).
#>
param(
    [string] $BaseUrl = 'http://localhost:8080',
    [string] $Password = $env:SLOTWISE_DEMO_PASSWORD
)

$ErrorActionPreference = 'Stop'

# No built-in password: an operator-supplied one is required, so a known shared password is never created by accident.
if ([string]::IsNullOrWhiteSpace($Password)) {
    Write-Error ("No demo password supplied. Pass -Password '<10 to 72 bytes>' or set the environment variable SLOTWISE_DEMO_PASSWORD " +
        "for this run (for example: `$env:SLOTWISE_DEMO_PASSWORD = '<your password>'). There is deliberately no default.")
    exit 2
}
if ($Password.Length -lt 10 -or [System.Text.Encoding]::UTF8.GetByteCount($Password) -gt 72) {
    Write-Error 'The demo password must be at least 10 characters and at most 72 UTF-8 bytes (the application password rule).'
    exit 2
}

function New-Client {
    $client = @{ Session = New-Object Microsoft.PowerShell.Commands.WebRequestSession }
    $client
}

function Get-Csrf($client) {
    $csrf = Invoke-RestMethod "$BaseUrl/api/v1/auth/csrf" -WebSession $client.Session
    $client.Headers = @{ $csrf.headerName = $csrf.token }
}

function Invoke-Api($client, [string] $Method, [string] $Path, $Body = $null, [hashtable] $ExtraHeaders = @{}) {
    $headers = @{} + $client.Headers + $ExtraHeaders
    $args = @{ Uri = "$BaseUrl$Path"; Method = $Method; WebSession = $client.Session; Headers = $headers; UseBasicParsing = $true }
    if ($null -ne $Body) {
        $args.Body = ($Body | ConvertTo-Json -Depth 8)
        $args.ContentType = 'application/json'
    }
    try {
        $response = Invoke-WebRequest @args
        if ($response.Content) { return ($response.Content | ConvertFrom-Json) }
        return $null
    } catch {
        $status = 0
        if ($_.Exception.Response) { $status = [int] $_.Exception.Response.StatusCode }
        throw [System.Exception]::new("$Method $Path failed with HTTP $status", $_.Exception)
    }
}

function Connect-User([string] $Email, [string] $Name) {
    $client = New-Client
    Get-Csrf $client
    try {
        Invoke-Api $client 'POST' '/api/v1/auth/register' @{ fullName = $Name; email = $Email; password = $Password } | Out-Null
    } catch { <# already registered: fine #> }
    Invoke-Api $client 'POST' '/api/v1/auth/login' @{ email = $Email; password = $Password } | Out-Null
    Get-Csrf $client   # the session id changed at login, so the token did too
    $client
}

Write-Host "Connecting to $BaseUrl ..."
$admin = Connect-User 'admin@demo.test' 'Demo Admin'
$alice = Connect-User 'alice@demo.test' 'Alice Demo'
$bob = Connect-User 'bob@demo.test' 'Bob Demo'
$carol = Connect-User 'carol@demo.test' 'Carol Demo'

# Organization (reuse if the admin already has it)
$org = $null
foreach ($membership in (Invoke-Api $admin 'GET' '/api/v1/organizations')) {
    if ($membership.organizationSlug -eq 'demo-university') { $org = @{ id = $membership.organizationId } }
}
if (-not $org) {
    $org = Invoke-Api $admin 'POST' '/api/v1/organizations' @{ name = 'Demo University'; slug = 'demo-university'; description = 'Demo data for the showcase' }
}
$orgId = $org.id
foreach ($email in 'alice@demo.test', 'bob@demo.test', 'carol@demo.test') {
    try { Invoke-Api $admin 'POST' "/api/v1/organizations/$orgId/members" @{ email = $email; role = 'USER' } | Out-Null } catch { }
}

# Resources and schedules (Monday to Sunday, 08:00-20:00 local)
$days = 'MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY'
$week = @{ days = @($days | ForEach-Object { @{ dayOfWeek = $_; closed = $false; intervals = @(@{ opensAt = '08:00'; closesAt = '20:00' }) } }) }
$resources = @{}
$existing = (Invoke-Api $admin 'GET' "/api/v1/resources?organizationId=$orgId&size=100").content
foreach ($spec in @(
        @{ name = 'Computer Lab 1'; category = 'Computer lab'; capacity = 30; timeZone = 'Europe/Berlin'; location = 'Building A' },
        @{ name = 'Study Room A'; category = 'Study room'; capacity = 6; timeZone = 'UTC'; location = 'Library' },
        @{ name = 'Meeting Room 3'; category = 'Meeting room'; capacity = 12; timeZone = 'America/New_York'; location = 'Admin wing' })) {
    $found = $existing | Where-Object { $_.name -eq $spec.name } | Select-Object -First 1
    if (-not $found) {
        $found = Invoke-Api $admin 'POST' "/api/v1/organizations/$orgId/resources" $spec
        Invoke-Api $admin 'PUT' "/api/v1/resources/$($found.id)/schedule" $week | Out-Null
    }
    $resources[$spec.name] = $found
}

function Book($client, $resource, [int] $daysAhead, [string] $from, [string] $to) {
    $date = (Get-Date).ToUniversalTime().Date.AddDays($daysAhead).ToString('yyyy-MM-dd')
    $key = [guid]::NewGuid().ToString()
    Invoke-Api $client 'POST' '/api/v1/reservations' @{ resourceId = $resource.id; start = "${date}T$from"; end = "${date}T$to" } @{ 'Idempotency-Key' = $key }
}

Write-Host 'Booking slots ...'
$lab = $resources['Computer Lab 1']
$room = $resources['Study Room A']
$meeting = $resources['Meeting Room 3']
try {
    Book $alice $room 2 '09:00' '11:00' | Out-Null
    Book $bob $room 3 '14:00' '15:30' | Out-Null
    Book $carol $meeting 4 '10:00' '11:00' | Out-Null
    Book $bob $meeting 5 '13:00' '14:00' | Out-Null

    # The waitlist story: Alice books, Bob and Carol queue, Alice cancels, Bob is offered the slot and accepts it.
    $contested = Book $alice $lab 6 '10:00' '12:00'
    $date = (Get-Date).ToUniversalTime().Date.AddDays(6).ToString('yyyy-MM-dd')
    $slot = @{ start = "${date}T10:00"; end = "${date}T12:00" }
    $bobEntry = Invoke-Api $bob 'POST' "/api/v1/resources/$($lab.id)/waitlist" $slot
    Invoke-Api $carol 'POST' "/api/v1/resources/$($lab.id)/waitlist" $slot | Out-Null
    Invoke-Api $alice 'POST' "/api/v1/reservations/$($contested.id)/cancel" @{ reason = 'Demo: giving the slot up' } | Out-Null
    $offer = Invoke-Api $bob 'GET' "/api/v1/waitlist/$($bobEntry.id)"
    Write-Host "Bob's waitlist entry is now: $($offer.status)"
    Invoke-Api $bob 'POST' "/api/v1/waitlist/$($bobEntry.id)/accept" | Out-Null
    Write-Host 'Bob accepted the offer; Carol is still waiting.'
} catch {
    Write-Warning "Some demo bookings were skipped (already seeded?): $($_.Exception.Message)"
}

$from = (Get-Date).ToUniversalTime().ToString('yyyy-MM-dd')
$to = (Get-Date).ToUniversalTime().AddDays(14).ToString('yyyy-MM-dd')
Write-Host ''
Write-Host 'Done. Sign in at ' -NoNewline; Write-Host "$BaseUrl/login" -ForegroundColor Green
Write-Host '  admin@demo.test / alice@demo.test / bob@demo.test / carol@demo.test   password: the one you supplied (not shown)'
Write-Host "Analytics (administrator): $BaseUrl/organizations/$orgId/analytics?period=CUSTOM&from=$from&to=$to"
