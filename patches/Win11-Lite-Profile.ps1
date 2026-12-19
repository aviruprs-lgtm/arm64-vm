# WinDroid Lite profile for Windows 11 ARM64 guests.
# Conservative first-logon tuning: preserves Defender, Windows Update, Store,
# servicing, networking, recovery, accessibility and core shell components.
$ErrorActionPreference = 'SilentlyContinue'

# Remove only optional consumer applications; never remove system frameworks.
$optional = @(
  'Microsoft.BingNews','Microsoft.BingWeather','Microsoft.GetHelp',
  'Microsoft.Getstarted','Microsoft.MicrosoftOfficeHub',
  'Microsoft.MicrosoftSolitaireCollection','Microsoft.People',
  'Microsoft.PowerAutomateDesktop','Microsoft.SkypeApp',
  'Microsoft.Todos','Microsoft.YourPhone','Microsoft.ZuneMusic',
  'Microsoft.ZuneVideo','Microsoft.WindowsFeedbackHub',
  'Microsoft.WindowsMaps','Microsoft.XboxApp','Microsoft.GamingApp',
  'MicrosoftTeams','Clipchamp.Clipchamp','Microsoft.Windows.DevHome',
  'Microsoft.Copilot'
)
foreach ($name in $optional) {
  Get-AppxPackage -Name $name -AllUsers | Remove-AppxPackage -AllUsers
  Get-AppxProvisionedPackage -Online | Where-Object DisplayName -eq $name |
    Remove-AppxProvisionedPackage -Online
}

# Stop consumer-content suggestions, widgets and background app execution.
$policies = @(
  @{Path='HKLM:\SOFTWARE\Policies\Microsoft\Windows\CloudContent'; Name='DisableWindowsConsumerFeatures'; Value=1},
  @{Path='HKLM:\SOFTWARE\Policies\Microsoft\Dsh'; Name='AllowNewsAndInterests'; Value=0},
  @{Path='HKLM:\SOFTWARE\Policies\Microsoft\Windows\WindowsCopilot'; Name='TurnOffWindowsCopilot'; Value=1},
  @{Path='HKLM:\SOFTWARE\Policies\Microsoft\Edge'; Name='StartupBoostEnabled'; Value=0},
  @{Path='HKLM:\SOFTWARE\Policies\Microsoft\Edge'; Name='BackgroundModeEnabled'; Value=0},
  @{Path='HKCU:\Software\Microsoft\Windows\CurrentVersion\BackgroundAccessApplications'; Name='GlobalUserDisabled'; Value=1},
  @{Path='HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\Advanced'; Name='TaskbarDa'; Value=0},
  @{Path='HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\Advanced'; Name='TaskbarMn'; Value=0},
  @{Path='HKCU:\Software\Microsoft\Windows\CurrentVersion\Themes\Personalize'; Name='EnableTransparency'; Value=0},
  @{Path='HKCU:\Software\Microsoft\Windows\CurrentVersion\Explorer\VisualEffects'; Name='VisualFXSetting'; Value=2},
  @{Path='HKCU:\Software\Microsoft\Windows\CurrentVersion\ContentDeliveryManager'; Name='SubscribedContent-338388Enabled'; Value=0},
  @{Path='HKCU:\Software\Microsoft\Windows\CurrentVersion\ContentDeliveryManager'; Name='SubscribedContent-353694Enabled'; Value=0},
  @{Path='HKCU:\Software\Microsoft\Windows\CurrentVersion\ContentDeliveryManager'; Name='SystemPaneSuggestionsEnabled'; Value=0}
)
foreach ($item in $policies) {
  New-Item -Path $item.Path -Force | Out-Null
  Set-ItemProperty -Path $item.Path -Name $item.Name -Type DWord -Value $item.Value
}

# Keep resource-heavy optional services out of the idle path.
foreach ($serviceName in @('SysMain','DiagTrack','MapsBroker','XblAuthManager','XblGameSave','XboxNetApiSvc')) {
  $svc = Get-Service -Name $serviceName
  if ($svc) {
    Stop-Service -Name $serviceName -Force
    Set-Service -Name $serviceName -StartupType Disabled
  }
}

# Do not disable Defender, Windows Update, BITS, cryptographic services,
# Windows Installer, Search, networking, audio, or recovery services.
# Balanced power profile avoids needless heat in a tablet-hosted VM.
powercfg /setactive SCHEME_BALANCED
Write-Output 'WinDroid Lite profile applied.'
