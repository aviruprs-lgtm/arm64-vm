# WinDroid XP-ARM64 — Project status

Updated: 2026-12-19

## Current stage
**Native ARM64 NT base source-build pipeline committed; build not yet executed.**

## Evidence
- Main-branch workflow: `.github/workflows/build-xp-arm64.yml`
- Development branch: `windroid11-build`
- Source target: `ahmedarif193/reactos` (experimental ARM64 port)
- Native runner: `ubuntu-24.04-arm`
- Build commands: `./configure.sh --clang -a arm64 --release`, `ninja`, `ninja bootcd`, `ninja livecd`
- Expected outputs: `bootcd.iso`, `livecd.iso`, source manifest and SHA-256 file
- The GitHub connector did not report a workflow run for the commits created in this session. The build has therefore **not** been represented as successful. Open Actions → “Build native ARM64 NT base” → Run workflow to start it if automatic push execution is disabled for this repository.

## Existing WinDroid integration
- Isolated VM runtime: `patches/XpArm64Vm.kt`
- Isolated foreground QEMU service: `patches/XpArm64Service.kt`
- VNC screen: `patches/XpArm64Screen.kt`
- QEMU boot order now prioritizes the live CD before the empty data disk.
- The runtime downloads a release asset only after validating the GitHub-published SHA-256 digest.
- Windows 11 VM storage/firmware remain separate.

## Not yet complete
1. Execute and inspect the ARM64 source build.
2. Boot the resulting live ISO under QEMU AArch64; retain serial log and screenshot.
3. Verify input, storage, networking, shutdown and persistent installation.
4. Build an NT 5.1 compatibility test corpus; ReactOS's current NT 5.2 lineage is not proof of XP compatibility.
5. Integrate and test 32-bit x86 user-mode translation separately; no x86 kernel drivers.
6. Implement the clean-room XP-era shell and APIs, then test on the Galaxy Tab A9+.

## Product identity
This is a clean-room ARM64 NT-compatible OS with an XP compatibility target and XP-era shell. It is not a Microsoft Windows XP ARM64 release, and no Microsoft XP source or binaries are being recompiled.
