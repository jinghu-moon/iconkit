$ErrorActionPreference = 'Stop'
$root = Join-Path ([IO.Path]::GetTempPath()) ('IconKit sync fixture ' + [guid]::NewGuid())
$upstream = Join-Path $root 'upstream'
$candidate = Join-Path $root 'candidate'
$lock = Join-Path $candidate 'icons.lock'
$script = Join-Path $candidate 'scripts/sync-upstream.ps1'
$target = Join-Path $candidate 'assets/upstream/tabler'
$variables = @('GIT_CONFIG_COUNT', 'GIT_CONFIG_KEY_0', 'GIT_CONFIG_VALUE_0', 'GIT_CONFIG_KEY_1', 'GIT_CONFIG_VALUE_1')
$saved = @{}
foreach ($name in $variables) { $saved[$name] = [Environment]::GetEnvironmentVariable($name) }

function Invoke-FixtureGit([string[]]$Arguments) {
    & git @Arguments
    if ($LASTEXITCODE) { throw "Fixture git failed: $($Arguments -join ' ')" }
}

function Run-Sync([string[]]$Arguments, [string]$Failure) {
    $messages = & pwsh -NoProfile -File (Join-Path $candidate 'run-sync.ps1') @Arguments 2>&1 | Out-String
    if ($Failure) {
        if ($LASTEXITCODE -eq 0 -or $messages -notlike "*$Failure*") {
            throw "Expected sync failure containing '$Failure'. $messages"
        }
    } elseif ($LASTEXITCODE) {
        throw "Expected sync to pass. $messages"
    }
}

function Require-Equal($Expected, $Actual) {
    if ($Expected -cne $Actual) { throw "Expected $Expected; got $Actual" }
}

try {
    New-Item -ItemType Directory -Force -Path (Join-Path $upstream 'icons/outline'), (Join-Path $upstream 'icons/filled'), (Join-Path $candidate 'scripts') | Out-Null
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot '../sync-upstream.ps1') -Destination $script
    Set-Content -LiteralPath (Join-Path $candidate 'run-sync.ps1') -Value @'
