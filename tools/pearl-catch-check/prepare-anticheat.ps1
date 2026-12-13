$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$root = Join-Path $repo 'build\pearl-anticheat-check'
$downloads = Join-Path $root 'downloads'
$server = Join-Path $root 'server'
New-Item -ItemType Directory -Path $downloads, (Join-Path $server 'plugins') -Force | Out-Null

$artifacts = @(
    @{
        Name = 'paper-1.21.11-132.jar'
        Url = 'https://fill-data.papermc.io/v1/objects/5ffef465eeeb5f2a3c23a24419d97c51afd7dbb4923ff42df9a3f58bba1ccfba/paper-1.21.11-132.jar'
        Hash = '5ffef465eeeb5f2a3c23a24419d97c51afd7dbb4923ff42df9a3f58bba1ccfba'
        Algorithm = 'SHA256'
    },
    @{
        Name = 'grimac-bukkit-2.3.75-2168f82.jar'
        Url = 'https://cdn.modrinth.com/data/LJNGWSvH/versions/U78MQ1Y4/grimac-bukkit-2.3.75-2168f82.jar'
        Hash = '0db2e02506d9d30470bdb10ad80111698a3847c4fbea3433546d772a0bf3da7772cc3cc65c2f7664cbe5ebed24c23042e0e75eb45bdac29a51fb94e61db32267'
        Algorithm = 'SHA512'
    }
)
foreach ($artifact in $artifacts) {
    $file = Join-Path $downloads $artifact.Name
    if (-not (Test-Path -LiteralPath $file)) {
        Invoke-WebRequest -UseBasicParsing -Uri $artifact.Url -OutFile $file
    }
    if ((Get-FileHash -LiteralPath $file -Algorithm $artifact.Algorithm).Hash -ne $artifact.Hash) {
        throw ('Checksum mismatch: ' + $artifact.Name)
    }
}
if (-not (Test-Path -LiteralPath (Join-Path $server 'plugins\grimac.jar'))) {
    Copy-Item -LiteralPath (Join-Path $downloads $artifacts[1].Name) -Destination (Join-Path $server 'plugins\grimac.jar')
}
if ((Get-FileHash -LiteralPath (Join-Path $server 'plugins\grimac.jar') -Algorithm SHA512).Hash -ne $artifacts[1].Hash) {
    throw 'Installed Grim plugin differs from the pinned unmodified artifact.'
}
$properties = Join-Path $server 'server.properties'
if (-not (Test-Path -LiteralPath $properties)) {
    Set-Content -LiteralPath $properties -Encoding Ascii -Value @(
        'server-ip=127.0.0.1', 'server-port=25579', 'online-mode=false',
        'enforce-secure-profile=false', 'enable-rcon=true', 'rcon.port=25589',
        ('rcon.password=' + [Guid]::NewGuid().ToString('N')),
        'broadcast-rcon-to-ops=false', 'broadcast-console-to-ops=false',
        'spawn-protection=0', 'level-name=pearlcheck', 'level-type=minecraft:flat',
        'generate-structures=false', 'gamemode=survival', 'difficulty=peaceful',
        'view-distance=3', 'simulation-distance=3', 'max-players=1',
        'enable-status=false', 'max-tick-time=60000',
        'motd=Disposable local PearlCatch Grim check'
    )
}
Write-Output ('Pinned server artifacts verified under ' + $root)
