# WinDroid XP-ARM64: Native ARM64 compatibility port

## Status and engineering decision

**The target is technically achievable as a native ARM64 XP-compatible operating system, but it is a port/reimplementation project, not an ISO conversion.** A 32-bit x86 XP kernel image cannot execute as an ARM64 kernel merely by changing headers or translating isolated files. The architecture-dependent kernel, HAL, boot path, interrupt handling, memory manager, context switching, system-call entry, and drivers must be ported or replaced.

Microsoft did not publish an ARM64 edition or a public XP source tree/toolchain. Therefore, we cannot honestly claim to have recompiled Microsoft's original XP kernel. The viable clean-room route is to port an NT-compatible implementation to ARM64, then implement and test XP/NT 5.1 behaviour at the kernel, Win32, service, registry, installer, and shell boundaries. This is a substantial engineering programme; the ReactOS ARM64 image already integrated in WinDroid is only the bring-up baseline.

The product target is **WinDroid XP-ARM64**: a native AArch64 OS/kernel with an explicitly measured XP compatibility profile and a clean-room XP-era desktop. Do not describe it as a Microsoft-supplied Windows XP ARM64 release.

## Research findings (17 Dec 2026)

- QEMU TCG dynamically translates guest instructions to the host ISA; this is emulation, not conversion. QEMU documents x86 system emulation and its TCG translation architecture: https://www.qemu.org/docs/master/devel/tcg.html and https://qemu.readthedocs.io/en/v10.1.5/about/emulation.html
- ReactOS targets the Windows NT family, including XP-era applications. Its architecture page describes the kernel as NT 5.2 and x86/x64, so an ARM64 port plus a deliberate NT 5.1 compatibility effort is required: https://reactos.org/architecture/
- ReactOS's current GitHub Actions workflow includes ARM64 MSVC build jobs and compiles a subset of ARM64 applications/control-panel modules. This is evidence of architecture build infrastructure, not proof that the whole OS is stable on ARM64: https://github.com/reactos/reactos/blob/master/.github/workflows/build.yml
- The experimental ARM64 work is maintained in the contributor source fork used by the community prebuild pipeline (`ahmedarif193/reactos`); the prebuild repository documents its source provenance and native ARM64 runner: https://github.com/kero990/reactos-arm64-prebuild
- A ReactOS ARM64 + FEX demonstration has run an x86-64 Windows game on ARM hardware. This proves a promising user-mode translation stack, but does not prove 32-bit XP application compatibility or x86 kernel-driver support: https://www.phoronix.com/news/ReactOS-FEX-ARM64-Stacking
- LiberNT is another ReactOS-derived project with ARM64 as a target, but its stated compatibility target is Windows 11, so it is not the primary base for an XP/NT 5.1 compatibility objective: https://github.com/masscollaborationlabs/LiberNT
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

### Layer 2 — NT 5.1 / Windows XP compatibility work
Treat XP compatibility as a compatibility target across the OS, not merely a desktop theme. Establish a baseline test corpus from clean-room tests and public SDK/WDK documentation. Implement and track gaps in:
- NT 5.1 version/feature contracts and application compatibility behaviour (do not rely on version-string spoofing alone).
- XP-era Win32 API behaviour and common system DLL exports.
- Registry defaults, services, control-panel applets, classic shell conventions, installer assumptions, and legacy filesystem semantics.
- Process/thread, object, synchronization, exception, GDI, USER, COM, RPC, networking, and service-control behaviour.
- A compatibility matrix with test evidence for each API and application.

Create an explicit NT 5.1 compatibility profile in user mode:
- Version reporting and application compatibility shims, where legally and technically appropriate.
- XP-era Win32 API behaviour and common system DLL exports.
- Registry defaults, services, control-panel applets, classic shell conventions, and legacy filesystem semantics.
- A test suite for API behaviour, installer assumptions, process/thread semantics, GDI, COM, networking, and common XP-era application dependencies.

Do not claim full NT 5.1 kernel equivalence. ReactOS currently tracks NT 5.2, and compatibility must be measured per API and application.

