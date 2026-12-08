# pull_into_ptr.ps1 - move the plant delivery bundle into the PC fixed folder
#
# Why this step exists:
#   PtrPull only reads "latest.json inside the delivery folder"; it never looks
#   on the public internet. The plant runs elsewhere, so someone must carry the
#   bundle over. This script is that someone.
#
# Usage:
#   powershell -ExecutionPolicy Bypass -File pull_into_ptr.ps1 -Url https://...
#   powershell -ExecutionPolicy Bypass -File pull_into_ptr.ps1 -Zip D:\down\ptr.zip
#
# Two rules:
#   1) Unpack into a temp folder first, then copy over; half-new data is harder
#      to diagnose than "not updated at all".
#   2) Only overwrite files present in the zip; never delete other tables,
#      because a delta bundle only carries the tables that changed.
param(
    [string]$Url = '',
    [string]$Zip = '',
    [string]$Dir = 'C:\ChanlunData\ptr'
)
$ErrorActionPreference = 'Stop'

if (-not $Zip) {
    if (-not $Url) { Write-Output 'need -Url or -Zip'; exit 2 }
    $Zip = Join-Path $env:TEMP ('ptr-' + [guid]::NewGuid().ToString('N').Substring(0, 8) + '.zip')
    # Invoke-WebRequest chokes on the CDN IPv6 records; curl.exe does not
    & curl.exe -sSL -o $Zip --max-time 180 $Url
    if ($LASTEXITCODE -ne 0) { Write-Output ('download failed rc=' + $LASTEXITCODE); exit 3 }
}

if (-not (Test-Path -LiteralPath $Zip)) { Write-Output ('no such zip: ' + $Zip); exit 3 }
$size = (Get-Item -LiteralPath $Zip).Length
Write-Output ('zip bytes=' + $size)

$tmp = Join-Path $env:TEMP ('ptrtmp-' + [guid]::NewGuid().ToString('N').Substring(0, 8))
Expand-Archive -LiteralPath $Zip -DestinationPath $tmp -Force
$n = (Get-ChildItem -LiteralPath $tmp -File).Count
Write-Output ('unpacked files=' + $n)

if (-not (Test-Path -LiteralPath $Dir)) { New-Item -ItemType Directory -Path $Dir -Force | Out-Null }
    # /MOV empties the temp folder as it copies; no /MIR, so old tables stay put
robocopy $tmp $Dir /MOV /NFL /NDL /NJH /NJS /NP | Out-Null
$rc = $LASTEXITCODE
    # robocopy 0/1 both mean success (0=no change, 1=copied); >=8 is a real failure
if ($rc -ge 8) { Write-Output ('robocopy failed rc=' + $rc); exit 4 }
if (Test-Path -LiteralPath $tmp) { Remove-Item -Recurse -Force $tmp }

$ptr = Join-Path $Dir 'latest.json'
if (Test-Path -LiteralPath $ptr) {
    try {
        $j = Get-Content -LiteralPath $ptr -Raw | ConvertFrom-Json
        $cnt = ($j.tables.PSObject.Properties | Measure-Object).Count
        Write-Output ('latest.json tables=' + $cnt + ' asof=' + $j.asof)
    } catch { Write-Output ('latest.json read fail: ' + $_.Exception.Message) }
} else {
    Write-Output 'latest.json missing after unpack'
}
Write-Output ('dir files=' + (Get-ChildItem -LiteralPath $Dir -File).Count)
