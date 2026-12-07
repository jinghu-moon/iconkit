[CmdletBinding()]
param(
    # 按名称选择上游图标库。默认同步全部。
    [ValidateSet('tabler', 'lucide', 'phosphor', 'lobe-icons', 'devicon', 'thesvg', 'flag-icons', 'all')]
    [string]$Lib = 'all',

    # 检查上游是否有新的正式版本。
    [switch]$Update,

    # 为单个库指定上游 tag 或完整 commit SHA。
    [string]$Ref = '',

    # 稀疏检出图标目录及 Git 保留的根目录文件。
    [switch]$Sparse,

    # 默认使用项目下的 assets/upstream。相对路径以当前目录为基准。
    [string]$TargetDir = ''
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false

$git = Get-Command git -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $git) {
    throw '未检测到 Git，请先安装并确保 git 在 PATH 中。'
}

function Invoke-Git {
    param([string[]]$Arguments)

    $options = if ($IsWindows) { @('-c', 'core.longpaths=true') } else { @() }
    & $git.Source @options @Arguments
    if ($LASTEXITCODE -ne 0) {
        throw "Git 命令失败（退出码 $LASTEXITCODE）: git $($Arguments -join ' ')"
    }
}

function Assert-UpstreamAssets {
    param([string]$Checkout, [string[]]$Paths)

    foreach ($path in $Paths) {
        if (-not (Test-Path -LiteralPath (Join-Path $Checkout $path) -PathType Container)) {
            throw "检出缺少图标目录 $path，请检查上游路径或使用 -Update -Sparse 重新应用稀疏规则。"
        }
    }
    if (-not (Test-Path -LiteralPath (Join-Path $Checkout 'LICENSE') -PathType Leaf)) {
        throw '检出缺少上游 LICENSE。'
    }
}

$repoRoot = Split-Path -Parent $PSScriptRoot
if ($Ref -and $Lib -eq 'all') {
    throw '-Ref 需要用 -lib 选择单个图标库。'
}
if ([string]::IsNullOrWhiteSpace($TargetDir)) {
    $TargetDir = Join-Path $repoRoot 'assets/upstream'
}
$TargetDir = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($TargetDir)

foreach ($style in @('outline', 'filled', 'overrides')) {
    [void][System.IO.Directory]::CreateDirectory((Join-Path $repoRoot "assets/custom/$style"))
}
[void][System.IO.Directory]::CreateDirectory($TargetDir)

$repos = @(
    @{ Name = 'tabler';     Url = 'https://github.com/tabler/tabler-icons.git';   Paths = @('icons/outline', 'icons/filled') }
    @{ Name = 'lucide';     Url = 'https://github.com/lucide-icons/lucide.git';   Paths = @('icons') }
    @{ Name = 'phosphor';   Url = 'https://github.com/phosphor-icons/core.git';   Paths = @('assets') }
    @{ Name = 'lobe-icons'; Url = 'https://github.com/lobehub/lobe-icons.git';    Paths = @('packages/static-svg/icons'); TagPrefix = '@lobehub/icons-static-svg@' }
    @{ Name = 'devicon';    Url = 'https://github.com/devicons/devicon.git';      Paths = @('icons') }
    @{ Name = 'thesvg';     Url = 'https://github.com/glincker/thesvg.git';       Paths = @('public/icons', 'licenses') }
    @{ Name = 'flag-icons'; Url = 'https://github.com/lipis/flag-icons.git';      Paths = @('flags/4x3', 'flags/1x1') }
)

function Get-UpstreamTag {
    param($Repository)

    if (-not $Repository.TagPrefix) {
        try {
            $slug = $Repository.Url -replace '^https://github\.com/|\.git$', ''
            $release = Invoke-RestMethod "https://api.github.com/repos/$slug/releases/latest" -TimeoutSec 30
            if (-not $release.tag_name -or $release.draft -or $release.prerelease) {
                throw "$slug 未返回正式 Release tag。"
            }
            return $release.tag_name
        } catch {
            if (-not $_.Exception.Response -or [int]$_.Exception.Response.StatusCode -ne 404) {
                throw
            }
        }
    }

    $pattern = '^v?\d+\.\d+\.\d+$'
    if ($Repository.TagPrefix) {
        $pattern = '^' + [regex]::Escape($Repository.TagPrefix) + '\d+\.\d+\.\d+$'
    }
    $refs = Invoke-Git -Arguments @('ls-remote', '--tags', '--refs', '--sort=-version:refname', $Repository.Url)
    foreach ($line in $refs) {
        $tag = ($line -split 'refs/tags/', 2)[1]
        if ($tag -cmatch $pattern) {
            return $tag
        }
    }
    throw '上游没有可用的正式版本 tag。请用 -Ref 指定完整 commit SHA。'
}

