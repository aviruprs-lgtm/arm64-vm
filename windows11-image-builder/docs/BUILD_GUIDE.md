# Build guide

## 1. Source media

Use a genuine, licensed Windows 11 ARM64 ISO. Prefer Windows 11 IoT Enterprise LTSC 2024 ARM64 where your license and acquisition channel permit it. Confirm that the ISO actually contains ARM64 images; do not assume architecture from its filename.

This repository does not host Windows binaries, fetch unofficial images, modify activation, or distribute Microsoft payloads.

## 2. Host prerequisites

- Run PowerShell elevated.
- Install Windows ADK Deployment Tools and ensure oscdimg.exe is on PATH (or pass its full path to the script).
- Ensure enough free space for the extracted ISO, mounted WIM, exported WIM, and output ISO.
- Close tools that may hold files under the work directory.

## 3. Inspect the source

Mount or extract the ISO, then inspect WIM indexes:

    Get-WindowsImage -ImagePath .\sources\install.wim

The builder accepts either install.wim or install.esd. For ESD media it exports the selected ESD index to a temporary WIM before mounting and servicing. The output ISO contains the selected image as install.wim.

## 4. Run audit first

    .\Build-Windows11Arm64.ps1 -SourceIso C:\ISO\Windows11-ARM64.iso -Profile audit

Review output/inventory.json and output/build-report.json.

## 5. Build a profile

    .\Build-Windows11Arm64.ps1 -SourceIso C:\ISO\Windows11-ARM64.iso -Profile windroid -AcceptChanges

Current profiles intentionally do not remove Windows capabilities, optional features, drivers, or provisioned apps. The script exports a clean WIM and reconstructs bootable ISO media. This may reduce or increase ISO size depending on source layout and compression.

## 6. Verify

Use TEST_PLAN.md. Boot the resulting ISO in a disposable VM before using it on physical hardware. Keep the original source ISO and never overwrite it.

## Known gaps

- No hosted GitHub Actions job can manufacture the image without the user's licensed source ISO.
- ISO creation requires Windows ADK oscdimg.exe. ARM64 output uses UEFI boot media; a BIOS boot image is optional and is included only when present.
- ARM64 physical-device driver coverage cannot be proven by static CI.
- QEMU guest acceptance requires an actual ARM64 QEMU run and must be reported separately from script validation.
