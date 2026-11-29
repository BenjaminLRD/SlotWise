<#
.SYNOPSIS
  Runs the dependency-free calendar specs (src\test\js\calendar.spec.html) in headless Chrome or Edge.

.DESCRIPTION
  The project has no Node. The calendar script is pure browser JavaScript, so its specs run in a real browser engine:
  the page mounts the widget against a stubbed fetch and prints "SPEC RESULT ... failed=N". This script runs the page at
  a desktop width and at a phone width (so the responsive checks run in both layouts) and fails if any spec fails.
  It reads nothing from the application and touches no database.

    .\scripts\js-tests.ps1                 # desktop (1280 px) and phone (390 px)
    .\scripts\js-tests.ps1 -Browser 'C:\path\to\chrome.exe'
#>
param([string] $Browser = '')

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$page = Join-Path (Join-Path (Join-Path (Join-Path $root 'src') 'test') 'js') 'calendar.spec.html'   # portable: Windows and Linux/PowerShell 7

if (-not $Browser) {
    # Windows install locations first, then whatever is on PATH (Linux, macOS, GitHub-hosted runners)
    $candidates = @(
        "$env:ProgramFiles\Google\Chrome\Application\chrome.exe",
        "${env:ProgramFiles(x86)}\Google\Chrome\Application\chrome.exe",
        "${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe",
        "$env:ProgramFiles\Microsoft\Edge\Application\msedge.exe")
    $Browser = $candidates | Where-Object { $_ -and (Test-Path $_) } | Select-Object -First 1
    if (-not $Browser) {
        foreach ($name in 'google-chrome', 'google-chrome-stable', 'chromium', 'chromium-browser', 'chrome', 'msedge') {
            $found = Get-Command $name -ErrorAction SilentlyContinue | Select-Object -First 1
            if ($found) { $Browser = $found.Source; break }
        }
    }
}
if (-not $Browser) { Write-Host 'No Chrome, Chromium or Edge found; open src/test/js/calendar.spec.html in a browser instead.'; exit 2 }
Write-Host "Browser: $Browser"

# Containers and CI runners usually run as a user whose Chrome sandbox cannot start; the spec page is a local file with
# no network access, so disabling the sandbox there is acceptable. Never done on a normal desktop run.
$extraFlags = @()
if ($env:CI -or $env:GITHUB_ACTIONS) { $extraFlags += '--no-sandbox' }

$profile = Join-Path ([System.IO.Path]::GetTempPath()) ('slotwise-spec-' + [guid]::NewGuid().ToString('N'))
$exit = 0
try {
    # every spec page in src/test/js (the calendar, the campus map), each at a desktop and a phone width
    foreach ($specFile in (Get-ChildItem (Split-Path -Parent $page) -Filter '*.spec.html' | Sort-Object Name)) {
        $url = ([System.Uri] $specFile.FullName).AbsoluteUri
        Write-Host "Spec: $($specFile.Name)"
        foreach ($size in @(@(1280, 900), @(390, 844))) {
            $width = $size[0]; $height = $size[1]
            $dom = & $Browser --headless=new --disable-gpu --no-first-run --disable-extensions --allow-file-access-from-files `
                @extraFlags "--user-data-dir=$profile" "--window-size=$width,$height" --virtual-time-budget=60000 --dump-dom $url 2>$null | Out-String
            $summary = [regex]::Match($dom, 'SPEC RESULT width=(\d+) passed=(\d+) failed=(\d+) total=(\d+)')
            if (-not $summary.Success) { Write-Host "[$width px] no result found (the page did not finish)"; $exit = 1; continue }
            Write-Host ("[{0} px viewport, window.innerWidth={1}] passed={2} failed={3} total={4}" -f $width, $summary.Groups[1].Value, $summary.Groups[2].Value, $summary.Groups[3].Value, $summary.Groups[4].Value)
            [regex]::Matches($dom, 'class="fail">([^<]*)') | ForEach-Object { Write-Host ('  ' + [System.Net.WebUtility]::HtmlDecode($_.Groups[1].Value)) }
            if ($summary.Groups[3].Value -ne '0') { $exit = 1 }
        }
    }
} finally {
    if (Test-Path $profile) { Remove-Item $profile -Recurse -Force -ErrorAction SilentlyContinue }
}
exit $exit
