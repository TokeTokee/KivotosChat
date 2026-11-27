# This check runs without elevation. An existing active rule needs no UAC prompt.
try {
    $sha = [Security.Cryptography.SHA256]::Create()
    $id = [BitConverter]::ToString($sha.ComputeHash([Text.Encoding]::UTF8.GetBytes($program.ToLowerInvariant()))).Replace('-', '').Substring(0,16)
    foreach ($protocol in @('TCP','UDP')) {
    $rule = Get-NetFirewallRule -PolicyStore ActiveStore -Name "KivotosChat-LAN-$protocol-$id" -ErrorAction Stop
    if ($rule.Enabled -eq 'True' -and $rule.Direction -eq 'Inbound' -and $rule.Action -eq 'Allow' -and $rule.Profile -eq 'Any') {
        $app = $rule | Get-NetFirewallApplicationFilter -ErrorAction Stop
        $port = $rule | Get-NetFirewallPortFilter -ErrorAction Stop
        $addr = $rule | Get-NetFirewallAddressFilter -ErrorAction Stop
        $interfaces = @($rule | Get-NetFirewallInterfaceTypeFilter -ErrorAction Stop | Select-Object -ExpandProperty InterfaceType)
        $interfaces = @(foreach ($value in $interfaces) { ([string] $value) -split ',\s*' })
        $addresses = @($addr.RemoteAddress | ForEach-Object { ([string]$_) -replace '/(32|255\.255\.255\.255)$','' })
        $extra = @($addresses | Where-Object { $_ -ne 'LocalSubnet' })
        $scopeOk = $addresses -contains 'LocalSubnet' -and $(if ($protocol -eq 'TCP' -and $phoneIp) {
            $extra.Count -eq 1 -and $extra[0] -eq $phoneIp
        } else { $extra.Count -eq 0 })
        if ([Environment]::ExpandEnvironmentVariables($app.Program) -eq $program -and
            $port.Protocol -eq $protocol -and $port.LocalPort -eq '18766' -and
            $scopeOk -and
            ($interfaces -contains 'Any' -or ($interfaces -contains 'Wireless' -and $interfaces -contains 'Wired'))) {
            continue
        }
    }
    return 1
    }
    $profiles = @(Get-NetConnectionProfile -ErrorAction SilentlyContinue | ForEach-Object {
        if ($_.NetworkCategory -eq 'DomainAuthenticated') { 'Domain' } else { [string]$_.NetworkCategory }
    } | Select-Object -Unique)
    foreach ($category in $profiles) {
        $policy = Get-NetFirewallProfile -PolicyStore ActiveStore -Name $category -ErrorAction Stop
        if ($policy.Enabled -eq 'True' -and ($policy.AllowLocalFirewallRules -eq 'False' -or $policy.AllowInboundRules -eq 'False')) { return 4 }
    }
    $blocks = Get-NetFirewallRule -PolicyStore ActiveStore -Direction Inbound -Enabled True -Action Block -ErrorAction SilentlyContinue |
                Where-Object { $mask = ([string]$_.Profile) -split ',\s*'; ($mask -contains 'Any') -or @($profiles | Where-Object { $mask -contains $_ }).Count -gt 0 } |
                Get-NetFirewallApplicationFilter | Where-Object { [Environment]::ExpandEnvironmentVariables($_.Program) -eq $program }
    if ($blocks) { return 2 }
    return 0
} catch {
    return 1
}
