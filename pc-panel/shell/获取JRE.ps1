# 一键下载 Windows x64 的 Java 17 运行环境（JRE，约 42MB）到 <pc-panel>\jre\
#
#   powershell -ExecutionPolicy Bypass -File 获取JRE.ps1
#   powershell -ExecutionPolicy Bypass -File 获取JRE.ps1 -Mirror tuna
#   powershell -ExecutionPolicy Bypass -File 获取JRE.ps1 -Proxy http://127.0.0.1:7890
#
# 只下运行环境，不下 JDK——这台机器不编译，只跑 core\out 里已经编好的 class。
# 下载源是 Adoptium（Eclipse Temurin）官方，及其清华 TUNA 镜像，都不是来路不明的包。

param(
    [string]$Proxy = '',
    [string]$Url = '',
    [ValidateSet('', 'tuna')]
    [string]$Mirror = '',
    [switch]$Force
)

$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $here
$jre  = Join-Path $root 'jre'
$exe  = Join-Path $jre 'bin\java.exe'

Write-Host '=== 缠论盯盘 · 获取 Java 运行环境 ===' -ForegroundColor Cyan
Write-Host ''

if (Test-Path -LiteralPath $exe) {
    Write-Host "已经有了：$exe" -ForegroundColor Green
    & $exe -version
    Write-Host ''
    Write-Host '不用重复下载。要重装就先把 jre 目录删掉。'
    exit 0
}

# 系统里已有可用的 java 就别下
$sys = Get-Command java -ErrorAction SilentlyContinue
if ($sys) {
    $ver = ''
    try { $ver = (& $sys.Source -version 2>&1 | Select-Object -First 1) -join '' } catch { }
    if ($ver -match '"(1\.)?(1[7-9]|[2-9][0-9])') {
        Write-Host "系统里已经有 Java 17+：$($sys.Source)" -ForegroundColor Green
        Write-Host "版本：$ver"
        Write-Host ''
        Write-Host '直接双击 启动.vbs 就能跑，不需要再下这个。'
        Write-Host '（非要独立一份也行，加 -Force。这里不拦你，你自己决定）'
        if (-not $Force) { exit 0 }
    }
}

$tmp = Join-Path $env:TEMP ('chanlun-jre-' + [Guid]::NewGuid().ToString('N').Substring(0, 8))
New-Item -ItemType Directory -Path $tmp -Force | Out-Null
$zip = Join-Path $tmp 'jre.zip'

# ---- 下载：curl.exe 优先（流式、带重试），没有就退回 Invoke-WebRequest ----
function Get-RemoteFile {
    param([string]$u, [string]$out)
    $curl = Get-Command curl.exe -ErrorAction SilentlyContinue
    if ($curl) {
        $a = @('-L', '--fail', '--max-time', '300', '--retry', '2', '--retry-delay', '2', '-o', $out, $u)
        if ($Proxy -ne '') { $a = @('-L', '--fail', '--max-time', '300', '--retry', '2', '--retry-delay', '2', '-x', $Proxy, '-o', $out, $u) }
        & $curl.Source @a 2>&1 | Out-Null
        if ($LASTEXITCODE -eq 0 -and (Test-Path -LiteralPath $out) -and (Get-Item -LiteralPath $out).Length -gt 1048576) { return $true }
        return $false
    }
    try {
        $p = @{ Uri = $u; OutFile = $out; UseBasicParsing = $true; TimeoutSec = 300 }
        if ($Proxy -ne '') { $p['Proxy'] = $Proxy }
        Invoke-WebRequest @p
        return ((Test-Path -LiteralPath $out) -and (Get-Item -LiteralPath $out).Length -gt 1048576)
    } catch {
        return $false
    }
}

# ---- 清华镜像：从目录页里挑版本号最大的那个 jre zip ----
function Get-TunaUrl {
    $idx = 'https://mirrors.tuna.tsinghua.edu.cn/Adoptium/17/jre/x64/windows/'
    try {
        $page = Invoke-WebRequest -Uri $idx -UseBasicParsing -TimeoutSec 30
        $m = [regex]::Matches($page.Content, 'href="(OpenJDK17U-jre_x64_windows_hotspot_[^"]+\.zip)"')
        if ($m.Count -eq 0) { return $null }
        $name = $m | ForEach-Object { $_.Groups[1].Value } |
            Sort-Object { $v = [regex]::Match($_, 'hotspot_([\d\.]+)_'); if ($v.Success) { [version]($v.Groups[1].Value.TrimEnd('.')) } else { [version]'0.0' } } |
            Select-Object -Last 1
        return $idx + $name
    } catch {
        return $null
    }
}

