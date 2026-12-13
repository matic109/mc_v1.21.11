$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent (Split-Path -Parent (Split-Path -Parent $PSScriptRoot))
$classes = Join-Path $repo ('build/auto-mace-live/observer-classes/' + [guid]::NewGuid().ToString('N'))
$libraries = Join-Path $repo 'build/pearl-anticheat-check/server/libraries'
$classpath = @([IO.Directory]::EnumerateFiles($libraries, '*.jar', [IO.SearchOption]::AllDirectories)) -join ';'
$classpath += ';' + (Join-Path $repo 'build/auto-mace-live/downloads/NoCheatPlus-294.jar')
$classpath += ';' + (Join-Path $repo 'build/auto-mace-live/downloads/grimac-bukkit-2.3.75-2168f82.jar')
New-Item -ItemType Directory -Path $classes -Force | Out-Null
$nativePreference = $ErrorActionPreference
try {
    $ErrorActionPreference = 'Continue'
    & javac --release 21 -proc:none -cp $classpath -d $classes (Join-Path $PSScriptRoot 'server/MaceObserver.java') (Join-Path $PSScriptRoot 'server/NcpObserver.java') (Join-Path $PSScriptRoot 'server/GrimObserver.java') 2>&1 |
        ForEach-Object { $_.ToString() }
    $compileExit = $LASTEXITCODE
} finally { $ErrorActionPreference = $nativePreference }
if ($compileExit -ne 0) { throw 'Server observer compilation failed' }
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'server/plugin.yml') -Destination $classes
& jar --create --file (Join-Path $repo 'build/auto-mace-live/MaceObserver.jar') -C $classes .
if ($LASTEXITCODE -ne 0) { throw 'Server observer packaging failed' }
foreach ($mode in @('grim','ncp')) {
    Copy-Item -LiteralPath (Join-Path $repo 'build/auto-mace-live/MaceObserver.jar') -Destination (Join-Path $repo ('build/auto-mace-live/' + $mode + '/plugins/MaceObserver.jar'))
}
