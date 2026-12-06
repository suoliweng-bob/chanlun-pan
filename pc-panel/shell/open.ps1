# 打开盯盘窗口：先确认本地服务在跑，再用 Edge/Chrome 的 app 模式开一个没地址栏的独立窗口。
#
#   powershell -ExecutionPolicy Bypass -File open.ps1
#   powershell -ExecutionPolicy Bypass -File open.ps1 -Float -Width 1440 -Height 900
#
# 参数：
#   -Float      不铺满，用 -Width/-Height 开一个居中浮窗（默认铺满工作区）
#   -Width      CSS 像素宽，默认 1600
#   -Height     CSS 像素高，默认 960
#   -TopMost    窗口置顶
#   -NoActivate 摆好位置但不抢焦点
#   -Port       本地服务端口，默认 8898
#   -NoServe    不起服务，只开窗口
#   -Interval   服务里算法循环的间隔秒数，默认 60
#   -Hash       打开时跳到的锚点，如 pick / board
#
# 三个坑（都踩过）：
#   1) 走 http 不走 file://。浏览器只在 http(s) 下给通知权限，file:// 时铃铛是灰的。
#   2) 必须声明 DPI 感知。150% 缩放的机器上 Screen 报逻辑像素、SetWindowPos 吃物理像素，
#      混着用窗口会又小又偏。
#   3) --window-size 吃的是 CSS 像素（DIP），SetWindowPos 吃的是物理像素。
#      150% 下 --window-size=1600 实际占 2400 物理像素，比 1920 的屏幕还宽。
#      所以宽度要先跟缩放比比一次再传给 --window-size，定位则统一用物理像素。

param(
    [switch]$Float,
    [int]$Width = 1600,
    [int]$Height = 960,
    [switch]$TopMost,
    [switch]$NoActivate,
    [int]$Port = 8898,
    [switch]$NoServe,
    [int]$Interval = 60,
    [string]$Hash = ""
)

$ErrorActionPreference = 'Continue'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $here
$page = Join-Path $root 'web\v4\index.html'
$logDir = Join-Path $root 'data'
if (-not (Test-Path -LiteralPath $logDir)) { New-Item -ItemType Directory -Path $logDir | Out-Null }
$logFile = Join-Path $logDir 'open.log'

function Log([string]$m) {
    $line = (Get-Date -Format 'MM-dd HH:mm:ss') + '  ' + $m
    Write-Host $m
    try { Add-Content -LiteralPath $logFile -Value $line -Encoding UTF8 } catch { }
}

Log '--- 启动缠论盯盘 ---'

