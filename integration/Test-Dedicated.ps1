# Run with PowerShell 7, a Java 21 toolchain, Node 22+, and the built project on Windows.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Libraries,
    [Parameter(Mandatory)][string]$GalPackage,
    [string]$WebDisplaysJar,
    [switch]$Offline
)
$ErrorActionPreference = 'Stop'
$round = Get-Date -Format 'yyyyMMddHHmmssfff'
$base = Join-Path $PSScriptRoot "run\dedicated\$round"
$signals = Join-Path $base 'signals'
$runner = Join-Path $PSScriptRoot 'Run-Dedicated.ps1'
$opts = @{
    Round=$round
    Libraries=(Resolve-Path -LiteralPath $Libraries).Path
    GalPackage=(Resolve-Path -LiteralPath $GalPackage).Path
    Offline=$Offline.IsPresent
}
if ($WebDisplaysJar) { $opts.WebDisplaysJar=(Resolve-Path -LiteralPath $WebDisplaysJar).Path }
if (Test-Path -LiteralPath $base) { throw 'Test directory already exists' }
if (!(Get-Command node -ErrorAction SilentlyContinue)) { throw 'Node.js required for the archive check' }
Write-Output "Test results in $base"
foreach ($phase in 1,2,3,4) {
    $opts.Phase = $phase
    $server = Start-Job -ArgumentList @($runner,$opts) -ScriptBlock {
        param($runner,$opts)
        & $runner @opts -Role server
    }
    $peers = @()
    try {
        $deadline = (Get-Date).AddMinutes(8)
        while (!(Test-Path -LiteralPath "$signals\boot-$phase")) {
            if ((Get-Date) -gt $deadline -or $server.State -ne 'Running') {
                Receive-Job -Job $server
                throw "Server did not start. Check $base\server\phase-$phase.log"
            }
            Start-Sleep -Seconds 1
        }
        $peers = foreach ($role in @('guest','host')) {
            Start-Job -ArgumentList @($runner,$opts,$role) -ScriptBlock {
                param($runner,$opts,$role)
                & $runner @opts -Role $role
            }
        }
        while ($peers.State -contains 'Running') {
            if ($peers.State -contains 'Failed' -or ($server.State -ne 'Running' -and !($phase -eq 3 -and (Test-Path "$signals\online-at-stop")))) {
                [IO.File]::WriteAllText("$signals\abort-$phase",'abort')
                break
            }
            Start-Sleep -Seconds 2
        }
        $peers | Wait-Job -Timeout 60 | Out-Null
        $peers | Receive-Job
        if (@($peers | Where-Object State -ne 'Completed').Count) { throw 'Client failed' }
    } finally {
        if (Test-Path -LiteralPath $signals) {
            [IO.File]::WriteAllText("$signals\stop-$phase",'stop')
        }
        $server | Wait-Job -Timeout 120 | Out-Null
        @($server)+$peers | Where-Object State -ne 'Running' | Remove-Job
    }
    if ($server.State -ne 'Completed') { throw "Check $base\server\phase-$phase.log" }
    & node "$PSScriptRoot\dedicated\check.cjs" $base $phase
    if ($LASTEXITCODE -ne 0) { throw 'Independent verification failed' }
}
Write-Output "All four phases passed. Read the verified-*.json files in $base."
