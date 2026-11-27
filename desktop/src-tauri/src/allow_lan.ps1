$ErrorActionPreference = 'Stop'
try {
    $sha = [Security.Cryptography.SHA256]::Create()
    $id = [BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($program.ToLowerInvariant()))).Replace('-', '').Substring(0,16)
    foreach ($protocol in @('TCP','UDP')) {
        $name = "KivotosChat-LAN-$protocol-$id"
        $params = @{ Direction='Inbound'; Action='Allow'; Program=$program; Protocol=$protocol; LocalPort=18766
            RemoteAddress='LocalSubnet'; Profile='Any'; InterfaceType=@('Wired','Wireless'); Enabled='True' }
        if ($protocol -eq 'TCP' -and $phoneIp) { $params.RemoteAddress = @('LocalSubnet',$phoneIp) }
        if (Get-NetFirewallRule -Name $name -ErrorAction SilentlyContinue) {
            Set-NetFirewallRule -Name $name @params
        } else {
            New-NetFirewallRule -Name $name -DisplayName "KivotosChat 同网设备同步 ($protocol 18766)" @params | Out-Null
        }
    }
    $result = & $checkRules
    if ($result -eq 1) { exit 5 }
    exit $result
} catch {
    if ($_.Exception -is [UnauthorizedAccessException] -or $_.CategoryInfo.Category -eq 'PermissionDenied') { exit 6 }
    exit 7
}
