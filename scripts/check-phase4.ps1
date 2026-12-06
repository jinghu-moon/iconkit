[CmdletBinding()]
param([switch]$IncludePrivate, [switch]$ReusePhase3)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$wrapper = Join-Path $root $(if ($IsWindows) { 'gradlew.bat' } else { 'gradlew' })
$reports = Join-Path $root 'build/reports/iconkit/phase4'
$workspace = Join-Path ([IO.Path]::GetTempPath()) ('IconKit brand packs consumer ' + [guid]::NewGuid())
. (Join-Path $PSScriptRoot 'phase0-evidence.ps1')
New-Item -ItemType Directory -Force -Path $reports | Out-Null

function Read-ArchiveText($Archive, [string]$Path) {
    $entry = $Archive.GetEntry($Path)
    if (!$entry) { throw "Missing $Path in archive" }
    $reader = [IO.StreamReader]::new($entry.Open())
    try { $reader.ReadToEnd() } finally { $reader.Dispose() }
}

function Assert-PackArchive($Archive, [string]$Pack, [string]$License, [string[]]$Approved) {
    if ((Read-ArchiveText $Archive "META-INF/licenses/$Pack.txt").Trim() -cne $License.Trim()) {
        throw "Unexpected license in $Pack"
    }
    if ($Pack -eq 'thesvg') {
        $review = (Read-ArchiveText $Archive 'META-INF/licenses/thesvg-notice.json' | ConvertFrom-Json -AsHashtable).review
        if (Compare-Object $Approved @($review.files.Keys)) { throw 'theSVG archive differs from the reviewed asset list' }
        if (@($review.files.Values | Where-Object license -cne 'MIT').Count) { throw 'Unexpected theSVG asset license' }
    }
}

