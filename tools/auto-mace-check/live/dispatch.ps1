param([string]$Run, [string]$Executable)
$ErrorActionPreference = 'Stop'
$repo = Split-Path -Parent (Split-Path -Parent (Split-Path -Parent $PSScriptRoot))
$taskName = 'AutoMaceLocal-' + [guid]::NewGuid().ToString('N')
$service = New-Object -ComObject 'Schedule.Service'
$service.Connect()
$folder = $service.GetFolder('\')
$definition = $service.NewTask(0)
$account = [Security.Principal.WindowsIdentity]::GetCurrent().Name
$definition.Principal.UserId = $account
$definition.Principal.LogonType = 3
$definition.Settings.ExecutionTimeLimit = 'PT40M'
$definition.Settings.DisallowStartIfOnBatteries = $false
$definition.Settings.StopIfGoingOnBatteries = $false
$action = $definition.Actions.Create(0)
$action.Path = Join-Path $env:SystemRoot 'System32/WindowsPowerShell/v1.0/powershell.exe'
$action.Arguments = '-NoProfile -File "' + (Join-Path $PSScriptRoot 'desktop.ps1') + '" -Run "' + $Run + '" -Executable "' + $Executable + '"'
$action.WorkingDirectory = $repo
$registered = $folder.RegisterTaskDefinition($taskName, $definition, 6, $account, $null, 3)
[void]$registered.Run($null)
Set-Content (Join-Path (Join-Path $repo $Run) 'task-name.txt') $taskName