$sources = @()
if ($Url -ne '') {
    $sources += @{ Name = '你指定的地址'; Url = $Url }
} elseif ($Mirror -eq 'tuna') {
    $sources += @{ Name = '清华 TUNA 镜像'; Url = (Get-TunaUrl) }
} else {
    # 清华镜像放前面：它是 Adoptium 官方仓库的同步，国内几秒就能下完；
    # 官方地址会 307 跳到 github.com，国内经常被重置，放在后面当备选。
    $sources += @{ Name = '清华 TUNA 镜像'; Url = (Get-TunaUrl) }
    $sources += @{ Name = 'Adoptium 官方'; Url = 'https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jre/hotspot/normal/eclipse' }
}

$ok = $false
$tried = @()
foreach ($s in $sources) {
    if (-not $s.Url) { Write-Host "[$($s.Name)] 拿不到地址，跳过" -ForegroundColor DarkYellow; continue }
    Write-Host "[$($s.Name)] 下载中（约 42MB，慢就 Ctrl+C 换 -Mirror tuna 或 -Proxy）..."
    Write-Host "  $($s.Url)"
    $sw = [Diagnostics.Stopwatch]::StartNew()
    if (Get-RemoteFile -u $s.Url -out $zip) {
        $sw.Stop()
        $mb = [math]::Round((Get-Item -LiteralPath $zip).Length / 1MB, 1)
        Write-Host "  完成：$mb MB，$([math]::Round($sw.Elapsed.TotalSeconds,1)) 秒" -ForegroundColor Green
        $ok = $true
        break
    }
    $sw.Stop()
    $tried += $s.Name
    Write-Host "  这个源没下下来（$([math]::Round($sw.Elapsed.TotalSeconds,1)) 秒），换下一个" -ForegroundColor DarkYellow
    Remove-Item -LiteralPath $zip -Force -ErrorAction SilentlyContinue
}

if (-not $ok) {
    Write-Host ''
    Write-Host "两个源都没通：$($tried -join ' / ')" -ForegroundColor Red
    Write-Host '国内连 github.com 经常被重置，Adoptium 官方是跳转到 GitHub 下载的，所以会失败。'
    Write-Host ''
    Write-Host '三个办法，任选：'
    Write-Host '  1) 走代理：powershell -ExecutionPolicy Bypass -File shell\获取JRE.ps1 -Proxy http://127.0.0.1:7890'
    Write-Host '  2) 只走清华镜像：powershell -ExecutionPolicy Bypass -File shell\获取JRE.ps1 -Mirror tuna'
    Write-Host '  3) 手动下：浏览器打开 https://mirrors.tuna.tsinghua.edu.cn/Adoptium/17/jre/x64/windows/'
    Write-Host '     下那个 OpenJDK17U-jre_x64_windows_hotspot_*.zip，解压后把里面的 jdk-17.x-jre 目录'
    Write-Host '     整个改名成 jre，放到 pc-panel\ 下（跟 core、web 并列）。'
    Remove-Item -LiteralPath $tmp -Recurse -Force -ErrorAction SilentlyContinue
    exit 1
}

Write-Host '解压中...'
$out = Join-Path $tmp 'x'
try {
    Expand-Archive -LiteralPath $zip -DestinationPath $out -Force
} catch {
    Write-Host "解压失败：$($_.Exception.Message)" -ForegroundColor Red
    Write-Host '文件可能没下全（断流）。删掉重下一次。'
    Remove-Item -LiteralPath $tmp -Recurse -Force -ErrorAction SilentlyContinue
    exit 1
}

$inner = Get-ChildItem -LiteralPath $out -Directory | Where-Object { $_.Name -like 'jdk*' } | Select-Object -First 1
if (-not $inner) { $inner = Get-ChildItem -LiteralPath $out -Directory | Select-Object -First 1 }
if (-not $inner) {
    Write-Host '解压出来是空的，包不对。' -ForegroundColor Red
    Remove-Item -LiteralPath $tmp -Recurse -Force -ErrorAction SilentlyContinue
    exit 1
}

if (Test-Path -LiteralPath $jre) { Remove-Item -LiteralPath $jre -Recurse -Force }
Move-Item -LiteralPath $inner.FullName -Destination $jre
Remove-Item -LiteralPath $tmp -Recurse -Force -ErrorAction SilentlyContinue

Write-Host ''
if (Test-Path -LiteralPath $exe) {
    Write-Host "装好了：$exe" -ForegroundColor Green
    & $exe -version
    Write-Host ''
    Write-Host '现在双击 启动.vbs 就会用这一份 JRE，不依赖系统装没装 Java。'
} else {
    Write-Host '解压完了但没找到 bin\java.exe，包结构不对。' -ForegroundColor Red
    Write-Host "看看 $jre 里面是什么。"
    exit 1
}
