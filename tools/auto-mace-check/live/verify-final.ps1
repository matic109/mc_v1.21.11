param([Parameter(Mandatory=$true)][string]$Stamp, [switch]$PlatformInput, [switch]$MatchedPose,
      [ValidateRange(1,10)][int]$Repeats = 3, [string]$NcpModel)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent (Split-Path -Parent (Split-Path -Parent $PSScriptRoot))
Set-Location $repo
$root = Join-Path $repo 'build/auto-mace-live'
New-Item -ItemType Directory -Force -Path $root | Out-Null
if (Test-Path (Join-Path $root ('verification-' + $Stamp + '.json'))) { throw 'Use a fresh verification stamp; previous results are retained' }
$result = [ordered]@{ attribution = 'Built by Olivia — https://discord.gg/TuYdwURgMH'; startedUtc = [DateTime]::UtcNow.ToString('o'); stages = @(); complete = $false; accepted = $false; platformInput = [bool]$PlatformInput; matchedPose = [bool]$MatchedPose; repeats = $Repeats; ncpModel = $NcpModel }
$stacks = @('grim','ncp')
if ($NcpModel) { $stacks += 'ncp-model' }
function Source-Snapshot {
    $files = @(Get-ChildItem (Join-Path $repo 'src/main') -Recurse -File)
    foreach ($testDirectory in @('tools/auto-mace-check','tools/pearl-catch-check')) {
        $files += @(Get-ChildItem (Join-Path $repo $testDirectory) -Recurse -File | Where-Object { $_.Extension -in @('.java','.py','.ps1','.gradle','.json','.yml') })
    }
    $files += @(Get-ChildItem (Join-Path $repo 'launcher') -File | Where-Object { $_.Extension -in @('.cpp','.hpp','.ps1','.gradle','.manifest') })
    foreach ($sourceDirectory in @('launcher/agent','launcher/runtime','launcher/runtime-check/java','tools/pearl-catch-check/java','tools/auto-mace-check/resources','configs')) {
        $files += @(Get-ChildItem (Join-Path $repo $sourceDirectory) -Recurse -File)
    }
    $files += @(Get-Item (Join-Path $repo 'build.gradle'), (Join-Path $repo 'gradle.properties'))
    $files | Sort-Object FullName | ForEach-Object { [ordered]@{ path = $_.FullName.Substring($repo.Length + 1); sha256 = (Get-FileHash -LiteralPath $_.FullName).Hash } }
}
function Gradle-Check([string[]]$Arguments, [string]$Log) {
    $oldPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        & '.\gradlew.bat' --offline --console=plain --no-daemon @Arguments 2>&1 | Out-File (Join-Path $root $Log) -Encoding utf8
        $exit = $LASTEXITCODE
    } finally { $ErrorActionPreference = $oldPreference }
    if ($exit -ne 0) { throw ('Gradle failed: ' + $Log) }
    $result.stages += @{ name = $Log; exit = $exit }
}
function Test-MatrixAcceptance($Stage) {
    return $Stage.complete -and $Stage.coverageComplete -and $Stage.functionalPass -and
           $Stage.anticheatNoFlagPass -and $Stage.positiveControlPass
}
try {
    foreach ($outputName in @('regression-','ownership-','final-grim-','final-ncp-')) {
        $relative = if ($outputName.StartsWith('final-')) { 'reports/' + $outputName + $Stamp } else { $outputName + $Stamp }
        if (Test-Path (Join-Path $root $relative)) { throw ('Refusing to reuse report output: ' + $relative) }
    }
    for ($repeat = 2; $repeat -le $Repeats; $repeat++) {
        foreach ($mode in $stacks) {
            if (Test-Path (Join-Path $root ('reports/final-' + $mode + '-' + $Stamp + '-repeat-' + $repeat))) {
                throw 'Refusing to reuse a repeated matrix output'
            }
        }
    }
    $result.sources = @(Source-Snapshot)
    $result.configurationsBefore = @()
    foreach ($mode in @('grim','ncp')) {
        $configRoot = Join-Path $root ($mode + '/plugins/' + $(if ($mode -eq 'grim') { 'GrimAC' } else { 'NoCheatPlus' }))
        $result.configurationsBefore += @(Get-ChildItem $configRoot -Recurse -File | Where-Object { $_.Extension -in @('.yml','.yaml') } | Sort-Object FullName | ForEach-Object { @{path=$_.FullName.Substring($repo.Length + 1); sha256=(Get-FileHash $_.FullName).Hash} })
    }
    Gradle-Check @('-I','tools/auto-mace-check/init.gradle', ('-PautoMaceOutput=build/auto-mace-live/regression-' + $Stamp), 'runAutoMaceCheck') ('regression-' + $Stamp + '.log')
    Gradle-Check @('-I','tools/pearl-catch-check/init.gradle', ('-PpearlCheckOutput=build/auto-mace-live/ownership-' + $Stamp), '-PpearlCheckTrials=falling-with-auto-mace,falling-with-silent-aim,verified-projectile-collision,overhead-obstruction,server-rejects-charge', 'runPearlCatchCheck') ('ownership-' + $Stamp + '.log')
    $name = 'MatictfLauncher-AutoMace-' + $Stamp + '.exe'
    $exe = Join-Path $repo ('launcher/dist/' + $name)
    if (Test-Path $exe) { throw 'Refusing to replace an existing candidate executable' }
    & '.\launcher\build.ps1' -OutputName $name 2>&1 | Out-File (Join-Path $root ('exe-build-' + $Stamp + '.log')) -Encoding utf8
    & '.\tools\pearl-catch-check\verify-payload.ps1' -Executable $exe -Output ('build/auto-mace-live/payload-' + $Stamp + '.json')
    $result.executable = @{ path = $exe; sha256 = (Get-FileHash $exe).Hash; size = (Get-Item $exe).Length; modifiedUtc = (Get-Item $exe).LastWriteTimeUtc.ToString('o') }
    & '.\tools\auto-mace-check\live\build-observer.ps1'
    Gradle-Check @('-I','launcher/runtime-check.init.gradle','runtimeCheckJar','exportRuntimeVanilla') ('probe-build-' + $Stamp + '.log')
    for ($repeat = 1; $repeat -le $Repeats; $repeat++) {
      foreach ($stack in $stacks) {
        $mode = if ($stack -eq 'ncp-model') { 'ncp' } else { $stack }
        $report = 'final-' + $stack + '-' + $Stamp + $(if ($repeat -eq 1) { '' } else { '-repeat-' + $repeat })
        $nativePreference = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            $liveArguments = @('tools/auto-mace-check/live/run.py', '--name', $report, '--anticheat', $mode, '--exe', $exe)
            if ($mode -eq 'ncp') { $liveArguments += '--recover-movement' }
            if ($stack -eq 'ncp-model') { $liveArguments += @('--ncp-model', $NcpModel) }
            if ($PlatformInput) { $liveArguments += '--platform-input' }
            if ($MatchedPose) { $liveArguments += '--matched-pose' }
            & python @liveArguments 2>&1 | Out-File (Join-Path $root ($report + '.log')) -Encoding utf8
            $runnerExit = $LASTEXITCODE
        } finally { $ErrorActionPreference = $nativePreference }
        # Analyze and retain an incomplete matrix too; one failed runner must not
        # erase its evidence or prevent the remaining requested repetitions.
        if (-not (Test-Path ('build/auto-mace-live/reports/' + $report + '/summary.json'))) {
            $result.stages += @{ name=$report; runnerExit=$runnerExit; complete=$false; coverageComplete=$false; functionalPass=$false; anticheatNoFlagPass=$false; positiveControlPass=$false }
            continue
        }
        & python 'tools/auto-mace-check/live/analyze.py' ('build/auto-mace-live/reports/' + $report)
        if ($LASTEXITCODE -ne 0) { throw ('Analyzer failed: ' + $report) }
        $analysisPath = 'build/auto-mace-live/reports/' + $report + '/analysis.json'
        $analysis = Get-Content -LiteralPath $analysisPath -Raw | ConvertFrom-Json
        $result.stages += @{ name = $report; runnerExit=$runnerExit; analysis = $analysisPath; complete = $analysis.complete; coverageComplete = $analysis.coverage_complete; functionalPass = $analysis.functional_pass; anticheatNoFlagPass = $analysis.anticheat_no_flag_pass; positiveControlPass = $analysis.positive_control_pass }
        & python 'tools/auto-mace-check/live/correlate.py' ('build/auto-mace-live/reports/' + $report)
        if ($LASTEXITCODE -ne 0) { throw ('Correlation failed: ' + $report) }
        & python 'tools/auto-mace-check/live/review-decisions.py' ('build/auto-mace-live/reports/' + $report) 2>&1 | Out-File (Join-Path $root ($report + '-decisions.log')) -Encoding utf8
        if ($LASTEXITCODE -ne 0) { throw ('Decision review failed: ' + $report) }
        & python 'tools/auto-mace-check/live/timing-review.py' ('build/auto-mace-live/reports/' + $report)
        if ($LASTEXITCODE -ne 0) { throw ('Timing review failed: ' + $report) }
        $result | ConvertTo-Json -Depth 6 | Set-Content (Join-Path $root ('verification-' + $Stamp + '.json')) -Encoding utf8
      }
    }
    if ((Get-FileHash $exe).Hash -ne $result.executable.sha256) { throw 'Candidate bytes changed after testing' }
    if (($result.sources | ConvertTo-Json -Compress -Depth 4) -ne (@(Source-Snapshot) | ConvertTo-Json -Compress -Depth 4)) { throw 'Verification inputs changed while checks were running; repeat with frozen sources' }
    $result.configurationChanges = @($result.configurationsBefore | Where-Object { (Get-FileHash (Join-Path $repo $_.path)).Hash -ne $_.sha256 })
    if ($result.configurationChanges.Count -gt 0) { throw 'Anticheat configuration changed during verification' }
    $result.functionalPass = @($result.stages | Where-Object { $_.ContainsKey('functionalPass') -and -not $_.functionalPass }).Count -eq 0
    $result.anticheatNoFlagPass = @($result.stages | Where-Object { $_.ContainsKey('anticheatNoFlagPass') -and -not $_.anticheatNoFlagPass }).Count -eq 0
    $result.complete = @($result.stages | Where-Object { $_.ContainsKey('complete') -and -not $_.complete }).Count -eq 0
    $matrixStages = @($result.stages | Where-Object { $_.ContainsKey('coverageComplete') })
    $result.accepted = $result.complete -and $matrixStages.Count -eq $stacks.Count * $Repeats -and
        @($matrixStages | Where-Object { -not (Test-MatrixAcceptance $_) }).Count -eq 0
    if (-not $result.complete) { $result.error = 'One or more dedicated-server matrices did not complete; see retained analyses' }
} catch {
    $result.error = $_ | Out-String
    Write-Output $result.error
} finally {
    $result.finishedUtc = [DateTime]::UtcNow.ToString('o')
    $result | ConvertTo-Json -Depth 6 | Set-Content (Join-Path $root ('verification-' + $Stamp + '.json')) -Encoding utf8
}
if (-not $result.complete -or -not $result.accepted) { exit 1 }
