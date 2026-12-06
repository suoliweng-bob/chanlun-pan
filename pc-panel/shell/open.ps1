# 打开面板窗口：先确保本地服务在跑，再用 Edge 的 app 模式开一个没地址栏的独立窗口，贴屏幕右侧
#
#   powershell -ExecutionPolicy Bypass -File open.ps1
#   powershell -ExecutionPolicy Bypass -File open.ps1 -Width 900 -TopMost
#
# 参数：
#   -Width      窗口宽度，默认 820
#   -TopMost    窗口置顶
#   -NoSnap     只开窗口，不贴边（自己拖位置）
#   -NoActivate 摆好位置但不抢焦点
#   -Port       本地服务端口，默认 8898
#   -NoServe    不起服务，只开窗口
#   -Interval   服务里算法循环的间隔秒数，默认 60
#
# 两个坑（都已踩过）：
#   1) 走 http 不走 file://。浏览器只在 http(s) 下给通知权限，file:// 时铃铛是灰的。
#   2) 必须声明 DPI 感知。150% 缩放的机器上 Screen 报逻辑像素（1280），SetWindowPos 吃物理像素（1920），
#      混着用窗口会又小又偏。

param(
    [int]$Width = 820,
    [switch]$TopMost,
    [switch]$NoSnap,
    [switch]$NoActivate,
    [int]$Port = 8898,
    [switch]$NoServe,
    [int]$Interval = 60
)

$ErrorActionPreference = 'Continue'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $here
$page = Join-Path $root 'web\index.html'

if (-not (Test-Path -LiteralPath $page)) {
    Write-Host "还没有 web\index.html。先跑一次 run.ps1（或先双击 load.ps1 生成快照）"
    exit 1
}

Add-Type -AssemblyName System.Windows.Forms
if (-not ('PW2' -as [type])) {
    Add-Type -TypeDefinition @"
using System;
using System.Text;
using System.Collections.Generic;
using System.Runtime.InteropServices;
public class PW2 {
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
[PW2]::SetProcessDPIAware() | Out-Null

$url = "http://127.0.0.1:$Port/"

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
        Write-Host "本地服务已在跑（端口 $Port）"
    } else {
        Write-Host "叫起本地服务（端口 $Port）…"
        Start-Process -FilePath 'powershell' `
            -ArgumentList '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', (Join-Path $here 'run.ps1'), '-Interval', $Interval, '-Port', $Port `
            -WindowStyle Hidden
        for ($i = 0; $i -lt 60; $i++) {
            Start-Sleep -Milliseconds 500
            if (Test-Serve $Port) { break }
        }
        if (-not (Test-Serve $Port)) {
            Write-Host '服务没起来。三个常见原因：'
            Write-Host '  1) 包里 jre 没装 —— 双击 pc-panel\获取JRE.bat'
            Write-Host '  2) 8898 端口被别的程序占了 —— 换一个：'
            Write-Host ('     powershell -File shell\run.ps1 -Port 8899' )
            Write-Host ('     powershell -File shell\open.ps1 -Port 8899')
            Write-Host '  3) 杀软拦了 java 起本地端口 —— 给 pc-panel 目录放行'
            Write-Host '底下的 data\serve.log 里有服务自己打的日志，能看出卡在哪。'
            Write-Host '退一步：先把 web\index.html 直接打开看快照。'
            Start-Process $page
            exit 0
        }
        Write-Host "服务已就绪：$url"
    }
}

$edge = @(
    'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe',
    'C:\Program Files\Microsoft\Edge\Application\msedge.exe'
) | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1

if (-not $edge) {
    Write-Host '找不到 Edge。改用默认浏览器打开：'
    Start-Process $url
    exit 0
}

$h = [PW2]::FindByTitle('缠论盯盘')
if ($h -eq [IntPtr]::Zero) {
    Start-Process -FilePath $edge -ArgumentList "--app=$url", "--window-size=$Width,1000"
    for ($i = 0; $i -lt 30; $i++) {
        Start-Sleep -Milliseconds 500
        $h = [PW2]::FindByTitle('缠论盯盘')
        if ($h -ne [IntPtr]::Zero) { break }
    }
} else {
    Write-Host '面板窗口已经开着，重新摆一下位置'
}

if ($h -eq [IntPtr]::Zero) {
    Write-Host '窗口没起来，可能 Edge 启动慢。稍后手动再跑一次本脚本。'
    exit 0
}

if ([PW2]::IsIconic($h)) { [PW2]::ShowWindow($h, 9) | Out-Null }   # 9 = SW_RESTORE

if ($NoSnap) {
    if (-not $NoActivate) { [PW2]::SetForegroundWindow($h) | Out-Null }
    exit 0
}

$wa = [System.Windows.Forms.Screen]::PrimaryScreen.WorkingArea
$w = [Math]::Min($Width, [int]($wa.Width * 0.7))
$hh = $wa.Height
$x = $wa.Right - $w
$y = $wa.Top
$after = if ($TopMost) { [IntPtr](-1) } else { [IntPtr]::Zero }
# 0x0040 = SWP_SHOWWINDOW
[PW2]::SetWindowPos($h, $after, $x, $y, $w, $hh, 0x0040) | Out-Null
if (-not $NoActivate) { [PW2]::SetForegroundWindow($h) | Out-Null }

$r = New-Object PW2+RECT
[PW2]::GetWindowRect($h, [ref]$r) | Out-Null
Write-Host ("已贴到右侧：要 {0}x{1} @ ({2},{3})，实际 {4}x{5} @ ({6},{7})" -f $w, $hh, $x, $y, ($r.Right-$r.Left), ($r.Bottom-$r.Top), $r.Left, $r.Top)