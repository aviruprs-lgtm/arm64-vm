# WinDroid Test Lab VM

This is a disposable Ubuntu 24.04 x86_64 QEMU test appliance for inspecting guest images and reproducing boot/configuration problems outside Android.

## Included
- QEMU system emulators for x86 and Arm guests (TCG software emulation; no KVM is assumed).
- QEMU image utilities, OVMF, SeaBIOS, xorriso, genisoimage, ADB and basic inspection tools.
- `windroid-smoke-tests` for recording APK metadata and checking ISO/WIM/ESD file signatures and QEMU availability.

## Login
Local console account: `windroid`
Initial password: `windroid-lab`

Change the password immediately after first login with `passwd`. This appliance is for temporary testing only; do not expose SSH or other services to the public internet.

## Start the VM
Download and extract the GitHub Actions artifact. On a Linux host with QEMU installed:

```sh
qemu-system-x86_64 -enable-kvm -m 4096 -smp 4 \
  -drive file=windroid-test-lab.qcow2,format=qcow2,if=virtio \
  -nic user,model=virtio-net-pci -display gtk
```

If the host has no KVM, remove `-enable-kvm`; boot will be slower. The QCOW2 virtual disk is dynamically allocated with a 24 GiB virtual capacity.

Inside the VM:
- Put APKs in `/opt/windroid-test-lab/images/`.
- Put Windows ISO/WIM/ESD images in the same directory.
- Run `windroid-smoke-tests /opt/windroid-test-lab/images`.
- Results and logs are written to `/opt/windroid-test-lab/results` and `/opt/windroid-test-lab/logs`.

## Important limitations
This is a Linux-based QEMU lab, not an Android device emulator. It can inspect WinDroid artifacts, validate QEMU availability and exercise guest boot paths where compatible firmware and licensed guest media are supplied. It cannot certify Android SAF picker behavior, Android permissions, Android-native QEMU integration, APK installation on Android, GPU acceleration, or real-device performance. An x86_64 host also emulates AArch64 guests using TCG; that is useful for functional diagnostics but not representative of Android ARM64 performance.

Windows XP x86 tests should use a legitimate XP x86 ISO and a SeaBIOS + IDE configuration. Windows 11 ARM64 requires AArch64 QEMU, UEFI firmware, and a valid ARM64 image. The test script does not bypass Windows activation or product-key checks.
