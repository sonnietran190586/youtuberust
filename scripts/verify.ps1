param(
    [switch]$Build,
    [switch]$SkipRust
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$node = "C:\nvm4w\nodejs\node.exe"
$gradle = "C:\Users\ACER\.gradle\wrapper\dists\gradle-8.14.4-bin\92wwslzcyst3phie3o264zltu\gradle-8.14.4\bin\gradle.bat"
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

Write-Host "[2/5] Checking Trusted Types CSP (ban .innerHTML)..."
$innerHtmlHits = Select-String -Path (Join-Path $scriptsDir "*.js") -Pattern "\.innerHTML\s*="
if ($innerHtmlHits) {
    $innerHtmlHits | ForEach-Object { Write-Host "  VIOLATION: $($_.Path):$($_.LineNumber): $($_.Line.Trim())" }
    Write-Error "Trusted Types violation: .innerHTML assignment found in injected JS"
}
Write-Host "  OK (no .innerHTML)"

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

Write-Host "[4/5] Checking AndroidManifest & WebView security invariants..."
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
    Write-Host "[6/6] Running cached Gradle assembleDebug..."
    Push-Location (Join-Path $root "source\android-app")
    try {
        & $gradle assembleDebug --no-daemon --max-workers=1
        if ($LASTEXITCODE -ne 0) {
            Write-Error "Gradle assembleDebug failed"
        }
    } finally {
        Pop-Location
    }
}

Write-Host "VERIFY_ALL_PASSED"