Push-Location $root
try {
    foreach ($lib in 'lobe-icons', 'devicon', 'flag-icons', 'thesvg') {
        & pwsh -NoProfile -File "$PSScriptRoot/sync-upstream.ps1" -lib $lib -Sparse
        if ($LASTEXITCODE) { throw "Could not replay $lib" }
    }

    if (!$ReusePhase3) {
        $arguments = @()
        if ($IncludePrivate) { $arguments += '-IncludePrivate' }
        & pwsh -NoProfile -File "$PSScriptRoot/check-phase3.ps1" @arguments
        if ($LASTEXITCODE) { throw 'Phase 3 prerequisite checks failed' }
    }

    $packLibraries = [ordered]@{
        'lobe-icons' = 'lobe-icons'
        'devicon' = 'devicon'
        'flag-icons-4x3' = 'flag-icons'
        'flag-icons-1x1' = 'flag-icons'
        'thesvg' = 'thesvg'
    }
    $version = (Select-String -LiteralPath 'gradle/libs.versions.toml' -Pattern '^iconkit = "([^"]+)"$').Matches.Groups[1].Value
    $approved = @('flag-de/default.svg', 'flag-fr/default.svg', 'flag-jp/default.svg')
    $tasks = @(':sample:assembleDebug', ':pixel-diff:testDebugUnitTest', ':exportIconCatalog', ':kit-core:publishAllPublicationsToIconkitRepository')
    $tasks += $packLibraries.Keys | ForEach-Object { ":kit-${_}:publishAllPublicationsToIconkitRepository" }
    $log = Join-Path $reports 'build.log'
    & $wrapper --console=plain --max-workers=1 '-Pkotlin.daemon.jvmargs=-Xmx7g' @tasks *> $log
    if ($LASTEXITCODE) {
        Get-Content -LiteralPath $log -Tail 65 | Out-Host
        throw "Gradle check failed. See $log"
    }

    $manifest = Get-Content 'build/generated/iconkit/manifest.json' -Raw | ConvertFrom-Json
    $lobeCatalog = "build/generated/iconkit/catalog/v1/io.github.jinghu-moon/iconkit-lobe-icons/$version/index.json"
    $lobeIndex = Get-Content -LiteralPath $lobeCatalog -Raw | ConvertFrom-Json
    $lobeModes = @{ Openai = 'monochrome'; BingColor = 'multicolor' }
    foreach ($name in $lobeModes.Keys) {
        $manifestEntry = $manifest.icons | Where-Object iconId -ceq "lobe-icons/flat/$name"
        $catalogEntry = $lobeIndex.icons | Where-Object iconId -ceq "lobe-icons/flat/$name"
        if ($manifestEntry.colorMode -cne $lobeModes[$name] -or $catalogEntry.colorMode -cne $lobeModes[$name]) {
            throw "Unexpected Lobe color mode for $name"
        }
    }
    $counts = [ordered]@{}
    $methodSizes = @()
    $complexClass = Get-ChildItem -LiteralPath 'regression/pixel-diff/build/intermediates/built_in_kotlinc/debugUnitTest' -Recurse -Filter 'ComplexKt.class' -File |
        Where-Object { $_.Directory.Name -ceq 'fixture' }
    if (@($complexClass).Count -ne 1) { throw 'Expected one compiled synthetic vector' }
    $methodSizes += & java regression/pixel-diff/CheckFlagMethods.java $complexClass.FullName
    if ($LASTEXITCODE) { throw 'Synthetic vector JVM method inspection failed' }
    foreach ($pack in $packLibraries.Keys) {
        $library = $packLibraries[$pack]
        $entries = @($manifest.icons | Where-Object pack -ceq $pack)
        $counts[$pack] = $entries.Count
        if (!$entries.Count) { throw "Empty pack $pack" }
        $notice = if ($pack -eq 'thesvg') { 'THIRD_PARTY_NOTICES.md' } else { 'LICENSE' }
        $license = Get-Content -LiteralPath "assets/upstream/$library/$notice" -Raw
        $published = "build/maven/io/github/jinghu-moon/iconkit-$pack/$version"
        $snapshot = ([xml](Get-Content -LiteralPath "$published/maven-metadata.xml" -Raw)).metadata.versioning.snapshotVersions.snapshotVersion
        $sourceVersion = ($snapshot | Where-Object classifier -ceq 'sources').value
        $releaseVersion = ($snapshot | Where-Object extension -ceq 'aar').value
        $pom = ([xml](Get-Content -LiteralPath "$published/iconkit-$pack-$releaseVersion.pom" -Raw)).project
        if ($pom.groupId -cne 'io.github.jinghu-moon' -or $pom.artifactId -cne "iconkit-$pack" -or
            $pom.version -cne $version -or @($pom.licenses.license.name) -join ',' -cne 'MIT') {
            throw "Unexpected POM for $pack"
        }
        $sources = [IO.Compression.ZipFile]::OpenRead((Resolve-Path "$published/iconkit-$pack-$sourceVersion-sources.jar").Path)
        try { Assert-PackArchive $sources $pack $license $approved } finally { $sources.Dispose() }
        $aarPath = (Resolve-Path "$published/iconkit-$pack-$releaseVersion.aar").Path
        if ($library -eq 'flag-icons') {
            foreach ($name in 'Bz', 'Mx') {
                $methodSizes += & java regression/pixel-diff/CheckFlagMethods.java $aarPath $name
                if ($LASTEXITCODE) { throw "JVM method inspection failed for $pack/$name" }
            }
        }
        $aar = [IO.Compression.ZipFile]::OpenRead($aarPath)
        $memory = [IO.MemoryStream]::new()
        try {
            $stream = $aar.GetEntry('classes.jar').Open()
            try { $stream.CopyTo($memory) } finally { $stream.Dispose() }
            $memory.Position = 0
            $classes = [IO.Compression.ZipArchive]::new($memory)
            try {
                Assert-PackArchive $classes $pack $license $approved
                if ($pack -eq 'thesvg') {
                    $expected = 'France', 'Germany', 'Japan'
                    $actual = @($classes.Entries | Where-Object Name -cmatch '^(?!IconKitNamespaces).*Kt\.class$' |
                        ForEach-Object { $_.Name -creplace 'Kt\.class$', '' })
                    if (Compare-Object $expected $actual) { throw 'Unexpected classes in theSVG AAR' }
                }
            } finally { $classes.Dispose() }
        } finally {
            $memory.Dispose()
            $aar.Dispose()
        }
    }
    $svg = $manifest.icons | Where-Object pack -ceq 'thesvg'
    $sources = @($svg.source | ForEach-Object { $_.Substring('assets/upstream/thesvg/public/icons/'.Length) })
    if (Compare-Object $approved $sources) { throw 'Unexpected theSVG sources in public manifest' }
    $catalog = "build/generated/iconkit/catalog/v1/io.github.jinghu-moon/iconkit-thesvg/$version"
    $index = Get-Content -LiteralPath "$catalog/index.json" -Raw | ConvertFrom-Json
    if (Compare-Object @($svg.iconId) @($index.icons.iconId)) { throw 'Unexpected theSVG catalog entries' }
    foreach ($icon in $index.icons) {
        if ($icon.assetLicense.license -cne 'MIT' -or !(Test-Path -LiteralPath "$catalog/$($icon.thumbnail)" -PathType Leaf)) {
            throw "Missing license or thumbnail for $($icon.iconId)"
        }
    }
    $counts | ConvertTo-Json | Set-Content -LiteralPath "$reports/counts.json"
    $methodSizes | Set-Content -LiteralPath "$reports/method-sizes.txt"
    New-Item -ItemType Directory -Force -Path "$workspace/gradle" | Out-Null
    Copy-Item "$root/regression/consumer/src" $workspace -Recurse
    Copy-Item "$root/regression/consumer/*.gradle.kts", "$root/gradle.properties" $workspace
    Copy-Item "$root/gradle/libs.versions.toml" "$workspace/gradle"
    Copy-Item "$root/regression/consumer/packs/brands.kt" "$workspace/src/main/kotlin/com/iconkit/consumer/SelectedIcon.kt"
    $coordinates = $packLibraries.Keys -join ','
    $external = Join-Path $reports 'external.log'
    & $wrapper --console=plain --max-workers=1 -p $workspace "-PiconkitRepository=$root/build/maven" "-PiconkitPack=$coordinates" assembleRelease testDebugUnitTest *> $external
    if ($LASTEXITCODE) {
        Get-Content -LiteralPath $external -Tail 65 | Out-Host
        throw "External consumer check failed. See $external"
    }
    Get-PassingTests "$workspace/build/test-results/testDebugUnitTest" | Out-Null
    Write-Host "Phase 4 checks passed. Evidence in $reports"
} finally {
    Pop-Location
    if (Test-Path -LiteralPath $workspace) { Remove-Item -LiteralPath $workspace -Recurse -Force }
}
