param([string]$Run, [string]$Executable)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent (Split-Path -Parent (Split-Path -Parent $PSScriptRoot))
$output = Join-Path $repo $Run
$agent = Join-Path $repo 'build/injection/matictf_attach_agent.jar'
$probe = Join-Path $repo 'build/runtime-check/runtime-check.jar'
$launch = Get-Content (Join-Path $repo 'build/runtime-check/vanilla-launch.json') -Raw | ConvertFrom-Json
$games = [System.Collections.Generic.List[object]]::new()
function Invoke-Probe([int]$GamePid, [string]$Operation, [string]$Label) {
    & java --add-modules=jdk.attach -cp ($probe + ';' + $agent) dev.mccheat.attach.RuntimeProbe $GamePid $Operation 2>&1 |
        Out-File (Join-Path $output ($Label + '.txt')) -Encoding utf8
    if ($LASTEXITCODE -ne 0) { throw ('Probe failed: ' + $Label) }
}
try {
    Set-Location $repo
    if ([Diagnostics.Process]::GetCurrentProcess().SessionId -eq 0) { throw 'No interactive desktop' }
    foreach ($role in @('attacker','target')) {
        $token = 'mace-' + [guid]::NewGuid().ToString('N')
        $roleOutput = Join-Path $output $role
        New-Item -ItemType Directory -Force $roleOutput | Out-Null
        $gameDirectory = Join-Path $roleOutput 'game'
        New-Item -ItemType Directory -Force $gameDirectory | Out-Null
        @('version:4671','graphicsPreset:"custom"','enableVsync:false','maxFps:30','renderDistance:2','simulationDistance:5','mipmapLevels:0','ao:false','entityShadows:false','particles:2','renderClouds:"false"','pauseOnLostFocus:false','onboardAccessibility:false','skipMultiplayerWarning:true','tutorialStep:none') | Set-Content (Join-Path $gameDirectory 'options.txt') -Encoding ascii
        $arguments = @('-Xms128M','-Xmx384M','-XX:ActiveProcessorCount=2','-XX:+UseG1GC','-XX:ReservedCodeCacheSize=96M','-Xlog:gc*,safepoint:file=gc.log:time,uptime,level,tags','-XX:StartFlightRecording=filename=client.jfr,settings=default,dumponexit=true,maxsize=32m','-XX:+EnableDynamicAgentLoading','--enable-native-access=ALL-UNNAMED',('-Dmatictf.runtimeCheck.token=' + $token),'-cp',$launch.classpath,'net.minecraft.client.main.Main','--version','1.21.11','--username',('Mace' + $role),'--accessToken','0','--gameDir',$gameDirectory,'--assetsDir',$launch.assets,'--assetIndex',$launch.assetIndex,'--width','640','--height','360')
        $quotedArguments = @($arguments | ForEach-Object { '"' + $_ + '"' })
        $task = Start-Process $launch.java -ArgumentList $quotedArguments -WorkingDirectory $gameDirectory -PassThru -RedirectStandardOutput (Join-Path $roleOutput 'console.txt') -RedirectStandardError (Join-Path $roleOutput 'stderr.txt')
        $ownedRecord = @{ pid = 0; task = $task; token = $token }
        $games.Add($ownedRecord)
        $deadline = [DateTime]::UtcNow.AddMinutes(4)
        do {
            $owned = @(Get-CimInstance Win32_Process -Filter "Name='java.exe' OR Name='javaw.exe'" | Where-Object { $_.CommandLine -like ('*-Dmatictf.runtimeCheck.token=' + $token + '*') -and $_.CommandLine -like '*net.minecraft.client.main.Main*' })
            if ($owned.Count -eq 1) {
                $game = Get-Process -Id $owned[0].ProcessId
                $consoleFile = Join-Path $roleOutput 'console.txt'
                $resourcesReady = $false
                if (Test-Path $consoleFile) {
                    $stream = [IO.File]::Open($consoleFile, [IO.FileMode]::Open, [IO.FileAccess]::Read, [IO.FileShare]::ReadWrite)
                    $reader = [IO.StreamReader]::new($stream)
                    try { $resourcesReady = $reader.ReadToEnd().Contains('minecraft:textures/atlas/shulker_boxes') }
                    finally { $reader.Dispose() }
                }
                if ($game.MainWindowHandle -ne [IntPtr]::Zero -and $resourcesReady) { break }
            }
            if ($task.HasExited -or [DateTime]::UtcNow -gt $deadline) { throw ('Game launch failed: ' + $role) }
            Start-Sleep -Milliseconds 300
        } while ($true)
        if ($owned[0].SessionId -ne [Diagnostics.Process]::GetCurrentProcess().SessionId) { throw 'Game is outside verifier desktop' }
        $ownedRecord.pid = $game.Id
        $ownedRecord.window = $game.MainWindowHandle.ToInt64()
        $ownedRecord.session = $owned[0].SessionId
        & $Executable --inject $game.Id 2>&1 | Out-File (Join-Path $roleOutput 'attach.txt') -Encoding utf8
        if ($LASTEXITCODE -ne 0 -and (Get-Content (Join-Path $roleOutput 'attach.txt') -Raw).Contains('within 30 seconds')) {
            Copy-Item (Join-Path $roleOutput 'attach.txt') (Join-Path $roleOutput 'attach-timeout.txt')
            Start-Sleep -Seconds 10
            & $Executable --inject $game.Id 2>&1 | Out-File (Join-Path $roleOutput 'attach-retry.txt') -Encoding utf8
            if ($LASTEXITCODE -ne 0) { throw ('EXE attachment retry failed: ' + $role) }
        } elseif ($LASTEXITCODE -ne 0) { throw ('EXE attachment failed: ' + $role) }
        Invoke-Probe $game.Id ('snapshot|' + (Join-Path $roleOutput 'snapshot-before.txt')) ($role + '-snapshot-before')
        & $Executable --inject $game.Id 2>&1 | Out-File (Join-Path $roleOutput 'duplicate.txt') -Encoding utf8
        if ($LASTEXITCODE -ne 0) { throw 'Duplicate attachment failed' }
        Invoke-Probe $game.Id ('snapshot|' + (Join-Path $roleOutput 'snapshot-after.txt')) ($role + '-snapshot-after')
        if ([IO.File]::ReadAllText((Join-Path $roleOutput 'snapshot-before.txt')) -ne [IO.File]::ReadAllText((Join-Path $roleOutput 'snapshot-after.txt'))) { throw 'Duplicate changes runtime state' }
        Invoke-Probe $game.Id ('mace|' + (Join-Path $repo 'build/auto-mace-live') + '|' + $roleOutput) ($role + '-start')
    }
    [ordered]@{ session = [Diagnostics.Process]::GetCurrentProcess().SessionId; games = @($games | ForEach-Object { @{pid=$_.pid;token=$_.token;window=$_.window;session=$_.session} }); exe = $Executable; sha256 = (Get-FileHash $Executable).Hash } | ConvertTo-Json -Depth 4 | Set-Content (Join-Path $output 'desktop-ready.json') -Encoding utf8
    $deadline = [DateTime]::UtcNow.AddMinutes(35)
    while (-not (Test-Path (Join-Path $output 'desktop-stop.txt'))) {
        if ([DateTime]::UtcNow -gt $deadline) { throw 'Live session exceeded 35 minutes' }
        Start-Sleep -Milliseconds 500
    }
} catch {
    $_ | Out-String | Set-Content (Join-Path $output 'desktop-error.txt') -Encoding utf8
} finally {
    foreach ($role in @('attacker','target')) {
        $roleOutput = Join-Path $output $role
        if (-not (Test-Path (Join-Path $roleOutput 'runtime.txt'))) { continue }
        $runtimeText = Get-Content (Join-Path $roleOutput 'runtime.txt') -Raw
        if ($runtimeText -match '(?m)^pid=(\d+)\r?$') {
            & (Join-Path (Split-Path $launch.java) 'jcmd.exe') $Matches[1] JFR.dump ('filename=' + (Join-Path $roleOutput 'client.jfr')) 2>&1 |
                Out-File (Join-Path $roleOutput 'jfr-dump.txt') -Encoding utf8
        }
        $shutdownRevision = 'shutdown-' + [guid]::NewGuid().ToString('N')
        $shutdownFile = Join-Path $roleOutput 'shutdown.properties'
        [IO.File]::WriteAllText($shutdownFile, ("revision=" + $shutdownRevision + "`nstop=true`n"), [Text.Encoding]::ASCII)
        Move-Item -LiteralPath $shutdownFile -Destination (Join-Path $roleOutput 'control.properties') -Force
    }
    $drainDeadline = [DateTime]::UtcNow.AddSeconds(15)
    do {
        $pendingDrivers = @(@('attacker','target') | Where-Object {
            (Test-Path (Join-Path $output ($_ + '/runtime.txt'))) -and
            -not (Test-Path (Join-Path $output ($_ + '/driver-complete.txt')))
        })
        if ($pendingDrivers.Count -eq 0) { break }
        Start-Sleep -Milliseconds 100
    } while ([DateTime]::UtcNow -lt $drainDeadline)
    foreach ($ownedGame in $games) {
        $process = if ($ownedGame.pid -gt 0) { Get-Process -Id $ownedGame.pid -ErrorAction SilentlyContinue } else { $null }
        if ($process) { Stop-Process -Id $process.Id -Force -ErrorAction SilentlyContinue }
        if (-not $ownedGame.task.HasExited) { Stop-Process -Id $ownedGame.task.Id -Force -ErrorAction SilentlyContinue }
    }
    foreach ($role in @('attacker','target')) {
        $gcLog = Join-Path $output ($role + '/game/gc.log')
        if (Test-Path $gcLog) { Copy-Item $gcLog (Join-Path $output ($role + '/gc.log')) }
    }
    Set-Content (Join-Path $output 'desktop-complete.txt') ([DateTime]::UtcNow.ToString('o'))
}
