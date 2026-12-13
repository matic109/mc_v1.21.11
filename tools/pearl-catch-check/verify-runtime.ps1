param(
    [string]$Run = '',
    [ValidateSet('Standard', 'Experimental')][string]$Mode = 'Experimental',
    [string]$Executable = 'launcher\dist\MatictfLauncher.exe',
    [string]$Trials = '',
    [switch]$Stress
)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$root = Join-Path $repo 'build\pearl-anticheat-check'
if (-not $Run) { $Run = 'reports/runtime-' + $Mode.ToLowerInvariant() }
$output = Join-Path $root $Run
$exe = if ([IO.Path]::IsPathRooted($Executable)) { $Executable } else { Join-Path $repo $Executable }
$agent = Join-Path $repo 'build\injection\matictf_attach_agent.jar'
$probe = Join-Path $repo 'build\runtime-check\runtime-check.jar'
$nativeChecks = [System.Collections.Generic.List[string]]::new()
$gameTask = $null
$gamePid = 0
$gameProcess = $null
$sessionId = [System.Diagnostics.Process]::GetCurrentProcess().SessionId
$runToken = [Guid]::NewGuid().ToString('N')
$tokenArgument = '-Dmatictf.runtimeCheck.token=' + $runToken
if (Test-Path -LiteralPath $output) { throw ('Refusing to replace retained evidence: ' + $output) }
New-Item -ItemType Directory $output | Out-Null
$config = Join-Path $root 'server\plugins\GrimAC\config.yml'
$configBackup = Join-Path $output 'grim-config-before.yml'
$cleanupFailure = $null
$lifecycleLog = Join-Path $root 'server/logs/latest.log'
$lifecycleStartedUtc = [DateTime]::UtcNow.ToString('o')
function Read-ServerLog {
    $stream = [IO.File]::Open($lifecycleLog, [IO.FileMode]::Open, [IO.FileAccess]::Read, ([IO.FileShare]::ReadWrite -bor [IO.FileShare]::Delete))
    $reader = [IO.StreamReader]::new($stream)
    try { return @($reader.ReadToEnd() -split '\r?\n' | Where-Object { $_ -ne '' }) }
    finally { $reader.Dispose() }
}
$lifecycleStart = if (Test-Path -LiteralPath $lifecycleLog) { @(Read-ServerLog).Length } else { 0 }

function Require([bool]$Condition, [string]$Label) {
    if (-not $Condition) { throw $Label }
    $nativeChecks.Add('PASS: ' + $Label)
}

