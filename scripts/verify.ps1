param(
    [switch]$Build
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$node = "C:\nvm4w\nodejs\node.exe"
$gradle = "C:\Users\ACER\.gradle\wrapper\dists\gradle-8.14.4-bin\92wwslzcyst3phie3o264zltu\gradle-8.14.4\bin\gradle.bat"
$scriptsDir = Join-Path $root "source\android-app\app\src\main\assets\scripts"
$javaDir = Join-Path $root "source\android-app\app\src\main\java"
$manifest = Join-Path $root "source\android-app\app\src\main\AndroidManifest.xml"

if (-not (Test-Path $node)) {
    Write-Error "Node not found at $node"
}

Write-Host "[1/3] Checking JS syntax..."
$jsFiles = Get-ChildItem -Path $scriptsDir -Filter "*.js"
foreach ($f in $jsFiles) {
    & $node --check $f.FullName
    if ($LASTEXITCODE -ne 0) {
        Write-Error "JS syntax check failed: $($f.Name)"
    }
}
Write-Host "  OK ($($jsFiles.Count) JS files)"

Write-Host "[2/3] Checking Trusted Types CSP (ban .innerHTML)..."
$innerHtmlHits = Select-String -Path (Join-Path $scriptsDir "*.js") -Pattern "\.innerHTML\s*="
if ($innerHtmlHits) {
    $innerHtmlHits | ForEach-Object { Write-Host "  VIOLATION: $($_.Path):$($_.LineNumber): $($_.Line.Trim())" }
    Write-Error "Trusted Types violation: .innerHTML assignment found in injected JS"
}
Write-Host "  OK (no .innerHTML)"

Write-Host "[3/3] Checking JobScheduler persisted permission..."
$ktFiles = Get-ChildItem -Path $javaDir -Filter "*.kt" -Recurse
$persistedHits = $ktFiles | Select-String -Pattern "setPersisted\s*\(\s*true\s*\)"
if ($persistedHits) {
    $hasBootPerm = Select-String -Path $manifest -Pattern "android\.permission\.RECEIVE_BOOT_COMPLETED"
    if (-not $hasBootPerm) {
        Write-Error "setPersisted(true) used in Kotlin without RECEIVE_BOOT_COMPLETED in AndroidManifest.xml"
    }
}
Write-Host "  OK"

if ($Build) {
    Write-Host "[4/4] Running cached Gradle assembleDebug..."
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