function Get-AssetChecksum {
    param([string]$Checkout, [string]$Commit, [string[]]$Paths)

    foreach ($path in $Paths) {
        $type = Invoke-Git -Arguments @('-C', $Checkout, 'cat-file', '-t', ($Commit + ':' + $path))
        if ($type -ne 'tree') {
            throw "上游版本缺少图标或许可目录 $path。"
        }
    }
    [void](Invoke-Git -Arguments @('-C', $Checkout, 'cat-file', '-e', ($Commit + ':LICENSE')))

    # Git 树条目记录路径、文件模式与内容对象 ID，校验和不受工作区换行符影响。
    $notices = @('LICENSE', 'LICENSE.md', 'NOTICE', 'THIRD_PARTY_NOTICES.md', 'LEGAL.md', 'LICENSING.md', 'DISCLAIMER.md', 'TRADEMARK.md')
    $tree = Invoke-Git -Arguments (@('-C', $Checkout, '-c', 'core.quotePath=true', 'ls-tree', '-r', '--full-tree', $Commit, '--') + $Paths + $notices)
    $lf = [string][char]10
    $bytes = [Text.Encoding]::UTF8.GetBytes(($tree -join $lf) + $lf)
    $sha = [Security.Cryptography.SHA256]::Create()
    try {
        return ([BitConverter]::ToString($sha.ComputeHash($bytes)) -replace '-', '').ToLowerInvariant()
    } finally {
        $sha.Dispose()
    }
}

function Write-Lock {
    param([string]$Path, $Lock)

    $json = ($Lock | ConvertTo-Json -Depth 5).Replace([string][char]13, '') + [char]10
    $tempPath = "$Path.$([guid]::NewGuid().ToString('N')).tmp"
    try {
        [IO.File]::WriteAllText($tempPath, $json, [Text.UTF8Encoding]::new($false))
        if ([IO.File]::Exists($Path)) {
            [IO.File]::Replace($tempPath, $Path, "$tempPath.bak")
        } else {
            [IO.File]::Move($tempPath, $Path)
        }
    } finally {
        [IO.File]::Delete($tempPath)
        [IO.File]::Delete("$tempPath.bak")
    }
}

