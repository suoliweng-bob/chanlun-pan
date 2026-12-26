# deploy.ps1 - one-shot upgrade for the green (no-install) build
#
# Why this exists:
#   Two things kept going wrong when upgrading by hand:
#     1) assets/ gets overwritten by robocopy /MIR, and assets holds the tables
#        captured at pack time. The pages silently fall back to old data.
#     2) robocopy returns 1 when it copied files - which is success, not failure.
#   So this script does the whole sequence, and the last step is NOT optional:
#   after the service is back up it pulls the tables from the delivery folder
#   again, so "deployed" always means "deployed and current".
#
# Usage:
#   powershell -ExecutionPolicy Bypass -File deploy.ps1 -Url https://...
#   powershell -ExecutionPolicy Bypass -File deploy.ps1 -Zip D:\down\pc.zip
#   powershell -ExecutionPolicy Bypass -File deploy.ps1 -Url ... -SkipPull
#
# Exit codes: 0 ok / 2 no url or zip / 3 download failed / 4 robocopy failed /
#             5 service did not come back / 6 tables still failing after deploy
param(
    [string]$Url = '',
    [string]$Zip = '',
    [string]$Root = 'C:\Users\www\Doubao\pc-panel',
    [int]$Port = 8898,
    [switch]$SkipPull
)
$ErrorActionPreference = 'Continue'
$base = 'http://127.0.0.1:' + $Port

# #669 回写换装状态（后端派发时写 dispatched，这里按退出码覆盖 done/failed；保留后端已写字段）
function Write-UpgradeStatus($rc) {
    try {
        $sf = Join-Path $Root 'data\upgrade.json'
        $prev = @{}
        if (Test-Path -LiteralPath $sf) {
            try {
                $pj = Get-Content -LiteralPath $sf -Raw -Encoding UTF8 | ConvertFrom-Json
                foreach ($k in @('pkg','backupDir','fromVer','toVer','ts')) {
                    if ($pj.PSObject.Properties.Name -contains $k) { $prev[$k] = $pj.$k }
                }
            } catch {}
        }
        $obj = [ordered]@{
            stage = $(if ($rc -eq 0) { 'done' } else { 'failed' })
            exitCode = $rc
            pkg = $prev['pkg']; backupDir = $prev['backupDir']; fromVer = $prev['fromVer']
            toVer = $prev['toVer']; ts = $prev['ts']
        }
        $obj | ConvertTo-Json -Compress | Set-Content -LiteralPath $sf -Encoding UTF8
    } catch {}
}

if (-not $Zip) {
    if (-not $Url) { Write-Output 'need -Url or -Zip'; exit 2 }
    $Zip = Join-Path $env:TEMP ('pc-' + [guid]::NewGuid().ToString('N').Substring(0, 8) + '.zip')
    # curl.exe, not Invoke-WebRequest: the CDN answers with IPv6 records that this
    # box cannot resolve, and IWR fails with "cannot resolve remote name"
    & curl.exe -sSL -o $Zip --max-time 240 $Url
    if ($LASTEXITCODE -ne 0) { Write-Output ('download failed rc=' + $LASTEXITCODE); exit 3 }
}
if (-not (Test-Path -LiteralPath $Zip)) { Write-Output ('no such zip: ' + $Zip); exit 3 }
Write-Output ('zip bytes=' + (Get-Item -LiteralPath $Zip).Length)

$tmp = Join-Path $env:TEMP ('pkg-' + [guid]::NewGuid().ToString('N').Substring(0, 8))

# stop the old service first: on Windows a running java holds the class files
try { Invoke-WebRequest -UseBasicParsing -Uri ($base + '/api/quit?yes=1') -TimeoutSec 5 | Out-Null } catch {}
Start-Sleep -Seconds 4

