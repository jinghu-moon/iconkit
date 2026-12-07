[CmdletBinding()]
param([switch]$ProbeMissingArtifact)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$reports = Join-Path $root 'build/reports/iconkit/phase0'
$wrapper = Join-Path $root $(if ($IsWindows) { 'gradlew.bat' } else { 'gradlew' })
$rustManifest = Join-Path $root 'tools/icon-gen/Cargo.toml'
$repository = Join-Path $root 'build/maven'
$fixture = Join-Path $root 'regression/consumer'
$workspace = Join-Path ([IO.Path]::GetTempPath()) ('IconKit external consumer ' + [guid]::NewGuid())
. (Join-Path $PSScriptRoot 'phase0-evidence.ps1')

function Invoke-Check([string]$Program, [string[]]$Arguments, [string]$Log) {
    & $Program @Arguments 2>&1 | Tee-Object -FilePath $Log | Out-Host
    if ($LASTEXITCODE -ne 0) { throw "Command failed with exit code $LASTEXITCODE. See $Log" }
}

function New-Consumer([string]$Pack) {
    $directory = Join-Path $workspace $Pack
    New-Item -ItemType Directory -Force -Path (Join-Path $directory 'gradle') | Out-Null
    Copy-Item -Path (Join-Path $fixture 'src') -Destination $directory -Recurse
    Copy-Item -LiteralPath (Join-Path $fixture 'settings.gradle.kts'), (Join-Path $fixture 'build.gradle.kts'), (Join-Path $root 'gradle.properties') -Destination $directory
    Copy-Item -LiteralPath (Join-Path $root 'gradle/libs.versions.toml') -Destination (Join-Path $directory 'gradle')
    Copy-Item -LiteralPath (Join-Path $fixture "packs/$Pack.kt") -Destination (Join-Path $directory 'src/main/kotlin/com/iconkit/consumer/SelectedIcon.kt')
    $directory
}

if (-not (Test-Path -LiteralPath $fixture -PathType Container)) { throw "Missing consumer fixture $fixture" }
New-Item -ItemType Directory -Force -Path $reports, $workspace | Out-Null
Push-Location $root
try {
    & (Join-Path $PSScriptRoot 'tests/phase0-evidence.Tests.ps1')
    Invoke-Check 'cargo' @('fmt', '--check', '--manifest-path', $rustManifest) (Join-Path $reports 'rust-format.log')
    Invoke-Check 'cargo' @('test', '--locked', '--manifest-path', $rustManifest) (Join-Path $reports 'rust-test.log')
    Invoke-Check 'pwsh' @('-NoProfile', '-File', (Join-Path $PSScriptRoot 'sync-upstream.ps1'), '-lib', 'tabler', '-Sparse') (Join-Path $reports 'tabler-sync.log')

    if ($ProbeMissingArtifact) {
        $red = New-Consumer 'tabler-outline'
        $redLog = Join-Path $reports 'missing-aar.log'
        & $wrapper -p $red --console=plain "-PiconkitRepository=$workspace/empty repository" -PiconkitPack=tabler-outline assembleRelease 2>&1 | Tee-Object -FilePath $redLog | Out-Host
        if ($LASTEXITCODE -eq 0 -or -not (Select-String -LiteralPath $redLog -Pattern 'Could not find io.github.jinghu-moon:iconkit-tabler-outline:' -SimpleMatch -Quiet)) {
            throw "Expected dependency resolution to fail for the missing outline AAR. See $redLog"
        }
        Rename-Item -LiteralPath $red -NewName 'red-tabler-outline'
    }

    $gradleLog = Join-Path $reports 'android.log'
    $publish = @('kit-core', 'kit-tabler-outline', 'kit-tabler-filled') |
        ForEach-Object { ":${_}:publishAllPublicationsToIconkitRepository" }
    Invoke-Check $wrapper (@('--console=plain', ':sample:assembleDebug', ':pixel-diff:testDebugUnitTest') + $publish) $gradleLog
    Assert-GradleTask $gradleLog ':sample:assembleDebug'
    Assert-EvidenceFile (Join-Path $root 'sample/build/outputs/apk/debug/sample-debug.apk')
    foreach ($module in @('kit-core', 'kit-tabler-outline', 'kit-tabler-filled')) {
        Assert-EvidenceFile (Join-Path $root "modules/$module/build/outputs/aar/$module-release.aar")
    }
    $pixelBuild = Join-Path $root 'regression/pixel-diff/build'
    $tests = Get-PassingTests (Join-Path $pixelBuild 'test-results/testDebugUnitTest')
    $pixels = Join-Path $pixelBuild 'reports/paparazzi'
    Get-Screenshots $pixels | Out-Null
    Invoke-Check 'java' @((Join-Path $root 'regression/VerifyColorScreenshot.java'), $pixels) (Join-Path $reports 'color-pixels.log')

    foreach ($pack in @('tabler-outline', 'tabler-filled')) {
        $directory = New-Consumer $pack
        $log = Join-Path $reports "$pack.log"
        $properties = @("-PiconkitRepository=$repository", "-PiconkitPack=$pack")
        Invoke-Check $wrapper (@('-p', $directory, '--console=plain', 'assembleRelease', 'testDebugUnitTest') + $properties) $log
        Assert-GradleTask $log ':minifyReleaseWithR8'
        $apk = Join-Path $directory 'build/outputs/apk/release/iconkit-external-consumer-release-unsigned.apk'
        $mapping = Join-Path $directory 'build/outputs/mapping/release/mapping.txt'
        Assert-EvidenceFile $apk
        Assert-EvidenceFile $mapping
        $tests += Get-PassingTests (Join-Path $directory 'build/test-results/testDebugUnitTest')
        $snapshots = @(Get-Screenshots (Join-Path $directory 'build/reports/paparazzi'))

        $deps = Join-Path $reports "$pack-dependencies.log"
        Invoke-Check $wrapper (@('-p', $directory, '--console=plain', 'dependencies', '--configuration', 'releaseRuntimeClasspath') + $properties) $deps
        $dependencyGraph = Get-Content -LiteralPath $deps -Raw
        if ($dependencyGraph -notmatch [regex]::Escape("io.github.jinghu-moon:iconkit-${pack}:") -or
            $dependencyGraph -notmatch 'io\.github\.jinghu-moon:iconkit-core:' -or
            $dependencyGraph -match 'androidx\.compose\.material3:material3|androidx\.compose\.material:material(?:-android)?:') {
            throw "Unexpected runtime dependencies. See $deps"
        }
        $saved = Join-Path $reports "$pack-evidence"
        New-Item -ItemType Directory -Force -Path $saved | Out-Null
        Copy-Item -LiteralPath (@($apk, $mapping) + $snapshots.FullName) -Destination $saved
    }
    [ordered]@{ phase = 0; passingAndroidTests = $tests; exitCode = 0 } |
        ConvertTo-Json | Set-Content -LiteralPath (Join-Path $reports 'result.json')
} finally {
    Pop-Location
    Write-Host "Removing Phase 0 consumer fixture $workspace"
    Remove-Item -LiteralPath $workspace -Recurse -Force
}
Write-Host "Phase 0 checks passed. Evidence: $reports"