function Invoke-RestMethod {
    param([string]$Uri, [int]$TimeoutSec)
    if ($Uri -ne 'https://api.github.com/repos/tabler/tabler-icons/releases/latest') {
        throw "Unexpected release URL $Uri"
    }
    @{ tag_name = 'v1.2.0'; draft = $false; prerelease = $false }
}
& (Join-Path $PSScriptRoot 'scripts/sync-upstream.ps1') @args
exit $LASTEXITCODE
'@
    Set-Content -LiteralPath (Join-Path $upstream 'LICENSE') -Value 'Fixture license'
    Set-Content -LiteralPath (Join-Path $upstream 'icons/outline/send.svg') -Value '<svg/>'
    Set-Content -LiteralPath (Join-Path $upstream 'icons/filled/home.svg') -Value '<svg/>'
    Invoke-FixtureGit @('-C', $upstream, 'init', '--quiet')
    Invoke-FixtureGit @('-C', $upstream, 'add', '.')
    Invoke-FixtureGit @('-C', $upstream, '-c', 'user.name=IconKit Tests', '-c', 'user.email=fixture@example.invalid', 'commit', '-qm', 'first version')
    Invoke-FixtureGit @('-C', $upstream, 'tag', 'v1.2.0')
    $first = Invoke-FixtureGit @('-C', $upstream, 'rev-parse', 'HEAD')
    $other = [ordered]@{ tag = 'v9.0.0'; commit = '0' * 40; assetSha256 = '0' * 64 }
    @{ schemaVersion = 1; libraries = @{ lucide = $other } } | ConvertTo-Json -Depth 5 | Set-Content $lock

    $env:GIT_CONFIG_COUNT = '1'
    $env:GIT_CONFIG_KEY_0 = "url.$($upstream.Replace('\', '/')).insteadOf"
    $env:GIT_CONFIG_VALUE_0 = 'https://github.com/tabler/tabler-icons.git'
    Run-Sync @('-lib', 'tabler', '-Sparse', '-Update')
    $baseline = Get-Content $lock -Raw
    $json = $baseline | ConvertFrom-Json
    Require-Equal 'v1.2.0' $json.libraries.tabler.tag
    Require-Equal $first $json.libraries.tabler.commit
    Require-Equal $other.commit $json.libraries.lucide.commit
    if ($json.libraries.tabler.assetSha256 -cnotmatch '^[a-f0-9]{64}$') { throw 'Missing asset SHA-256' }
    Run-Sync @('-lib', 'tabler', '-Sparse')
    Require-Equal $baseline (Get-Content $lock -Raw)

    Run-Sync @('-lib', 'tabler', '-Ref', 'v9.9.9') 'Git 命令失败'
    Require-Equal $baseline (Get-Content $lock -Raw)
    Set-Content -LiteralPath (Join-Path $target 'dirty.txt') -Value 'work in progress'
    Run-Sync @('-lib', 'tabler') '本地改动'
    Require-Equal $baseline (Get-Content $lock -Raw)
    Remove-Item -LiteralPath (Join-Path $target 'dirty.txt')
    $broken = $baseline.Replace($json.libraries.tabler.assetSha256, ('1' * 64))
    Set-Content -LiteralPath $lock -Value $broken -NoNewline
    Run-Sync @('-lib', 'tabler') 'icons.lock 不一致'
    Require-Equal $broken (Get-Content $lock -Raw)
    Set-Content -LiteralPath $lock -Value $baseline -NoNewline

    Add-Content -LiteralPath (Join-Path $upstream 'icons/outline/send.svg') -Value '<!-- update -->'
    Invoke-FixtureGit @('-C', $upstream, '-c', 'user.name=IconKit Tests', '-c', 'user.email=fixture@example.invalid', 'commit', '-qam', 'second version')
    $second = Invoke-FixtureGit @('-C', $upstream, 'rev-parse', 'HEAD')
    Invoke-FixtureGit @('-C', $upstream, 'tag', '-f', 'v1.2.0') | Out-Null
    Run-Sync @('-lib', 'tabler', '-Update') '已指向另一提交'
    Require-Equal $baseline (Get-Content $lock -Raw)
    Run-Sync @('-lib', 'tabler', '-Ref', $second)
    $updated = Get-Content $lock -Raw | ConvertFrom-Json
    Require-Equal $second $updated.libraries.tabler.commit
    if ($updated.libraries.tabler.assetSha256 -eq $json.libraries.tabler.assetSha256) {
        throw 'Asset checksum did not change'
    }
    Require-Equal $other.commit $updated.libraries.lucide.commit

    $staticAssets = Join-Path $upstream 'packages/static-svg/icons'
    New-Item -ItemType Directory -Force -Path $staticAssets | Out-Null
    Set-Content -LiteralPath (Join-Path $staticAssets 'example.svg') -Value '<svg/>'
    Invoke-FixtureGit @('-C', $upstream, 'add', 'packages')
    Invoke-FixtureGit @('-C', $upstream, '-c', 'user.name=IconKit Tests', '-c', 'user.email=fixture@example.invalid', 'commit', '-qm', 'static icon package')
    $staticCommit = Invoke-FixtureGit @('-C', $upstream, 'rev-parse', 'HEAD')
    foreach ($tag in '@lobehub/icons-static-svg@1.2.0', '@lobehub/icons-static-svg@1.10.0', '@lobehub/icons-static-svg@2.0.0-rc.1', '@lobehub/icons-vue@8.0.0', 'v10.0.0') {
        Invoke-FixtureGit @('-C', $upstream, 'tag', $tag)
    }
    $env:GIT_CONFIG_VALUE_0 = 'https://github.com/lobehub/lobe-icons.git'
    Run-Sync @('-lib', 'lobe-icons', '-Sparse', '-Update')
    $lobe = (Get-Content -LiteralPath $lock -Raw | ConvertFrom-Json).libraries.'lobe-icons'
    Require-Equal '@lobehub/icons-static-svg@1.10.0' $lobe.tag
    Require-Equal $staticCommit $lobe.commit
    $env:GIT_CONFIG_COUNT = '2'
    $env:GIT_CONFIG_KEY_1 = $env:GIT_CONFIG_KEY_0
    $env:GIT_CONFIG_VALUE_1 = 'https://github.com/tabler/tabler-icons.git'
    Remove-Item -LiteralPath $lock
    $workers = @()
    try {
        foreach ($lib in 'tabler', 'lobe-icons') {
            $workers += Start-Job -ArgumentList $script, $lib, $staticCommit -ScriptBlock {
                param($SyncScript, $Lib, $Commit)
                $messages = & pwsh -NoProfile -File $SyncScript -lib $Lib -Ref $Commit -Sparse 2>&1 | Out-String
                if ($LASTEXITCODE) { throw "Concurrent sync failed for $Lib" }
                Write-Output $messages
            }
        }
        $workers | Wait-Job -Timeout 60 | Out-Null
        foreach ($worker in $workers) {
            Receive-Job $worker -ErrorAction Stop
            Require-Equal 'Completed' $worker.State
        }
        $concurrent = (Get-Content -LiteralPath $lock -Raw | ConvertFrom-Json).libraries
        Require-Equal $staticCommit $concurrent.tabler.commit
        Require-Equal $staticCommit $concurrent.'lobe-icons'.commit
    } finally {
        $workers | Remove-Job -Force
    }
    Write-Host 'Tabler, Lobe, and concurrent synchronization fixtures passed.'
} finally {
    foreach ($name in $variables) { [Environment]::SetEnvironmentVariable($name, $saved[$name]) }
    Remove-Item -LiteralPath $root -Recurse -Force
}
