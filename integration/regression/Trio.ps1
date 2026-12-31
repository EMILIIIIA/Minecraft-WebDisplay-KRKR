# Drive an already running, loopback-only Run-Regression -Trio round.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidatePattern('^[a-zA-Z0-9_-]+$')][string]$Round,
    [ValidateSet('host','guest','third','all')][string]$Peer='host',
    [string]$Action,
    [ValidateSet('STOP','WAIT','MENU','CHOICE','NOTICE','MOVIE')][string]$Expect,
    [string]$Tag,
    [switch]$BeforeGuest,
    [switch]$Finish,
    [int]$Timeout=25
)
$ErrorActionPreference='Stop'
$dir=Join-Path $PSScriptRoot "..\run\dedicated\$Round\signals"
$roles='host','guest','third'
if(!(Test-Path -LiteralPath "$dir\boot-1") -or (Test-Path -LiteralPath "$dir\halt-1")){throw "No running fixture for $Round"}
if($BeforeGuest){
    if($Finish -or $Peer -eq 'guest' -or !(Test-Path -LiteralPath "$dir\late-guest") -or
            (Test-Path -LiteralPath "$dir\release-guest") -or (Test-Path -LiteralPath "$dir\vm-1-guest-1")){
        throw 'Expected a delayed guest who has never entered this room'
    }
    $roles='host','third'
}
if($Action -eq 'reconnect' -and $Peer -notin @('guest','third')){
    throw 'Reconnect requires a single background visitor'
}
if($Finish){
    if($Action -or $Expect){throw 'Finish must run after the final assertion'}
    [IO.File]::WriteAllText("$dir\finish-1",'1')
    $deadline=[DateTime]::UtcNow.AddSeconds($Timeout)
    do {
        Start-Sleep -Milliseconds 250
        $missing=@($roles|Where-Object {!(Test-Path -LiteralPath "$dir\pass-$_-1")})
    }while($missing.Count -and [DateTime]::UtcNow -lt $deadline)
    [IO.File]::WriteAllText("$dir\stop-1",'1')
    if($missing.Count){throw "Unconfirmed client exit: $missing"}
    return
}
function Send-TrioInput([string]$role,[string]$command) {
    $next=@(Get-ChildItem -LiteralPath $dir -Filter "cmd-1-$role-*").Count+1
    $temp=Join-Path $dir ("write-"+[guid]::NewGuid())
    [IO.File]::WriteAllText($temp,$command)
    [IO.File]::Move($temp,"$dir\cmd-1-$role-$next")
}
$previousInvite=@{}
if($Action -and $Expect -eq 'CHOICE'){
    foreach($role in $roles){
        $path="$dir\invite-$role"
        if(Test-Path -LiteralPath $path){$previousInvite[$role]=[IO.File]::ReadAllText($path)}
    }
}
if($Action){
    foreach($role in $roles){
        if($Peer -eq 'all' -or $role -eq $Peer){Send-TrioInput $role $Action}
    }
}
if(!$Expect){return}
$deadline=[DateTime]::UtcNow.AddSeconds($Timeout)
$previous=''
do {
    Start-Sleep -Milliseconds 350
    if([DateTime]::UtcNow -ge $deadline){break}
    $key=[DateTime]::UtcNow.Ticks
    foreach($role in $roles){Send-TrioInput $role "state $key"}
    $samples=foreach($role in $roles){
        $path="$dir\state-1-$key-$role"
        while(!(Test-Path -LiteralPath $path) -and [DateTime]::UtcNow -lt $deadline){Start-Sleep -Milliseconds 50}
        if(!(Test-Path -LiteralPath $path)){throw "Timed out waiting for $Expect at $role, sample $key"}
        [IO.File]::ReadAllText($path)
    }
    $same=$samples.Count -eq $roles.Count -and
        @($samples | Where-Object {$_ -cne $samples[0]}).Count -eq 0
    $expected=switch($Expect){
        'NOTICE' {'mode=PAUSE, tag=wd-notice/'}
        'MOVIE' {'mode=RUN, tag=(sysmovie|movie|playvideo|wm),'}
        default {"mode=$Expect,"}
    }
    if($same -and $samples[0] -match $expected -and $samples[0] -notmatch 'tag=wd-transition,' -and
            (!$Tag -or $samples[0].Contains("tag=$Tag,"))){
        if($previous -ceq $samples[0]){
            if($Expect -eq 'CHOICE'){
                $invites=foreach($role in $roles){
                    $path="$dir\invite-$role"
                    if(Test-Path -LiteralPath $path){
                        $id=[IO.File]::ReadAllText($path)
                        if($id -match '^[0-9]+$' -and $id -ne $previousInvite[$role]){$id}
                    }
                }
                if(@($invites).Count -ne $roles.Count -or @($invites|Sort-Object -Unique).Count -ne 1){continue}
                "INVITE $($invites[0]) x$($roles.Count)"
            }
            "MATCH $key "+($samples[0] -replace '^.*mode=([^,]+), tag=([^,]+).*dialogue=(.{10}).*chart=([^,]*).*','$1 $2 $3 $4')
            return
        }
        $previous=$samples[0]
    }else{$previous=''}
}while([DateTime]::UtcNow -lt $deadline)
throw "No stable, matching $Expect state in $Timeout s. Inspect $dir\state-1-$key-*."
