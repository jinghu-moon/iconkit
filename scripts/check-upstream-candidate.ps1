[CmdletBinding()]
param(
    [Parameter(Mandatory)]
    [ValidateSet('tabler', 'lucide', 'phosphor', 'lobe-icons', 'devicon', 'thesvg', 'flag-icons')]
    [string]$Lib,
    [string]$Ref,
    [ValidatePattern('^[a-zA-Z0-9_-]+$')]
    [string]$Run = ([guid]::NewGuid().ToString('N'))
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$candidate = Join-Path $root "build/upstream-candidates/$Run"
if (Test-Path -LiteralPath $candidate) {
    throw "Candidate already exists at $candidate. Use a new Run to start over."
}

git -C $root worktree add --detach $candidate HEAD
Write-Host "Candidate checkout at $candidate"
$reports = Join-Path $candidate 'build/reports/iconkit/candidate'
New-Item -ItemType Directory -Path $reports -Force | Out-Null
$sync = Join-Path $candidate 'scripts/sync-upstream.ps1'
$generator = Join-Path $candidate $(if ($IsWindows) { 'tools/icon-gen/target/debug/icon-gen.exe' } else { 'tools/icon-gen/target/debug/icon-gen' })
$manifest = Join-Path $candidate 'build/generated/iconkit/manifest.json'

Push-Location $candidate
try {
    & $sync -Sparse
    cargo build --locked --manifest-path tools/icon-gen/Cargo.toml
    & $generator generate
    Copy-Item -LiteralPath $manifest -Destination "$reports/baseline.json"

    if ($Ref) { & $sync -Lib $Lib -Ref $Ref -Sparse }
    else { & $sync -Lib $Lib -Update -Sparse }
    & $generator generate
    Copy-Item -LiteralPath $manifest -Destination "$reports/candidate.json"
    & $generator compare "$reports/baseline.json" "$reports/candidate.json" > "$reports/changes.json"
    git diff -- icons.lock > "$reports/icons.lock.patch"

    $changes = Get-Content -LiteralPath "$reports/changes.json" -Raw | ConvertFrom-Json
    $changedIds = @(@($changes.added) + @($changes.modified) | Sort-Object -Unique)
    if ($changedIds.Count) {
        $selection = Join-Path $reports 'pixel-selection.json'
        ConvertTo-Json -InputObject $changedIds | Set-Content -LiteralPath $selection
        $pixels = Join-Path $candidate 'scripts/check-pixels.ps1'
        & $pixels -Run $Run -IconList $selection -CollectOnly
        $qualityPath = "regression/pixel-diff/build/reports/iconkit/full/public/$Run/shards-1/manifest.json"
        $quality = Get-Content -LiteralPath $qualityPath -Raw | ConvertFrom-Json
        $failed = @($quality.icons | Where-Object {
            $_.iconId -cin $changedIds -and $_.quality.status -cnotin @('pass', 'warn')
        })
        if ($failed.Count) { throw "$($failed.Count) candidate icon checks failed. See $qualityPath" }
    }
    Write-Host "Candidate results at $reports"
} finally {
    Pop-Location
}
