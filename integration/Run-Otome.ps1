# Each invocation launches one JVM. Keep Round the same for all three roles, including the restart.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateSet('server','host','guest')][string]$Role,
    [Parameter(Mandatory)][ValidatePattern('^[a-zA-Z0-9_-]+$')][string]$Round,
    [ValidateSet(1,2,3,4)][int]$Phase=1,
    [string]$Libraries,
    [string]$GalPackage,
    [string]$WebDisplaysJar,
    [switch]$Offline
)
$ErrorActionPreference='Stop'
$project=Split-Path -Parent $PSScriptRoot
if(!$WebDisplaysJar){ $WebDisplaysJar=Join-Path $project 'build\libs\WebDisplay-KRKR-2.6.2.jar' }
$base=Join-Path $PSScriptRoot "run\dedicated\$Round"
$signals=Join-Path $base 'signals'
$test=Join-Path $base $Role
$run=Join-Path $test 'run'
$mods=Join-Path $run 'mods'
$library=Join-Path $run 'config\webdisplay-krkr'
$java=Join-Path $test 'src\main\java\krkrcraft\test'
$meta=Join-Path $test 'src\main\resources\META-INF'
$server=$Role -eq 'server'
if($Phase -gt 1 -and !(Test-Path -LiteralPath "$signals\halt-$($Phase-1)")){throw 'Previous phase has not stopped yet'}
foreach($d in @($signals,$mods,$library,$java,$meta)){[IO.Directory]::CreateDirectory($d)|Out-Null}
if ($server -and $Phase -eq 1 -and !(Test-Path -LiteralPath "$signals\port")) {
    $listener=[Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0)
    $listener.Start()
    try{ $port=$listener.LocalEndpoint.Port }finally{ $listener.Stop() }
    [IO.File]::WriteAllText("$signals\port","$port")
    [IO.File]::WriteAllText("$run\server.properties",@"
server-ip=127.0.0.1
server-port=$port
online-mode=false
enforce-secure-profile=false
enable-query=false
enable-rcon=false
level-name=dedicated-test
level-type=minecraft\:flat
generate-structures=false
gamemode=creative
difficulty=peaceful
spawn-protection=0
view-distance=4
simulation-distance=4
max-players=2
spawn-monsters=false
"@)
}
if(!$server -and !(Test-Path -LiteralPath "$signals\boot-$Phase")) { throw 'Start server first' }
if($Role -eq 'host' -and $Phase -eq 1){
    $folder=Join-Path $library '少女领域'
    [IO.Directory]::CreateDirectory($folder)|Out-Null
    foreach($file in 'data.xp3','patch.tjs'){
        if(!(Test-Path -LiteralPath "$folder\$file")){
            New-Item -ItemType HardLink -Path "$folder\$file" -Target (Resolve-Path -LiteralPath "$GalPackage\$file").Path|Out-Null
        }
    }
}
if($Phase -eq 1 -and $Role -ne 'host' -and (Get-ChildItem -LiteralPath $library -Force)){ throw "Expected an empty library in $library" }
Get-ChildItem -LiteralPath $library -Force | Select-Object Name,Length | Out-String | Set-Content -LiteralPath "$test\before-$Phase.txt"
$extra = Get-ChildItem -LiteralPath $mods -File -Filter '*.jar' | Where-Object { $_.Name -ne (Split-Path -Leaf $WebDisplaysJar) }
if ($extra) { throw "Test requires a clean round with only WebDisplay-KRKR in $mods" }
Copy-Item -LiteralPath $WebDisplaysJar -Destination $mods -Force
Copy-Item -LiteralPath "$PSScriptRoot\src\main\resources\META-INF\neoforge.mods.toml" -Destination $meta
Copy-Item -LiteralPath "$PSScriptRoot\settings.gradle","$PSScriptRoot\build.gradle" -Destination $test
if ($server) {
    Copy-Item -LiteralPath "$PSScriptRoot\otome\ServerFixture.java" -Destination $java
    $task='runServer'
}else{
    Copy-Item -LiteralPath "$PSScriptRoot\otome\Peer.java" -Destination $java
    $task='runClient'
}
if(!(Test-Path -LiteralPath "$run\config\webdisplays_common.toml")){
    [IO.File]::WriteAllLines("$run\config\webdisplays_common.toml",@('[mini_server]','miniserv_port = 0'))
}
$opts=@('-p',$test,'--console','plain',"-Ppeer=$Role","-Pround=$Phase","-Psignals=$signals")
if(!$server){ $opts+="-PtestLibraries=$Libraries" }
if($Offline){ $opts+='--offline' }
$log=Join-Path $test "phase-$Phase.log"
Write-Output "$Role phase $Phase log $log"
& "$project\gradlew.bat" @opts $task *> $log
$code=$LASTEXITCODE
Get-Content -LiteralPath $log | Select-String 'WD_TEST|BUILD ' | Select-Object -Last 15
if($code -ne 0 -or ($server -and !(Test-Path -LiteralPath "$signals/boot-$Phase"))){ throw "See $log" }
