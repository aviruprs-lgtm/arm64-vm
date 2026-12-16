# WinDroid XP-ARM64: Native ARM64 compatibility port

## Status and naming

This is a research/build specification, not a converted Windows XP image. Microsoft never shipped Windows XP for ARM64. The x86 XP kernel, HAL, boot loader, and drivers cannot be made ARM64 by changing PE headers, patching the ISO, or translating a few binaries.

The viable native-ARM64 route is a clean-room NT-compatible ARM64 operating system, using the experimental ARM64 ReactOS work as the kernel/boot foundation and an XP-era compatibility target for the user experience and APIs. The resulting system must be labelled **WinDroid XP-ARM64 (ReactOS-based, experimental)**, never "Microsoft Windows XP ARM64".

## Research findings (17 Dec 2026)

- QEMU TCG dynamically translates guest instructions to the host ISA; this is emulation, not conversion. QEMU documents x86 system emulation and its TCG translation architecture: https://www.qemu.org/docs/master/devel/tcg.html and https://qemu.readthedocs.io/en/v10.1.5/about/emulation.html
- ReactOS targets the Windows NT family, including XP-era applications, but its official architecture page describes its kernel as NT 5.2 and x86/x64: https://reactos.org/architecture/
- An experimental ReactOS ARM64 port was reported booting under QEMU in May 2026. It requires UEFI and GICv2/GICv3 on Armv8-A+: https://www.phoronix.com/news/ReactOS-On-ARM64-Experiment
- The ARM64 work has continued in a contributor fork and community prebuilds exist. Example prebuild repository: https://github.com/kero990/reactos-arm64-prebuild . The latest release asset must be checked for provenance and freshness at build time; it is not an official ReactOS release.
- ReactOS is alpha-quality and is not a stable XP replacement. Its upstream project explicitly warns about bugs and possible data loss: https://github.com/reactos/reactos

### Available ARM64 boot image for bring-up (not Windows XP)

A community-built experimental ReactOS ARM64 live image is available from:
https://github.com/kero990/reactos-arm64-prebuild/releases

The inspected release is `arm64-202607311230-c1f88eb2` (published 2 Aug 2026):
- `livecd.iso`: 197,773,312 bytes; SHA-256 `0f6209f55f45d2bb90825c0f46316eb7f47af9f5603e0684e472edc3929884f8`
- `bootcd.iso`: 260,550,656 bytes; SHA-256 `30afb67afafd3975c1ac51dd60a506352aff04b580ef94a1b2afffd49c45107a`

These are third-party community prebuilds, not official ReactOS releases. The inspected build is several months old relative to this plan date; the build pipeline must query the release endpoint at runtime and verify the asset digest before use. The live image is the safer first boot test because it avoids writing an experimental installer to a persistent disk.

## Proposed architecture

### Layer 1 — Native ARM64 boot and kernel
Use the ARM64 ReactOS port as the starting point, not XP's x86 kernel. Build for AArch64/ARMv8-A with UEFI, GICv3, timer, interrupt controller, MMU, memory manager, scheduler, exception/unwind, and syscall support. Keep this layer free of Microsoft XP binaries and leaked source.

### Layer 2 — XP-era NT compatibility profile
Create an explicit NT 5.1 compatibility profile in user mode:
- Version reporting and application compatibility shims, where legally and technically appropriate.
- XP-era Win32 API behaviour and common system DLL exports.
- Registry defaults, services, control-panel applets, classic shell conventions, and legacy filesystem semantics.
- A test suite for API behaviour, installer assumptions, process/thread semantics, GDI, COM, networking, and common XP-era application dependencies.

Do not claim full NT 5.1 kernel equivalence. ReactOS currently tracks NT 5.2, and compatibility must be measured per API and application.

