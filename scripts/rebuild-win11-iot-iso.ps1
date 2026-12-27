param([Parameter(Mandatory=$true)][string]$MediaPath,[Parameter(Mandatory=$true)][string]$OptimizedEsd,[Parameter(Mandatory=$true)][string]$OutputIso,[Parameter(Mandatory=$true)][string]$ReportPath)
$ErrorActionPreference='Stop'
$install=Join-Path $MediaPath 'sources\install.esd'
Copy-Item -LiteralPath $OptimizedEsd -Destination $install -Force
$adkRoot=Join-Path ([Environment]::GetFolderPath('ProgramFilesX86')) 'Windows Kits\10\Assessment and Deployment Kit\Deployment Tools'
$oscdimg=Get-ChildItem -Path $adkRoot -Filter oscdimg.exe -Recurse -ErrorAction Stop | Select-Object -First 1
if(!$oscdimg){throw 'oscdimg.exe is missing. Windows ADK Deployment Tools installation failed.'}
$bios=Join-Path $MediaPath 'boot\etfsboot.com'
$uefi=Join-Path $MediaPath 'efi\microsoft\boot\efisys.bin'
if(!(Test-Path $bios) -or !(Test-Path $uefi)){throw 'The source ISO boot files are incomplete.'}
New-Item -ItemType Directory -Force -Path (Split-Path -Parent $OutputIso) | Out-Null
& $oscdimg.FullName -m -o -u2 -udfver102 "-bootdata:2#p0,e,b$bios#pEF,e,b$uefi" $MediaPath $OutputIso
if($LASTEXITCODE -ne 0){throw "oscdimg failed with exit code $LASTEXITCODE"}
if(!(Test-Path $OutputIso) -or (Get-Item $OutputIso).Length -lt 1GB){throw 'Final ISO failed validation.'}
$hash=(Get-FileHash -LiteralPath $OutputIso -Algorithm SHA256).Hash
"$hash  $([IO.Path]::GetFileName($OutputIso))" | Set-Content -Path "$OutputIso.sha256.txt"
Get-Content $ReportPath | Set-Content -Path "$OutputIso.report.txt"
@(
  "Output ISO: $OutputIso",
  "Output bytes: $((Get-Item $OutputIso).Length)",
  "Output SHA256: $hash",
  "Boot files: BIOS and UEFI",
  "Install image: Recovery-compressed install.esd"
) | Add-Content -Path "$OutputIso.report.txt"