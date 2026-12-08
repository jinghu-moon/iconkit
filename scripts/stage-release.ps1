[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [ValidatePattern('^\d+\.\d+\.\d+(?:-[A-Za-z0-9]+(?:[.-][A-Za-z0-9]+)*)?$')]
    [string]$Version,
    [switch]$Sign
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
if ($Version -like '*-SNAPSHOT') { throw 'Release staging requires an immutable version' }
if ($Sign -and [string]::IsNullOrWhiteSpace($env:ICONKIT_SIGNING_KEY)) {
    throw 'Set ICONKIT_SIGNING_KEY to an ASCII-armored OpenPGP private key'
}
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$output = Join-Path $root "build/releases/$Version"
if (Test-Path -LiteralPath $output) { throw "Release $Version is already staged at $output" }
$pending = Join-Path $root "build/releases/.pending-$Version-$([guid]::NewGuid().ToString('N'))"
$wrapper = Join-Path $root $(if ($IsWindows) { 'gradlew.bat' } else { 'gradlew' })
$group = 'io.github.jinghu-moon'
$markerGroup = "$group.iconkit-picker"
$marker = "$markerGroup.gradle.plugin"

function Assert-ArchiveLicense([string]$Path, [string]$License, [switch]$Android) {
    $zip = [IO.Compression.ZipFile]::OpenRead($Path)
    try {
        if (!$Android) {
            $entry = $zip.GetEntry($License)
            if (!$entry -or !$entry.Length) { throw "Missing $License in $Path" }
            return
        }
        $entry = $zip.GetEntry('classes.jar')
        if (!$entry) { throw "Missing classes.jar in $Path" }
        $classes = [IO.Compression.ZipArchive]::new($entry.Open())
        try {
            $entry = $classes.GetEntry($License)
            if (!$entry -or !$entry.Length) { throw "Missing $License in $Path" }
        } finally { $classes.Dispose() }
    } finally { $zip.Dispose() }
}

Push-Location $root
try {
    New-Item -ItemType Directory -Path $pending -Force | Out-Null
    $gradleArgs = @('--console=plain', '--max-workers=1', '-Pkotlin.daemon.jvmargs=-Xmx7g',
        "-PiconkitReleaseVersion=$Version", "-PiconkitReleaseDirectory=$pending")
    if ($Sign) { $gradleArgs += '-PiconkitReleaseSigning=true' }
    & $wrapper @gradleArgs stagePublicRelease *> "$pending/build.log"
    $manifest = Get-Content 'build/generated/iconkit/manifest.json' -Raw | ConvertFrom-Json
    $packGroups = @($manifest.icons | Group-Object pack)
    if (!$packGroups.Count) { throw 'Public manifest has no packs' }
    $artifacts = @($packGroups | ForEach-Object { "iconkit-$($_.Name)" })
    $artifacts += 'iconkit-core', 'iconkit-animated', 'iconkit-picker', $marker
    $poms = @(Get-ChildItem -LiteralPath "$pending/maven" -Recurse -File -Filter '*.pom')
    if (Compare-Object $artifacts @($poms | ForEach-Object { ([xml](Get-Content $_.FullName -Raw)).project.artifactId })) {
        throw 'Staged Maven artifacts differ from the public publication list'
    }
    foreach ($pomFile in $poms) {
        $pom = ([xml](Get-Content $pomFile.FullName -Raw)).project
        $artifact = [string]$pom.artifactId
        $expectedGroup = if ($artifact -ceq $marker) { $markerGroup } else { $group }
        if ($pom.groupId -cne $expectedGroup -or $pom.version -cne $Version -or
            !$pom.licenses.license -or !$pom.developers.developer -or !$pom.scm.url -or
            !$pom.name -or !$pom.description -or !$pom.url) {
            throw "Invalid Maven metadata for $artifact"
        }
        if (Select-String -LiteralPath $pomFile.FullName -Pattern 'iconkit-custom' -Quiet) {
            throw "Private dependency in $artifact"
        }
        if ($artifact -ceq 'iconkit-animated') {
            $animation = @($pom.dependencies.dependency | Where-Object {
                $_.groupId -ceq 'androidx.compose.animation' -and $_.artifactId -ceq 'animation-core'
            })
            if ($animation.Count -ne 1 -or [string]::IsNullOrWhiteSpace($animation[0].version)) {
                throw 'Animation POM must declare the resolved animation-core version'
            }
        }
        if ($Sign) {
            $releaseFiles = Get-ChildItem -LiteralPath $pomFile.DirectoryName -File |
                Where-Object Extension -cin @('.pom', '.aar', '.jar')
            foreach ($file in $releaseFiles) {
                if (!(Test-Path -LiteralPath "$($file.FullName).asc" -PathType Leaf)) {
                    throw "Missing signature for $($file.Name)"
                }
            }
        }
        if ($artifact -ceq $marker) {
            $dependencies = @($pom.dependencies.dependency)
            if ($dependencies.Count -ne 1 -or $dependencies[0].groupId -cne $group -or
                $dependencies[0].artifactId -cne 'iconkit-picker' -or $dependencies[0].version -cne $Version) {
                throw 'Plugin marker does not resolve the released picker'
            }
            continue
        }
        $prefix = Join-Path $pomFile.DirectoryName "$artifact-$Version"
        $license = "META-INF/licenses/$($artifact.Substring('iconkit-'.Length)).txt"
        foreach ($suffix in '.module', '-sources.jar', '-javadoc.jar') {
            if (!(Test-Path -LiteralPath "$prefix$suffix" -PathType Leaf)) { throw "Missing $prefix$suffix" }
        }
        Assert-ArchiveLicense "$prefix-sources.jar" $license
        if ($artifact -ceq 'iconkit-picker') {
            Assert-ArchiveLicense "$prefix.jar" $license
            foreach ($notice in 'vue', 'tabler-web', 'geist', 'space-grotesk') {
                Assert-ArchiveLicense "$prefix.jar" "META-INF/licenses/$notice.txt"
            }
        } else {
            Assert-ArchiveLicense "$prefix.aar" $license -Android
        }
    }

    foreach ($pack in $packGroups) {
        if ($pack.Name -ceq 'custom' -or @($pack.Group | Where-Object source -cnotlike 'assets/upstream/*').Count) {
            throw 'Private asset in public manifest'
        }
        $artifact = "iconkit-$($pack.Name)"
        $relative = "catalog/v1/$group/$artifact"
        $catalog = Join-Path $root "build/generated/iconkit/$relative/$Version"
        $index = Get-Content -LiteralPath "$catalog/index.json" -Raw | ConvertFrom-Json
        if ($index.schemaVersion -ne 1 -or $index.group -cne $group -or $index.artifact -cne $artifact -or
            $index.version -cne $Version -or (Compare-Object @($pack.Group.iconId) @($index.icons.iconId))) {
            throw "Invalid catalog for $artifact"
        }
        if (!(Test-Path -LiteralPath "$catalog/LICENSE" -PathType Leaf)) { throw "Missing catalog LICENSE for $artifact" }
        foreach ($icon in $index.icons) {
            if ($icon.thumbnail -cnotmatch '^thumbs/[A-Za-z0-9_]+\.png$' -or
                !(Test-Path -LiteralPath "$catalog/$($icon.thumbnail)" -PathType Leaf)) {
                throw "Missing or invalid thumbnail for $($icon.iconId)"
            }
        }
        $pages = Join-Path $pending "pages/$relative"
        New-Item -ItemType Directory -Path $pages -Force | Out-Null
        Copy-Item -LiteralPath $catalog -Destination $pages -Recurse
    }
    if ($Sign) {
        $bundle = "$pending/iconkit-$Version-central.zip"
        $archive = [IO.Compression.ZipFile]::Open($bundle, [IO.Compression.ZipArchiveMode]::Create)
        try {
            foreach ($pom in ($poms | Sort-Object FullName)) {
                foreach ($file in (Get-ChildItem -LiteralPath $pom.DirectoryName -File | Sort-Object Name)) {
                    $entry = [IO.Path]::GetRelativePath("$pending/maven", $file.FullName).Replace('\', '/')
                    [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive, $file.FullName, $entry)
                }
            }
        } finally { $archive.Dispose() }
    }
    $publishedFiles = @(Get-ChildItem -LiteralPath "$pending/maven", "$pending/pages" -Recurse -File)
    if ($Sign) { $publishedFiles += Get-Item -LiteralPath $bundle }
    $checksums = foreach ($file in ($publishedFiles | Sort-Object FullName)) {
        $relative = [IO.Path]::GetRelativePath($pending, $file.FullName).Replace('\', '/')
        "$((Get-FileHash -LiteralPath $file.FullName -Algorithm SHA256).Hash.ToLowerInvariant())  $relative"
    }
    $checksums | Set-Content -LiteralPath "$pending/SHA256SUMS"
    $locks = (Get-Content -LiteralPath 'icons.lock' -Raw | ConvertFrom-Json -AsHashtable).libraries
    $versions = @{}
    foreach ($line in Get-Content -LiteralPath 'gradle/libs.versions.toml') {
        if ($line -match '^(agp|kotlin|compose-bom|compile-sdk|sdk-minor|min-sdk|jvm) = "([^"]+)"$') {
            $versions[$Matches[1]] = $Matches[2]
        }
    }
    $notes = @(
        "# IconKit $Version"
        ''
        "Android AGP $($versions.agp), Kotlin $($versions.kotlin), Compose BOM $($versions['compose-bom'])."
        "Compile SDK $($versions['compile-sdk']).$($versions['sdk-minor']), minimum SDK $($versions['min-sdk']), JVM target $($versions.jvm)."
        ''
        "Public icon packs contain $($manifest.icons.Count) icons."
        'The Gradle picker and its marker resolve the same release version.'
        ''
        '## Upstream revisions'
        ''
    )
    $notes += foreach ($library in $locks.GetEnumerator()) {
        '- {0} {1} ({2})' -f $library.Key, $library.Value.tag, $library.Value.commit
    }
    $notes | Set-Content -LiteralPath "$pending/release-notes.md"
    [IO.Directory]::Move($pending, $output)
    Write-Host "Verified release staging at $output"
} catch {
    Write-Host "Incomplete release evidence at $pending"
    throw
} finally {
    Pop-Location
}
