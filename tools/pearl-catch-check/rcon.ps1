param([Parameter(Mandatory=$true)][string]$Command)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$settings = @{}
Get-Content -LiteralPath (Join-Path $repo 'build\pearl-anticheat-check\server\server.properties') | ForEach-Object {
    if ($_ -match '^([^#=]+)=(.*)$') { $settings[$Matches[1]] = $Matches[2] }
}
$connection = [System.Net.Sockets.TcpClient]::new()
try {
    $connection.Connect('127.0.0.1', [int]$settings['rcon.port'])
    $stream = $connection.GetStream()
    $stream.ReadTimeout = 5000
    $reader = [System.IO.BinaryReader]::new($stream)
    $id = 0
    foreach ($request in @(@(3, $settings['rcon.password']), @(2, $Command))) {
        $id++
        $data = [Text.Encoding]::UTF8.GetBytes([string]$request[1])
        $buffer = [System.IO.MemoryStream]::new()
        $writer = [System.IO.BinaryWriter]::new($buffer)
        $writer.Write([int]($data.Length + 10))
        $writer.Write([int]$id)
        $writer.Write([int]$request[0])
        $writer.Write([byte[]]$data)
        $writer.Write([byte]0)
        $writer.Write([byte]0)
        $writer.Flush()
        $frameBytes = $buffer.ToArray()
        $stream.Write($frameBytes, 0, $frameBytes.Length)
        $stream.Flush()
        $writer.Dispose()
        $received = $false
        for ($attempt = 0; $attempt -lt 4; $attempt++) {
            $length = $reader.ReadInt32()
            if ($length -lt 10 -or $length -gt 1048576) { throw 'Invalid local RCON frame.' }
            $frame = $reader.ReadBytes($length)
            if ($frame.Length -ne $length) { throw 'Truncated local RCON frame.' }
            $responseId = [BitConverter]::ToInt32($frame, 0)
            $responseType = [BitConverter]::ToInt32($frame, 4)
            if ($responseId -eq -1) { throw 'Local RCON authentication rejected.' }
            if ($responseId -ne $id -or ($request[0] -eq 3 -and $responseType -ne 2)) { continue }
            if ($request[0] -eq 2) { [Text.Encoding]::UTF8.GetString($frame, 8, $length - 10) }
            $received = $true
            break
        }
        if (-not $received) { throw 'Unexpected local RCON response.' }
    }
} finally { $connection.Dispose() }
