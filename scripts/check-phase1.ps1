[CmdletBinding()]
param([switch]$IncludePrivate)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$reports = Join-Path $root 'build/reports/iconkit/phase1'
$workspace = Join-Path ([IO.Path]::GetTempPath()) ('IconKit R8 consumer ' + [guid]::NewGuid())
$wrapper = Join-Path $root $(if ($IsWindows) { 'gradlew.bat' } else { 'gradlew' })
. (Join-Path $PSScriptRoot 'phase0-evidence.ps1')
New-Item -ItemType Directory -Force -Path $reports, $workspace | Out-Null

function Invoke-Gradle([string[]]$Arguments, [string]$Log) {
    & $wrapper --console=plain @Arguments *> $Log
    if ($LASTEXITCODE -ne 0) {
        Get-Content -LiteralPath $Log -Tail 60 | Out-Host
        throw "Gradle check failed. See $Log"
    }
}

function Test-R8([string]$Mode, [string]$Pack) {
    $directory = Join-Path $workspace $Mode
    $packRepository = if ($Pack -eq 'custom') { "$root/build/maven/internal" } else { "$root/build/maven" }
    New-Item -ItemType Directory -Force -Path "$directory/gradle" | Out-Null
    Copy-Item -Path "$root/regression/consumer/src" -Destination $directory -Recurse
    Copy-Item "$root/regression/consumer/*.gradle.kts", "$root/gradle.properties" $directory
    Copy-Item "$root/gradle/libs.versions.toml" "$directory/gradle"
    $kotlin = "$directory/src/main/kotlin/com/iconkit/consumer"
    Copy-Item "$root/regression/consumer/packs/$Pack.kt" "$kotlin/SelectedIcon.kt"
    if ($Mode -eq 'zero') {
        Set-Content "$kotlin/MainActivity.kt" @'
package com.iconkit.consumer

import android.app.Activity

class MainActivity : Activity()
'@
    } elseif ($Pack -eq 'tabler-both') {
        $source = (Get-Content "$kotlin/MainActivity.kt" -Raw).Replace('ColorIcon(selectedIcon, contentDescription = "Selected icon")', 'RenderIcons()')
        Set-Content "$kotlin/MainActivity.kt" $source -NoNewline
    }
    Copy-Item "$root/regression/consumer/iconkit-keep.pro" "$directory/iconkit-keep.pro"
    $log = Join-Path $reports "$Mode.log"
    Invoke-Gradle @('-p', $directory, "-PiconkitRepository=$packRepository", "-PiconkitPack=$Pack", "-PiconkitR8Mode=$Mode", 'assembleRelease', 'bundleRelease') $log
    Assert-GradleTask $log ':minifyReleaseWithR8'
    Assert-EvidenceFile "$directory/build/outputs/apk/release/iconkit-external-consumer-release-unsigned.apk"
    Assert-EvidenceFile "$directory/build/outputs/bundle/release/iconkit-external-consumer-release.aab"
    $mapping = "$directory/build/outputs/mapping/release"
    Assert-EvidenceFile "$mapping/mapping.txt"
    Assert-EvidenceFile "$mapping/usage.txt"
    $results = Join-Path $reports $Mode
    New-Item -ItemType Directory -Force -Path $results | Out-Null
    Copy-Item "$mapping/mapping.txt", "$mapping/usage.txt", "$directory/build/outputs/apk/release/*.apk", "$directory/build/outputs/bundle/release/*.aab" $results
}

Push-Location $root
try {
    & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'tests/sync-upstream.Tests.ps1')
    if ($LASTEXITCODE) { throw 'Upstream sync fixture failed' }
    & pwsh -NoProfile -File (Join-Path $PSScriptRoot 'check-phase0.ps1') *> (Join-Path $reports 'baseline.log')
    if ($LASTEXITCODE) { throw "Baseline failed. See $reports/baseline.log" }
    & (Join-Path $PSScriptRoot 'tests/tabler-publication.Tests.ps1')
    foreach ($mode in @('zero', 'selected', 'all')) { Test-R8 $mode 'tabler-both' }
    $sentinel = 'com.iconkit.tabler.outline.AdjustmentsQuestionKt'
    foreach ($mode in @('zero', 'selected')) {
        if (-not (Select-String -LiteralPath "$reports/$mode/usage.txt" -SimpleMatch $sentinel -Quiet)) {
            throw "R8 did not report removing $sentinel in the $mode case"
        }
        if (Select-String -LiteralPath "$reports/$mode/mapping.txt" -Pattern ('^' + [regex]::Escape($sentinel) + ' ->') -Quiet) {
            throw "The unused $sentinel is mapped in the $mode case"
        }
    }
    if (-not (Select-String -LiteralPath "$reports/all/mapping.txt" -Pattern ('^' + [regex]::Escape($sentinel) + ' ->') -Quiet)) {
        throw "The all-icons control did not retain $sentinel"
    }
    & java (Join-Path $root 'regression/VerifyR8.java') $reports
    if ($LASTEXITCODE) { throw "DEX validation failed. See $reports" }

    if ($IncludePrivate) {
        Invoke-Gradle @('-PiconkitPrivate=true', ':pixel-diff:testDebugUnitTest', ':kit-core:publishAllPublicationsToIconkitRepository', ':kit-custom:publishAllPublicationsToIconkitRepository') (Join-Path $reports 'private-aar.log')
        $publicCore = Join-Path $root 'build/maven/io/github/jinghu-moon/iconkit-core'
        $privateGroup = Join-Path $root 'build/maven/internal/io/github/jinghu-moon'
        Copy-Item -LiteralPath $publicCore -Destination $privateGroup -Recurse -Force
        Test-R8 'private' 'custom'
    }
    Write-Host "Phase 1 checks passed. Evidence: $reports"
} finally {
    Pop-Location
    Remove-Item -LiteralPath $workspace -Recurse -Force
}
