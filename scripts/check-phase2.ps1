[CmdletBinding(DefaultParameterSetName = 'Development')]
param(
    [Parameter(ParameterSetName = 'Development')]
    [switch]$IncludePrivate,
    [Parameter(ParameterSetName = 'Development')]
    [switch]$ReusePhase1,
    [Parameter(Mandatory, ParameterSetName = 'Staged')]
    [ValidatePattern('^\d+\.\d+\.\d+(?:-[A-Za-z0-9]+(?:[.-][A-Za-z0-9]+)*)?$')]
    [string]$StagedVersion,
    [Parameter(Mandatory, ParameterSetName = 'Published')]
    [ValidatePattern('^\d+\.\d+\.\d+(?:-[A-Za-z0-9]+(?:[.-][A-Za-z0-9]+)*)?$')]
    [string]$PublishedVersion
)

$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$version = if ($PublishedVersion) { $PublishedVersion } elseif ($StagedVersion) { $StagedVersion } else { '0.1.0-SNAPSHOT' }
$reports = Join-Path $root $(if ($PublishedVersion) { "build/reports/iconkit/published/$version" }
    elseif ($StagedVersion) { "build/reports/iconkit/release/$version" } else { 'build/reports/iconkit/phase2' })
$repository = if ($PublishedVersion) { 'https://repo.maven.apache.org/maven2/' }
    elseif ($StagedVersion) { "$root/build/releases/$version/maven" } else { "$root/build/maven" }
$catalogRoot = if ($StagedVersion) { "$root/build/releases/$version/pages" }
    elseif (!$PublishedVersion) { "$root/build/generated/iconkit" }
if ($StagedVersion -and !(Test-Path -LiteralPath "$root/build/releases/$version/SHA256SUMS" -PathType Leaf)) {
    throw 'StagedVersion requires a verified public staging directory'
}
if ($PublishedVersion -like '*-SNAPSHOT') { throw 'PublishedVersion requires an immutable version' }
$workspace = Join-Path ([IO.Path]::GetTempPath()) ('IconKit picker consumer ' + [guid]::NewGuid())
$wrapper = Join-Path $root $(if ($IsWindows) { 'gradlew.bat' } else { 'gradlew' })
$web = Join-Path $root 'preview/web-host'
. (Join-Path $PSScriptRoot 'phase0-evidence.ps1')
New-Item -ItemType Directory -Force -Path $reports, "$workspace/app", "$workspace/gradle" | Out-Null

function Invoke-Gradle([string[]]$Arguments, [string]$Name) {
    $log = Join-Path $reports "$Name.log"
    & $wrapper --console=plain @Arguments *> $log
    if ($LASTEXITCODE) {
        Get-Content -LiteralPath $log -Tail 60 | Out-Host
        throw "Gradle check failed. See $log"
    }
}

function Test-Archive([string]$Path, [bool]$Sample) {
    Assert-EvidenceFile $Path
    $entries = & jar tf $Path
    if ($LASTEXITCODE) { throw "Cannot open $Path" }
    $picker = $entries -match '(?:^|/)(?:iconkit-index\.json|pixels/|picker/|catalog/|thumbs/)'
    if ($Sample -and -not $picker -or -not $Sample -and $picker) {
        throw "Unexpected developer assets in $Path"
    }
}