Expand-Archive -LiteralPath $Zip -DestinationPath $tmp -Force
$ok = $true
foreach ($d in @('core', 'web', 'assets', 'tools', 'shell')) {
    $src = Join-Path $tmp ('pc-panel\' + $d)
    $dst = Join-Path $Root $d
    if (Test-Path $src) {
        robocopy $src $dst /MIR /NFL /NDL /NJH /NJS /NP | Out-Null
        $rc = $LASTEXITCODE
        # 0 = nothing changed, 1 = files copied, 2..7 = extras/deletions, 8+ = failure
        Write-Output ('  ' + $d + ' rc=' + $rc)
        if ($rc -ge 8) { $ok = $false }
    }
}
if (-not $ok) { Write-Output 'robocopy failed'; Write-UpgradeStatus 4; exit 4 }

# #669 补拷版本快照（只覆盖 version.json，不镜像删除 pc/ 下的 .bak 备份）
$pcSrc = Join-Path $tmp 'pc-panel\pc\version.json'
$pcDst = Join-Path $Root 'pc\version.json'
if (Test-Path -LiteralPath $pcSrc) {
    Copy-Item -LiteralPath $pcSrc -Destination $pcDst -Force
    Write-Output '  pc\version.json 已补拷'
}

$run = Join-Path $Root 'shell\run.ps1'
Start-Process -FilePath 'powershell.exe' `
    -ArgumentList @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $run, '-Interval', '60', '-Port', "$Port") `
    -WorkingDirectory $Root -WindowStyle Hidden `
    -RedirectStandardOutput (Join-Path $env:TEMP 'pc-svc.out.log') `
    -RedirectStandardError (Join-Path $env:TEMP 'pc-svc.err.log')

# wait for the service instead of guessing a fixed sleep
$j = $null
for ($i = 0; $i -lt 90; $i++) {
    Start-Sleep -Seconds 2
    try { $j = Invoke-RestMethod -Uri ($base + '/api/shell') -TimeoutSec 6; break } catch { $j = $null }
}
if (-not $j) { Write-Output 'service did not come back'; Write-UpgradeStatus 5; exit 5 }
Write-Output ('app=' + $j.app + ' cycle=' + $j.cycle + ' asof.trade=' + $j.asof.trade)

if ($SkipPull) {
    Write-Output 'pull skipped (-SkipPull): assets now hold the pack-time tables'
} else {
    # the important step: assets were just overwritten by the pack, pull again
    Write-Output 'pull tables from the delivery folder...'
    # Right after a restart the worker holds the run lock for its first full scan,
    # and /api/ptr?run=1 answers {"run":"busy"} with no "last" and no "day".
    # Reading that as "pull done" is exactly how a deploy silently stays on the
    # pack-time tables, so wait for the lock instead of trusting the first answer.
    $r = $null
    $busy = 0
    for ($k = 0; $k -lt 24; $k++) {
        try { $r = Invoke-RestMethod -Uri ($base + '/api/ptr?run=1') -TimeoutSec 300 } catch { $r = $null }
        if ($r -and $r.last) { break }
        if ($r -and $r.run -eq 'busy') { $busy++ }
        Start-Sleep -Seconds 15
    }
    if ($r -and $r.last) {
        Write-Output ('pull: ' + $r.last)
    } else {
        Write-Output ('pull not confirmed after ' + $busy + ' busy answers: ' +
            ($r | ConvertTo-Json -Compress -Depth 3))
    }
    try {
        $p = Invoke-RestMethod -Uri ($base + '/api/ptr') -TimeoutSec 10
        Write-Output ('ptr configured=' + $p.configured + ' day=' + $p.day + ' failn=' + $p.failn)
        if (-not $p.configured) {
            Write-Output 'note: no delivery folder configured, pages keep the pack-time tables'
        } elseif ($p.failn -gt 0) {
            Write-Output ('tables still failing: ' + $p.failn)
            Write-UpgradeStatus 6
            exit 6
        }
    } catch { Write-Output ('ptr status failed: ' + $_.Exception.Message) }
}

if (Test-Path -LiteralPath $tmp) { Remove-Item -Recurse -Force $tmp }
$h = $null
try { $h = Invoke-RestMethod -Uri ($base + '/api/health') -TimeoutSec 25 } catch {}
if ($h) { Write-Output ('health n=' + $h.items.Count + ' bad=' + $h.bad + ' warn=' + $h.warn) }
Write-UpgradeStatus 0
Write-Output 'deploy done'
