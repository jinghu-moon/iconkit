[CmdletBinding()]
param([switch]$IncludePrivate, [switch]$ReusePhase2)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$reports = Join-Path $root 'build/reports/iconkit/phase3'
$fixture = Join-Path $root 'regression/consumer'
$workspace = Join-Path ([IO.Path]::GetTempPath()) ('IconKit general packs consumer ' + [guid]::NewGuid())
$wrapper = Join-Path $root $(if ($IsWindows) { 'gradlew.bat' } else { 'gradlew' })
. (Join-Path $PSScriptRoot 'phase0-evidence.ps1')
New-Item -ItemType Directory -Force -Path $reports, "$workspace/gradle" | Out-Null

function Invoke-Gradle([string[]]$Arguments, [string]$Name) {
    $log = Join-Path $reports "$Name.log"
    & $wrapper --console=plain @Arguments *> $log
    if ($LASTEXITCODE) {
        Get-Content -LiteralPath $log -Tail 65 | Out-Host
        throw "Gradle check failed. See $log"
    }
}

function Assert-License($Archive, [string]$Path, [string]$Expected) {
    $entry = $Archive.GetEntry($Path)
    if (!$entry) { throw "Missing license notice $Path" }
    $reader = [IO.StreamReader]::new($entry.Open())
    try {
        if ($reader.ReadToEnd().Trim() -cne $Expected) { throw "License differs in $Path" }
    } finally { $reader.Dispose() }
}

