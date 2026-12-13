param(
    [switch]$Build,
    [switch]$Release,
    [switch]$SkipRust,
    [switch]$Install,
    [string]$Serial = ""
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$node = "C:\nvm4w\nodejs\node.exe"
$gradle = Join-Path $env:USERPROFILE ".gradle\wrapper\dists\gradle-8.14.4-bin\92wwslzcyst3phie3o264zltu\gradle-8.14.4\bin\gradle.bat"
$scriptsDir = Join-Path $root "source\android-app\app\src\main\assets\scripts"
$javaDir = Join-Path $root "source\android-app\app\src\main\java"
$mainKt = Join-Path $javaDir "com\youtuberust\android\MainActivity.kt"
$manifest = Join-Path $root "source\android-app\app\src\main\AndroidManifest.xml"
$rustDir = Join-Path $root "source\rust-core"

if (-not (Test-Path $node)) {
    Write-Error "Node not found at $node"
}

Write-Host "[1/5] Checking JS syntax..."
$jsFiles = Get-ChildItem -Path $scriptsDir -Filter "*.js"
foreach ($f in $jsFiles) {
    & $node --check $f.FullName
    if ($LASTEXITCODE -ne 0) {
        Write-Error "JS syntax check failed: $($f.Name)"
    }
}
Write-Host "  OK ($($jsFiles.Count) JS files)"

Write-Host "[2/6] Checking Trusted Types CSP (ban .innerHTML)..."
$innerHtmlHits = Select-String -Path (Join-Path $scriptsDir "*.js") -Pattern "\.innerHTML\s*="
if ($innerHtmlHits) {
    $innerHtmlHits | ForEach-Object { Write-Host "  VIOLATION: $($_.Path):$($_.LineNumber): $($_.Line.Trim())" }
    Write-Error "Trusted Types violation: .innerHTML assignment found in injected JS"
}
Write-Host "  OK (no .innerHTML)"

Write-Host "[3/6] Checking JS & SPA contract invariants..."
& $node (Join-Path $PSScriptRoot "test-js-contracts.mjs")
if ($LASTEXITCODE -ne 0) {
    Write-Error "JS contract check failed"
}

Write-Host "[3/5] Checking JobScheduler persisted permission..."
$ktFiles = Get-ChildItem -Path $javaDir -Filter "*.kt" -Recurse
$persistedHits = $ktFiles | Select-String -Pattern "setPersisted\s*\(\s*true\s*\)"
if ($persistedHits) {
    $hasBootPerm = Select-String -Path $manifest -Pattern "android\.permission\.RECEIVE_BOOT_COMPLETED"
    if (-not $hasBootPerm) {
        Write-Error "setPersisted(true) used in Kotlin without RECEIVE_BOOT_COMPLETED in AndroidManifest.xml"
    }
}
Write-Host "  OK"

Write-Host "[4/5] Checking AndroidManifest, Git tracking & WebView security invariants..."
$trackedSecrets = & git -C $root ls-files | Where-Object { $_ -match '(^|/)keystore\.properties$|\.(keystore|jks|p12|pfx|pem|env)$' }
if ($trackedSecrets) {
    Write-Error "Security invariant failed: sensitive signing/secret files tracked in git: $($trackedSecrets -join ', ')"
}
$manifestText = Get-Content -Path $manifest -Raw
if ($manifestText -notmatch 'android:allowBackup\s*=\s*"false"') {
    Write-Error "Security invariant failed: android:allowBackup=`"false`" missing in AndroidManifest.xml"
}
$mainKtText = Get-Content -Path $mainKt -Raw
$debugMatches = [regex]::Matches($mainKtText, 'setWebContentsDebuggingEnabled\s*\(\s*true\s*\)')
foreach ($m in $debugMatches) {
    $start = [Math]::Max(0, $m.Index - 160)
    $ctx = $mainKtText.Substring($start, $m.Index - $start)
    if ($ctx -notmatch 'FLAG_DEBUGGABLE') {
        Write-Error "Security invariant failed: setWebContentsDebuggingEnabled(true) is not guarded by FLAG_DEBUGGABLE"
    }
}
Write-Host "  OK"

if (-not $SkipRust) {
    Write-Host "[5/5] Running Rust unit tests (cargo test)..."
    Push-Location $rustDir
    try {
        & cargo test
        if ($LASTEXITCODE -ne 0) {
            Write-Error "cargo test failed"
        }
    } finally {
        Pop-Location
    }
} else {
    Write-Host "[5/5] Skipping Rust unit tests (-SkipRust set)"
}

if ($Build) {
    $gradleTask = if ($Release) { "assembleRelease" } else { "assembleDebug" }
    Write-Host "[6/6] Running cached Gradle $gradleTask..."
    Push-Location (Join-Path $root "source\android-app")
    try {
        & $gradle $gradleTask --no-daemon --max-workers=1
        if ($LASTEXITCODE -ne 0) {
            Write-Error "Gradle $gradleTask failed"
        }
    } finally {
        Pop-Location
    }
    $apkGlob = if ($Release) { "YoutubeRust-v*-release.apk" } else { "YoutubeRust-v*-debug.apk" }
    $apkDir = if ($Release) { Join-Path $root "source\android-app\app\build\outputs\apk\release" } else { Join-Path $root "source\android-app\app\build\outputs\apk\debug" }
    $builtApk = Get-ChildItem -Path $apkDir -Filter $apkGlob -ErrorAction SilentlyContinue | Sort-Object LastWriteTimeUtc -Descending | Select-Object -First 1
    if ($Release) {
        if (-not $builtApk) {
            Write-Error "Built signed release APK not found (check keystore.properties)"
        }
        $ver = ($builtApk.Name -replace '^YoutubeRust-v(.*)-release\.apk$', '$1')
        $outDir = Join-Path $root "output\v$ver"
        if (-not (Test-Path $outDir)) { New-Item -ItemType Directory -Path $outDir -Force | Out-Null }
        $outApk = Join-Path $outDir "YoutubeRust-v$ver.apk"
        Copy-Item -Force $builtApk.FullName $outApk
        Write-Host "[Output] Copied signed release APK -> $outApk"
    }
    if ($Install) {
        if (-not $builtApk) {
            Write-Error "Built APK not found for -Install"
        }
        $ver = ($builtApk.Name -replace '^YoutubeRust-v(.*)-(?:debug|release)\.apk$', '$1')
        $outDir = Join-Path $root "output\v$ver"
        if (-not (Test-Path $outDir)) { New-Item -ItemType Directory -Path $outDir -Force | Out-Null }
        $outApk = Join-Path $outDir "YoutubeRust-v$ver.apk"
        if (-not $Release) { Copy-Item -Force $builtApk.FullName $outApk }
        $adb = "C:\AndroidSDK\platform-tools\adb.exe"
        if (-not (Test-Path $adb)) { $adb = "adb" }
        $targetSerial = $Serial
        if (-not $targetSerial) {
            $devLines = & $adb devices | Select-String "\tdevice$"
            $tcp = $devLines | Where-Object { $_.Line -match ":5555\tdevice$" } | Select-Object -First 1
            if ($tcp) {
                $targetSerial = ($tcp.Line -split "\t")[0]
            } elseif ($devLines) {
                $targetSerial = (($devLines | Select-Object -First 1).Line -split "\t")[0]
            }
        }
        if (-not $targetSerial) {
            Write-Error "No connected ADB device found for -Install"
        }
        Write-Host "[Install] Installing $outApk to $targetSerial..."
        & $adb -s $targetSerial install -r $outApk
        if ($LASTEXITCODE -ne 0) {
            Write-Error "adb install -r failed"
        }
    }
}

Write-Host "VERIFY_ALL_PASSED"
