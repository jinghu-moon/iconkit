[CmdletBinding()]
param(
    [string[]]$Pack,
    [ValidateRange(1, 64)][int]$Shards = 1,
    [ValidateRange(0, 63)][int[]]$Shard,
    [string]$IconList,
    [ValidatePattern('^[a-zA-Z0-9_-]+$')][string]$Run = ([guid]::NewGuid().ToString('N')),
    [switch]$Private,
    [switch]$CollectOnly,
    [switch]$Diagnostics,
    [switch]$RenderOnly,
    [switch]$MergeOnly
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$wrapper = Join-Path $root $(if ($IsWindows) { 'gradlew.bat' } else { 'gradlew' })
$generator = Join-Path $root $(if ($IsWindows) { 'tools/icon-gen/target/debug/icon-gen.exe' } else { 'tools/icon-gen/target/debug/icon-gen' })
$scope = if ($Private) { 'internal' } else { 'public' }
$manifest = Join-Path $root $(if ($Private) { 'build/generated/iconkit/internal/manifest.json' } else { 'build/generated/iconkit/manifest.json' })
$reports = Join-Path $root "regression/pixel-diff/build/reports/iconkit/full/$scope/$Run/shards-$Shards"
$shardReports = Join-Path $reports 'results'
$contractFile = Join-Path $root 'regression/pixel-diff/build/generated/iconkit/pixel-contract.txt'
if ($RenderOnly -and $MergeOnly) { throw 'RenderOnly and MergeOnly are mutually exclusive' }
if ($IconList) {
    if (!$CollectOnly -or $MergeOnly) { throw 'IconList requires CollectOnly and a render' }
    $IconList = (Resolve-Path -LiteralPath $IconList).Path
    $baseSelection = "-PiconkitPixelSelection=$IconList"
}
if (!$Shard.Count) { $Shard = @(0..($Shards - 1)) }
if ($Shard.Where({ $_ -ge $Shards }).Count) { throw 'A shard index exceeds the shard count' }
New-Item -ItemType Directory -Force -Path $shardReports | Out-Null
$base = '--console=plain', '--max-workers=1', '-Pkotlin.daemon.jvmargs=-Xmx7g'
if ($Private) { $base += '-PiconkitPrivate=true' }
if ($Diagnostics) { $base += '-PiconkitPixelDiagnostics=true' }
if ($IconList) { $base += $baseSelection }

Push-Location $root
try {
    $task = if ($Private) { 'generateCustomIcons' } else { 'generateIcons' }
    & $wrapper @base $task ':pixel-diff:writePixelContract' *> "$reports/generate.log"
    if ($LASTEXITCODE) { throw "Generation failed. See $reports/generate.log" }
    $expected = (Get-Content -LiteralPath $manifest -Raw | ConvertFrom-Json).icons
    $known = @($expected.pack | Sort-Object -Unique)
    if ($IconList) {
        $selectedIds = @(Get-Content -LiteralPath $IconList -Raw | ConvertFrom-Json)
        $expectedIds = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
        foreach ($entry in $expected) { [void]$expectedIds.Add($entry.iconId) }
        if (!$selectedIds.Count -or @($selectedIds | Where-Object { !$expectedIds.Contains($_) }).Count) {
            throw 'IconList must contain known icon IDs'
        }
        if (!$Pack.Count) { $Pack = @($selectedIds | ForEach-Object { ($_ -split '/', 2)[0] } | Sort-Object -Unique) }
    }
    if (!$Pack.Count) { $Pack = $known }
    foreach ($id in $Pack) {
        if ($id -cnotin $known) { throw "Unknown pack $id for $scope" }
    }
    $failed = @()
    if (!$MergeOnly) {
        foreach ($id in ($Pack | Sort-Object -Unique)) {
            foreach ($index in ($Shard | Sort-Object -Unique)) {
                $key = "$id-$index-of-$Shards"
                $log = Join-Path $reports "$key.log"
                Write-Host "Rendering $key in $Run"
                & $wrapper @base "-PiconkitPixelRun=$Run" "-PiconkitPixelPack=$id" "-PiconkitPixelShard=$index" "-PiconkitPixelShards=$Shards" ':pixel-diff:testDebugUnitTest' *> $log
                if ($LASTEXITCODE) { $failed += $key }
            }
        }
    }
    $mergeExitCode = 0
    if (!$RenderOnly) {
        $contract = (Get-Content -LiteralPath $contractFile -Raw).Trim()
        $arguments = @('merge-quality', $manifest, $shardReports, "$reports/manifest.json", '--contract', $contract)
        if ($Private) { $arguments += '--internal' }
        if (!$CollectOnly) { $arguments += '--strict' }
        & $generator @arguments
        $mergeExitCode = $LASTEXITCODE
    }
    if ($mergeExitCode -or $failed.Count) {
        throw "Pixel verification failed. Reports in $reports. Failed Gradle shards $($failed -join ', ')"
    }
    Write-Host "Pixel reports in $reports"
} finally {
    Pop-Location
}
