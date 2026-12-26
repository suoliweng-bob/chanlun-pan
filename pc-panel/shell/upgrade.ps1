# 一键换装：用本地 assets\pkg\ 里最新的归档 zip 升级本机面板。
#
# 平时双击桌面「一键升级缠论PC」快捷方式（指向 升级.vbs）即可。
# 命令行用法：
#   powershell -ExecutionPolicy Bypass -File upgrade.ps1          # 选本地最新包换装
#   powershell -ExecutionPolicy Bypass -File upgrade.ps1 -DryRun   # 只选包、打印将要执行的命令，不停服
#
# 桌面快捷方式由 shell\创建升级快捷方式.vbs 生成（与现有「缠论盯盘」快捷方式同套做法）。
# 真正的停服/解压/同步/重启/重拉台账都在 tools\deploy.ps1，本脚本只负责选包、调起、展示结果。

param(
    [switch]$DryRun,
    [int]$Port = 8898
)

$ErrorActionPreference = 'Continue'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $here

# ---- 选本地归档包（与后端 latestPkgName 同口径：mtime 最新的合规 .zip）----
$pkgDir = Join-Path $root 'assets\pkg'
if (-not (Test-Path -LiteralPath $pkgDir)) {
    Write-Host "找不到归档目录：$pkgDir" -ForegroundColor Red
    Write-Host "把要换装的 zip 放进 assets\pkg\ 后再试。"
    if (-not $DryRun) { Read-Host '按回车退出' }
    exit 2
}

$pkg = Get-ChildItem -LiteralPath $pkgDir -File -Filter '*.zip' |
    Where-Object { $_.Name -match '^[A-Za-z0-9_.-]{1,64}$' -and $_.Name -notmatch '\.\.' } |
    Sort-Object LastWriteTime -Descending |
    Select-Object -First 1

if (-not $pkg) {
    Write-Host "assets\pkg\ 下没有可用的 .zip 归档包。" -ForegroundColor Red
    if (-not $DryRun) { Read-Host '按回车退出' }
    exit 2
}

$deploy = Join-Path $root 'tools\deploy.ps1'
if (-not (Test-Path -LiteralPath $deploy)) {
    Write-Host "缺少部署脚本：$deploy" -ForegroundColor Red
    if (-not $DryRun) { Read-Host '按回车退出' }
    exit 2
}

Write-Host "选用本地归档包：$($pkg.FullName)" -ForegroundColor Cyan
Write-Host ("包大小：{0:N1} MB    修改时间：{1}" -f ($pkg.Length / 1MB), $pkg.LastWriteTime)
Write-Host "部署脚本：$deploy"

if ($DryRun) {
    Write-Host "[DryRun] 不停服、不换装。正式命令：" -ForegroundColor Yellow
    Write-Host "  powershell -NoProfile -ExecutionPolicy Bypass -File `"$deploy`" -Zip `"$($pkg.FullName)`" -Root `"$root`" -Port $Port"
    exit 0
}

Write-Host "开始换装：将停服、解压同步、重启并重拉台账，窗口保持打开到结束。" -ForegroundColor Yellow
& powershell -NoProfile -ExecutionPolicy Bypass -File $deploy -Zip $pkg.FullName -Root $root -Port $Port
$rc = $LASTEXITCODE
Write-Host ""
if ($rc -eq 0) {
    Write-Host "换装完成（退出码 0）。" -ForegroundColor Green
} else {
    Write-Host "换装未完全成功（退出码 $rc）。对照 deploy.ps1 退出码：2 缺包 / 3 下载失败 / 4 拷贝失败 / 5 服务没回来 / 6 台账仍失败。" -ForegroundColor Red
}
Read-Host '按回车退出'
exit $rc
