param([switch]$Remove)
$ErrorActionPreference = "Stop"
$rules = @("LAN Touchpad Private WebSocket", "LAN Touchpad Private Discovery")
if ($Remove) {
    foreach ($name in $rules) {
        Get-NetFirewallRule -DisplayName $name -ErrorAction SilentlyContinue | Remove-NetFirewallRule -ErrorAction SilentlyContinue
    }
    exit 0
}
Get-NetFirewallRule -DisplayName $rules[0] -ErrorAction SilentlyContinue | Remove-NetFirewallRule -ErrorAction SilentlyContinue
Get-NetFirewallRule -DisplayName $rules[1] -ErrorAction SilentlyContinue | Remove-NetFirewallRule -ErrorAction SilentlyContinue
New-NetFirewallRule -DisplayName $rules[0] -Direction Inbound -Action Allow -Protocol TCP -LocalPort 8765 -RemoteAddress LocalSubnet -Profile Private | Out-Null
New-NetFirewallRule -DisplayName $rules[1] -Direction Inbound -Action Allow -Protocol UDP -LocalPort 8766 -RemoteAddress LocalSubnet -Profile Private | Out-Null
