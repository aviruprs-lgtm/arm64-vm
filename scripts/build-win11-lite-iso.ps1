param([string]$IsoPath,[string]$OutputIso,[int]$ImageIndex=1)
$ErrorActionPreference='Stop'
$root=Join-Path $env:RUNNER_TEMP 'wdlite'; $mount=Join-Path $root 'mount'; $media=Join-Path $root 'media'
New-Item -ItemType Directory -Force -Path $root,$mount,$media | Out-Null
function RunDism([string[]]$a){ & dism.exe @a; if($LASTEXITCODE -ne 0){throw "DISM failed ($LASTEXITCODE): $a"} }
try {
 Mount-DiskImage -ImagePath $IsoPath | Out-Null
 $vol=Get-DiskImage -ImagePath $IsoPath | Get-Volume
 robocopy "$($vol.DriveLetter):\" $media /E /COPY:DAT /R:2 /W:2 /NFL /NDL /NP | Out-Null
 if($LASTEXITCODE -gt 7){throw 'ISO extraction failed'}
 Dismount-DiskImage -ImagePath $IsoPath
 $wim=Join-Path $media 'sources\install.wim'; $esd=Join-Path $media 'sources\install.esd'
 if(!(Test-Path $wim) -and (Test-Path $esd)){RunDism @('/Export-Image',"/SourceImageFile:$esd","/SourceIndex:$ImageIndex","/DestinationImageFile:$wim",'/Compress:max'); Remove-Item $esd -Force}
 if(!(Test-Path $wim)){throw 'No install.wim or install.esd in source ISO'}
 RunDism @('/Mount-Image',"/ImageFile:$wim","/Index:$ImageIndex","/MountDir:$mount")
 $apps=@('Microsoft.BingNews','Microsoft.BingWeather','Microsoft.GetHelp','Microsoft.Getstarted','Microsoft.MicrosoftOfficeHub','Microsoft.MicrosoftSolitaireCollection','Microsoft.People','Microsoft.PowerAutomateDesktop','Microsoft.SkypeApp','Microsoft.Todos','Microsoft.YourPhone','Microsoft.ZuneMusic','Microsoft.ZuneVideo','Microsoft.WindowsFeedbackHub','Microsoft.WindowsMaps','Microsoft.XboxApp','Microsoft.GamingApp','MicrosoftTeams','Clipchamp.Clipchamp','Microsoft.Windows.DevHome','Microsoft.Copilot')
 $pkgs=& dism.exe "/Image:$mount" /Get-ProvisionedAppxPackages
 foreach($app in $apps){ foreach($m in [regex]::Matches(($pkgs -join "`n"),"(?im)^PackageName\s*:\s*(\S*$([regex]::Escape($app))\S*)")){ & dism.exe "/Image:$mount" /Remove-ProvisionedAppxPackage "/PackageName:$($m.Groups[1].Value)"; if($LASTEXITCODE -ne 0){Write-Warning "Skipped $app"} } }
 RunDism @("/Image:$mount",'/Cleanup-Image','/StartComponentCleanup')
 RunDism @('/Unmount-Image',"/MountDir:$mount",'/Commit')
 $compressed=Join-Path $root 'install-compressed.wim'
 RunDism @('/Export-Image',"/SourceImageFile:$wim","/SourceIndex:$ImageIndex","/DestinationImageFile:$compressed",'/Compress:max','/CheckIntegrity')
 Move-Item $compressed $wim -Force
 $adkRoot=Join-Path ${env:ProgramFiles(x86)} 'Windows Kits\10\Assessment and Deployment Kit\Deployment Tools'
 $oscdimg=(Get-ChildItem $adkRoot -Filter oscdimg.exe -Recurse | Select-Object -First 1).FullName
 if(!$oscdimg){throw 'oscdimg.exe missing; ADK Deployment Tools installation required'}
 $bios=Join-Path $media 'boot\etfsboot.com'; $uefi=Join-Path $media 'efi\microsoft\boot\efisys.bin'
 if(!(Test-Path $bios) -or !(Test-Path $uefi)){throw 'Boot sectors missing from source ISO'}
 & $oscdimg -m -o -u2 -udfver102 "-bootdata:2#p0,e,b$bios#pEF,e,b$uefi" $media $OutputIso
 if($LASTEXITCODE -ne 0){throw 'ISO reconstruction failed'}
 Get-FileHash $OutputIso -Algorithm SHA256 | Format-List | Out-File "$OutputIso.sha256.txt"
} finally { if(Test-Path $mount){& dism.exe /Unmount-Image "/MountDir:$mount" /Discard 2>$null | Out-Null}; Dismount-DiskImage -ImagePath $IsoPath -ErrorAction SilentlyContinue }