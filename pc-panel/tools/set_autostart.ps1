# set_autostart.ps1 - register the panel to start when Windows starts
#
# Why: the delivery chain assumes the service is up when the check-in window
# opens (09:30 / 16:30 / 21:30). If the box was off for several days, the user
# boots it and forgets to double-click, then the task in the cloud cannot reach
# the PC and today's tables stay behind. A startup shortcut removes that step.
#
# It only creates a shortcut in the user's Startup folder - nothing in the
# registry, nothing to uninstall. Remove it with -Remove.
#
# Usage:
#   powershell -ExecutionPolicy Bypass -File set_autostart.ps1
#   powershell -ExecutionPolicy Bypass -File set_autostart.ps1 -Remove
param(
    [string]$Root = 'C:\Users\www\Doubao\pc-panel',
    [switch]$Remove
)
$ErrorActionPreference = 'Continue'
$startup = [Environment]::GetFolderPath('Startup')
$lnk = Join-Path $startup 'ChanlunPanel.lnk'

if ($Remove) {
    if (Test-Path -LiteralPath $lnk) {
        Remove-Item -LiteralPath $lnk -Force
        Write-Output ('removed ' + $lnk)
    } else {
        Write-Output 'no shortcut to remove'
    }
    exit 0
}

# Target is shell\open.ps1, not the .vbs launcher: the launcher file name is
# Chinese, and a .ps1 must stay pure ASCII or Windows decodes it as ANSI and
# reports bogus syntax errors. open.ps1 does the same job (start service + window).
$target = Join-Path $Root 'shell\open.ps1'
if (-not (Test-Path -LiteralPath $target)) {
    Write-Output ('missing ' + $target)
    exit 2
}
$sh = New-Object -ComObject WScript.Shell
$s = $sh.CreateShortcut($lnk)
$s.TargetPath = 'powershell.exe'
$s.Arguments = '-NoProfile -ExecutionPolicy Bypass -File "' + $target + '"'
$s.WorkingDirectory = $Root
$s.WindowStyle = 7          # minimized
$s.Description = 'Chanlun PC panel (local service)'
$s.Save()
if (Test-Path -LiteralPath $lnk) {
    Write-Output ('created ' + $lnk)
    Write-Output ('  -> powershell -File ' + $target)
    Write-Output 'next boot will start the service automatically'
} else {
    Write-Output 'failed to create shortcut'
    exit 3
}
