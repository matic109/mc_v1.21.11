param([string]$OutputName = 'MatictfLauncher.exe')
$ErrorActionPreference = 'Stop'
if ([IO.Path]::GetFileName($OutputName) -ne $OutputName -or $OutputName -notmatch '\.exe$') {
    throw 'OutputName must be an EXE filename in launcher/dist.'
}

$launcherRoot = $PSScriptRoot
$repoRoot = Split-Path -Parent $launcherRoot
$buildDirectory = Join-Path $launcherRoot 'build'
$outputDirectory = Join-Path $launcherRoot 'dist'
$cacheDirectory = Join-Path $buildDirectory 'cache'

Push-Location $repoRoot
try {
    # Gradle's JVM emits a harmless sharing warning on stderr when the bridge
    # check appends its bootstrap classpath. Inspect the native exit code,
    # rather than treating every stderr record as a PowerShell exception.
    $previousPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        & '.\gradlew.bat' --no-daemon --console=plain --init-script launcher/runtime-check.init.gradle build runtimePayloadJar attachAgentJar checkRuntimeBridge checkRuntimeBytecode
        $gradleExit = $LASTEXITCODE
    } finally { $ErrorActionPreference = $previousPreference }
    if ($gradleExit -ne 0) { throw "Gradle build failed with exit code $gradleExit." }
} finally {
    Pop-Location
}

$jar = Join-Path $repoRoot 'build\injection\matictf_runtime.jar'
$normalJar = Join-Path $repoRoot 'build\libs\matictf_client.jar'
$agent = Join-Path $repoRoot 'build\injection\matictf_attach_agent.jar'
if (-not (Test-Path -LiteralPath $jar -PathType Leaf)) { throw "Injectable payload is missing: $jar" }
if (-not (Test-Path -LiteralPath $normalJar -PathType Leaf)) { throw "Normal client JAR is missing: $normalJar" }
if (-not (Test-Path -LiteralPath $agent -PathType Leaf)) { throw "Attachment agent is missing: $agent" }

$compiler = Get-Command g++ -ErrorAction Stop
$resourceCompiler = Get-Command windres -ErrorAction Stop
New-Item -ItemType Directory -Force -Path $cacheDirectory, $outputDirectory | Out-Null

$jarResource = (Resolve-Path -LiteralPath $jar).Path.Replace('\', '/')
$agentResource = (Resolve-Path -LiteralPath $agent).Path.Replace('\', '/')
$manifestResource = (Join-Path $launcherRoot 'launcher.manifest').Replace('\', '/')
$resourceFile = Join-Path $buildDirectory 'launcher.rc'
$resourceObject = Join-Path $buildDirectory 'launcher_resources.o'
$payloadHeader = Join-Path $cacheDirectory 'payload.generated.hpp'
$mainObject = Join-Path $cacheDirectory 'launcher.o'
$engineObject = Join-Path $cacheDirectory 'engine.o'
$executable = Join-Path $outputDirectory $OutputName

Add-Type -AssemblyName System.IO.Compression.FileSystem
$payloadArchive = [System.IO.Compression.ZipFile]::OpenRead($jar)
try {
    $marker = $payloadArchive.GetEntry('matictf-injection.properties')
    if (-not $marker) { throw 'The runtime payload has no build marker.' }
    $reader = [System.IO.StreamReader]::new($marker.Open())
    try { $markerText = $reader.ReadToEnd() } finally { $reader.Dispose() }
    if ($markerText -notmatch '(?m)^build=([a-f0-9]{64})\r?$') { throw 'The runtime payload build marker is invalid.' }
    $modSha = $Matches[1]
} finally { $payloadArchive.Dispose() }
$buildHeader = "#pragma once`ninline constexpr char kPayloadBuild[] = `"$modSha`";`n"
Set-Content -LiteralPath $payloadHeader -Encoding Ascii -Value $buildHeader

$resourceContents = "101 RCDATA `"$jarResource`"`n102 RCDATA `"$agentResource`"`n1 24 `"$manifestResource`""
Set-Content -LiteralPath $resourceFile -Encoding Ascii -Value $resourceContents
& $resourceCompiler.Source -i $resourceFile -o $resourceObject
if ($LASTEXITCODE -ne 0) { throw "Windows resource compilation failed with exit code $LASTEXITCODE." }

$javaHome = $env:JAVA_HOME
if ([string]::IsNullOrWhiteSpace($javaHome) -or -not (Test-Path (Join-Path $javaHome 'include\jni.h'))) {
    $javacCommand = Get-Command javac -ErrorAction Stop
    $javaHome = Split-Path -Parent (Split-Path -Parent $javacCommand.Source)
}
if (-not (Test-Path (Join-Path $javaHome 'bin\java.exe')) -or
    -not (Test-Path (Join-Path $javaHome 'jmods\jdk.attach.jmod'))) {
    throw 'Set JAVA_HOME to an installed 64-bit Java 21 JDK with the JDK Attach API.'
}
$commonFlags = @('-std=c++20', '-O2', '-Wall', '-Wextra', '-Wpedantic', '-Werror', '-static', '-static-libgcc', '-static-libstdc++', '-I', $cacheDirectory)
foreach ($file in @(@((Join-Path $launcherRoot 'launcher.cpp'), $mainObject), @((Join-Path $launcherRoot 'engine.cpp'), $engineObject))) {
    & $compiler.Source @commonFlags -c $file[0] -o $file[1]
    if ($LASTEXITCODE -ne 0) { throw "C++ compilation failed for $($file[0]) with exit code $LASTEXITCODE." }
}

$libraries = @('-static', '-static-libgcc', '-static-libstdc++', '-lcomctl32', '-lshell32', '-lole32', '-luuid', '-lcomdlg32', '-lgdi32', '-lgdiplus', '-ladvapi32', '-luserenv', '-lversion')
& $compiler.Source '-mwindows' '-municode' '-Wl,--no-insert-timestamp' $mainObject $engineObject $resourceObject @libraries -o $executable
if ($LASTEXITCODE -ne 0) { throw "Launcher link failed with exit code $LASTEXITCODE." }

Write-Host "Launcher created: $executable"
Write-Host "Build ID: $modSha"
