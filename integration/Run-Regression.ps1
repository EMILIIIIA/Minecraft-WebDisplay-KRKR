# Each invocation launches one JVM. Keep Round the same for all three roles, including the restart.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidateSet('server','host','guest','third')][string]$Role,
    [Parameter(Mandatory)][ValidatePattern('^[a-zA-Z0-9_-]+$')][string]$Round,
    [ValidateSet(1,2,3,4)][int]$Phase=1,
    [string]$Libraries,
    [string]$GalPackage,
    [string]$WebDisplaysJar,
    [switch]$Preinstalled,
    [switch]$Trio,
    [switch]$Interactive,
    [string]$EngineFile,
    [string]$SharedArtifacts,
    [switch]$Offline
)
$ErrorActionPreference='Stop'
$project=Split-Path -Parent $PSScriptRoot
if(!$WebDisplaysJar){ $WebDisplaysJar=Join-Path $project 'build\libs\WebDisplay-KRKR-2.6.6.jar' }
function Set-RegressionInputLink([string]$Destination,[string]$SourceFile) {
    $file=Get-Item -LiteralPath $SourceFile -Force
    if($file.PSIsContainer -or ($file.Attributes -band [IO.FileAttributes]::ReparsePoint)) {
        throw "Expected a regular source file at $SourceFile"
    }
    $entry=Get-Item -LiteralPath $Destination -Force -ErrorAction SilentlyContinue
    if(!$entry) {
        New-Item -ItemType SymbolicLink -Path $Destination -Target $file.FullName -ErrorAction Stop | Out-Null
        $entry=Get-Item -LiteralPath $Destination -Force
    }
    if($entry.LinkType -ne 'SymbolicLink' -or $entry.Target -ne $file.FullName -or ![IO.File]::Exists($Destination)) {
        throw "Use a fresh test round. Expected a symbolic link to $($file.FullName) at $Destination"
    }
    $read=[IO.File]::OpenRead($Destination)
    try { if($read.Length -ne $file.Length){throw "Incomplete linked file at $Destination"} }
    finally { $read.Dispose() }
    return $file.FullName
}
$base=Join-Path $PSScriptRoot "run\dedicated\$Round"
$signals=Join-Path $base 'signals'
$test=Join-Path $base $Role
$run=Join-Path $test 'run'
$mods=Join-Path $run 'mods'
$library=Join-Path $run 'config\webdisplay-krkr'
$java=Join-Path $test 'src\main\java\krkrcraft\test'
$meta=Join-Path $test 'src\main\resources\META-INF'
$server=$Role -eq 'server'
$zipInput=$null
$wasmInput=$null
$backgroundPeer=$Trio -and !$server -and !$Interactive
if($Role -eq 'third' -and !$Trio){ throw 'Third client requires -Trio' }
$players=if($Trio){3}else{2}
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
generator-settings={"biome":"minecraft:plains","layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:dirt","height":2},{"block":"minecraft:grass_block","height":1}]}
generate-structures=false
gamemode=creative
difficulty=peaceful
spawn-protection=0
view-distance=4
simulation-distance=4
max-players=$players
spawn-monsters=false
"@)
}
if(!$server -and !(Test-Path -LiteralPath "$signals\boot-$Phase")) { throw 'Start server first' }
# A preinstalled dedicated server also needs the local game to populate its own LIST.
if($Preinstalled -or $Role -eq 'host'){
    if(![IO.File]::Exists($GalPackage)){ throw 'A local game ZIP is required' }
    $zipInput=Set-RegressionInputLink "$library\LocalGame.zip" $GalPackage
    $label=if($Preinstalled){'installed'}else{'transfer'}
    [IO.File]::WriteAllText("$signals/$label-$Role","1")
}
if(!$Preinstalled -and $Phase -eq 1 -and $Role -ne 'host' -and (Get-ChildItem -LiteralPath $library -Force)){ throw "Expected an empty library in $library" }
Get-ChildItem -LiteralPath $library -Force | Select-Object Name,Length | Out-String | Set-Content -LiteralPath "$test\before-$Phase.txt"
$extra = Get-ChildItem -LiteralPath $mods -File -Filter '*.jar' | Where-Object { $_.Name -ne (Split-Path -Leaf $WebDisplaysJar) }
if ($extra) { throw "Test requires a clean round with only WebDisplay-KRKR in $mods" }
$null=Set-RegressionInputLink (Join-Path $mods (Split-Path -Leaf $WebDisplaysJar)) $WebDisplaysJar
Copy-Item -LiteralPath "$PSScriptRoot\src\main\resources\META-INF\neoforge.mods.toml" -Destination $meta
Copy-Item -LiteralPath "$PSScriptRoot\settings.gradle","$PSScriptRoot\build.gradle" -Destination $test
if ($server) {
    Copy-Item -LiteralPath "$PSScriptRoot\regression\ServerFixture.java" -Destination $java
    $task='runServer'
}else{
    Copy-Item -LiteralPath "$PSScriptRoot\regression\Peer.java" -Destination $java
    # Only the client fixture loads these mixins. Never change the user's game options.
    $resources=Split-Path -Parent $meta
    if ($Phase -gt 1 -and $backgroundPeer -ne (Test-Path -LiteralPath "$resources\wdtest.background.json")) {
        throw 'Keep the same window mode in every phase of this test round.'
    }
    if ($backgroundPeer) {
        $mix = Join-Path $java 'background'
        [IO.Directory]::CreateDirectory($mix)|Out-Null
        Copy-Item -LiteralPath "$PSScriptRoot\regression\NoPointerMixin.java","$PSScriptRoot\regression\BackgroundWindowMixin.java" -Destination $mix
        Copy-Item -LiteralPath "$PSScriptRoot\regression\wdtest.background.json" -Destination $resources
        [IO.File]::AppendAllText("$meta\neoforge.mods.toml",([Environment]::NewLine+'[[mixins]]'+[Environment]::NewLine+'config="wdtest.background.json"'+[Environment]::NewLine))
        if ($Phase -eq 1) {
            [IO.File]::WriteAllLines("$run\config\fml.toml",@('earlyWindowControl = false','versionCheck = false'))
        }
    } elseif (Test-Path -LiteralPath "$resources\wdtest.background.json") {
        throw 'Use a new round name to switch from hidden to interactive windows.'
    }
    if ($EngineFile) {
        [IO.Directory]::CreateDirectory("$library\.runtime")|Out-Null
        $wasmInput=Set-RegressionInputLink "$library\.runtime\index.wasm" $EngineFile
    }
    $task='runClient'
}
if(!(Test-Path -LiteralPath "$run\config\webdisplays_common.toml")){
    [IO.File]::WriteAllLines("$run\config\webdisplays_common.toml",@('[mini_server]','miniserv_port = 0'))
}
$opts=@('-p',$test,'--console','plain',"-Ppeer=$Role","-Pround=$Phase","-Psignals=$signals")
if($Trio){$opts+=@('-Ptrio=true','--max-workers=2')}
if(!$server){ $opts+="-PtestLibraries=$Libraries" }
if($zipInput){ $opts+="-PzipInput=$zipInput" }
if($wasmInput){ $opts+="-PwasmInput=$wasmInput" }
if($Offline){ $opts+='--offline' }
# Only reuse the integration project's own, already generated ModDev artifacts.
# Do not permit Gradle to regenerate them through a shared symlink.
if($SharedArtifacts){
    if(!$Offline){throw 'SharedArtifacts requires an offline run'}
    $pattern="(?m)^\s*version\s*=\s*'(\d+\.\d+\.\d+)'\s*$"
    if([IO.File]::ReadAllText("$PSScriptRoot\build.gradle") -notmatch $pattern){throw 'Missing NeoForge version'}
    $version=$Matches[1]
    $artifacts=Join-Path $test 'build\moddev\artifacts'
    [IO.Directory]::CreateDirectory($artifacts)|Out-Null
    foreach($suffix in '','-merged','-sources','-client-extra-aka-minecraft-resources'){
        $fileName="neoforge-$version$suffix.jar"
        $null=Set-RegressionInputLink (Join-Path $artifacts $fileName) (Join-Path $SharedArtifacts $fileName)
    }
    $opts+=@('-x','createMinecraftArtifacts')
}
$log=Join-Path $test "phase-$Phase.log"
Write-Output "$Role phase $Phase log $log"
& "$project\gradlew.bat" @opts $task *> $log
$code=$LASTEXITCODE
Get-Content -LiteralPath $log | Select-String 'WD_TEST|BUILD ' | Select-Object -Last 15
if($code -ne 0 -or ($server -and !(Test-Path -LiteralPath "$signals/boot-$Phase"))){ throw "See $log" }
