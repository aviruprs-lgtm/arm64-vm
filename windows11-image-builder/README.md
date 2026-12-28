# Windows 11 Minimal ARM64 Image Builder

A conservative, reproducible builder for Windows 11 ARM64 installation media with two deployment targets:

- **Native ARM64** — physical ARM64 PCs and tablets.
- **WinDroid** — ARM64 Windows guests under QEMU on Android.

The goal is the smallest practical image without sacrificing the Windows desktop, servicing, security, recovery, networking, storage, audio, graphics, or application compatibility. Final size depends on the licensed source image, selected index, languages, updates, and optional capabilities.

## Status

**Foundation stage.** Scripts and safeguards are being established. No Windows ISO has been built or tested by this repository yet. A licensed ARM64 source ISO and a Windows build host are required to produce installation media.

## Safety-first design

The builder does not remove Windows packages by wildcard, disable Defender, remove the Store, strip Win32/ARM64 compatibility, disable Windows Update, or remove recovery and boot components. It starts with an audit and requires explicit opt-in for cleanup. The initial allowlists are intentionally empty: this avoids applying an untested debloat list to editions that may already have removed consumer components.

The source ISO is not included. Obtain it through Microsoft's licensed channels. Do not upload or redistribute Microsoft's ISO, install.wim, or extracted copyrighted payloads through this repository or GitHub Actions artifacts.

## Profiles

| Profile | Intended target | Policy |
|---|---|---|
| native-arm64 | Physical ARM64 hardware | Keep hardware support and servicing |
| windroid | QEMU ARM64 guest on Android | Keep virtual-device and OS compatibility components |
| balanced | General ARM64 use | Conservative baseline |
| audit | Any target | Inventory only; no image changes |

All profiles preserve the Windows shell/UI, Explorer, Settings, servicing stack, Windows Update, Defender, Store infrastructure, Win32/ARM64 support, networking, storage, audio, graphics, recovery, and boot files. Exact availability depends on the source edition.

## Requirements

- Licensed Windows 11 ARM64 ISO. IoT Enterprise LTSC 2024 ARM64 is the preferred starting point where your license and acquisition channel permit it.
- Windows build host with Administrator rights and DISM.
- Windows ADK Deployment Tools (oscdimg.exe) to rebuild bootable ISO media.
- Several times the source WIM size in free disk space.
- PowerShell 7 recommended.

## Quick start

Run PowerShell as Administrator:

    Set-ExecutionPolicy -Scope Process Bypass
    .\Build-Windows11Arm64.ps1 -SourceIso C:\ISO\Windows11-ARM64.iso -Profile audit

Review output/inventory.json and output/build-report.json. To create a baseline image:

    .\Build-Windows11Arm64.ps1 -SourceIso C:\ISO\Windows11-ARM64.iso -Profile windroid -AcceptChanges

The script never downloads Windows or bypasses activation. It writes working files under work/ and output media under output/.

## Important limitations

- This is an image servicing/build toolkit, not an Android Windows emulator.
- It does not create ARM64 media from an x64 ISO.
- It cannot guarantee that every physical ARM64 device has drivers in the source image.
- QEMU performance depends on CPU, KVM availability, memory, storage, and graphics acceleration. A smaller ISO does not itself make emulation fast.
- The WinDroid profile does not remove drivers or Windows subsystems to chase a smaller file.
- Activation and licensing remain Microsoft's responsibility.

## Repository layout

- Build-Windows11Arm64.ps1 — guarded image servicing and ISO reconstruction.
- profiles/profiles.json — profile policy and protected components.
- docs/COMPONENT_POLICY.md — what may and may not be removed.
- docs/TEST_PLAN.md — verification matrix for native and QEMU guests.
- docs/BUILD_GUIDE.md — source media, prerequisites, and manual workflow.

## Legal

Windows is proprietary software owned by Microsoft. This project contains scripts and documentation only. Users must supply media they are licensed to use and comply with applicable Microsoft terms.