function Run-Command([string]$File, [string[]]$Arguments, [string]$Name) {
    $quoted = @($Arguments | ForEach-Object {
        if ($_.Contains('"') -or $_.EndsWith('\')) { throw 'Unsupported test argument' }
        '"' + $_ + '"'
    })
    $process = Start-Process -FilePath $File -ArgumentList ($quoted -join ' ') -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $output ($Name + '.out.txt')) -RedirectStandardError (Join-Path $output ($Name + '.err.txt'))
    $handle = $process.Handle
    if (-not $process.WaitForExit(60000)) {
        $process.Kill()
        throw ('Timed out: ' + $Name)
    }
    $text = (Get-Content (Join-Path $output ($Name + '.out.txt')) -Raw -Encoding UTF8) + `
        (Get-Content (Join-Path $output ($Name + '.err.txt')) -Raw -Encoding UTF8)
    Require ($process.ExitCode -eq 0) ($Name + ' exit code is zero: ' + $text)
    return $text
}

function Find-OwnedGame {
    # A unique JVM argument avoids usernames, stale games and Gradle wrapper processes.
    @(Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" | Where-Object {
        $_.CommandLine -like ('*' + $tokenArgument + '*') -and $_.CommandLine -like '*net.minecraft.client.main.Main*'
    })
}

function Save-LaunchDiagnostics([string]$Name = 'launch-diagnostics.json') {
    $games = @(Find-OwnedGame)
    [ordered]@{
        recordedUtc = [DateTime]::UtcNow.ToString('o')
        verifierSessionId = $sessionId
        runToken = $runToken
        gradleProcessId = if ($gameTask) { $gameTask.Id } else { $null }
        games = @($games | ForEach-Object {
            $process = Get-Process -Id $_.ProcessId -ErrorAction SilentlyContinue
            [ordered]@{
                processId = $_.ProcessId
                parentProcessId = $_.ParentProcessId
                sessionId = $_.SessionId
                window = if ($process) { $process.MainWindowHandle.ToInt64() } else { 0 }
                title = if ($process) { $process.MainWindowTitle } else { '' }
            }
        })
    } | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $output $Name) -Encoding UTF8
}

Push-Location $repo
try {
    if ($sessionId -eq 0 -or -not [Environment]::UserInteractive) {
        throw 'Run this verification on the logged-in Windows desktop, not Windows session 0.'
    }
    & (Join-Path $PSScriptRoot 'prepare-anticheat.ps1')
    Copy-Item -LiteralPath $config -Destination $configBackup
    $text = [IO.File]::ReadAllText($config)
    if ($text -notmatch '(?m)^experimental-checks: (true|false)\r?$') { throw 'Cannot locate Grim experimental setting' }
    $text = [regex]::Replace($text, '(?m)^experimental-checks: (true|false)\r?$',
        ('experimental-checks: ' + ($Mode -eq 'Experimental').ToString().ToLowerInvariant()))
    [IO.File]::WriteAllText($config, $text, [Text.UTF8Encoding]::new($false))
    & (Join-Path $PSScriptRoot 'rcon.ps1') -Command 'grim reload'
    Copy-Item $config (Join-Path $output 'grim-config.yml')
    Copy-Item (Join-Path $root 'server\plugins\GrimAC\punishments.yml') (Join-Path $output 'grim-punishments.yml')
    Get-FileHash -LiteralPath $exe, (Join-Path $repo 'build\injection\matictf_runtime.jar'), $agent,
        (Join-Path $repo 'src\main\java\dev\mccheat\PearlCatchModule.java'),
        (Join-Path $root 'downloads\paper-1.21.11-132.jar'), (Join-Path $root 'server\plugins\grimac.jar') |
        Format-List | Out-File (Join-Path $output 'tested-artifacts.txt') -Encoding UTF8
    $exeHash = (Get-FileHash -LiteralPath $exe).Hash
    # No build here: exercise exactly the executable whose bytes were supplied to this test.
    & '.\gradlew.bat' --offline --no-daemon --init-script launcher/runtime-check.init.gradle runtimeCheckJar --console=plain
    if ($LASTEXITCODE -ne 0) { throw 'Runtime probe compilation failed' }
    Get-FileHash -LiteralPath $probe, (Join-Path $repo 'launcher\runtime-check.init.gradle') |
        Format-List | Out-File (Join-Path $output 'tested-artifacts.txt') -Encoding UTF8 -Append
    $runInputs = @('src/main/java/dev/mccheat/PearlCatchModule.java', 'src/main/java/dev/mccheat/ModConfig.java',
        'src/main/java/dev/mccheat/ClientFeatures.java', 'launcher/runtime-check/java/dev/mccheat/attach/RuntimeProbe.java',
        'launcher/runtime-check/java/dev/mccheat/runtimecheck/RuntimePearlCheck.java',
        'tools/pearl-catch-check/java/dev/mccheat/check/PearlAnticheatCheck.java',
        'tools/pearl-catch-check/java/dev/mccheat/check/PacketTrace.java',
        'tools/pearl-catch-check/verify-runtime.ps1', 'launcher/runtime-check.init.gradle',
        'build/pearl-anticheat-check/server/server.properties', 'build/pearl-anticheat-check/server/permissions.yml',
        'build/pearl-anticheat-check/server/ops.json', 'build/pearl-anticheat-check/server/plugins/GrimAC/config.yml',
        'build/pearl-anticheat-check/server/plugins/GrimAC/punishments.yml',
        'build/pearl-anticheat-check/server/plugins/PearlObserver.jar')
    @($runInputs | ForEach-Object {
        [ordered]@{path=$_;sha256=(Get-FileHash -LiteralPath (Join-Path $repo $_)).Hash.ToLowerInvariant()}
    }) | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $output 'tested-inputs.json') -Encoding UTF8
    # A service-session daemon can otherwise launch the game outside this desktop.
    $trialArgument = if ($Trials) { ' -PpearlRuntimeTrials=' + $Trials } else { '' }
    if ($Stress) { $trialArgument += ' -PpearlRuntimeStress=true' }
    $cmd = '""' + (Join-Path $repo 'gradlew.bat') + '" --offline --no-daemon --init-script launcher/runtime-check.init.gradle runRuntimeVanilla -PruntimeCheckUser=PearlCheck -PruntimeCheckToken=' + $runToken + $trialArgument + ' --console=plain"'
    $gameTask = Start-Process -FilePath $env:ComSpec -ArgumentList ('/d /c ' + $cmd) -WorkingDirectory $repo -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput (Join-Path $output 'game-console.txt') -RedirectStandardError (Join-Path $output 'game-stderr.txt')
    $handle = $gameTask.Handle
    $deadline = [DateTime]::UtcNow.AddMinutes(3)
    do {
        if ($gameTask.HasExited) { throw 'Game exited before attachment' }
        $games = @(Find-OwnedGame)
        if ($games.Count -gt 1) { throw 'Multiple game processes have this verification run token' }
        if ($games.Count -eq 1) {
            if ($games[0].SessionId -ne $sessionId) {
                throw ('Vanilla launched in Windows session ' + $games[0].SessionId + ' instead of verifier session ' + $sessionId)
            }
            $gamePid = [int]$games[0].ProcessId
            $gameProcess = Get-Process -Id $gamePid
            if ($gameProcess.HasExited) { throw 'Vanilla exited before opening its window' }
            $gameProcess.Refresh()
            if ($gameProcess.MainWindowHandle -ne [IntPtr]::Zero -and $gameProcess.MainWindowTitle -like '*Minecraft*') { break }
        }
        if ([DateTime]::UtcNow -ge $deadline) { throw 'Timed out detecting the owned vanilla window; see launch-diagnostics.json and game-console.txt' }
        Start-Sleep -Milliseconds 300
    } while ($true)
    Save-LaunchDiagnostics
    Require $true ('Owned vanilla window is in verifier desktop session ' + $sessionId)
    Require (-not (Test-Path -LiteralPath (Join-Path $repo ('build\runtime-check\vanilla with spaces ' + [char]0x00FC + '\mods')))) 'Vanilla instance has no mods directory'
    $java = (Get-Command java).Source
    $first = Run-Command $exe @('--inject', [string]$gamePid) 'attach'
    Require ($first.Contains('acknowledged by Minecraft')) 'Actual EXE acknowledged attachment'
    $before = Join-Path $output 'runtime-before-duplicate.txt'
    $after = Join-Path $output 'runtime-after-duplicate.txt'
    [void](Run-Command $java @('--add-modules=jdk.attach', '-cp', ($probe + ';' + $agent), 'dev.mccheat.attach.RuntimeProbe',
        [string]$gamePid, ('snapshot|' + $before)) 'snapshot-before-duplicate')
    $second = Run-Command $exe @('--inject', [string]$gamePid) 'duplicate-attach'
    Require ($second.Contains('already active')) 'Duplicate EXE attachment acknowledged the existing runtime'
    [void](Run-Command $java @('--add-modules=jdk.attach', '-cp', ($probe + ';' + $agent), 'dev.mccheat.attach.RuntimeProbe',
        [string]$gamePid, ('snapshot|' + $after)) 'snapshot-after-duplicate')
    Require ([IO.File]::ReadAllText($before) -eq [IO.File]::ReadAllText($after)) 'Duplicate attachment preserves the activation count and exact registered hook groups'
    [void](Run-Command $java @('--add-modules=jdk.attach', '-cp', ($probe + ';' + $agent), 'dev.mccheat.attach.RuntimeProbe',
        [string]$gamePid, ('pearl|' + $root + '|' + $output)) 'start-game-probe')
    $deadline = [DateTime]::UtcNow.AddMinutes(30)
    while (-not (Test-Path (Join-Path $output 'result.txt'))) {
        if ($gameTask.HasExited) { throw 'Game exited without a test result' }
        if ($gameProcess.HasExited) { throw 'Vanilla exited without a test result' }
        if ([DateTime]::UtcNow -ge $deadline) { throw 'Runtime game test timed out' }
        Start-Sleep -Milliseconds 500
    }
    if (-not $gameTask.WaitForExit(60000)) { throw 'Game failed to exit' }
    Require ($gameTask.ExitCode -eq 0) 'Vanilla game exits normally'
    Require ((Get-FileHash -LiteralPath $exe).Hash -eq $exeHash) 'Tested EXE bytes remain unchanged'
    Require ((Get-Content (Join-Path $output 'result.txt') -Raw).Trim() -eq 'NO_MODULE_FLAGS_OBSERVED') 'Attached runtime completes without ordinary violations or incomplete sequences'
    Set-Content (Join-Path $output 'native-result.txt') 'PASS' -Encoding Ascii
} catch {
    Save-LaunchDiagnostics 'failure-diagnostics.json'
    $nativeChecks.Add('FAIL: ' + $_.Exception.Message)
    Set-Content (Join-Path $output 'native-result.txt') 'FAIL' -Encoding Ascii
    throw
} finally {
    $observerFolder = Join-Path $root 'server/plugins/PearlObserver'
    if (Test-Path -LiteralPath $observerFolder) {
        foreach ($observerFile in [IO.Directory]::EnumerateFiles($observerFolder, 'events-*.tsv')) {
            Copy-Item -LiteralPath $observerFile -Destination (Join-Path $output ([IO.Path]::GetFileName($observerFile)))
        }
    }
    $completionHashes = @($exe, $agent, (Join-Path $repo 'build/injection/matictf_runtime.jar'), $probe,
        $config, (Join-Path $root 'server/plugins/GrimAC/punishments.yml'),
        (Join-Path $root 'server/permissions.yml'), (Join-Path $root 'server/ops.json'))
    @($completionHashes | ForEach-Object {
        [ordered]@{path=$_;sha256=(Get-FileHash -LiteralPath $_).Hash.ToLowerInvariant()}
    }) | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $output 'completion-hashes.json') -Encoding UTF8
    try { & (Join-Path $PSScriptRoot 'rcon.ps1') -Command 'tick rate 20' }
    catch { $cleanupFailure = 'Could not restore tick rate: ' + $_.Exception.Message; $nativeChecks.Add('FAIL: ' + $cleanupFailure) }
    if (Test-Path -LiteralPath $configBackup) {
        Copy-Item -LiteralPath $configBackup -Destination $config
        try { & (Join-Path $PSScriptRoot 'rcon.ps1') -Command 'grim reload' }
        catch { $cleanupFailure = 'Could not reload restored configuration: ' + $_.Exception.Message; $nativeChecks.Add('FAIL: ' + $cleanupFailure) }
        [ordered]@{before=(Get-FileHash -LiteralPath $configBackup).Hash;restored=(Get-FileHash -LiteralPath $config).Hash} |
            ConvertTo-Json | Set-Content -LiteralPath (Join-Path $output 'configuration-restoration.json') -Encoding UTF8
    }
    $nativeChecks | Set-Content (Join-Path $output 'native-checks.txt') -Encoding UTF8
    foreach ($owned in @(Find-OwnedGame)) {
        $process = Get-Process -Id $owned.ProcessId -ErrorAction SilentlyContinue
        if ($process) {
            [void]$process.CloseMainWindow()
            if (-not $process.WaitForExit(5000)) { $process.Kill() }
        }
    }
    if ($gameTask -and -not $gameTask.HasExited -and -not $gameTask.WaitForExit(5000)) {
        # --no-daemon keeps this process tree private to the disposable run.
        Start-Process -FilePath (Join-Path $env:SystemRoot 'System32\taskkill.exe') -ArgumentList @('/PID', [string]$gameTask.Id, '/T', '/F') -WindowStyle Hidden -Wait
    }
    if (Test-Path -LiteralPath $lifecycleLog) {
        $lifecycleLines = @(Read-ServerLog)
        $retainedLines = @($lifecycleLines | Select-Object -Skip ([Math]::Min($lifecycleStart, $lifecycleLines.Length)))
        [IO.File]::WriteAllLines((Join-Path $output 'run-lifecycle-server.log'), $retainedLines, [Text.UTF8Encoding]::new($false))
        $controlWindow = $false
        $ordinaryFlags = [System.Collections.Generic.List[string]]::new()
        $unrelatedControlFlags = [System.Collections.Generic.List[string]]::new()
        foreach ($line in $retainedLines) {
            if ($line -match 'PCHECK POSITIVE-CONTROL') { $controlWindow = $true }
            if ($line -match 'PCHECK CONTROL-END') { $controlWindow = $false }
            if ($line -match 'PearlCheck (failed|violated) ([^ ]+)') {
                $checkName = $Matches[2].TrimEnd('*')
                if (-not $controlWindow) { $ordinaryFlags.Add($line) }
                elseif ($checkName -notin @('BadPacketsD', 'invalid_pitch')) { $unrelatedControlFlags.Add($line) }
            }
        }
        [ordered]@{ordinaryFlags=@($ordinaryFlags);unrelatedControlFlags=@($unrelatedControlFlags)} |
            ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $output 'lifecycle-flags.json') -Encoding UTF8
        if ($ordinaryFlags.Count -gt 0 -or $unrelatedControlFlags.Count -gt 0) {
            $cleanupFailure = 'Lifecycle retains ordinary or unrelated positive-control violations; see lifecycle-flags.json'
            $nativeChecks.Add('FAIL: ' + $cleanupFailure)
            $nativeChecks | Set-Content (Join-Path $output 'native-checks.txt') -Encoding UTF8
        }
    }
    $networkLog = Join-Path $root 'network.jsonl'
    if (Test-Path -LiteralPath $networkLog) { Copy-Item -LiteralPath $networkLog -Destination (Join-Path $output 'network.jsonl') }
    [ordered]@{startedUtc=$lifecycleStartedUtc;completedUtc=[DateTime]::UtcNow.ToString('o');runToken=$runToken} |
        ConvertTo-Json | Set-Content -LiteralPath (Join-Path $output 'lifecycle-clock.json') -Encoding UTF8
    Pop-Location
    if ($cleanupFailure) {
        Set-Content (Join-Path $output 'native-result.txt') 'FAIL' -Encoding Ascii
        throw $cleanupFailure
    }
}
