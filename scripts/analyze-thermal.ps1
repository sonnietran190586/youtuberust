param(
    [string]$Device = "",
    [string]$InputFile = "",
    [int]$Days = 7
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$adb = "C:\AndroidSDK\platform-tools\adb.exe"
$remotePath = "/sdcard/Android/data/com.youtuberust.android/files/telemetry/thermal_history.jsonl"

function Resolve-TargetDevice {
    param([string]$Preferred)
    if (-not (Test-Path $adb)) {
        Write-Error "ADB not found at $adb"
    }
    $raw = & $adb devices
    $online = @()
    foreach ($line in $raw) {
        if ($line -match '^(\S+)\s+device$') {
            $online += $matches[1]
        }
    }
    if ($online.Count -eq 0) {
        Write-Error "No online ADB device found. Plug in via USB or run: adb connect <ip>:5555"
    }
    if ($Preferred) {
        if ($online -contains $Preferred) { return $Preferred }
        Write-Error "Requested device '$Preferred' is not online. Online devices: $($online -join ', ')"
    }
    return $online[0]
}

if (-not $InputFile) {
    $targetDev = Resolve-TargetDevice -Preferred $Device
    $outDir = Join-Path $root "output\telemetry"
    if (-not (Test-Path $outDir)) {
        New-Item -ItemType Directory -Path $outDir -Force | Out-Null
    }
    $stamp = Get-Date -Format "yyyyMMdd_HHmmss"
    $InputFile = Join-Path $outDir "thermal_history_$stamp.jsonl"
    Write-Host "Pulling telemetry from device [$targetDev]..."
    & $adb -s $targetDev pull $remotePath $InputFile
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $InputFile)) {
        Write-Error "Failed to pull $remotePath from $targetDev (has the app been opened yet?)"
    }
} elseif (-not (Test-Path $InputFile)) {
    Write-Error "InputFile not found: $InputFile"
}

$cutoffMs = [DateTimeOffset]::UtcNow.AddDays(-$Days).ToUnixTimeMilliseconds()
$records = New-Object System.Collections.Generic.List[object]

foreach ($line in Get-Content -Path $InputFile -Encoding UTF8) {
    $trimmed = $line.Trim()
    if (-not $trimmed) { continue }
    try {
        $obj = $trimmed | ConvertFrom-Json
        if ($null -ne $obj.ts -and [long]$obj.ts -ge $cutoffMs) {
            $records.Add($obj)
        }
    } catch {
        # Skip malformed trailing line if app was killed mid-write
    }
}

Write-Host ""
Write-Host "================ YoutubeRust Thermal & Battery Report ================" -ForegroundColor Cyan
Write-Host "Source : $InputFile"
Write-Host "Window : Last $Days days | Records: $($records.Count)"

if ($records.Count -eq 0) {
    Write-Host "No records found within the last $Days days."
    exit 0
}

$sorted = $records | Sort-Object ts
$firstIso = $sorted[0].iso
$lastIso = $sorted[$sorted.Count - 1].iso

# Estimate active duration from deltas <= 120s
$activeSec = 0.0
for ($i = 1; $i -lt $sorted.Count; $i++) {
    $dt = ([long]$sorted[$i].ts - [long]$sorted[$i - 1].ts) / 1000.0
    if ($dt -gt 0 -and $dt -le 125.0) {
        $activeSec += $dt
    }
}
$activeMin = [Math]::Round($activeSec / 60.0, 1)
$activeHr = [Math]::Round($activeSec / 3600.0, 2)
Write-Host "Range  : $firstIso  ->  $lastIso"
Write-Host "Tracked: ~$activeMin min (~$activeHr hours)"