### Layer 3 — x86 application compatibility on ARM64
A native ARM64 kernel does not execute x86 XP applications by itself. Add a separate user-mode x86 translation layer (evaluate FEX first; evaluate Box86/Box64 only if the target ABI and OS integration support it). Translation must preserve x86 calling conventions, exception behaviour, TLS, atomics, system calls, and thunking between 32-bit apps and 64-bit ARM64 system libraries. Kernel-mode x86 drivers are out of scope; they cannot be safely translated as ordinary user-mode applications.

### Layer 4 — XP visual shell
Build a clean-room classic desktop theme: Start menu, taskbar, Explorer-like file manager, Control Panel, desktop icons, system sounds and visual style. Do not extract or redistribute copyrighted XP binaries, themes, icons, sounds, fonts, or other assets from the user's ISO. Allow the user to provide licensed assets separately only where the relevant licence permits.

### Layer 5 — WinDroid/QEMU integration
Target the Galaxy Tab A9+ ARM64 guest:
- QEMU `qemu-system-aarch64`, `-M virt,gic-version=3`, UEFI AArch64 firmware, RAMFB initially, USB keyboard/tablet, and a persistent qcow2 disk.
- Run the guest as ARM64 on ARM64. This avoids x86 system emulation for the OS itself.
- Use a separate VM directory, firmware variable store, disk, logs, QMP socket, and VNC socket. Never reuse or overwrite the Windows 11 VM disk.
- Expose ISO download/import and disk creation through Android Storage Access Framework. Keep all build and VM data on tablet storage.
- Default to a small RAM profile suitable for an 8 GB tablet; do not allocate all physical RAM to the guest.

## Build pipeline

1. Pin an exact ARM64 ReactOS source commit and record its licence/provenance.
2. Build on an ARM64 Linux CI runner using the upstream build system and Clang toolchain. Do not download unverified prebuilt executables as a substitute for a source build.
3. Produce bootcd/livecd ISO, retain complete build logs, checksums, toolchain manifest, and source commit.
4. Boot the ISO under QEMU AArch64 with UEFI + GICv3. A successful build is not a successful boot.
5. Verify serial/debug output, UEFI handoff, kernel entry, memory manager, scheduler, basic console/desktop, input, storage, and shutdown in separate test stages.
6. Add XP-era shell/API work only after the ARM64 kernel boots reproducibly.
7. Add x86 app translation only after native ARM64 system libraries and process ABI are stable.
8. Integrate into WinDroid as a separate OS profile; preserve Windows 11 ARM64 unchanged.

## Acceptance gates

- **Gate A — reproducible ARM64 image:** source commit and build manifest pinned; ISO checksum recorded.
- **Gate B — QEMU boot:** reaches kernel and remains alive; capture serial log and screenshot.
- **Gate C — usable desktop:** shell, input, storage, and clean shutdown work.
- **Gate D — XP compatibility:** publish per-application and per-API test results. No blanket "XP compatible" claim without test coverage.
- **Gate E — x86 apps:** at least a small suite of known XP-era 32-bit applications launches and passes basic functional tests under translation.
- **Gate F — tablet performance:** measure boot time, idle RAM, CPU use, storage I/O, and thermal behaviour on the Galaxy Tab A9+.

## Explicit non-goals

- Do not patch x86 XP kernel binaries into ARM64 PE files.
- Do not relabel an x86 ISO as ARM64.
- Do not mix XP x86 kernel drivers with the ARM64 kernel.
- Do not use Windows XP leaked source code. ReactOS requires clean-room development and rejects contributions based on proprietary leaked Microsoft source.
- Do not claim this is genuine Microsoft Windows XP. It is an ARM64 NT-compatible reimplementation with an XP compatibility target and classic XP-style shell.

## Immediate next engineering task

Create an isolated `XpArm64Vm` runtime in WinDroid using the pinned ReactOS ARM64 livecd image as the first bootable base. It must have independent storage/firmware/socket paths and must not call Windows 11 unattended setup routines. First objective is a repeatable ARM64 QEMU boot on the tablet; XP shell/API compatibility comes later.