### Layer 3 — x86 application compatibility on ARM64
A native ARM64 kernel does not execute x86 XP applications by itself. Evaluate the demonstrated ReactOS ARM64 + FEX integration first. Treat it as an experimental user-mode translation layer, and prove 32-bit x86 support separately; the public demonstration establishes x86-64 user-mode execution, not complete XP 32-bit compatibility. Evaluate Box86/Box64 only if the target ABI and OS integration support them. Translation must preserve x86 calling conventions, exception behaviour, TLS, atomics, system calls, and thunking between 32-bit apps and 64-bit ARM64 system libraries. Kernel-mode x86 drivers are out of scope; they cannot be safely translated as ordinary user-mode applications.

### Layer 4 — XP visual shell
Build a clean-room classic desktop theme: Start menu, taskbar, Explorer-like file manager, Control Panel, desktop icons, system sounds and visual style. Do not extract or redistribute copyrighted XP binaries, themes, icons, sounds, fonts, or other assets from the user's ISO. Allow the user to provide licensed assets separately only where the relevant licence permits.

### Layer 5 — WinDroid/QEMU integration
Target the Galaxy Tab A9+ ARM64 guest:
- QEMU `qemu-system-aarch64`, `-M virt,gic-version=3`, UEFI AArch64 firmware, RAMFB initially, USB keyboard/tablet, and a persistent qcow2 disk.
- Run the guest as ARM64 on ARM64. This avoids x86 system emulation for the OS itself.
- Use a separate VM directory, firmware variable store, disk, logs, QMP socket, and VNC socket. Never reuse or overwrite the Windows 11 VM disk.
- Expose ISO download/import and disk creation through Android Storage Access Framework. Keep all build and VM data on tablet storage.
- Default to a small RAM profile suitable for an 8 GB tablet; do not allocate all physical RAM to the guest.

## Build pipeline and implementation sequence

1. **Source/provenance:** pin the exact `ahmedarif193/reactos` ARM64 source commit used by the prebuild pipeline. Record upstream commit, licence, toolchain, and every local patch. Keep all work clean-room; do not use leaked Microsoft source.
2. **Reproducible native build:** build from source on an ARM64 Linux runner with the matching Clang/RosBE toolchain. The community ISO is a bootstrap/reference artifact, not the final product. Retain build logs, manifest, and checksums.
3. **Kernel bring-up:** boot UEFI + GICv3 under QEMU AArch64. Validate exception vectors, context switch, timers, SMP, MMU, memory manager, syscalls, scheduler, and kernel debugging before attempting a full desktop.
4. **HAL and device model:** add/verify virtio block, network, input, framebuffer/display, USB, RTC, and clean shutdown. Keep tablet-specific acceleration as a separate later milestone.
5. **NT 5.1 compatibility:** build a machine-readable API/behaviour matrix and implement compatibility gaps incrementally. Do not treat `GetVersionEx` spoofing or an XP theme as OS compatibility.
6. **x86 user-mode:** integrate FEX only after the ARM64 process ABI is stable. First prove a trivial 32-bit PE app, then Win32 GUI, then a curated XP application suite. Do not promise legacy kernel drivers.
7. **XP-era desktop:** implement a clean-room shell and control panel using original assets. Keep UI work independent of kernel milestones.
8. **WinDroid integration:** keep the XP-ARM64 VM, firmware, disk, logs, QMP, and VNC paths isolated from Windows 11. The current APK's ReactOS profile is a boot test harness, not a completed XP port.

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

## Immediate next engineering tasks

1. Replace the runtime's moving `latest` release dependency with a pinned, reproducible source/build manifest and a verified bootstrap image.
2. Add a source-build workflow for the ARM64 ReactOS contributor branch, retaining the exact source commit and build logs.
3. Add automated QEMU boot tests that distinguish firmware handoff, kernel entry, desktop readiness, and shutdown; an APK build or VNC socket alone is not a boot test.
4. Start the NT 5.1 compatibility test corpus and the 32-bit PE/FEX proof-of-concept as separate workstreams.
5. Only then claim an XP-compatible ARM64 build, and publish the exact tests it passes.