function Sync-Upstream {
    param($Repository, $Lock, [string]$LockPath)

    $name = $Repository.Name
    $dest = Join-Path $TargetDir $name
    $previous = $Lock.libraries[$name]
    $useLock = $previous -and -not $Update -and -not $Ref
    $tag = $null
    if ($useLock) {
        $tag = $previous.tag
        $fetchRef = $previous.commit
    } elseif ($Ref -cmatch '^[a-fA-F0-9]{40}$') {
        $fetchRef = $Ref.ToLowerInvariant()
    } else {
        $tag = if ($Ref) { $Ref } else { Get-UpstreamTag -Repository $Repository }
        $fetchRef = "refs/tags/$tag"
        [void](Invoke-Git -Arguments @('check-ref-format', $fetchRef))
    }

    Write-Host "[$name] $fetchRef" -ForegroundColor Cyan
    $checkout = $dest
    $staging = $null
    $head = $null
    try {
        if (Test-Path -LiteralPath $dest) {
            if (-not (Test-Path -LiteralPath (Join-Path $dest '.git'))) {
                throw "目标路径已存在且不是 Git 检出: $dest"
            }
            $origin = Invoke-Git -Arguments @('-C', $dest, 'config', '--local', '--get', 'remote.origin.url')
            if ($origin -cne $Repository.Url -and $origin -cne ($Repository.Url -replace '\.git$', '')) {
                throw "目标检出的 origin 与配置的上游不一致: $dest"
            }
            if (Invoke-Git -Arguments @('-C', $dest, 'status', '--porcelain')) {
                throw "检出包含本地改动，请先处理: $dest"
            }
            $head = Invoke-Git -Arguments @('-C', $dest, 'rev-parse', 'HEAD')
        } else {
            $stagingName = ".sync-$name-$([guid]::NewGuid().ToString('N'))"
            $staging = Join-Path $TargetDir $stagingName
            $checkout = $staging
            [void](Invoke-Git -Arguments @('init', '--quiet', $checkout))
            [void](Invoke-Git -Arguments @('-C', $checkout, 'remote', 'add', 'origin', $Repository.Url))
        }

        $commit = $head
        if ($head -cne $fetchRef) {
            $fetchArgs = @('-C', $checkout, 'fetch', '--no-tags', '--depth=1')
            if ($Sparse) {
                $fetchArgs += '--filter=blob:none'
            }
            [void](Invoke-Git -Arguments ($fetchArgs + @('origin', $fetchRef)))
            $commit = Invoke-Git -Arguments @('-C', $checkout, 'rev-parse', 'FETCH_HEAD^{commit}')
        }
        if ($previous -and $tag -and $tag -ceq $previous.tag -and $commit -cne $previous.commit) {
            throw "上游 tag $tag 已指向另一提交，原 SHA 为 $($previous.commit)，现为 $commit。"
        }

        $checksum = Get-AssetChecksum -Checkout $checkout -Commit $commit -Paths $Repository.Paths
        if ($useLock -and ($commit -cne $previous.commit -or $checksum -cne $previous.assetSha256)) {
            throw '检出结果与 icons.lock 不一致。'
        }

        if ($Sparse) {
            [void](Invoke-Git -Arguments (@('-C', $checkout, 'sparse-checkout', 'set', '--cone', '--') + $Repository.Paths))
        }
        if ($head -cne $commit) {
            [void](Invoke-Git -Arguments @('-C', $checkout, 'checkout', '--quiet', '--detach', $commit))
        }
        Assert-UpstreamAssets -Checkout $checkout -Paths $Repository.Paths
        if ($staging) {
            [IO.Directory]::Move($staging, $dest)
        }

        if ($previous -and $previous.tag -ceq $tag -and $previous.commit -ceq $commit -and $previous.assetSha256 -ceq $checksum) {
            Write-Host "已同步 $commit" -ForegroundColor DarkGray
            return
        }
        $lock.libraries[$name] = [ordered]@{ tag = $tag; commit = $commit; assetSha256 = $checksum }
        try {
            Write-Lock -Path $LockPath -Lock $Lock
        } catch {
            if ($previous) {
                $lock.libraries[$name] = $previous
            } else {
                $lock.libraries.Remove($name)
            }
            throw
        }

        if ($previous -and $previous.assetSha256 -ceq $checksum) {
            Write-Host "版本已同步，图标和许可文件无变化 ($commit)" -ForegroundColor Green
        } else {
            Write-Host "图标或许可文件已同步 ($commit)" -ForegroundColor Green
        }
    } finally {
        if ($staging -and (Test-Path -LiteralPath $staging)) {
            $stagingPath = (Resolve-Path -LiteralPath $staging).ProviderPath
            $targetPath = (Resolve-Path -LiteralPath $TargetDir).ProviderPath
            if ($stagingPath -eq (Join-Path $targetPath $stagingName)) {
                Remove-Item -LiteralPath $stagingPath -Recurse -Force
            }
        }
    }
}

$selected = $repos | Where-Object { $Lib -eq 'all' -or $_.Name -eq $Lib }
$failed = @()
$lockPath = Join-Path $repoRoot 'icons.lock'
$lock = [ordered]@{ schemaVersion = 1; libraries = [ordered]@{} }

# 串行读写同一项目的锁文件，保留其他库的版本记录。
$mutexName = 'IconKit.Sync.' + ($repoRoot.ToUpperInvariant() -replace '[^A-Z0-9]', '_')
$mutex = [Threading.Mutex]::new($false, $mutexName)
$hasMutex = $false
try {
    try {
        $hasMutex = $mutex.WaitOne()
    } catch [Threading.AbandonedMutexException] {
        $hasMutex = $true
    }

    if (Test-Path -LiteralPath $lockPath) {
        $saved = Get-Content -LiteralPath $lockPath -Encoding utf8 -Raw | ConvertFrom-Json
        if ($saved.schemaVersion -ne 1 -or $saved.libraries -isnot [pscustomobject]) {
            throw 'icons.lock 格式无效。'
        }
        foreach ($item in $saved.libraries.PSObject.Properties) {
            if ($item.Value.commit -cnotmatch '^[a-f0-9]{40}$' -or $item.Value.assetSha256 -cnotmatch '^[a-f0-9]{64}$') {
                throw "icons.lock 中 $($item.Name) 的 commit 或校验和无效。"
            }
            $lock.libraries[$item.Name] = $item.Value
        }
    }

    foreach ($repo in $selected) {
        try {
            Sync-Upstream -Repository $repo -Lock $lock -LockPath $lockPath
        } catch {
            Write-Warning "$($repo.Name) 同步失败: $($_.Exception.Message)"
            $failed += $repo.Name
        }
    }
} finally {
    if ($hasMutex) {
        $mutex.ReleaseMutex()
    }
    $mutex.Dispose()
}

if ($failed.Count -gt 0) {
    Write-Host "同步失败的仓库: $($failed -join ', ')" -ForegroundColor Red
    exit 1
}
Write-Host '同步完成。' -ForegroundColor Cyan
