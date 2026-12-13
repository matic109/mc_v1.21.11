$ErrorActionPreference = 'Stop'
$observerRepo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$observerClasses = Join-Path $observerRepo ('build/pearl-reliability-review/observer-classes/' + [Guid]::NewGuid().ToString('N'))
$observerLibraries = Join-Path $observerRepo 'build/pearl-anticheat-check/server/libraries'
$observerClasspath = @([IO.Directory]::EnumerateFiles($observerLibraries, '*.jar', [IO.SearchOption]::AllDirectories)) -join ';'
$observerClasspath += ';' + (Join-Path $observerRepo 'build/pearl-anticheat-check/server/plugins/grimac.jar')
New-Item -ItemType Directory -Path $observerClasses | Out-Null
& javac --release 21 -proc:none -cp $observerClasspath -d $observerClasses (Join-Path $PSScriptRoot 'server/PearlObserver.java')
if ($LASTEXITCODE -ne 0) { throw 'Pearl observer compilation failed' }
Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'server/plugin.yml') -Destination $observerClasses
$observerJar = Join-Path $observerRepo 'build/pearl-reliability-review/PearlObserver.jar'
& jar --create --file $observerJar -C $observerClasses .
if ($LASTEXITCODE -ne 0) { throw 'Pearl observer packaging failed' }
Write-Output $observerJar