Push-Location $root
try {
    if ($PSCmdlet.ParameterSetName -eq 'Development') {
    if (!$ReusePhase1) {
        $phase1Arguments = @()
        if ($IncludePrivate) { $phase1Arguments += '-IncludePrivate' }
        & pwsh -NoProfile -File "$PSScriptRoot/check-phase1.ps1" @phase1Arguments
        if ($LASTEXITCODE) { throw 'Phase 1 prerequisite checks failed' }
    }
    Invoke-Gradle @(':sample:assembleDebug', ':sample:testDebugUnitTest', 'exportIconCatalog', ':iconkit-picker:test', ':iconkit-picker:publishAllPublicationsToIconkitRepository') 'publish'
    if ($IncludePrivate) {
        Invoke-Gradle @('-PiconkitPrivate=true', ':sample:assembleDebug', 'exportPrivateIconCatalog') 'internal'
    }
    Test-Archive "$root/sample/build/outputs/apk/debug/sample-debug.apk" $true
    foreach ($pack in 'tabler-outline', 'tabler-filled') {
        Test-Archive "$root/modules/kit-$pack/build/outputs/aar/kit-$pack-release.aar" $false
    }

    $generated = "$root/build/generated/iconkit"
    $manifest = Get-Content "$generated/manifest.json" -Raw | ConvertFrom-Json
    $index = Get-Content "$root/sample/build/generated/iconkit/assets/iconkit-index.json" -Raw | ConvertFrom-Json
    foreach ($pack in 'tabler-outline', 'tabler-filled') {
        $catalogDirectory = "$generated/catalog/v1/io.github.jinghu-moon/iconkit-$pack/0.1.0-SNAPSHOT"
        $catalog = Get-Content "$catalogDirectory/index.json" -Raw | ConvertFrom-Json
        $packManifest = $manifest.icons | Where-Object pack -eq $pack
        $packIndex = $index | Where-Object pack -eq $pack
        if (Compare-Object @($packManifest.iconId) @($catalog.icons.iconId) -CaseSensitive) {
            throw "Catalog and generated manifest differ for $pack"
        }
        if (Compare-Object @($packManifest.iconId) @($packIndex.iconId) -CaseSensitive) {
            throw "Sample index differs for $pack"
        }
        foreach ($icon in $catalog.icons) {
            if (-not [IO.File]::Exists((Join-Path $catalogDirectory $icon.thumbnail))) { throw "Missing thumbnail $($icon.iconId)" }
        }
    }
    if (Test-Path "$generated/catalog/v1/io.github.jinghu-moon/iconkit-custom") {
        throw 'Private catalog appears in the public output'
    }
    if ($IncludePrivate) {
        if (@($index | Where-Object pack -eq 'custom').Count -eq 0) { throw 'Missing internal Custom index' }
        Assert-EvidenceFile "$generated/internal/catalog/v1/io.github.jinghu-moon/iconkit-custom/0.1.0-SNAPSHOT/index.json"
    }
    }

    $fixture = Join-Path $root 'regression/consumer'
    Copy-Item "$fixture/src" "$workspace/app" -Recurse
    $versions = Get-Content "$root/gradle/libs.versions.toml" -Raw
    $versions -replace '(?m)^iconkit = "[^"]+"$', "iconkit = `"$version`"" |
        Set-Content "$workspace/gradle/libs.versions.toml"
    Copy-Item "$root/gradle.properties" $workspace
    $settings = Get-Content "$fixture/settings.gradle.kts" -Raw
    if (!$PublishedVersion) {
        $settings = $settings -replace 'pluginManagement \{\s+repositories \{', @'
pluginManagement {
    repositories {
        maven { url = uri(providers.gradleProperty("iconkitRepository").get()) }
'@
    }
    $settings + [char]10 + 'include(":app")' | Set-Content "$workspace/settings.gradle.kts"
    $flavor = @'
    flavorDimensions += "channel"
    productFlavors { create("demo") { dimension = "channel" } }
    compileOptions {
'@
    $existing = '    packs.forEach { implementation("io.github.jinghu-moon:iconkit-$it:${libs.versions.iconkit.get()}") }'
    $conflict = $existing + [char]10 + '    implementation("io.github.jinghu-moon:iconkit-tabler-outline:0.0.1")'
    $appBuild = (Get-Content "$fixture/build.gradle.kts" -Raw).Replace(
        '    alias(libs.plugins.paparazzi)', ''
    ).Replace('    compileOptions {', $flavor).Replace($existing, $conflict)
    Set-Content "$workspace/app/build.gradle.kts" $appBuild
    $source = "$workspace/app/src/main/kotlin/com/iconkit/consumer"
    Copy-Item "$fixture/packs/tabler-both.kt" "$source/SelectedIcon.kt"
    $properties = @('-p', $workspace, "-PiconkitRepository=$repository", '-PiconkitPack=tabler-both')
    $release = @(':app:assembleDemoRelease', ':app:bundleDemoRelease', ':app:dependencies', '--configuration', 'demoReleaseRuntimeClasspath')
    Invoke-Gradle ($properties + $release) 'without-picker'
    $apk = "$workspace/app/build/outputs/apk/demo/release/app-demo-release-unsigned.apk"
    $aab = "$workspace/app/build/outputs/bundle/demoRelease/app-demo-release.aab"
    $original = (Get-FileHash -LiteralPath $apk).Hash
    $plugin = '    id("io.github.jinghu-moon.iconkit-picker") version "{0}"' -f $version
    Set-Content "$workspace/app/build.gradle.kts" $appBuild.Replace('plugins {', ('plugins {' + [char]10 + $plugin))
    Invoke-Gradle ($properties + $release) 'with-picker'
    if ((Get-FileHash -LiteralPath $apk).Hash -ne $original) { throw 'Picker changed the release APK' }
    foreach ($path in @($apk, $aab)) { Test-Archive $path $false }
    if (Select-String -LiteralPath "$reports/with-picker.log" -Pattern '\+--- .*iconkit-picker|\\--- .*iconkit-picker' -Quiet) {
        throw 'Picker leaked into the app runtime configuration'
    }
    $launcher = Join-Path $workspace 'launch.ps1'
    @'
param($Wrapper, $Workspace, $Repository, $Catalog)
$properties = @("-PiconkitRepository=$Repository", '-PiconkitPack=tabler-both', '-PiconkitPickerConfiguration=demoReleaseRuntimeClasspath', '-PiconkitPickerNoOpen=true')
if ($Catalog) { $properties += "-PiconkitPickerCatalogDir=$Catalog" }
& $Wrapper -p $Workspace --no-daemon --console=plain @properties :app:iconkitPicker
exit $LASTEXITCODE
'@ | Set-Content $launcher
    $serverLog = Join-Path $reports 'picker.log'
    $serverError = Join-Path $reports 'picker-error.log'
    $launchArgs = '-NoProfile -File "{0}" "{1}" "{2}" "{3}" "{4}"' -f $launcher, $wrapper, $workspace, $repository, $catalogRoot
    $launch = @{
        ArgumentList = $launchArgs
        RedirectStandardOutput = $serverLog
        RedirectStandardError = $serverError
        PassThru = $true
    }
    if ($IsWindows) { $launch.WindowStyle = 'Hidden' }
    $server = Start-Process pwsh @launch
    try {
        $deadline = (Get-Date).AddMinutes(2)
        $url = $null
        while (-not $url -and -not $server.HasExited -and (Get-Date) -lt $deadline) {
            $match = Select-String -LiteralPath $serverLog -Pattern 'IconKit Picker: (http://127\.0\.0\.1:\d+/)' | Select-Object -Last 1
            if ($match) { $url = $match.Matches[0].Groups[1].Value } else { Start-Sleep -Milliseconds 500 }
        }
        if (-not $url) { throw "Picker did not start. See $serverLog and $serverError" }
        $env:ICONKIT_PICKER_URL = $url
        $env:ICONKIT_PICKER_VERSION = $version
        $env:ICONKIT_PICKER_SNIPPET = "$source/CopiedIcon.kt"
        $env:ICONKIT_PICKER_PUBLISHED = if ($PublishedVersion) { 'true' } else { 'false' }
        Push-Location $web
        try {
            npm run test:unit
            if ($LASTEXITCODE) { throw 'Picker unit tests failed' }
            npm run test:e2e
            if ($LASTEXITCODE) { throw 'Picker browser tests failed' }
        } finally { Pop-Location }
    } finally {
        Remove-Item Env:ICONKIT_PICKER_URL, Env:ICONKIT_PICKER_VERSION, Env:ICONKIT_PICKER_SNIPPET, Env:ICONKIT_PICKER_PUBLISHED -ErrorAction SilentlyContinue
        if (-not $server.HasExited) {
            if ($IsWindows) { taskkill /PID $server.Id /T /F | Out-Null }
            else { Stop-Process -Id $server.Id }
        }
    }
    Assert-EvidenceFile "$source/CopiedIcon.kt"
    Invoke-Gradle ($properties + ':app:compileDemoReleaseKotlin') 'copied-kotlin'
    Copy-Item "$source/CopiedIcon.kt" $reports
    Write-Host "Phase 2 checks passed. Evidence: $reports"
} finally {
    Pop-Location
    for ($attempt = 0; $attempt -lt 10; $attempt++) {
        try {
            if (Test-Path -LiteralPath $workspace) { Remove-Item -LiteralPath $workspace -Recurse -Force }
            break
        } catch {
            if ($attempt -eq 9) { Write-Warning "Temporary fixture remains at $workspace" }
            else { Start-Sleep -Milliseconds 500 }
        }
    }
}
