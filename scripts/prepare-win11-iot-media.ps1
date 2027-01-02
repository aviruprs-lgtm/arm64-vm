param([Parameter(Mandatory=$true)][string]$IsoPath,[Parameter(Mandatory=$true)][string]$MediaPath,[Parameter(Mandatory=$true)][string]$WimPath)
$ErrorActionPreference='Stop'
New-Item -ItemType Directory -Force -Path $MediaPath,(Split-Path -Parent $WimPath) | Out-Null
Mount-DiskImage -ImagePath $IsoPath | Out-Null
try {
  $v=Get-DiskImage -ImagePath $IsoPath | Get-Volume | Where-Object DriveLetter | Select-Object -First 1
  if(!$v){throw 'Could not mount the Microsoft ISO.'}
  $src="$($v.DriveLetter):\"
  & robocopy.exe $src $MediaPath /E /COPY:DAT /R:2 /W:2 /NFL /NDL /NP /NJH /NJS /XF install.wim install.esd | Out-Null
  if($LASTEXITCODE -gt 7){throw "ISO extraction failed: robocopy exit $LASTEXITCODE"}
  $wim=Join-Path $src 'sources\install.wim'
  $esd=Join-Path $src 'sources\install.esd'
  if(Test-Path $wim){
    Copy-Item -LiteralPath $wim -Destination $WimPath
  } elseif(Test-Path $esd) {
    $images=@(Get-WindowsImage -ImagePath $esd)
    $target=$images | Where-Object {
      $_.ImageName -match 'IoT.*Enterprise.*LTSC' -and
      ($_.Architecture -eq 12 -or $_.Architecture -eq 'Arm64' -or $_.Architecture -eq 'ARM64')
    } | Select-Object -First 1
    if(!$target){throw 'The install.esd does not contain Windows IoT Enterprise LTSC ARM64.'}
    Export-WindowsImage -SourceImagePath $esd -SourceIndex $target.ImageIndex -DestinationImagePath $WimPath -CompressionType max -CheckIntegrity | Out-Null
  } else {
    throw 'The source ISO does not contain sources\\install.wim or sources\\install.esd.'
  }
} finally {
  Dismount-DiskImage -ImagePath $IsoPath -ErrorAction SilentlyContinue
}
if(!(Test-Path (Join-Path $MediaPath 'efi\microsoft\boot\efisys.bin'))){throw 'UEFI boot files were not extracted.'}
if(!(Test-Path $WimPath) -or (Get-Item $WimPath).Length -lt 1GB){throw 'Extracted install.wim failed validation.'}\n# Preserve the user's original source ISO; only temporary mounted media is detached.\n"Prepared ISO media: $MediaPath"
"Extracted WIM bytes: $((Get-Item $WimPath).Length)"