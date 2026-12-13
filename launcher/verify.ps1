param([switch]$SkipBuild, [ValidateSet('Vanilla', 'Fabric')][string]$Mode = 'Vanilla', [string]$LoaderVersion = '', [string]$ResultsPath = '', [string]$ExecutablePath = '')
$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$fabric = $Mode -eq 'Fabric'
$results = Join-Path $repoRoot $(if ($fabric) { 'build\runtime-check\fabric-results' } else { 'build\runtime-check\results' })
if ($ResultsPath) {
    $results = if ([IO.Path]::IsPathRooted($ResultsPath)) { $ResultsPath } else { Join-Path $repoRoot $ResultsPath }
    if (Test-Path -LiteralPath $results) { throw ('Refusing to replace retained evidence: ' + $results) }
}
$instance = Join-Path $repoRoot ('build\runtime-check\' + $(if ($fabric) { 'fabric' } else { 'vanilla' }) + ' with spaces ' + [char]0x00FC)
$gradleProperties = @()
if ($LoaderVersion) {
    if ($LoaderVersion -notmatch '^\d+\.\d+\.\d+$') { throw 'LoaderVersion must contain three numeric components.' }
    $gradleProperties += '-Ploader_version=' + $LoaderVersion
}
$executable = Join-Path $PSScriptRoot 'dist\MatictfLauncher.exe'
if ($ExecutablePath) {
    $executable = if ([IO.Path]::IsPathRooted($ExecutablePath)) { $ExecutablePath } else { Join-Path $repoRoot $ExecutablePath }
}
$checks = [System.Collections.Generic.List[string]]::new()
$gui = $null
$gameTask = $null
$gamePid = 0
$commandIndex = 0
$runtimeRunToken = [Guid]::NewGuid().ToString('N')
$runtimeTokenArgument = '-Dmatictf.runtimeCheck.token=' + $runtimeRunToken

function Require([bool]$Condition, [string]$Label) {
    if (-not $Condition) { throw $Label }
    $checks.Add('PASS: ' + $Label)
}

function Wait-For([scriptblock]$Predicate, [int]$Seconds = 60, [int]$Interval = 100) {
    $deadline = [DateTime]::UtcNow.AddSeconds($Seconds)
    while (-not (& $Predicate)) {
        if ([DateTime]::UtcNow -ge $deadline) { throw "Timed out: $Predicate" }
        if ($gameTask -and $gameTask.HasExited) { throw 'The disposable game exited before completing verification.' }
        Start-Sleep -Milliseconds $Interval
    }
}

function Invoke-Checked([string]$File, [string[]]$Arguments, [int]$ExpectedExit = 0) {
    $script:commandIndex++
    $prefix = Join-Path $results ('command-' + $script:commandIndex)
    $quoted = @($Arguments | ForEach-Object {
        if ($_.Contains('"') -or $_.EndsWith('\')) { throw 'Unsupported verification argument.' }
        '"' + $_ + '"'
    })
    $process = Start-Process -FilePath $File -ArgumentList ($quoted -join ' ') -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput ($prefix + '.out.txt') -RedirectStandardError ($prefix + '.err.txt')
    $retainedHandle = $process.Handle
    if (-not $process.WaitForExit(60000)) { throw 'Verification command exceeded one minute.' }
    $text = (Get-Content -LiteralPath ($prefix + '.out.txt') -Raw -Encoding UTF8) + `
        (Get-Content -LiteralPath ($prefix + '.err.txt') -Raw -Encoding UTF8)
    if ($process.ExitCode -ne $ExpectedExit) { throw "Expected exit $ExpectedExit, received $($process.ExitCode): $text" }
    return $text
}

function Window-Text([IntPtr]$Handle) {
    $text = [System.Text.StringBuilder]::new(4096)
    [void][MatictfRuntimeNative]::ReadText($Handle, 0xD, [IntPtr]$text.Capacity, $text)
    return $text.ToString()
}

function Save-Window([IntPtr]$Window, [string]$Name) {
    $rect = [MatictfRuntimeNative+Rect]::new()
    [void][MatictfRuntimeNative]::GetWindowRect($Window, [ref]$rect)
    $bitmap = [System.Drawing.Bitmap]::new(($rect.Right - $rect.Left), ($rect.Bottom - $rect.Top))
    $graphics = [System.Drawing.Graphics]::FromImage($bitmap)
    $dc = $graphics.GetHdc()
    try { [void][MatictfRuntimeNative]::PrintWindow($Window, $dc, 0) }
    finally { $graphics.ReleaseHdc($dc); $graphics.Dispose() }
    try { $bitmap.Save((Join-Path $results $Name), [System.Drawing.Imaging.ImageFormat]::Png) }
    finally { $bitmap.Dispose() }
}

function Test-LoaderAppearance([IntPtr]$Window, [string]$Name, [switch]$Complete) {
    Save-Window $Window $Name
    $image = [System.Drawing.Bitmap]::new((Join-Path $results $Name))
    try {
        $scale = $image.Width / 758.0
        Require ([Math]::Abs($image.Height - 437 * $scale) -le 1) 'Loader preserves the reference panel proportions'
        $client = [MatictfRuntimeNative+Rect]::new()
        [void][MatictfRuntimeNative]::GetClientRect($Window, [ref]$client)
        Require ($client.Right -eq $image.Width -and $client.Bottom -eq $image.Height) 'Loader has no native title bar or frame'
        $region = [MatictfRuntimeNative]::CreateRectRgn(0, 0, 0, 0)
        try {
            [void][MatictfRuntimeNative]::GetWindowRgn($Window, $region)
            Require (-not [MatictfRuntimeNative]::PtInRegion($region, 0, 0) -and
                [MatictfRuntimeNative]::PtInRegion($region, [int]($image.Width / 2), [int]($image.Height / 2))) 'Panel has clipped rounded corners'
        } finally { [void][MatictfRuntimeNative]::DeleteObject($region) }
        $green = 0
        $trackWidth = [int][Math]::Round(228 * $scale)
        for ($x = 0; $x -lt $trackWidth; $x++) {
            $pixel = $image.GetPixel([int][Math]::Round(265 * $scale) + $x, [int][Math]::Round(242 * $scale))
            if ($pixel.G - $pixel.R -gt 50 -and $pixel.G - $pixel.B -gt 10) { $green++ }
        }
        if ($Complete) { Require ($green -ge $trackWidth - 3) 'Acknowledged loading fills the green line completely' }
        else { Require ($green -gt 0 -and $green -lt $trackWidth) 'Partial loading renders a proportionate green progress line' }
        $background = $image.GetPixel([int](200 * $scale), [int](200 * $scale))
        Require ($background.R -lt 35 -and $background.G -lt 40 -and $background.B -lt 35) 'Panel retains the reference charcoal background'
        Require (-not [MatictfRuntimeNative]::IsWindowVisible([MatictfRuntimeNative]::GetDlgItem($Window, 2010))) 'Loading surface contains no extra status caption'
        Require ([MatictfRuntimeNative]::IsWindowVisible([MatictfRuntimeNative]::GetDlgItem($Window, 2108))) 'Top-right cancel button stays available during loading'
    } finally { $image.Dispose() }
}

New-Item -ItemType Directory -Force -Path $results | Out-Null
Push-Location $repoRoot
try {
    if ([System.Diagnostics.Process]::GetCurrentProcess().SessionId -eq 0) { throw 'Run this verification on the logged-in Windows desktop.' }
    if (-not $SkipBuild) { & (Join-Path $PSScriptRoot 'build.ps1') }
    & '.\gradlew.bat' --init-script launcher/runtime-check.init.gradle runtimeCheckJar --console=plain @gradleProperties
    if ($LASTEXITCODE -ne 0) { throw 'Could not build the runtime verification probe.' }
    foreach ($name in @('result.txt', 'native-result.txt', 'checks.txt', 'native-checks.txt', 'keyboard-ready.txt', 'modules-complete.txt', 'duplicate.checked', 'screenshots/injected-menu.png', 'loader-loading.png', 'loader-cancel.png', 'loader-start.png', 'loader-ready.png')) {
        $path = Join-Path $results $name
        if (Test-Path -LiteralPath $path) { Remove-Item -LiteralPath $path }
    }
    if (-not $fabric) { Require (-not (Test-Path -LiteralPath (Join-Path $instance 'mods'))) 'Disposable instance starts with no mods directory' }
    Add-Type -AssemblyName System.Drawing
    Add-Type -TypeDefinition @'
using System;
using System.Text;
using System.Runtime.InteropServices;
public static class MatictfRuntimeNative {
    [StructLayout(LayoutKind.Sequential)] public struct Rect { public int Left, Top, Right, Bottom; }
    public delegate bool WindowCallback(IntPtr window, IntPtr context);
    [DllImport("user32.dll")] public static extern bool EnumWindows(WindowCallback callback, IntPtr context);
    [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr window, out uint processId);
    [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr window);
    [DllImport("user32.dll")] public static extern IntPtr GetDlgItem(IntPtr window, int id);
    [DllImport("user32.dll", EntryPoint="SendMessageW", CharSet=CharSet.Unicode)] public static extern IntPtr ReadText(IntPtr window, uint message, IntPtr capacity, StringBuilder text);
    [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr window, out Rect rect);
    [DllImport("user32.dll")] public static extern bool GetClientRect(IntPtr window, out Rect rect);
    [DllImport("user32.dll")] public static extern int GetWindowRgn(IntPtr window, IntPtr region);
    [DllImport("gdi32.dll")] public static extern IntPtr CreateRectRgn(int left, int top, int right, int bottom);
    [DllImport("gdi32.dll")] public static extern bool PtInRegion(IntPtr region, int x, int y);
    [DllImport("gdi32.dll")] public static extern bool DeleteObject(IntPtr value);
    [DllImport("user32.dll")] public static extern bool IsIconic(IntPtr window);
    [DllImport("user32.dll")] public static extern IntPtr SetThreadDpiAwarenessContext(IntPtr context);
    [DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr window, IntPtr dc, uint flags);
    [DllImport("user32.dll")] public static extern bool PostMessage(IntPtr window, uint message, IntPtr wParam, IntPtr lParam);
    [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
    [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr window);
    [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr window, int command);
    [DllImport("user32.dll")] public static extern bool BringWindowToTop(IntPtr window);
    [DllImport("user32.dll")] public static extern bool AttachThreadInput(uint first, uint second, bool attach);
    [DllImport("kernel32.dll")] public static extern uint GetCurrentThreadId();
    [DllImport("user32.dll")] public static extern void keybd_event(byte key, byte scan, uint flags, UIntPtr extra);
    public static bool ActivateGame(IntPtr window) {
        uint ignored;
        uint foreground = GetWindowThreadProcessId(GetForegroundWindow(), out ignored);
        uint target = GetWindowThreadProcessId(window, out ignored);
        uint current = GetCurrentThreadId();
        bool linkedForeground = foreground != 0 && foreground != current && AttachThreadInput(current, foreground, true);
        bool linkedTarget = target != foreground && target != current && AttachThreadInput(current, target, true);
        try { ShowWindow(window, 9); BringWindowToTop(window); SetForegroundWindow(window); }
        finally {
            if (linkedTarget) AttachThreadInput(current, target, false);
            if (linkedForeground) AttachThreadInput(current, foreground, false);
        }
        if (GetForegroundWindow() != window) {
            keybd_event(0x12, 0, 0, UIntPtr.Zero);
            try { SetForegroundWindow(window); }
            finally { keybd_event(0x12, 0, 2, UIntPtr.Zero); }
        }
        return GetForegroundWindow() == window;
    }
    public static IntPtr GameWindow(uint processId) {
        IntPtr result = IntPtr.Zero;
        EnumWindows((window, context) => {
            uint owner;
            GetWindowThreadProcessId(window, out owner);
            if (owner != processId || !IsWindowVisible(window)) return true;
            result = window;
            return false;
        }, IntPtr.Zero);
        return result;
    }
}
'@
    [void][MatictfRuntimeNative]::SetThreadDpiAwarenessContext([IntPtr](-4))
    foreach ($bad in @('-1', '123abc', '99999999999999999999')) { [void](Invoke-Checked $executable @('--inject', $bad) 2) }
    [void](Invoke-Checked $executable @('--inject', [string]$PID) 1)
    Require $true 'Malformed PID and non-Java process rejection pass'
    $gameTaskName = if ($fabric) { 'runRuntimeFabric' } else { 'runRuntimeVanilla' }
    $gameCommand = '""' + (Join-Path $repoRoot 'gradlew.bat') + '" --no-daemon --init-script launcher/runtime-check.init.gradle ' + $gameTaskName + ' -PruntimeCheckToken=' + $runtimeRunToken + ' --console=plain ' + ($gradleProperties -join ' ') + '"'
    $gameTask = Start-Process -FilePath $env:ComSpec -ArgumentList ('/d /c ' + $gameCommand) -WorkingDirectory $repoRoot `
        -RedirectStandardOutput (Join-Path $results 'game-console.txt') -RedirectStandardError (Join-Path $results 'game-stderr.txt') -PassThru -WindowStyle Hidden
    $gameHandle = $gameTask.Handle
    Wait-For {
        $owned = @(Get-CimInstance Win32_Process -Filter "Name='java.exe'" | Where-Object {
            $_.CommandLine -match 'net\.(minecraft\.client\.main\.Main|fabricmc\.loader\.impl\.launch\.knot\.KnotClient)' `
                -and $_.CommandLine -like ('*' + $runtimeTokenArgument + '*') -and $_.SessionId -eq [System.Diagnostics.Process]::GetCurrentProcess().SessionId
        })
        if ($owned.Count -eq 1) { $script:gamePid = [int]$owned[0].ProcessId }
        $script:gamePid -ne 0 -and [MatictfRuntimeNative]::GameWindow($script:gamePid) -ne [IntPtr]::Zero
    } 180
    $java = (Get-Command java -ErrorAction Stop).Source
    $agent = Join-Path $repoRoot 'build\injection\matictf_attach_agent.jar'
    $probe = Join-Path $repoRoot 'build\runtime-check\runtime-check.jar'
    $gui = Start-Process -FilePath $executable -ArgumentList @('--target', [string]$gamePid) -PassThru -WindowStyle Normal
    $cancelHandle = $gui.Handle
    [void]$gui.WaitForInputIdle(10000)
    Wait-For { $gui.Refresh(); $gui.MainWindowHandle -ne [IntPtr]::Zero }
    $cancelWindow = $gui.MainWindowHandle
    $cancelStatus = [MatictfRuntimeNative]::GetDlgItem($cancelWindow, 2010)
    [void][MatictfRuntimeNative]::PostMessage([MatictfRuntimeNative]::GetDlgItem($cancelWindow, 2107), 0xF5, [IntPtr]::Zero, [IntPtr]::Zero)
    Wait-For { [MatictfRuntimeNative]::IsIconic($cancelWindow) } 2 10
    Require $true 'Reference minimize button minimizes the panel'
    [void][MatictfRuntimeNative]::ShowWindow($cancelWindow, 9)
    Wait-For { (Window-Text $cancelStatus).Contains('Loading the client, runtime hooks') } 60 5
    Save-Window $cancelWindow 'loader-cancel.png'
    [void][MatictfRuntimeNative]::PostMessage([MatictfRuntimeNative]::GetDlgItem($cancelWindow, 2108), 0xF5, [IntPtr]::Zero, [IntPtr]::Zero)
    Wait-For { -not [MatictfRuntimeNative]::IsWindowVisible($cancelWindow) } 2 10
    Wait-For { $gui.HasExited } 10 25
    Require ($gui.ExitCode -eq 0) 'Top-right X cancels a running attachment and closes the loader'
    $inactive = Invoke-Checked $java @('--add-modules=jdk.attach', '-cp', ($probe + ';' + $agent), 'dev.mccheat.attach.RuntimeProbe', '--inactive', [string]$gamePid)
    Require ($inactive.Contains('left the game inactive and responsive')) 'Cancelled attachment leaves Minecraft inactive and responsive'
    $gui = Start-Process -FilePath $executable -ArgumentList @('--target', [string]$gamePid) -PassThru -WindowStyle Normal
    $guiHandle = $gui.Handle
    [void]$gui.WaitForInputIdle(10000)
    Wait-For { $gui.Refresh(); $gui.MainWindowHandle -ne [IntPtr]::Zero }
    $status = [MatictfRuntimeNative]::GetDlgItem($gui.MainWindowHandle, 2010)
    Require ($status -ne [IntPtr]::Zero) 'Single-screen executable opens its loader'
    Save-Window $gui.MainWindowHandle 'loader-start.png'
    Wait-For { (Window-Text $status).Contains('Loading the client, runtime hooks') } 60 10
    Test-LoaderAppearance $gui.MainWindowHandle 'loader-loading.png'
    Wait-For { (Window-Text $status).Contains('Client loaded.') -or [MatictfRuntimeNative]::IsWindowVisible([MatictfRuntimeNative]::GetDlgItem($gui.MainWindowHandle, 2008)) } 60
    Require ((Window-Text $status).Contains('Client loaded.')) ('Runtime attachment acknowledged: ' + (Window-Text $status))
    Start-Sleep -Milliseconds 550
    Test-LoaderAppearance $gui.MainWindowHandle 'loader-ready.png' -Complete
    Wait-For { $gui.HasExited } 5 25
    Require ($gui.ExitCode -eq 0) 'Loader closes automatically after acknowledged loading reaches 100 percent'
    if (-not $fabric) { Require (-not (Test-Path -LiteralPath (Join-Path $instance 'mods'))) 'EXE injection leaves mods directory absent' }
    $duplicate = Invoke-Checked $executable @('--inject', [string]$gamePid)
    Require ($duplicate.Contains('already active')) 'Repeat attachment is idempotent'
    $mismatch = Invoke-Checked $java @('--add-modules=jdk.attach', '-cp', $agent, 'dev.mccheat.attach.AttachmentWorker', [string]$gamePid, $agent, [Guid]::NewGuid().ToString('N'), ('0' * 64)) 1
    Require ($mismatch.Contains('another build')) 'Active runtime rejects an incompatible build'
    [void](Invoke-Checked $java @('--add-modules=jdk.attach', '-cp', ($probe + ';' + $agent), 'dev.mccheat.attach.RuntimeProbe', [string]$gamePid, $results))
    Wait-For { (Test-Path -LiteralPath (Join-Path $results 'keyboard-ready.txt')) -or (Test-Path -LiteralPath (Join-Path $results 'result.txt')) } 150
    if (Test-Path -LiteralPath (Join-Path $results 'result.txt')) { throw (Get-Content (Join-Path $results 'checks.txt') -Raw) }
    $gameWindow = [MatictfRuntimeNative]::GameWindow($gamePid)
    Require ([MatictfRuntimeNative]::ActivateGame($gameWindow)) 'Test focuses only its own vanilla game window'
    Start-Sleep -Milliseconds 300
    [MatictfRuntimeNative]::keybd_event(0xA1, 0x36, 0, [UIntPtr]::Zero)
    Start-Sleep -Milliseconds 250
    [MatictfRuntimeNative]::keybd_event(0xA1, 0x36, 2, [UIntPtr]::Zero)
    Save-Window $gameWindow 'game-window.png'
    Wait-For { (Test-Path -LiteralPath (Join-Path $results 'modules-complete.txt')) -or (Test-Path -LiteralPath (Join-Path $results 'result.txt')) } 300
    Set-Content -LiteralPath (Join-Path $results 'duplicate.checked') -Value 'CHECKED' -Encoding Ascii
    Wait-For { Test-Path -LiteralPath (Join-Path $results 'result.txt') }
    Require ((Get-Content -LiteralPath (Join-Path $results 'result.txt') -Raw).Trim() -eq 'PASS') ($Mode + ' game and all runtime module checks pass')
    if (-not $gameTask.WaitForExit(60000)) { throw 'Game failed to exit cleanly.' }
    Require ($gameTask.ExitCode -eq 0) 'Disposable game exits normally'
    Set-Content -LiteralPath (Join-Path $results 'native-result.txt') -Value 'PASS' -Encoding Ascii
} catch {
    $checks.Add('FAIL: ' + $_.Exception.Message)
    Set-Content -LiteralPath (Join-Path $results 'native-result.txt') -Value 'FAIL' -Encoding Ascii
    throw
} finally {
    Set-Content -LiteralPath (Join-Path $results 'native-checks.txt') -Value $checks -Encoding UTF8
    if ($gui -and -not $gui.HasExited) { [void]$gui.CloseMainWindow() }
    if ($gamePid) {
        $ownedGame = Get-CimInstance Win32_Process -Filter "ProcessId=$gamePid" -ErrorAction SilentlyContinue
        if ($ownedGame -and $ownedGame.CommandLine -like ('*' + $runtimeTokenArgument + '*')) {
            [void][MatictfRuntimeNative]::PostMessage([MatictfRuntimeNative]::GameWindow($gamePid), 0x10, [IntPtr]::Zero, [IntPtr]::Zero)
        }
    }
    Pop-Location
}