Push-Location $root
try {
    foreach ($lib in 'lucide', 'phosphor') {
        & pwsh -NoProfile -File "$PSScriptRoot/sync-upstream.ps1" -lib $lib -Sparse
        if ($LASTEXITCODE) { throw "Could not replay $lib" }
    }
    if (!$ReusePhase2) {
        $arguments = @()
        if ($IncludePrivate) { $arguments += '-IncludePrivate' }
        & pwsh -NoProfile -File "$PSScriptRoot/check-phase2.ps1" @arguments
        if ($LASTEXITCODE) { throw 'Phase 2 prerequisite checks failed' }
    }
    $packs = @('lucide', 'phosphor-thin', 'phosphor-light', 'phosphor-regular', 'phosphor-bold', 'phosphor-fill', 'phosphor-duotone')
    $publications = $packs | ForEach-Object { ":kit-${_}:publishAllPublicationsToIconkitRepository" }
    Invoke-Gradle (@(':sample:assembleDebug', ':pixel-diff:testDebugUnitTest') + $publications) 'build'
    $manifest = Get-Content 'build/generated/iconkit/manifest.json' -Raw | ConvertFrom-Json
    $names = [ordered]@{}
    foreach ($pack in $packs) {
        $icons = @($manifest.icons | Where-Object pack -eq $pack)
        $names[$pack] = $icons.Count
        if ($icons.Count -eq 0) { throw "No icons generated for $pack" }
        $name = if ($pack -eq 'lucide') { 'Send' } else { 'Heart' }
        if (@($icons | Where-Object name -eq $name).Count -ne 1) { throw "Missing or duplicate $name in $pack" }
        $aar = "$root/modules/kit-$pack/build/outputs/aar/kit-$pack-release.aar"
        Assert-EvidenceFile $aar
        $expected = if ($pack -eq 'lucide') { "$root/assets/upstream/lucide/LICENSE" } else { "$root/assets/upstream/phosphor/LICENSE" }
        $notice = "META-INF/licenses/$pack.txt"
        $license = (Get-Content -LiteralPath $expected -Raw).Trim()
        $published = "$root/build/maven/io/github/jinghu-moon/iconkit-$pack/0.1.0-SNAPSHOT"
        $sources = Get-ChildItem -LiteralPath $published -Filter '*-sources.jar' | Sort-Object LastWriteTime -Descending | Select-Object -First 1
        $zip = [IO.Compression.ZipFile]::OpenRead($sources.FullName)
        try { Assert-License $zip $notice $license } finally { $zip.Dispose() }
        $zip = [IO.Compression.ZipFile]::OpenRead($aar)
        try {
            $jar = $zip.GetEntry('classes.jar')
            if (!$jar) { throw "Missing classes.jar in $aar" }
            $memory = [IO.MemoryStream]::new()
            try {
                $stream = $jar.Open()
                try { $stream.CopyTo($memory) } finally { $stream.Dispose() }
                $memory.Position = 0
                $classes = [IO.Compression.ZipArchive]::new($memory)
                try { Assert-License $classes $notice $license } finally { $classes.Dispose() }
            } finally { $memory.Dispose() }
        } finally { $zip.Dispose() }
        $pom = Get-ChildItem -LiteralPath $published -Filter '*.pom' | Sort-Object LastWriteTime -Descending | Select-Object -First 1
        $metadata = ([xml](Get-Content -LiteralPath $pom.FullName -Raw)).project
        $licenses = if ($pack -eq 'lucide') { @('ISC', 'MIT') } else { @('MIT') }
        if ($metadata.groupId -cne 'io.github.jinghu-moon' -or $metadata.artifactId -cne "iconkit-$pack" -or
            (Compare-Object $licenses @($metadata.licenses.license.name)) -or
            @($metadata.dependencies.dependency.artifactId | Where-Object { $_ -like 'iconkit-*' }) -join ',' -cne 'iconkit-core') {
            throw "Unexpected POM metadata for $pack"
        }
    }
    $send = $manifest.icons | Where-Object iconId -eq 'lucide/outline/Send'
    if ($send.keywords -notcontains 'email') { throw 'Lucide metadata was lost' }
    $names | ConvertTo-Json | Set-Content "$reports/counts.json"
    Copy-Item "$fixture/src" $workspace -Recurse
    Copy-Item "$fixture/*.gradle.kts", "$root/gradle.properties" $workspace
    Copy-Item "$root/gradle/libs.versions.toml" "$workspace/gradle"
    Copy-Item "$fixture/packs/general.kt" "$workspace/src/main/kotlin/com/iconkit/consumer/SelectedIcon.kt"
    $coordinates = 'tabler-outline,' + ($packs -join ',')
    Invoke-Gradle @('-p', $workspace, "-PiconkitRepository=$root/build/maven", "-PiconkitPack=$coordinates", 'assembleRelease', 'bundleRelease', 'testDebugUnitTest') 'external'
    Assert-GradleTask "$reports/external.log" ':minifyReleaseWithR8'
    Assert-EvidenceFile "$workspace/build/outputs/apk/release/iconkit-external-consumer-release-unsigned.apk"
    Assert-EvidenceFile "$workspace/build/outputs/bundle/release/iconkit-external-consumer-release.aab"
    Get-PassingTests "$workspace/build/test-results/testDebugUnitTest" | Out-Null
    foreach ($pack in $packs | Where-Object { $_ -like 'phosphor-*' }) {
        $weight = $pack.Substring('phosphor-'.Length)
        $receiver = $weight.Substring(0, 1).ToUpperInvariant() + $weight.Substring(1)
        Set-Content "$workspace/src/main/kotlin/com/iconkit/consumer/SelectedIcon.kt" @"
package com.iconkit.consumer

import com.iconkit.core.KitIcons
import com.iconkit.phosphor.$weight.$receiver
import com.iconkit.phosphor.$weight.Heart

internal val selectedIcon get() = KitIcons.Phosphor.$receiver.Heart
"@
        Invoke-Gradle @('-p', $workspace, "-PiconkitRepository=$root/build/maven", "-PiconkitPack=$pack", 'compileReleaseKotlin', 'dependencies', '--configuration', 'releaseRuntimeClasspath') "external-$pack"
        Assert-GradleTask "$reports/external-$pack.log" ':compileReleaseKotlin'
        $resolved = @(Select-String -LiteralPath "$reports/external-$pack.log" -Pattern 'io\.github\.jinghu-moon:iconkit-(phosphor-[a-z]+):' -AllMatches |
            ForEach-Object { $_.Matches.Groups[1].Value } | Sort-Object -Unique)
        if ($resolved.Count -ne 1 -or $resolved[0] -cne $pack) { throw "Unexpected Phosphor dependencies for $pack" }
    }
    Write-Host "Phase 3 checks passed. Evidence: $reports"
} finally {
    Pop-Location
    Remove-Item -LiteralPath $workspace -Recurse -Force
}
