param([string]$Output = 'build\pearl-anticheat-check\payload-manifest.json',
      [string]$Executable = 'launcher\dist\MatictfLauncher.exe')
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$exe = if ([IO.Path]::IsPathRooted($Executable)) { $Executable } else { Join-Path $repo $Executable }
$payload = Join-Path $repo 'build\injection\matictf_runtime.jar'
$agent = Join-Path $repo 'build\injection\matictf_attach_agent.jar'
Add-Type -AssemblyName System.IO.Compression.FileSystem
if (-not ('PearlPayloadResources' -as [type])) {
    Add-Type -TypeDefinition @'
using System;
using System.Runtime.InteropServices;
public static class PearlPayloadResources {
    [DllImport("kernel32.dll", CharSet=CharSet.Unicode, SetLastError=true)] public static extern IntPtr LoadLibraryEx(string file, IntPtr ignored, uint flags);
    [DllImport("kernel32.dll", SetLastError=true)] public static extern IntPtr FindResource(IntPtr module, IntPtr name, IntPtr type);
    [DllImport("kernel32.dll")] public static extern uint SizeofResource(IntPtr module, IntPtr resource);
    [DllImport("kernel32.dll")] public static extern IntPtr LoadResource(IntPtr module, IntPtr resource);
    [DllImport("kernel32.dll")] public static extern IntPtr LockResource(IntPtr resource);
    [DllImport("kernel32.dll")] public static extern bool FreeLibrary(IntPtr module);
    public static byte[] Read(string file, int id) {
        IntPtr module = LoadLibraryEx(file, IntPtr.Zero, 2);
        if (module == IntPtr.Zero) throw new Exception("Cannot open executable resources");
        try {
            IntPtr resource = FindResource(module, (IntPtr)id, (IntPtr)10);
            if (resource == IntPtr.Zero) throw new Exception("Missing embedded resource " + id);
            byte[] data = new byte[checked((int)SizeofResource(module, resource))];
            Marshal.Copy(LockResource(LoadResource(module, resource)), data, 0, data.Length);
            return data;
        } finally { FreeLibrary(module); }
    }
}
'@
}
function Hash-Bytes([byte[]]$Bytes) {
    $digest = [Security.Cryptography.SHA256]::Create()
    try { return ([BitConverter]::ToString($digest.ComputeHash($Bytes))).Replace('-', '').ToLowerInvariant() }
    finally { $digest.Dispose() }
}
$manifest = [ordered]@{ recordedUtc = [DateTime]::UtcNow.ToString('o'); artifacts = @(); classes = @(); sources = @() }
foreach ($resource in @(@(101, $payload), @(102, $agent))) {
    $diskHash = (Get-FileHash -LiteralPath $resource[1]).Hash.ToLowerInvariant()
    $embeddedHash = Hash-Bytes ([PearlPayloadResources]::Read($exe, $resource[0]))
    if ($diskHash -ne $embeddedHash) { throw ('Embedded bytes differ from built artifact: ' + $resource[1]) }
    $manifest.artifacts += [ordered]@{ resource = $resource[0]; path = $resource[1].Substring($repo.Length + 1); sha256 = $diskHash; embeddedSha256 = $embeddedHash }
}
$manifest.executableSha256 = (Get-FileHash -LiteralPath $exe).Hash.ToLowerInvariant()
$zip = [IO.Compression.ZipFile]::OpenRead($payload)
try {
    foreach ($classRoot in @('build\classes\java\main', 'build\classes\java\runtimeClient')) {
        $absolute = Join-Path $repo $classRoot
        foreach ($file in [IO.Directory]::EnumerateFiles($absolute, '*.class', [IO.SearchOption]::AllDirectories)) {
            $name = $file.Substring($absolute.Length + 1).Replace('\', '/')
            $entry = $zip.GetEntry($name)
            if (-not $entry) { throw ('Payload omits compiled class: ' + $name) }
            $memory = [IO.MemoryStream]::new()
            $input = $entry.Open()
            try { $input.CopyTo($memory); $hash = Hash-Bytes $memory.ToArray() }
            finally { $input.Dispose(); $memory.Dispose() }
            if ($hash -ne (Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant()) { throw ('Payload class differs from tested compilation: ' + $name) }
            $manifest.classes += [ordered]@{ entry = $name; sha256 = $hash }
        }
    }
    if (@($zip.Entries | Where-Object { $_.FullName -match 'dev/mccheat/(check|runtimecheck)/|RuntimeProbe|ProjectileSeed' }).Count -ne 0) {
        throw 'Test classes entered the shipping payload'
    }
    $marker = [IO.StreamReader]::new($zip.GetEntry('matictf-injection.properties').Open())
    try { $manifest.buildMarker = $marker.ReadToEnd() } finally { $marker.Dispose() }
} finally { $zip.Dispose() }
foreach ($sourceRoot in @('src', 'configs', 'launcher\agent\java', 'launcher\runtime\java', 'tools\auto-mace-check', 'tools\pearl-catch-check', 'launcher\runtime-check\java')) {
    foreach ($file in [IO.Directory]::EnumerateFiles((Join-Path $repo $sourceRoot), '*', [IO.SearchOption]::AllDirectories) | Sort-Object) {
        if ($file -match '[\\/]__pycache__[\\/]' -or [IO.Path]::GetExtension($file) -eq '.pyc') { continue }
        $manifest.sources += [ordered]@{ path = $file.Substring($repo.Length + 1).Replace('\', '/'); sha256 = (Get-FileHash -LiteralPath $file).Hash.ToLowerInvariant() }
    }
}
foreach ($name in @('build.gradle', 'gradle.properties', 'launcher\build.ps1', 'launcher\runtime-check.init.gradle', 'launcher\engine.cpp', 'launcher\engine.hpp', 'launcher\launcher.cpp')) {
    $manifest.sources += [ordered]@{ path = $name.Replace('\', '/'); sha256 = (Get-FileHash -LiteralPath (Join-Path $repo $name)).Hash.ToLowerInvariant() }
}
$destination = Join-Path $repo $Output
[IO.Directory]::CreateDirectory((Split-Path -Parent $destination)) | Out-Null
$manifest | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath $destination -Encoding UTF8
Write-Output ('PASS: embedded payload/agent match built bytes; ' + $manifest.classes.Count + ' classes match compilation. Manifest: ' + $destination)
