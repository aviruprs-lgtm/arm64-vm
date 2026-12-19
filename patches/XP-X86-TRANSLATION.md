# Genuine Windows XP x86 on an ARM64 Android host

## Implementation target

This mode boots the user's own Microsoft Windows XP x86 installation ISO as an x86 PC guest. QEMU system-mode TCG performs dynamic binary translation from x86 guest instructions to the ARM64 host instruction set at runtime. The XP kernel, HAL, and drivers remain the original x86 binaries inside the guest; this is not a native ARM64 XP kernel port and must not be described as one.

## VM profile

- QEMU executable: qemu-system-i386 (AArch64-host build)
- Machine: PC / i440FX
- CPU: Pentium III
- Initial memory: 1 GiB
- Initial vCPU count: 1, prioritising XP installer/HAL compatibility
- Storage: separate 16 GiB qcow2 IDE disk
- Optical drive: user-selected XP ISO, read-only
- Network: RTL8139
- Display/input: standard VGA and QEMU VNC with the app's input bridge
- Accelerator: TCG multi-thread mode; ARM KVM cannot accelerate an x86 guest

## Android VM performance

The existing Windows 11 guest is ARM64 on an ARM64 host. The build's KVM preference probes whether the app can open /dev/kvm. If accessible, QEMU uses KVM with the host CPU; otherwise it uses multi-threaded TCG. The Android kernel/device must expose KVM for hardware acceleration to be possible. The app must report which path it selected and must never label TCG as hardware accelerated.

The x86 XP guest cannot use ARM KVM. Its performance depends on QEMU's x86-to-ARM64 TCG translation, host CPU throughput, and guest device configuration. XP is much lighter than Windows 11, but near-native x86 speed is not promised.

## Acceptance gates

1. APK compiles and its signature verifies.
2. XP ISO picker imports a complete ISO and validates the ISO9660 primary volume descriptor.
3. QEMU starts and reports the x86 system machine.
4. The XP text-mode installer boots from CD and sees the IDE virtual disk.
5. XP installation completes, reboots from disk, and reaches the desktop.
6. Record measured boot time, responsiveness, host CPU load, and thermal behaviour on the target Android device.

No success claim should be made for gates 4-6 until actually tested. Keep the Windows 11 and XP disk/firmware/socket directories separate.
