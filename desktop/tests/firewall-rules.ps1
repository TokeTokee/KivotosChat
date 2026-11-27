param([string]$Case)
$ErrorActionPreference='Stop'
$src=Join-Path $PSScriptRoot '..\src-tauri\src'
if(!$Case){
    foreach($fixture in 'ready','missing','partial','blocked','repair','failure'){
        & (Join-Path $PSHOME 'powershell.exe') -NoProfile -ExecutionPolicy Bypass -File $PSCommandPath $fixture
        $expected=@{ready=0;missing=1;partial=1;blocked=2;repair=0;failure=1}[$fixture]
        if($LASTEXITCODE -ne $expected){throw "$fixture returned $LASTEXITCODE (expected $expected)"}
    }
    Write-Output 'PASS: existing, missing, partial, blocked, repaired, and denied firewall rules'
    exit 0
}
$program='C:\Kivotos test\KivotosChat.exe'
$rules=@{TCP='18766';UDP='18766'}
if($Case -eq 'missing'){$rules.Clear()}
if($Case -in 'partial','repair','failure'){$rules.UDP='18765'}
function Get-NetFirewallRule($Name,$Direction,$Action,$Enabled,$PolicyStore,$ErrorAction){
    if(!$Name){if($Case -eq 'blocked'){[pscustomobject]@{Program=$program}};return}
    $protocol=if($Name.Contains('-TCP-')){'TCP'}else{'UDP'}
    if(!$rules.ContainsKey($protocol)){if($ErrorAction -eq 'Stop'){throw 'missing'};return}
    [pscustomobject]@{Enabled='True';Direction='Inbound';Action='Allow';Profile='Any';Protocol=$protocol;Program=$program}
}
function Get-NetFirewallApplicationFilter {process{$_}}
function Get-NetFirewallPortFilter {process{[pscustomobject]@{Protocol=$_.Protocol;LocalPort=$rules[$_.Protocol]}}}
function Get-NetFirewallAddressFilter {process{[pscustomobject]@{RemoteAddress='LocalSubnet'}}}
function Get-NetFirewallInterfaceTypeFilter {process{[pscustomobject]@{InterfaceType=@('Wired','Wireless')}}}
function Set-NetFirewallRule($Name,$Direction,$Action,$Program,$Protocol,$LocalPort,$RemoteAddress,$Profile,$InterfaceType,$Enabled){
    if($Case -eq 'failure'){throw 'denied'}
    $rules[$Protocol]=[string]$LocalPort
}
function New-NetFirewallRule {throw 'unexpected write to new rule'}
$checkRules=[scriptblock]::Create([IO.File]::ReadAllText((Join-Path $src 'check_lan.ps1')))
if($Case -in 'repair','failure'){
    if((& $checkRules) -ne 1){throw 'partial configuration did not reach elevation branch'}
    . ([scriptblock]::Create([IO.File]::ReadAllText((Join-Path $src 'allow_lan.ps1'))))
}else{exit (& $checkRules)}
