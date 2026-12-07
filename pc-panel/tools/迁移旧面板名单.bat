@echo off
setlocal
cd /d "%~dp0.."
echo ============================================
echo  迁移旧面板名单（stock-panel -^> pc-panel）
echo  第一步只预览，不会改动任何文件
echo ============================================
echo.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0migrate_wpf.ps1"
echo.
set /p ANS=确认把上面这些票加进新池子吗？(y/N) 
if /i not "%ANS%"=="y" goto END
echo.
echo ---- 开始写入（会先备份 pool.txt）----
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0migrate_wpf.ps1" -Apply
:END
echo.
pause