function Get-TempStats {
    param([array]$Items)
    $valid = @($Items | Where-Object { [double]$_.tempC -gt 0 })
    if ($valid.Count -eq 0) {
        return [pscustomobject]@{ Count = $Items.Count; AvgTemp = "-"; MaxTemp = "-"; P95Temp = "-"; Throt = 0; AvgMa = "-" }
    }
    $temps = @($valid | ForEach-Object { [double]$_.tempC } | Sort-Object)
    $avgT = [Math]::Round((($temps | Measure-Object -Average).Average), 2)
    $maxT = [Math]::Round($temps[$temps.Count - 1], 1)
    $p95Idx = [Math]::Min($temps.Count - 1, [int][Math]::Floor(0.95 * $temps.Count))
    $p95T = [Math]::Round($temps[$p95Idx], 1)
    $throt = @($Items | Where-Object { [int]$_.thermal -ge 2 }).Count
    $maItems = @($Items | Where-Object { [double]$_.currMa -ne 0 })
    $avgMa = if ($maItems.Count -gt 0) {
        [Math]::Round((($maItems | ForEach-Object { [double]$_.currMa } | Measure-Object -Average).Average), 0)
    } else { "-" }
    return [pscustomobject]@{ Count = $Items.Count; AvgTemp = $avgT; MaxTemp = $maxT; P95Temp = $p95T; Throt = $throt; AvgMa = $avgMa }
}

Write-Host ""
Write-Host "--- 1. Unplugged vs Charging ---" -ForegroundColor Yellow
$unplugged = @($sorted | Where-Object { -not [bool]$_.chg })
$charging = @($sorted | Where-Object { [bool]$_.chg })
$powerRows = @(
    [pscustomobject]@{ Mode = "Unplugged (Pin)"; Stats = (Get-TempStats $unplugged) },
    [pscustomobject]@{ Mode = "Charging (Sac)";  Stats = (Get-TempStats $charging) }
)
$powerRows | ForEach-Object {
    [pscustomobject]@{
        Mode        = $_.Mode
        Samples     = $_.Stats.Count
        AvgTempC    = $_.Stats.AvgTemp
        MaxTempC    = $_.Stats.MaxTemp
        P95TempC    = $_.Stats.P95Temp
        ThermalMod  = $_.Stats.Throt
        AvgCurrMa   = $_.Stats.AvgMa
    }
} | Format-Table -AutoSize

Write-Host "--- 2. By Activity ---" -ForegroundColor Yellow
$cpuDeltaByAct = @{}
for ($i = 1; $i -lt $sorted.Count; $i++) {
    $prev = $sorted[$i - 1]
    $curr = $sorted[$i]
    $dtMin = ([long]$curr.ts - [long]$prev.ts) / 60000.0
    $dCpu = [long]$curr.cpuMs - [long]$prev.cpuMs
    if ($dtMin -ge 0.45 -and $dtMin -le 2.1 -and $dCpu -ge 0) {
        $actKey = [string]$curr.act
        if (-not $cpuDeltaByAct.ContainsKey($actKey)) {
            $cpuDeltaByAct[$actKey] = New-Object System.Collections.Generic.List[double]
        }
        $cpuDeltaByAct[$actKey].Add($dCpu / $dtMin)
    }
}

$actGroups = $sorted | Group-Object act | Sort-Object Count -Descending
$actTable = foreach ($g in $actGroups) {
    $st = Get-TempStats $g.Group
    $rssValid = @($g.Group | Where-Object { [double]$_.rssMb -gt 0 } | ForEach-Object { [double]$_.rssMb })
    $avgRss = if ($rssValid.Count -gt 0) { [Math]::Round(($rssValid | Measure-Object -Average).Average, 0) } else { "-" }
    $cpuRate = if ($cpuDeltaByAct.ContainsKey($g.Name) -and $cpuDeltaByAct[$g.Name].Count -gt 0) {
        [Math]::Round((($cpuDeltaByAct[$g.Name] | Measure-Object -Average).Average), 0)
    } else { "-" }
    [pscustomobject]@{
        Activity     = $g.Name
        Samples      = $st.Count
        AvgTempC     = $st.AvgTemp
        MaxTempC     = $st.MaxTemp
        CpuMsPerMin  = $cpuRate
        AvgRssMB     = $avgRss
    }
}
$actTable | Format-Table -AutoSize

