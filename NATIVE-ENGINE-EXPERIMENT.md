# WinDroid Native Engine experiment

## Goal

Provide an Android-native QEMU execution path for WinDroid while preserving the existing Alpine + PRoot engine as a fallback. This work remains isolated on the `windroid-native-engine` branch; the stable `windroid11-build` branch is unchanged.

## Pinned build inputs

- QEMU: 11.2.0
- Android integration and JNI executor: [rhn-1k/QubeVM](https://github.com/rhn-1k/QubeVM), pinned to commit `d0e26e98edc79a9862e8044781c0e9e1e0a5b062`
- Pane app source: [jherobred/Windows11-On-Mobile](https://github.com/jherobred/Windows11-On-Mobile), pinned to commit `4dde754cc6d1f1992f083317fe3dc6eb68e1d7d0`
- Android NDK: r30
- Native host ABI: `arm64-v8a`
- Guest targets: `aarch64-softmmu`, `x86_64-softmmu`
- Native library API target: Android 11 / API 30 (QubeVM's supported baseline)
- APK minSdk: API 26; native backend is selected only on ARM64 Android API 30+, older API levels retain the PRoot path.
- Acceleration: TCG only; KVM explicitly disabled.
- Experimental APK package ID: `com.windroid.eleven.experimental` so it can be installed alongside the stable WinDroid app.

## Runtime integration

The experimental APK packages QubeVM's Android-native QEMU shared libraries and JNI executor. WinDroid calls the native bridge from its foreground VM service, using the existing VNC/RFB display and QMP control sockets. UEFI firmware is copied from the installed QEMU utility root to an Android-visible app directory before native launch.

The Alpine/PRoot installation remains in place for utilities such as `qemu-img` and `xorriso`, and as a fallback when the native backend is unavailable. On API 26-29 or non-ARM64 hosts, the native backend is not selected.

## Acceptance gates

1. CI builds and verifies ARM64 ELF shared libraries for both guest targets.
2. CI builds and signs the experimental APK with the JNI bridge and native dependencies packaged.
3. Verify JNI library loading and boot an ARM64 Linux guest on an Android 11+ ARM64 device.
4. Boot Windows 11 IoT ARM64 using the same VM settings and disk image as the stable build.
5. Compare startup time, CPU load, RAM, thermal behaviour, graphics responsiveness, and stability against the PRoot/QEMU engine on the same device.
6. Keep the native engine experimental until on-device tests pass; stable WinDroid remains unchanged.

## Performance expectations

This removes Alpine's QEMU package installation from the VM launch path and avoids running the VM emulator under PRoot. It does **not** remove QEMU TCG translation. Without usable KVM, Gunyah, or another supported host accelerator, the guest CPU still runs through software translation. A measurable performance gain is not assumed until the same-device benchmark is completed.

## Licensing and provenance

The build uses QEMU (GPL-2.0-or-later) and the QubeVM Android integration (GPL-3.0). Preserve their license notices and corresponding source/build modifications when redistributing the experimental APK. No native binaries from the uploaded AgentVM or iDroid APKs are copied into this branch.
