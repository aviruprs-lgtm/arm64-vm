[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [ValidateScript({ Test-Path -LiteralPath $_ -PathType Leaf })]
    [string]$SourceIso,
    [ValidateSet('audit', 'native-arm64', 'windroid', 'balanced')]
    [string]$Profile = 'audit',
    [int]$ImageIndex = 1,
    [switch]$AcceptChanges,
    [string]$WorkDirectory = (Join-Path $PSScriptRoot 'work'),
    [string]$OutputDirectory = (Join-Path $PSScriptRoot 'output'),
    [string]$OscdimgPath = 'oscdimg.exe'
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Assert-Administrator {
    $identity = [Security.Principal.WindowsIdentity]::GetCurrent()
    $principal = [Security.Principal.WindowsPrincipal]::new($identity)
    if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        throw 'Run PowerShell as Administrator. No changes have been made.'
    }
}
function Write-JsonFile {
    param([string]$Path, [object]$Value)
    $Value | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $Path -Encoding utf8
}
function Get-Sha256 {
    param([string]$Path)
    (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash
}

Assert-Administrator
$profileFile = Join-Path $PSScriptRoot 'profiles\profiles.json'
if (-not (Test-Path -LiteralPath $profileFile)) { throw "Missing profile policy: $profileFile" }
$policy = Get-Content -LiteralPath $profileFile -Raw | ConvertFrom-Json
$profileProperty = $policy.profiles.PSObject.Properties[$Profile]
if ($null -eq $profileProperty) { throw "Unknown profile '$Profile'. Failing closed." }
$selectedProfile = $profileProperty.Value

$source = (Resolve-Path -LiteralPath $SourceIso).Path
$sourceHash = Get-Sha256 -Path $source
New-Item -ItemType Directory -Force -Path $WorkDirectory, $OutputDirectory | Out-Null
$workRoot = (Resolve-Path $WorkDirectory).Path
$outputRoot = (Resolve-Path $OutputDirectory).Path
$report = [ordered]@{
    schemaVersion = 1
    startedUtc = (Get-Date).ToUniversalTime().ToString('o')
    sourceIso = $source
    sourceSha256 = $sourceHash
    profile = $Profile
    imageIndex = $ImageIndex
    actions = @()
    status = 'started'
}

$mountedIso = $false
$mountWim = Join-Path $workRoot 'mounted-wim'
try {
    $disk = Mount-DiskImage -ImagePath $source -PassThru
    $mountedIso = $true
    $volume = $disk | Get-Volume | Where-Object DriveLetter | Select-Object -First 1
    if (-not $volume) { throw 'Could not determine mounted ISO drive letter.' }
    $isoRoot = $volume.DriveLetter + ':\'
    $installWim = Join-Path $isoRoot 'sources\install.wim'
    $installEsd = Join-Path $isoRoot 'sources\install.esd'
    $sourceImagePath = $null
    if (Test-Path -LiteralPath $installWim) {
        $sourceImagePath = $installWim
    }
    elseif (Test-Path -LiteralPath $installEsd) {
        $sourceImagePath = Join-Path $workRoot 'source-from-esd.wim'
        if (Test-Path -LiteralPath $sourceImagePath) { Remove-Item -LiteralPath $sourceImagePath -Force }
        Export-WindowsImage -SourceImagePath $installEsd -SourceIndex $ImageIndex -DestinationImagePath $sourceImagePath -CompressionType max -CheckIntegrity | Out-Null
        $ImageIndex = 1
        $report.actions += 'Converted selected ESD index to a temporary WIM for servicing.'
    }
    else {
        throw 'Source ISO must contain sources\install.wim or sources\install.esd.'
    }

    $images = @(Get-WindowsImage -ImagePath $sourceImagePath)
    $image = $images | Where-Object ImageIndex -eq $ImageIndex | Select-Object -First 1
    if (-not $image) {
        $available = ($images | ForEach-Object { "$($_.ImageIndex): $($_.ImageName)" }) -join '; '
        throw "Image index $ImageIndex not found. Available indexes: $available"
    }
    if ($image.Architecture -and $image.Architecture -notin @('Arm64', 12)) {
        throw "Selected image architecture '$($image.Architecture)' is not ARM64. Refusing to continue."
    }

    if (Test-Path -LiteralPath $mountWim) { Remove-Item -LiteralPath $mountWim -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $mountWim | Out-Null
    Mount-WindowsImage -ImagePath $sourceImagePath -Index $ImageIndex -Path $mountWim | Out-Null
    try {
        $inventory = [ordered]@{
            sourceImage = $image
            provisionedAppx = @(Get-AppxProvisionedPackage -Path $mountWim | Select-Object DisplayName, PackageName, Version)
            capabilities = @(Get-WindowsCapability -Path $mountWim | Select-Object Name, State)
            optionalFeatures = @(Get-WindowsOptionalFeature -Path $mountWim | Select-Object FeatureName, State)
            protectedCategories = @($policy.protectedFeatures)
            profilePolicy = $selectedProfile
        }
        Write-JsonFile -Path (Join-Path $outputRoot 'inventory.json') -Value $inventory

        if ($Profile -ne 'audit' -and -not $AcceptChanges) {
            throw "Profile '$Profile' requires -AcceptChanges. Inventory saved; no image changes were made."
        }
        if (@($selectedProfile.removeProvisionedAppx).Count -gt 0) {
            throw 'Non-empty AppX removal lists are disabled until each candidate has compatibility tests and rollback.'
        }
        $report.actions += 'Inventory completed.'
        $report.actions += 'No capabilities, optional features, drivers, services, or AppX packages were removed.'
        Dismount-WindowsImage -Path $mountWim -Discard | Out-Null
    }
    catch {
        $mounted = Get-WindowsImage -Mounted | Where-Object Path -eq $mountWim
        if ($mounted) { Dismount-WindowsImage -Path $mountWim -Discard | Out-Null }
        throw
    }

    if ($Profile -eq 'audit') {
        $report.status = 'audit-complete'
        $report.finishedUtc = (Get-Date).ToUniversalTime().ToString('o')
        Write-JsonFile -Path (Join-Path $outputRoot 'build-report.json') -Value $report
        Write-Host 'Audit complete. No bootable ISO was produced and the source image was not modified.'
        return
    }

    $content = Join-Path $workRoot 'iso-content'
    if (Test-Path -LiteralPath $content) { Remove-Item -LiteralPath $content -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $content | Out-Null
    Copy-Item -Path (Join-Path $isoRoot '*') -Destination $content -Recurse -Force

    $contentWim = Join-Path $content 'sources\install.wim'
    $contentEsd = Join-Path $content 'sources\install.esd'
    if (Test-Path -LiteralPath $contentEsd) { Remove-Item -LiteralPath $contentEsd -Force }
    $optimizedWim = Join-Path $workRoot 'install-optimized.wim'
    if (Test-Path -LiteralPath $optimizedWim) { Remove-Item -LiteralPath $optimizedWim -Force }
    Export-WindowsImage -SourceImagePath $sourceImagePath -SourceIndex $ImageIndex -DestinationImagePath $optimizedWim -CompressionType max -CheckIntegrity | Out-Null
    Copy-Item -LiteralPath $optimizedWim -Destination $contentWim -Force

    $oscdimg = Get-Command $OscdimgPath -ErrorAction SilentlyContinue
    if (-not $oscdimg) { throw 'oscdimg.exe not found. Install Windows ADK Deployment Tools or pass -OscdimgPath.' }
    # ARM64 Windows installation media is UEFI-based. Do not require the x86 BIOS
    # El Torito image (etfsboot.com), which may legitimately be absent on ARM64 media.
    $bootEtfs = Join-Path $content 'boot\etfsboot.com'
    $bootEfiCandidates = @(
        (Join-Path $content 'efi\microsoft\boot\efisys.bin'),
        (Join-Path $content 'efi\boot\efisys.bin')
    )
    $bootEfi = $bootEfiCandidates | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
    if (-not $bootEfi) {
        $efiRoot = Join-Path $content 'efi'
        if (Test-Path -LiteralPath $efiRoot) {
            $bootEfi = Get-ChildItem -LiteralPath $efiRoot -Filter 'efisys.bin' -File -Recurse |
                Select-Object -First 1 -ExpandProperty FullName
        }
    }
    if (-not $bootEfi) {
        throw 'ARM64 UEFI boot image efisys.bin was not found under efi\\. Refusing to create non-bootable media.'
    }

    $outputIso = Join-Path $outputRoot "Windows11-ARM64-$Profile.iso"
    if (Test-Path -LiteralPath $bootEtfs) {
        # Retain dual BIOS/UEFI boot only when the source actually provides both boot images.
        $bootData = "-bootdata:2#p0,e,b$bootEtfs#pEF,e,b$bootEfi"
    }
    else {
        # ARM64 UEFI-only media: platform ID EF.
        $bootData = "-bootdata:1#pEF,e,b$bootEfi"
    }
    & $oscdimg.Source -m -o -u2 -udfver102 $bootData $content $outputIso
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $outputIso)) {
        throw "oscdimg failed with exit code $LASTEXITCODE."
    }
    $report.status = 'iso-created-unvalidated'
    $report.outputIso = $outputIso
    $report.outputSha256 = Get-Sha256 -Path $outputIso
    $report.finishedUtc = (Get-Date).ToUniversalTime().ToString('o')
    Write-JsonFile -Path (Join-Path $outputRoot 'build-report.json') -Value $report
    Write-Host "Created ISO: $outputIso"
    Write-Warning 'ISO creation is not boot validation. Complete docs/TEST_PLAN.md before treating this image as usable.'
}
finally {
    if ($mountedIso) { Dismount-DiskImage -ImagePath $source -ErrorAction SilentlyContinue }
}
