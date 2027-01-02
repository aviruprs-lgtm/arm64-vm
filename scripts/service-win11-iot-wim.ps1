param([Parameter(Mandatory=$true)][string]$SourceWim,[Parameter(Mandatory=$true)][string]$OutputEsd,[Parameter(Mandatory=$true)][string]$ReportPath)
$ErrorActionPreference='Stop'
$root=Join-Path $env:RUNNER_TEMP 'windroid-wim-service'
$mount=Join-Path $root 'mount'
New-Item -ItemType Directory -Force -Path $root,$mount,(Split-Path -Parent $OutputEsd),(Split-Path -Parent $ReportPath) | Out-Null
$mounted=$false
try {
  $images=@(Get-WindowsImage -ImagePath $SourceWim)
  $target=$images | Where-Object {
    $_.ImageName -match 'IoT.*Enterprise.*LTSC' -and
    ($_.Architecture -eq 12 -or $_.Architecture -eq 'Arm64' -or $_.Architecture -eq 'ARM64')
  } | Select-Object -First 1
  if(!$target){
    $summary=($images | ForEach-Object{"$($_.ImageIndex): $($_.ImageName) [arch=$($_.Architecture)]"}) -join '; '
    throw "No IoT Enterprise LTSC ARM64 edition found. Detected: $summary"
  }
  $index=[int]$target.ImageIndex
  Mount-WindowsImage -ImagePath $SourceWim -Index $index -Path $mount | Out-Null
  $mounted=$true
  $removeNames=@(
    'Microsoft.BingNews','Microsoft.BingWeather','Microsoft.GetHelp','Microsoft.Getstarted',
    'Microsoft.MicrosoftOfficeHub','Microsoft.MicrosoftSolitaireCollection','Microsoft.People',
    'Microsoft.Todos','Microsoft.YourPhone','Microsoft.WindowsFeedbackHub','Microsoft.WindowsMaps',
    'Microsoft.ZuneMusic','Microsoft.ZuneVideo','MicrosoftTeams','Clipchamp.Clipchamp',
    'Microsoft.Windows.DevHome'
  )
  $provisioned=@(Get-AppxProvisionedPackage -Path $mount)
  $removed=[System.Collections.Generic.List[string]]::new()
  foreach($name in $removeNames){
    foreach($pkg in @($provisioned | Where-Object{$_.DisplayName -eq $name})){
      Remove-AppxProvisionedPackage -Path $mount -PackageName $pkg.PackageName -ErrorAction Stop | Out-Null
      $removed.Add($pkg.DisplayName)
    }
  }
  # Verify requested removals before committing the offline image.
  $remaining=@(Get-AppxProvisionedPackage -Path $mount)
  $left=@($remaining | Where-Object { $removeNames -contains $_.DisplayName })
  if($left.Count -gt 0){
    throw "App removal verification failed; still provisioned: $(($left.DisplayName) -join ', ')"
  }
  & dism.exe "/Image:$mount" /Cleanup-Image /StartComponentCleanup
  if($LASTEXITCODE -ne 0){throw "DISM component cleanup failed with code $LASTEXITCODE"}
  Dismount-WindowsImage -Path $mount -Save | Out-Null
  $mounted=$false
  & dism.exe /Export-Image "/SourceImageFile:$SourceWim" "/SourceIndex:$index" "/DestinationImageFile:$OutputEsd" /Compress:recovery /CheckIntegrity
  if($LASTEXITCODE -ne 0){throw "DISM Recovery ESD export failed with code $LASTEXITCODE"}
  if(!(Test-Path $OutputEsd) -or (Get-Item $OutputEsd).Length -lt 1GB){throw 'Recovery-compressed ESD failed validation.'}
  $exported=@(Get-WindowsImage -ImagePath $OutputEsd)
  $valid=$exported | Where-Object {
    $_.ImageName -match 'IoT.*Enterprise.*LTSC' -and
    ($_.Architecture -eq 12 -or $_.Architecture -eq 'Arm64' -or $_.Architecture -eq 'ARM64')
  }
  if(!$valid){throw 'Post-export validation failed: ESD does not expose an ARM64 IoT Enterprise LTSC image.'}
  @(
    "Selected edition: $($target.ImageName)",
    "Image index: $index",
    "Architecture: ARM64",
    "Removed optional apps: $($removed -join ', ')",
    "Kept: Defender, Windows Update, WinRE, Edge/WebView2, .NET, drivers, fonts, input, accessibility, shell and servicing",
    "Servicing: DISM StartComponentCleanup",
    "Output format: install.esd with DISM Recovery compression",
    "No Core preset, no ResetBase, no WinSxS pruning"
  ) | Set-Content -Path $ReportPath
  # Retain the source WIM until the workflow completes for failure diagnosis.
} finally {
  if($mounted){Dismount-WindowsImage -Path $mount -Discard -ErrorAction SilentlyContinue | Out-Null}
}