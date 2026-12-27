# Verify a completed three-player click suite with one unanimous vote per room.
[CmdletBinding()]
param(
    [Parameter(Mandatory)][ValidatePattern('^[a-zA-Z0-9_-]+$')][string]$Round,
    [Parameter(Mandatory)][ValidateRange(1,100)][int]$Rooms
)
$ErrorActionPreference='Stop'
$dir=Join-Path $PSScriptRoot "..\run\dedicated\$Round"
# -Finish signals the server after all clients have disconnected. Its
# final log record may still be buffered by Gradle for a moment.
if(!(Test-Path -LiteralPath "$dir/signals/stop-1")){throw 'Finish the test run before checking the logs'}
$deadline=[DateTime]::UtcNow.AddSeconds(15)
while(!((Get-Content -LiteralPath "$dir/server/phase-1.log" -Tail 80) -match 'halt-1 clean') -and
        [DateTime]::UtcNow -lt $deadline){Start-Sleep -Milliseconds 250}
$server=Get-Content -LiteralPath "$dir/server/phase-1.log"
$starts=@($server | Where-Object {$_ -match 'KRKR start room=\d+ '})
if($starts.Count -ne $Rooms -or !($server -match 'halt-1 clean')){throw 'Wrong room count or missing clean shutdown'}
$clicks=@{}
$tickets=@{}
$rejected=0
foreach($line in $server){
    if($line -match 'KRKR click room=(\d+) id=(\d+) from=(\d+) .*result=(\w+)'){
        $key="$($Matches[1])/$($Matches[2])"
        $result=$Matches[4]
        if($result -eq 'movie_skip'){continue}
        if($result -eq 'queued'){
            if($clicks.ContainsKey($key)){throw "Duplicate click $key"}
            $clicks[$key]=@{from=$Matches[3]; result='queued'; peers=@{}}
            continue
        }
        $click=$clicks[$key]
        if($click.result -ne 'queued'){throw "Missing or duplicate disposition $key ($result)"}
        if($result -eq 'await_return'){continue}
        if($result -notin 'shared','local','view_changed'){throw "Unexpected disposition $key ($result)"}
        $click.result=$result
        if($result -eq 'view_changed'){$rejected++}
    }elseif($line -match 'KRKR pointer room=(\d+) id=(\d+) ticket=(\d+) peer=(\d+) step=(\d+) local=(\w+) .*result=(\w+)'){
        $key="$($Matches[1])/$($Matches[2])"
        $ticket="$($Matches[1])/$($Matches[3])"
        $peer=$Matches[4]
        $step=$Matches[5]
        $local=$Matches[6] -eq 'true'
        $result=$Matches[7]
        $click=$clicks[$key]
        if($click.result -notin 'local','shared' -or $local -ne ($click.result -eq 'local') -or
                ($local -and $click.from -ne $peer)){throw "Wrong recipient $key ($peer)"}
        if($result -eq 'dispatch'){
            if($tickets.ContainsKey($ticket) -or $click.peers.ContainsKey($peer)){throw "Duplicate dispatch $ticket"}
            $tickets[$ticket]="$key/$peer/$step"
            $click.peers[$peer]='pending'
        }elseif($tickets[$ticket] -ne "$key/$peer/$step" -or $click.peers[$peer] -ne 'pending'){
            throw "Unmatched delivery $ticket ($result)"
        }elseif($result -ne 'resend'){
            if($result -notin 'CHANGED','HANDLED','UNCHANGED','GUARDED','SHORTCUT'){throw "Delivery $ticket ($result)"}
            $click.peers[$peer]=$result
        }
    }
}
$counts=@{local=1;shared=3;view_changed=0}
foreach($key in $clicks.Keys){
    $click=$clicks[$key]
    if($click.result -eq 'queued' -or $click.peers.Count -ne $counts[$click.result] -or
            $click.peers.Values -contains 'pending'){throw "Incomplete delivery $key"}
}
if(!$tickets.Count){throw 'No pointer deliveries'}
$first=$null
foreach($role in 'host','guest','third'){
    $log=Get-Content -LiteralPath "$dir/$role/phase-1.log"
    if(!($log -match 'WD_TEST \d+ PASS') -or
            $log -match 'Engine Already Running|unexpected=true|failed=[1-9]|vote false|KRKR .*mismatch|KRKR pointer timeout'){
        throw "Failed client $role"
    }
    $ids=@(foreach($line in $log){if($line -match 'WD_TEST \d+ INVITE (\d+)'){$Matches[1]}})
    if($ids.Count -ne $Rooms -or @($ids|Sort-Object -Unique).Count -ne $Rooms -or
            @($log -match 'WD_TEST \d+ vote true').Count -ne $Rooms){throw "Missing invitation or vote at $role"}
    # Sending a command only proves the chat link worked. The server must
    # acknowledge each vote and confirm all three votes for the same option.
    $chat=Get-Content -LiteralPath "$dir/$role/run/logs/latest.log" -Encoding utf8
    $picked=@(foreach($line in $chat){if($line -match '\[CHAT\] 已投 (.+)，结算前可改票'){$Matches[1]}})
    $winners=@(foreach($line in $chat){if($line -match '\[CHAT\] 投票结束 · (.+) 获得 3 票'){$Matches[1]}})
    if($picked.Count -ne $Rooms -or $winners.Count -ne $Rooms){throw "Missing server vote confirmation at $role"}
    for($i=0;$i -lt $Rooms;$i++){
        if($picked[$i] -cne $winners[$i]){throw "Wrong result at $role in room $($i+1)"}
    }
    if($first -and ($ids -join ',') -ne $first){throw "Different ballots at $role"}
    $first=$ids -join ','
}
$shared=@($clicks.Values|Where-Object result -eq 'shared').Count
$private=@($clicks.Values|Where-Object result -eq 'local').Count
"Rooms $Rooms, votes $($Rooms*3), shared $shared, local $private, stale $rejected, receipts $($tickets.Count)"
