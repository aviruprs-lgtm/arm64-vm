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
  if(!(Test-Path $wim)){throw 'The source ISO does not contain sources\install.wim. This builder currently requires the Microsoft IoT evaluation WIM format.'}
  Copy-Item -LiteralPath $wim -Destination $WimPath
} finally {
  Dismount-DiskImage -ImagePath $IsoPath -ErrorAction SilentlyContinue
}
if(!(Test-Path (Join-Path $MediaPath 'efi\microsoft\boot\efisys.bin'))){throw 'UEFI boot files were not extracted.'}
if(!(Test-Path $WimPath) -or (Get-Item $WimPath).Length -lt 1GB){throw 'Extracted install.wim failed validation.'}
Remove-Item -LiteralPath $IsoPath -Force
"Prepared ISO media: $MediaPath"
"Extracted WIM bytes: $((Get-Item $WimPath).Length)"