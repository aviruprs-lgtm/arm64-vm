# WinDroid Native Engine experiment

## Goal

Build a native Android ARM64 QEMU backend independently of the existing Alpine + PRoot engine. This branch is experimental and does not replace the working `windroid11-build` branch.

## Build provenance

- QEMU: 11.2.0
- Android build integration: [rhn-1k/QubeVM](https://github.com/rhn-1k/QubeVM), pinned to commit `d0e26e98edc79a9862e8044781c0e9e1e0a5b062`
- Android NDK: r30
- Host ABI: `arm64-v8a`
- Guest targets: `aarch64-softmmu`, `x86_64-softmmu`
- Android API target: 26, lowered from QubeVM's default API 30 to match WinDroid's minSdk 26; device compatibility must be tested.
- Acceleration: TCG only; KVM explicitly disabled.
- Build output: GitHub Actions artifact `WinDroid-Native-QEMU-ARM64-experimental`

## Why this is a separate branch

The current WinDroid engine invokes QEMU as an executable inside Alpine through PRoot. QubeVM builds QEMU as Android-native shared libraries and provides a JNI executor, Android compatibility hooks, and display integration.

A native QEMU shared library is not interchangeable with the existing `qemu-system-aarch64` executable. It must be invoked through a compatible JNI bridge, and QEMU's Android compatibility hooks, dependencies, firmware paths, storage paths, input, and display lifecycle must be integrated. This first milestone builds and validates the native libraries without changing the existing Windows VM launch path.

## Acceptance gates

1. CI produces AArch64 ELF shared libraries and verifies both ARM64 guest-system targets.
2. Inspect all required shared-library dependencies and confirm 16 KB page alignment.
3. Integrate a WinDroid-owned JNI bridge and QEMU lifecycle controller.
4. Smoke-test booting an ARM64 Linux guest on Android before trying Windows 11 IoT.
5. Compare boot time, CPU load, RAM, thermal behaviour, graphics responsiveness, and stability against the current PRoot/QEMU engine on the same device and VM settings.
6. Only make the native engine the default after successful device testing. Keep the PRoot engine as rollback fallback.

## Performance expectations

This removes the Alpine package installation and PRoot process-launch layer from the VM path. It does **not** remove QEMU TCG translation, and therefore does not guarantee a large guest CPU performance improvement. Windows ARM64 on an ARM64 host still requires a VM monitor and virtual devices; without usable KVM/Gunyah/other host acceleration, TCG remains software emulation.

## Licensing

The build uses QEMU (GPL-2.0) and the QubeVM Android build integration (GPL-3.0). Before distributing a combined APK, preserve all applicable notices and provide the corresponding source and build modifications required by those licenses. No binaries from the uploaded AgentVM or iDroid APKs are copied into this branch.
