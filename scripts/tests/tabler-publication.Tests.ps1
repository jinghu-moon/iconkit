$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$published = Join-Path $root 'build/maven/io/github/jinghu-moon'
$license = (Get-Content "$root/assets/upstream/tabler/LICENSE" -Raw).Replace("`r`n", "`n").Trim()

function Assert-License($Archive, [string]$Entry) {
    $entryStream = $Archive.GetEntry($Entry)
    if (-not $entryStream) { throw "Missing $Entry" }
    $reader = [IO.StreamReader]::new($entryStream.Open())
    try {
        if ($reader.ReadToEnd().Replace("`r`n", "`n").Trim() -cne $license) {
            throw "Published $Entry does not match the locked Tabler license"
        }
    } finally { $reader.Dispose() }
}

foreach ($pack in @('tabler-outline', 'tabler-filled')) {
    $version = Get-ChildItem -LiteralPath "$published/iconkit-$pack" -Directory |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    $aar = Get-ChildItem -LiteralPath $version.FullName -Filter '*.aar' |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    $sources = Get-ChildItem -LiteralPath $version.FullName -Filter '*-sources.jar' |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    $pom = Join-Path $version.FullName ($aar.BaseName + '.pom')
    [xml]$metadata = Get-Content -LiteralPath $pom -Raw
    if ($metadata.project.groupId -ne 'io.github.jinghu-moon' -or
        $metadata.project.artifactId -ne "iconkit-$pack" -or
        $metadata.project.licenses.license.name -ne 'MIT' -or
        $metadata.project.dependencies.dependency.artifactId -notcontains 'iconkit-core') {
        throw "Invalid POM for $pack"
    }
    $notice = "META-INF/licenses/$pack.txt"
    $sourceZip = [IO.Compression.ZipFile]::OpenRead($sources.FullName)
    try { Assert-License $sourceZip $notice } finally { $sourceZip.Dispose() }
    $aarZip = [IO.Compression.ZipFile]::OpenRead($aar.FullName)
    try {
        $memory = [IO.MemoryStream]::new()
        try {
            $jar = $aarZip.GetEntry('classes.jar').Open()
            try { $jar.CopyTo($memory) } finally { $jar.Dispose() }
            $memory.Position = 0
            $classes = [IO.Compression.ZipArchive]::new($memory)
            try { Assert-License $classes $notice } finally { $classes.Dispose() }
        } finally { $memory.Dispose() }
    } finally { $aarZip.Dispose() }
}
Write-Host 'Tabler source archives, AAR licenses, and POM metadata passed.'
