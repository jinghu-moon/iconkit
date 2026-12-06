function Assert-EvidenceFile([string]$Path) {
    $item = Get-Item -LiteralPath $Path -ErrorAction SilentlyContinue
    if (-not $item -or $item.PSIsContainer -or $item.Length -eq 0) {
        throw "Missing artifact $Path"
    }
}

function Get-PassingTests([string]$Directory) {
    $reports = @(Get-ChildItem -LiteralPath $Directory -File -Filter 'TEST-*.xml' -ErrorAction SilentlyContinue)
    if ($reports.Count -eq 0) { throw "Missing test reports in $Directory" }
    $passing = 0
    foreach ($report in $reports) {
        $suite = ([xml](Get-Content -LiteralPath $report.FullName -Raw)).testsuite
        if ([int]$suite.failures + [int]$suite.errors -gt 0) {
            throw "Test failures in $($report.FullName)"
        }
        $passing += [int]$suite.tests - [int]$suite.skipped
    }
    if ($passing -le 0) { throw "No passing tests in $Directory" }
    $passing
}

function Assert-GradleTask([string]$Log, [string]$Task) {
    $taskLine = '^> Task ' + [regex]::Escape($Task) + '(?: UP-TO-DATE| FROM-CACHE)?$'
    if (-not (Select-String -LiteralPath $Log -Pattern $taskLine -Quiet)) {
        throw "Task missing from build log: $Task"
    }
}

function Get-Screenshots([string]$Directory) {
    $images = @(Get-ChildItem -LiteralPath $Directory -File -Recurse -Filter '*.png' -ErrorAction SilentlyContinue | Where-Object Length -GT 0)
    if ($images.Count -eq 0) { throw "Missing PNG in $Directory" }
    $images
}
