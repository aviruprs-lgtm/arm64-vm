param(
    [Parameter(Mandatory=$true)][string]$IsoPath,
    [Parameter(Mandatory=$true)][string]$OutputIso,
    [ValidateSet('iot-conservative')][string]$Preset = 'iot-conservative'
)
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$root = Join-Path $env:RUNNER_TEMP 'windroid-image-builder'
$mount = Join-Path $root 'mount'
$media = Join-Path $root 'media'
New-Item -ItemType Directory -Force -Path $root,$mount,$media | Out-Null
function Invoke-Dism([string[]]$Arguments) {
    & dism.exe @Arguments
    if ($LASTEXITCODE -ne 0) { throw "DISM failed ($LASTEXITCODE): $($Arguments -join ' ')" }
}
try {
    if (!(Test-Path -LiteralPath $IsoPath)) { throw "Source ISO not found: $IsoPath" }
    $isoItem = Get-Item -LiteralPath $IsoPath
    if ($isoItem.Length -lt 2GB) { throw "Source ISO is too small; download may be incomplete." }
    Mount-DiskImage -ImagePath $IsoPath | Out-Null
    $volume = Get-DiskImage -ImagePath $IsoPath | Get-Volume | Where-Object DriveLetter | Select-Object -First 1
    if (!$volume) { throw "Could not mount the source ISO." }
    $drive = "$($volume.DriveLetter):\"
    & robocopy.exe $drive $media /E /COPY:DAT /R:2 /W:2 /NFL /NDL /NP /NJH /NJS | Out-Null
    if ($LASTEXITCODE -gt 7) { throw "ISO extraction failed (robocopy $LASTEXITCODE)." }
    Dismount-DiskImage -ImagePath $IsoPath
    $installWim = Join-Path $media 'sources\install.wim'
    $installEsd = Join-Path $media 'sources\install.esd'
    $sourceImage = if (Test-Path $installWim) { $installWim } elseif (Test-Path $installEsd) { $installEsd } else { throw 'Source ISO has neither install.wim nor install.esd.' }
    $images = @(Get-WindowsImage -ImagePath $sourceImage)
    if ($images.Count -eq 0) { throw 'No Windows editions were found in the install image.' }
    $target = $images | Where-Object {
        $_.ImageName -match 'IoT.*Enterprise.*LTSC' -and
        ($_.Architecture -eq 12 -or $_.Architecture -eq 'Arm64' -or $_.Architecture -eq 'ARM64')
    } | Select-Object -First 1
    if (!$target) {
        $summary = ($images | ForEach-Object { "$($_.ImageIndex): $($_.ImageName) [arch=$($_.Architecture)]" }) -join '; '
        throw "No Windows 11 IoT Enterprise LTSC ARM64 edition was found. Editions detected: $summary"
    }
    $index = [int]$target.ImageIndex
    "Selected edition: $($target.ImageName), index $index, architecture $($target.Architecture)" | Tee-Object -FilePath (Join-Path $root 'build-report.txt')
    Mount-WindowsImage -ImagePath $sourceImage -Index $index -Path $mount | Out-Null
    $removeNames = @(
        'Microsoft.BingNews','Microsoft.BingWeather','Microsoft.GetHelp','Microsoft.Getstarted',
        'Microsoft.MicrosoftOfficeHub','Microsoft.MicrosoftSolitaireCollection','Microsoft.People',
        'Microsoft.Todos','Microsoft.YourPhone','Microsoft.WindowsFeedbackHub','Microsoft.WindowsMaps',
        'Microsoft.ZuneMusic','Microsoft.ZuneVideo','MicrosoftTeams','Clipchamp.Clipchamp',
        'Microsoft.Windows.DevHome'
    )
    $provisioned = @(Get-AppxProvisionedPackage -Path $mount)
    $removed = [System.Collections.Generic.List[string]]::new()
    foreach ($name in $removeNames) {
        $matches = @($provisioned | Where-Object { $_.DisplayName -eq $name })
        foreach ($package in $matches) {
            Remove-AppxProvisionedPackage -Path $mount -PackageName $package.PackageName | Out-Null
            $removed.Add($package.DisplayName)
        }
    }
    "Removed optional inbox packages: $($removed -join ', ')" | Add-Content -Path (Join-Path $root 'build-report.txt')
    Invoke-Dism @("/Image:$mount", '/Cleanup-Image', '/StartComponentCleanup')
    Dismount-WindowsImage -Path $mount -Save | Out-Null
    $newWim = Join-Path $root 'install-optimized.wim'
    Export-WindowsImage -SourceImagePath $sourceImage -SourceIndex $index -DestinationImagePath $newWim -CompressionType max -CheckIntegrity | Out-Null
    if (Test-Path $installWim) { Remove-Item $installWim -Force }
    if (Test-Path $installEsd) { Remove-Item $installEsd -Force }
    Move-Item $newWim $installWim -Force
    $adkRoot = Join-Path ([Environment]::GetFolderPath('ProgramFilesX86')) 'Windows Kits\10\Assessment and Deployment Kit\Deployment Tools'
    $oscdimgItem = Get-ChildItem -Path $adkRoot -Filter oscdimg.exe -Recurse -ErrorAction Stop | Select-Object -First 1
    if (!$oscdimgItem) { throw 'oscdimg.exe is missing; Windows ADK Deployment Tools were not installed.' }
    $bios = Join-Path $media 'boot\etfsboot.com'
    $uefi = Join-Path $media 'efi\microsoft\boot\efisys.bin'
    if (!(Test-Path $bios) -or !(Test-Path $uefi)) { throw 'Required BIOS/UEFI boot images are missing from the source ISO.' }
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $OutputIso) | Out-Null
    & $oscdimgItem.FullName -m -o -u2 -udfver102 "-bootdata:2#p0,e,b$bios#pEF,e,b$uefi" $media $OutputIso
    if ($LASTEXITCODE -ne 0) { throw "oscdimg failed with exit code $LASTEXITCODE." }
    if (!(Test-Path $OutputIso) -or (Get-Item $OutputIso).Length -lt 1GB) { throw 'Output ISO failed size validation.' }
    $sourceHash = (Get-FileHash -LiteralPath $IsoPath -Algorithm SHA256).Hash
    $outputHash = (Get-FileHash -LiteralPath $OutputIso -Algorithm SHA256).Hash
    @(
        "Preset: $Preset",
        "Source ISO: $([IO.Path]::GetFileName($IsoPath))",
        "Source SHA256: $sourceHash",
        "Selected edition: $($target.ImageName)",
        "Architecture: ARM64",
        "Removed packages: $($removed -join ', ')",
        "Output ISO: $([IO.Path]::GetFileName($OutputIso))",
        "Output bytes: $((Get-Item $OutputIso).Length)",
        "Output SHA256: $outputHash",
        "Servicing: DISM StartComponentCleanup; no ResetBase; no WinSxS pruning"
    ) | Set-Content -Path "$OutputIso.report.txt"
    "$outputHash  $([IO.Path]::GetFileName($OutputIso))" | Set-Content -Path "$OutputIso.sha256.txt"
} finally {
    if (Test-Path $mount) {
        $mounted = Get-WindowsImage -Mounted -ErrorAction SilentlyContinue | Where-Object { $_.Path -eq $mount }
        if ($mounted) { Dismount-WindowsImage -Path $mount -Discard -ErrorAction SilentlyContinue | Out-Null }
    }
    Dismount-DiskImage -ImagePath $IsoPath -ErrorAction SilentlyContinue
}