if (-not (Test-Path -LiteralPath $page)) {
    Log "找不到页面：$page"
    Log '这个包不完整，重新解压一份完整的 pc-panel.zip'
    Start-Sleep -Seconds 3
    exit 1
}

Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
if (-not ('PW3' -as [type])) {
    Add-Type -TypeDefinition @"
using System;
using System.Text;
using System.Runtime.InteropServices;
public class PW3 {
    [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
    [DllImport("user32.dll")] public static extern bool SetWindowPos(IntPtr hWnd, IntPtr after, int X, int Y, int cx, int cy, uint flags);
    [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr hWnd);
    [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr hWnd, int cmd);
    [DllImport("user32.dll")] public static extern bool IsIconic(IntPtr hWnd);
    [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr hWnd);
    [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr hWnd, out RECT r);
    [DllImport("user32.dll")] public static extern int GetWindowTextLength(IntPtr hWnd);
    [DllImport("user32.dll", CharSet=CharSet.Unicode)] public static extern int GetWindowText(IntPtr hWnd, StringBuilder sb, int max);
    [DllImport("user32.dll")] public static extern bool EnumWindows(EnumProc cb, IntPtr p);
    public delegate bool EnumProc(IntPtr hWnd, IntPtr p);
    [StructLayout(LayoutKind.Sequential)] public struct RECT { public int Left, Top, Right, Bottom; }

    public static IntPtr FindByTitle(string part) {
        IntPtr found = IntPtr.Zero;
        EnumWindows(delegate(IntPtr h, IntPtr l) {
            if (!IsWindowVisible(h)) return true;
            int n = GetWindowTextLength(h);
            if (n <= 0) return true;
            StringBuilder sb = new StringBuilder(n + 1);
            GetWindowText(h, sb, n + 1);
            if (sb.ToString().IndexOf(part, StringComparison.OrdinalIgnoreCase) >= 0) { found = h; return false; }
            return true;
        }, IntPtr.Zero);
        return found;
    }
}
"@
}
[PW3]::SetProcessDPIAware() | Out-Null

# 系统缩放比：150% → 1.5
$scale = 1.0
try {
    $gf = [System.Drawing.Graphics]::FromHwnd([IntPtr]::Zero)
    $scale = [double]$gf.DpiX / 96.0
    $gf.Dispose()
} catch { $scale = 1.0 }
if ($scale -le 0) { $scale = 1.0 }
$wa = [System.Windows.Forms.Screen]::PrimaryScreen.WorkingArea
$cssWaW = [int]($wa.Width / $scale)
$cssWaH = [int]($wa.Height / $scale)
Log ("屏幕 物理 {0}x{1} / 缩放 {2:P0} / 可用 CSS {3}x{4}" -f $wa.Width, $wa.Height, $scale, $cssWaW, $cssWaH)

$url = "http://127.0.0.1:$Port/v4/index.html"
if ($Hash) { $url = $url + "#" + $Hash }

function Test-Serve {
    param([int]$P)
    try {
        $c = New-Object Net.Sockets.TcpClient
        $ok = $c.ConnectAsync('127.0.0.1', $P).Wait(400)
        $c.Close()
        if (-not $ok) { return $false }
    } catch { return $false }
    # 端口通不算数，得确认上面跑的是咱们的缠论服务，别把别的程序当成自己的
    try {
        $r = Invoke-WebRequest -Uri "http://127.0.0.1:$P/api/version" -UseBasicParsing -TimeoutSec 3
        return ($r.Content -match '"v"\s*:')
    } catch { return $false }
}

if (-not $NoServe) {
    if (Test-Serve $Port) {
        Log "本地服务已在跑（端口 $Port）"
    } else {
        Log "叫起本地服务（端口 $Port）…"
        $serveLog = Join-Path $logDir 'serve.log'
        $serveErr = Join-Path $logDir 'serve.err'
        Start-Process -FilePath 'powershell' `
            -ArgumentList '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $here 'run.ps1'), '-Interval', $Interval, '-Port', $Port `
            -WindowStyle Hidden -RedirectStandardOutput $serveLog -RedirectStandardError $serveErr
        for ($i = 0; $i -lt 80; $i++) {
            Start-Sleep -Milliseconds 250
            if (Test-Serve $Port) { break }
        }
        if (-not (Test-Serve $Port)) {
            Log '服务没起来。三个常见原因：'
            Log '  1) 包里 jre 没装 —— 双击 pc-panel\获取JRE.bat'
            Log "  2) $Port 端口被别的程序占了 —— 换一个：-Port 8899"
            Log '  3) 杀软拦了 java 起本地端口 —— 给 pc-panel 目录放行'
            Log '底下的 data\serve.log / serve.err 有服务自己打的日志，能看出卡在哪。'
            Start-Sleep -Seconds 4
            exit 1
        }
        Log "服务已就绪：$url"
    }
}

$browser = @(
    'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe',
    'C:\Program Files\Microsoft\Edge\Application\msedge.exe',
    'C:\Program Files\Google\Chrome\Application\chrome.exe',
    'C:\Program Files (x86)\Google\Chrome\Application\chrome.exe'
) | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1

if (-not $browser) {
    Log '找不到 Edge / Chrome，改用默认浏览器打开（会有地址栏）'
    Start-Process $url
    exit 0
}

$h = [PW3]::FindByTitle('缠论盯盘')
if ($h -eq [IntPtr]::Zero) {
    # 给浏览器的尺寸是 CSS 像素，且不超过可用区域，否则 150% 机器上会开出比屏幕还大的窗口
    $openW = [Math]::Min($Width, [int]($cssWaW * 0.96))
    $openH = [Math]::Min($Height, [int]($cssWaH * 0.96))
    if ($openW -lt 1200) { $openW = [int]($cssWaW * 0.96) }
    Log "开窗口 --window-size=${openW},${openH}（CSS）"
    Start-Process -FilePath $browser -ArgumentList "--app=$url", "--window-size=$openW,$openH"
    for ($i = 0; $i -lt 40; $i++) {
        Start-Sleep -Milliseconds 250
        $h = [PW3]::FindByTitle('缠论盯盘')
        if ($h -ne [IntPtr]::Zero) { break }
    }
} else {
    Log '窗口已经开着，重新摆一下位置'
}

if ($h -eq [IntPtr]::Zero) {
    Log '窗口没起来。可能是浏览器启动慢，稍后手动再双击一次。'
    exit 0
}

if ([PW3]::IsIconic($h)) { [PW3]::ShowWindow($h, 9) | Out-Null }   # 9 = SW_RESTORE

$after = if ($TopMost) { [IntPtr](-1) } else { [IntPtr]::Zero }
if ($Float) {
    # 物理像素 = CSS 像素 × 缩放
    $pw = [int]($Width * $scale)
    $ph = [int]($Height * $scale)
    $pw = [Math]::Min($pw, $wa.Width)
    $ph = [Math]::Min($ph, $wa.Height)
    $x = $wa.Left + [int](($wa.Width - $pw) / 2)
    $y = $wa.Top + [int](($wa.Height - $ph) / 2)
} else {
    $pw = $wa.Width; $ph = $wa.Height
    $x = $wa.Left; $y = $wa.Top
}
# 0x0040 = SWP_SHOWWINDOW
[PW3]::SetWindowPos($h, $after, $x, $y, $pw, $ph, 0x0040) | Out-Null
if (-not $NoActivate) { [PW3]::SetForegroundWindow($h) | Out-Null }

$r = New-Object PW3+RECT
[PW3]::GetWindowRect($h, [ref]$r) | Out-Null
Log ("已摆位：要 {0}x{1} @ ({2},{3})，实际 {4}x{5} @ ({6},{7})" -f $pw, $ph, $x, $y, ($r.Right-$r.Left), ($r.Bottom-$r.Top), $r.Left, $r.Top)
Log '关掉这个窗口不会停服务；要彻底停，双击 shell\停止.vbs'
