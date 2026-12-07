<#
  把旧 WPF 面板（stock-panel）的自选名单迁到新 PC 端（pc-panel）。

  为什么不是"复制 pool.txt"：旧端根本没有 pool.txt，它的名单在
  watchlist.json 的 stocks[] 里（code/name/status），新端用的是
  pool.txt 的 code:status:qty:group 四段格式。两边结构不同，只能解析后重建。

  安全约定（E12）：
    * 默认只预览，不写文件；要写必须显式 -Apply
    * 只增不减：新端已有的票一只都不动，只补旧端有、新端没有的
    * 写之前先把 pool.txt 备份成 pool.txt.bak-时间戳
    * 幂等：再跑一次会说"没有需要迁移的"
    * 超上限（默认 20）只补到上限，剩下的列出来让用户自己决定

  用法：
    powershell -ExecutionPolicy Bypass -File migrate_wpf.ps1                  # 预览
    powershell -ExecutionPolicy Bypass -File migrate_wpf.ps1 -Apply           # 真写入
    powershell -ExecutionPolicy Bypass -File migrate_wpf.ps1 -Old D:\x\stock-panel -Apply
#>
param(
  [string]$Old = "",
  [string]$New = "",
  [switch]$Apply,
  [int]$Max = 20
)

$ErrorActionPreference = "Stop"

# ---- 定位 ----
if (-not $New) {
  $here = Split-Path -Parent $MyInvocation.MyCommand.Path     # ...\pc-panel\tools
  $New = Join-Path (Split-Path -Parent $here) "pool.txt"      # ...\pc-panel\pool.txt
}
if (-not $Old) {
  $guess = Join-Path (Split-Path -Parent (Split-Path -Parent $New)) "stock-panel"
  if (Test-Path $guess) { $Old = $guess }
}

Write-Output "新池子 : $New"
Write-Output "旧面板 : $(if ($Old) { $Old } else { '(没找到，可用 -Old 指定)' })"

if (-not (Test-Path $New)) { Write-Output "!! 新池子不存在，先跑一次新面板生成 pool.txt"; exit 2 }

# ---- 读旧名单 ----
$oldList = @()
$srcName = ""
if ($Old -and (Test-Path (Join-Path $Old "watchlist.json"))) {
  $srcName = "watchlist.json"
  $w = Get-Content (Join-Path $Old "watchlist.json") -Raw -Encoding UTF8 | ConvertFrom-Json
  foreach ($s in @($w.stocks)) {
    if ($s -and $s.code) {
      $oldList += [pscustomobject]@{ code = ([string]$s.code).Trim(); name = [string]$s.name; status = [string]$s.status }
    }
  }
} elseif ($Old -and (Test-Path (Join-Path $Old "panel_data.json"))) {
  $srcName = "panel_data.json rows"
  $d = Get-Content (Join-Path $Old "panel_data.json") -Raw -Encoding UTF8 | ConvertFrom-Json
  foreach ($r in @($d.rows)) {
    if ($r -and $r.code) {
      $oldList += [pscustomobject]@{ code = ([string]$r.code).Trim(); name = [string]$r.nm; status = "observe" }
    }
  }
}

# ---- 校验：只认真正的个股 ----
# 光看"6 位数字"不够：399001 深证成指也是 6 位，会被当成一只票迁进去（第一版就这么错了）。
# 新端 assets\names.json 里是全市场个股代码→名称（5561 只，不含指数和 ETF），
# 拿它当白名单最准：在里面就是个股，不在就不是。顺手把名称也换成表里的正式名——
# 旧库里可能存的是简称或旧名。
$namesPath = Join-Path (Split-Path -Parent $New) "assets\names.json"
$nameMap = $null
if (Test-Path $namesPath) {
  $nj = Get-Content $namesPath -Raw -Encoding UTF8 | ConvertFrom-Json
  if ($nj.n) {
    $nameMap = @{}
    foreach ($pr in $nj.n.PSObject.Properties) { $nameMap[$pr.Name] = [string]$pr.Value }
  }
}
if ($nameMap) {
  Write-Output "名称表 : $($nameMap.Count) 只（assets\names.json）"
} else {
  Write-Output "名称表 : 没读到 assets\names.json，退回代码段白名单（可能混进指数）"
}

