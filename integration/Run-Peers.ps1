# Two isolated mod-dev clients with a loopback-only test world and a silent local player.
[CmdletBinding()]
param(
    [Parameter(Mandatory=$true)][string]$Libraries,
    [string]$SableJar,
    [string]$CreateJar,
    [string]$AeronauticsJar,
    [switch]$Gal,
    [string]$GalPackage,
    [ValidateSet(1,2)][int]$GalChoice=1,
    [switch]$YouTube,
    [switch]$Offline
)
$ErrorActionPreference = 'Stop'
$project = Split-Path -Parent $PSScriptRoot
$wrapper = Join-Path $project 'gradlew.bat'
$mod = Join-Path $project 'build\libs\WebDisplay-KRKR-2.5.2.jar'
$Libraries = (Resolve-Path -LiteralPath $Libraries).Path
if (!(Test-Path -LiteralPath $mod -PathType Leaf)) {throw 'Build the WebDisplays jar first.'}
if ($SableJar) {
    $SableJar = (Resolve-Path -LiteralPath $SableJar).Path
    $CreateJar = (Resolve-Path -LiteralPath $CreateJar).Path
    $AeronauticsJar = (Resolve-Path -LiteralPath $AeronauticsJar).Path
}
$round = (Get-Date -Format 'yyyyMMddHHmmssfff')
$base = Join-Path $PSScriptRoot "run\peers\$round"
$signals = Join-Path $base 'signals'
[IO.Directory]::CreateDirectory($signals) | Out-Null
if ($Gal) { [IO.File]::WriteAllText((Join-Path $signals 'option'), [string]$GalChoice) }
$jobs = foreach ($peer in @('host','guest')) {
    $test = Join-Path $base $peer
    $mods = Join-Path $test 'run\mods'
    [IO.Directory]::CreateDirectory($mods) | Out-Null
    if ($Gal) {
        if (!$GalPackage) { throw 'Provide the local test game with -GalPackage' }
        $folder = Join-Path $test 'run\config\webdisplay-krkr'
        [IO.Directory]::CreateDirectory($folder) | Out-Null
        New-Item -ItemType HardLink -Path (Join-Path $folder 'LocalGame.zip') -Target (Resolve-Path -LiteralPath $GalPackage).Path | Out-Null
    }
    Copy-Item -LiteralPath $mod -Destination $mods
    if ($SableJar) { Copy-Item -LiteralPath $SableJar,$CreateJar,$AeronauticsJar -Destination $mods }
    Copy-Item -LiteralPath "$PSScriptRoot\src" -Destination $test -Recurse
    Copy-Item -LiteralPath "$PSScriptRoot\build.gradle","$PSScriptRoot\settings.gradle" -Destination $test
    Start-Job -ArgumentList @($wrapper,$test,$peer,$round,$signals,$Libraries,$YouTube.IsPresent,$Offline.IsPresent,$SableJar,$Gal.IsPresent) -ScriptBlock {
        param($wrapper,$test,$peer,$round,$signals,$libs,$yt,$offline,$api,$gal)
        $log = Join-Path $test 'integration.log'
        $opts = @('-p',$test,'--console','plain',"-PtestLibraries=$libs","-Ppeer=$peer","-Pround=$round","-Psignals=$signals","-Pyoutube=$yt")
        if ($gal) { $opts += "-Pgal=true" }
        if ($api) { $opts += @("-PsableJar=$api",'-PtestSable=true') }
        if ($offline) { $opts += '--offline' }
        & $wrapper @opts runClient *> $log
        $code = $LASTEXITCODE
        Get-Content -LiteralPath $log | Select-String 'WD_TEST|BUILD ' | ForEach-Object { "[$peer] $($_.Line)" }
        if ($code -ne 0) { throw "See $log" }
    }
}
Write-Output "Test logs in $base"
try {
    $jobs | Wait-Job | Out-Null
    $jobs | Receive-Job
    if (@($jobs | Where-Object { $_.State -ne 'Completed' }).Count -ne 0) {throw 'Peer test failed'}
} finally {
    $jobs | Remove-Job -Force
}