Write-Host "--- 3. By Video FX & Ambilight ---" -ForegroundColor Yellow
$fxGroups = $sorted | Group-Object { "$($_.fx) | al=$($_.al)" } | Sort-Object Count -Descending
$fxTable = foreach ($g in $fxGroups) {
    $allSt = Get-TempStats $g.Group
    $unpGroup = @($g.Group | Where-Object { -not [bool]$_.chg })
    $unpSt = Get-TempStats $unpGroup
    [pscustomobject]@{
        "FX | Ambilight" = $g.Name
        Samples          = $allSt.Count
        UnpAvgC          = $unpSt.AvgTemp
        UnpMaxC          = $unpSt.MaxTemp
        AllAvgC          = $allSt.AvgTemp
        AllMaxC          = $allSt.MaxTemp
    }
}
$fxTable | Format-Table -AutoSize

Write-Host "--- 4. Continuous Unplugged Watch Sessions (>= 5 min) ---" -ForegroundColor Yellow
$sessions = New-Object System.Collections.Generic.List[object]
$curSess = New-Object System.Collections.Generic.List[object]

foreach ($r in $sorted) {
    $isWatch = (-not [bool]$r.chg) -and ($r.act -in @("fg_watch", "fullscreen", "pip", "fg_shorts")) -and ([double]$r.tempC -gt 0)
    if ($isWatch) {
        if ($curSess.Count -gt 0) {
            $gapSec = ([long]$r.ts - [long]$curSess[$curSess.Count - 1].ts) / 1000.0
            if ($gapSec -gt 180.0) {
                $sessions.Add($curSess)
                $curSess = New-Object System.Collections.Generic.List[object]
            }
        }
        $curSess.Add($r)
    } else {
        if ($curSess.Count -gt 0) {
            $sessions.Add($curSess)
            $curSess = New-Object System.Collections.Generic.List[object]
        }
    }
}
if ($curSess.Count -gt 0) { $sessions.Add($curSess) }

$watchRows = New-Object System.Collections.Generic.List[object]
foreach ($s in $sessions) {
    if ($s.Count -lt 3) { continue }
    $durMin = ([long]$s[$s.Count - 1].ts - [long]$s[0].ts) / 60000.0
    if ($durMin -lt 5.0) { continue }
    $startT = [double]$s[0].tempC
    $endT = [double]$s[$s.Count - 1].tempC
    $maxT = [double](($s | ForEach-Object { [double]$_.tempC } | Measure-Object -Maximum).Maximum)
    $ratePer10m = [Math]::Round((($endT - $startT) / $durMin) * 10.0, 2)
    $watchRows.Add([pscustomobject]@{
        StartTime    = $s[0].iso
        DurationMin  = [Math]::Round($durMin, 1)
        StartTempC   = $startT
        EndTempC     = $endT
        MaxTempC     = $maxT
        DeltaPer10mC = $ratePer10m
    })
}

if ($watchRows.Count -gt 0) {
    $watchRows | Format-Table -AutoSize
    $avgRate = [Math]::Round((($watchRows | ForEach-Object { $_.DeltaPer10mC } | Measure-Object -Average).Average), 2)
    Write-Host "Average unplugged heat-up rate: $avgRate C / 10 min"
} else {
    Write-Host "No continuous unplugged watch session >= 5 min recorded yet."
}

Write-Host ""
Write-Host "--- 5. Charging History ---" -ForegroundColor Yellow
$chargeEvents = @($sorted | Where-Object { $_.ev -in @("charge_connected", "charge_disconnected") })
if ($chargeEvents.Count -gt 0) {
    $chargeEvents | Select-Object -Last 30 | ForEach-Object {
        [pscustomobject]@{
            Time     = $_.iso
            Event    = $_.ev
            Plug     = $_.plug
            BattPct  = "$($_.battPct)%"
            TempC    = $_.tempC
            CurrMa   = $_.currMa
        }
    } | Format-Table -AutoSize
} else {
    Write-Host "No charge connect/disconnect transitions recorded yet."
}
