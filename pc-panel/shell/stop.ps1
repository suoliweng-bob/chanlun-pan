# 停掉面板：结束本地服务 + 关掉面板窗口
#
#   powershell -ExecutionPolicy Bypass -File stop.ps1

$ErrorActionPreference = 'Continue'

$killed = 0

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