$bad = @()
$ok = @()
foreach ($s in $oldList) {
  if ($s.code -notmatch '^\d{6}$') { $bad += $s; continue }
  if ($nameMap) {
    if ($nameMap.ContainsKey($s.code)) {
      $s.name = $nameMap[$s.code]
      $ok += $s
    } else {
      $bad += $s
    }
  } else {
    if (($s.code -match '^(399|395)') -or ($s.name -match '指数|成指|ETF|LOF|基金|债')) { $bad += $s; continue }
    if ($s.code -notmatch '^(600|601|603|605|688|689|000|001|002|003|300|301|430|83|87|88|43)') { $bad += $s; continue }
    $ok += $s
  }
}
if ($bad.Count -gt 0) {
  Write-Output "已排除 : $($bad.Count) 条（不是个股：$(($bad | ForEach-Object { $_.code + $(if($_.name){' '+$_.name}else{''}) }) -join '、')）"
}
$oldList = @($ok)
if ($oldList.Count -eq 0) {
  Write-Output "旧名单里没读到股票（来源：$(if($srcName){$srcName}else{'无'})）。没有需要迁移的。"
  exit 0
}
Write-Output "旧名单 : $($oldList.Count) 只（来源 $srcName）"

# ---- 读新池子 ----
$raw = [System.IO.File]::ReadAllText($New, [System.Text.Encoding]::UTF8)
$lines = @($raw -split "`r?`n" | Where-Object { $_.Trim() -ne "" })
$have = @{}
foreach ($ln in $lines) { $c = ($ln -split ":")[0].Trim(); if ($c) { $have[$c] = $true } }
Write-Output "新池子 : $($have.Count) 只"

# ---- 差集 ----
$add = @()
foreach ($s in $oldList) {
  if (-not $have.ContainsKey($s.code)) {
    if (-not ($add | Where-Object { $_.code -eq $s.code })) { $add += $s }
  }
}

if ($add.Count -eq 0) {
  Write-Output ""
  Write-Output "== 没有需要迁移的（旧名单里的票新端都有了）=="
  exit 0
}

# 状态归一化放在打印之前：预览时看到的就是将要写进去的（旧端的 reduce 显示成 hold，
# 而不是预览显示 reduce、写进去变别的）
$holdWords = @("hold", "reduce", "buy", "add")
foreach ($s in $add) {
  $st = "observe"
  if ($holdWords -contains ([string]$s.status).ToLower()) { $st = "hold" }
  $s.status = $st
}

Write-Output ""
Write-Output "== 旧端有、新端没有的 $($add.Count) 只 =="
$add | Format-Table -AutoSize code, name, status | Out-String -Width 120 | Write-Output

# ---- 上限 ----
$room = $Max - $have.Count
if ($room -le 0) {
  Write-Output "!! 新池子已满（$($have.Count)/$Max），一只都没加。先在新端移出几只再来。"
  exit 3
}
$take = @($add | Select-Object -First $room)
if ($take.Count -lt $add.Count) {
  Write-Output "!! 池子上限 $Max，这次只补前 $($take.Count) 只；剩下 $($add.Count - $take.Count) 只下一轮再迁："
  Write-Output (($add | Select-Object -Skip $room).code -join " ")
}

if (-not $Apply) {
  Write-Output ""
  Write-Output "（预览模式，没动文件。确认无误后加 -Apply 再跑一次）"
  exit 0
}

# ---- 备份 ----
$stamp = Get-Date -Format "yyyyMMdd-HHmmss"
$bak = "$New.bak-$stamp"
Copy-Item $New $bak -Force
Write-Output "已备份 : $bak"

# ---- 追加写入 ----
$out = New-Object System.Collections.Generic.List[string]
foreach ($ln in $lines) { $out.Add($ln) }
$nl = [char]10
foreach ($s in $take) {
  $out.Add($s.code + ":" + $s.status + ":0:main")
}
$tmp = "$New.tmp"
[System.IO.File]::WriteAllText($tmp, (($out -join "`r`n") + "`r`n"), (New-Object System.Text.UTF8Encoding($false)))
Move-Item $tmp $New -Force

Write-Output ""
Write-Output "== 已写入 $($take.Count) 只 =="
$take | Format-Table -AutoSize code, name | Out-String -Width 120 | Write-Output
Write-Output "新池子现在 $($out.Count) 只。新面板 60 秒内自动重读（比 mtime），不用重启。"
