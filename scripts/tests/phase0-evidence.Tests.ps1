$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot '../phase0-evidence.ps1')

$scratch = Join-Path ([IO.Path]::GetTempPath()) ('IconKit report fixture ' + [guid]::NewGuid())
New-Item -ItemType Directory -Path $scratch | Out-Null

function Expect-Failure([scriptblock]$Action, [string]$Message) {
    try {
        & $Action | Out-Null
    } catch {
        if ($_.Exception.Message -notlike "*$Message*") { throw }
        return
    }
    throw "Expected diagnostic '$Message'."
}

try {
    $xml = Join-Path $scratch 'TEST-iconkit.xml'
    $artifact = Join-Path $scratch 'fixture.aar'
    $log = Join-Path $scratch 'build.log'
    Expect-Failure { Assert-EvidenceFile $artifact } 'Missing artifact'
    Expect-Failure { Get-PassingTests $scratch } 'Missing test reports'
    Set-Content $xml '<testsuite tests="0" failures="0" errors="0" skipped="0"/>'
    Expect-Failure { Get-PassingTests $scratch } 'No passing tests'
    Set-Content $xml '<testsuite tests="1" failures="1" errors="0" skipped="0"/>'
    Expect-Failure { Get-PassingTests $scratch } 'Test failures'
    Set-Content $xml '<testsuite tests="1" failures="0" errors="0" skipped="0"/>'
    if ((Get-PassingTests $scratch) -ne 1) { throw 'Expected one passing test.' }
    Set-Content $log 'BUILD SUCCESSFUL'
    Expect-Failure { Assert-GradleTask $log ':minifyReleaseWithR8' } 'Task missing'
    Set-Content $log '> Task :minifyReleaseWithR8'
    Assert-GradleTask $log ':minifyReleaseWithR8'
    Expect-Failure { Get-Screenshots $scratch } 'Missing PNG'
    Write-Host 'Phase 0 evidence validation passed.'
} finally {
    Remove-Item -LiteralPath $scratch -Recurse -Force
}
