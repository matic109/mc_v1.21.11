param(
    [Parameter(Mandatory = $true)][string]$Stamp,
    [string]$Executable = 'launcher/dist/MatictfLauncher.exe',
    [string]$Trials = '',
    [switch]$Stress
)
# Built by Olivia — https://discord.gg/TuYdwURgMH
$ErrorActionPreference = 'Stop'
$matrixRepo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$matrixResults = [System.Collections.Generic.List[object]]::new()
Push-Location $matrixRepo
try {
    foreach ($matrixMode in @('Standard','Experimental')) {
        $matrixRun = 'reports/' + $Stamp + '-' + $matrixMode.ToLowerInvariant()
        $matrixOutput = Join-Path 'build/pearl-anticheat-check' $matrixRun
        $matrixFailure = $null
        try { & (Join-Path $PSScriptRoot 'verify-runtime.ps1') -Run $matrixRun -Mode $matrixMode -Executable $Executable -Trials $Trials -Stress:$Stress }
        catch { $matrixFailure = $_.Exception.Message; Write-Output $matrixFailure }
        if (Test-Path -LiteralPath (Join-Path $matrixOutput 'checks.txt')) {
            & python (Join-Path $PSScriptRoot 'summarize.py') $matrixOutput
            & python (Join-Path $PSScriptRoot 'analyze-evidence.py') $matrixOutput
        }
        $matrixResults.Add([ordered]@{mode=$matrixMode;path=$matrixOutput;error=$matrixFailure})
    }
    $matrixResults | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath ('build/pearl-reliability-review/' + $Stamp + '-completion.json') -Encoding UTF8
    if (@($matrixResults | Where-Object { $_.error }).Count -ne 0) { throw 'One or more matrices failed; retained completion records contain the errors.' }
} finally { Pop-Location }
