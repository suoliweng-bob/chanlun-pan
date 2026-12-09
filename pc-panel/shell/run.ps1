# 起本地服务：手机上那套同源算法循环跑，结果挂在 http://127.0.0.1:8898
#
#   powershell -ExecutionPolicy Bypass -File run.ps1
#   powershell -ExecutionPolicy Bypass -File run.ps1 -Interval 30 -Port 8898
#
# 用的是包里自带的 jre，不用装 Python、不用装 JDK。
# 平时不用手动跑这个，双击 启动.vbs 就行（open.ps1 会自己叫起本脚本）。

param(
    [int]$Interval = 60,
    [int]$Port = 8898
)

$ErrorActionPreference = 'Continue'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $here

$java = Join-Path $root 'jre\bin\java.exe'
if (-not (Test-Path -LiteralPath $java)) {
    $cmd = Get-Command java -ErrorAction SilentlyContinue
    if ($cmd) {
        $java = $cmd.Source
    } else {
        Write-Host '找不到 java。三选一：'
        Write-Host '  1) 双击 pc-panel\获取JRE.bat，自动装一份 JRE 到 pc-panel\jre\（推荐，约 42MB）'
        Write-Host '  2) 自己装 JDK 17，装完重开这个窗口'
        Write-Host '  3) 什么都不装，直接双击 web\index.html 看收盘快照（能看，只是不自动更新、没有提醒）'
        exit 1
    }
}

$assets = Join-Path $root 'assets'
if (-not (Test-Path -LiteralPath $assets)) {
    Write-Host "缺 assets 目录：$assets"
    Write-Host '把手机端 assets（约 7.6MB）整个拷到 pc-panel\assets\'
    exit 1
}

$cp = (Join-Path $root 'core\out') + ';' + (Join-Path $root 'core\json.jar')
Set-Location -LiteralPath $root

Write-Host "本地服务启动中：每 $Interval 秒一轮，地址 http://127.0.0.1:$Port"
& $java '-Dfile.encoding=UTF-8' '-Djava.net.preferIPv4Stack=true' '-cp' $cp 'com.doubao.chanlun.Serve' $root $Interval $Port
