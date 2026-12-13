param(
    [ValidateSet('Standard', 'Experimental')][string]$Mode = 'Experimental',
    [string]$Run = '',
    [switch]$LegacyTrials,
    [switch]$AllowObservedFlags
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$root = Join-Path $repo 'build\pearl-anticheat-check'
$config = Join-Path $root 'server\plugins\GrimAC\config.yml'
if (-not $Run) { $Run = 'reports/fixed-' + $Mode.ToLowerInvariant() }
$output = Join-Path $root $Run
New-Item -ItemType Directory -Force $output | Out-Null
& (Join-Path $PSScriptRoot 'prepare-anticheat.ps1')
$text = [IO.File]::ReadAllText($config)
if ($text -notmatch '(?m)^experimental-checks: (true|false)\r?$') { throw 'Cannot locate Grim experimental setting' }
$text = [regex]::Replace($text, '(?m)^experimental-checks: (true|false)\r?$',
    ('experimental-checks: ' + ($Mode -eq 'Experimental').ToString().ToLowerInvariant()))
[IO.File]::WriteAllText($config, $text, [Text.UTF8Encoding]::new($false))
& (Join-Path $PSScriptRoot 'rcon.ps1') -Command 'grim reload'
Copy-Item $config (Join-Path $output 'grim-config.yml')
Copy-Item (Join-Path $root 'server\plugins\GrimAC\punishments.yml') (Join-Path $output 'grim-punishments.yml')
Get-FileHash (Join-Path $repo 'src\main\java\dev\mccheat\PearlCatchModule.java'),
    (Join-Path $root 'downloads\paper-1.21.11-132.jar'), (Join-Path $root 'server\plugins\grimac.jar') |
    Format-List | Out-File (Join-Path $output 'tested-artifacts.txt') -Encoding UTF8
Push-Location $repo
try {
    $previousPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        & '.\gradlew.bat' --offline --init-script tools/pearl-catch-check/init.gradle runPearlAnticheatCheck `
            ('-PpearlCheckRun=' + $Run) ('-PpearlCheckLegacy=' + $LegacyTrials.IsPresent.ToString().ToLowerInvariant()) --console=plain 2>&1 |
            Tee-Object -FilePath (Join-Path $output 'client-console.txt')
        $gradleExit = $LASTEXITCODE
    } finally { $ErrorActionPreference = $previousPreference }
    if ($gradleExit -ne 0) { throw 'In-game verification failed; see client-console.txt and checks.txt' }
    $status = (Get-Content (Join-Path $output 'result.txt') -Raw).Trim()
    if (-not $AllowObservedFlags -and $status -ne 'NO_MODULE_FLAGS_OBSERVED') { throw ('Compatibility regression: ' + $status) }
    Write-Output ('Observed result: ' + $status + ' in ' + $output)
} finally { Pop-Location }
