# 停掉面板：结束本地服务 + 关掉面板窗口
#
#   powershell -ExecutionPolicy Bypass -File stop.ps1

$ErrorActionPreference = 'Continue'

$killed = 0

# 先请服务自己体面退（/api/quit?yes=1）：它会关掉正在跑的 Runner 子进程、把日志刷完。
# 直接 Stop-Process 是硬杀，赶上正在写 journal 的那一下容易留半行。
# 端口是 run.ps1 的默认值；换过端口的自然请不动，下面照样兜底硬杀。
foreach ($p in 8898, 8899) {
    try {
        Invoke-WebRequest -Uri "http://127.0.0.1:$p/api/quit?yes=1" -UseBasicParsing -TimeoutSec 3 | Out-Null
        Write-Host "服务 :$p 已接受退出请求"
        Start-Sleep -Milliseconds 600
    } catch { }
}

# 本地服务（Serve）和它拉起来的算法进程（Runner）
Get-CimInstance Win32_Process -Filter "Name = 'java.exe'" -ErrorAction SilentlyContinue |
    Where-Object { $_.CommandLine -like '*com.doubao.chanlun.Serve*' -or $_.CommandLine -like '*com.doubao.chanlun.Runner*' } |
    ForEach-Object {
        Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue
        $killed++
    }

# 藏起来跑 run.ps1 的那个 powershell
Get-CimInstance Win32_Process -Filter "Name = 'powershell.exe'" -ErrorAction SilentlyContinue |
    Where-Object { $_.CommandLine -like '*pc-panel\run.ps1*' -or $_.CommandLine -like '*pc-panel/run.ps1*' } |
    ForEach-Object {
        Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue
        $killed++
    }

Get-Process msedge -ErrorAction SilentlyContinue |
    Where-Object { $_.MainWindowTitle -like '*缠论*' } |
    ForEach-Object {
        $_.CloseMainWindow() | Out-Null
        $killed++
    }

Write-Host "已停止 $killed 个进程/窗口"
