# WinDroid Windows VM

ARM64 Windows 11 virtual machine for Android, adapted from the MIT-licensed Pane project by Jhems Robert B. Reduta.

This port uses QEMU AArch64 under Alpine Linux/proot, EDK2 UEFI, a qcow2 virtual disk, a VNC display/input path, and unattended Windows Setup. The Windows ISO is supplied by the user and remains unmodified.

Important limits:
- QEMU uses software translation (TCG) on stock, unrooted devices; expect slow setup and desktop response.
- The Snapdragon 695 is substantially below the upstream project's recommended Snapdragon 8 Gen 2 class.
- A complete Windows install on a physical Galaxy Tab A9+ has not been verified by this build.
- Keep at least 35 GB free. The app downloads its QEMU environment on first setup.
- This app does not contain a Windows ISO or license.

Upstream: https://github.com/jherobred/Windows11-On-Mobile
Upstream release: v0.1.2
Original license: MIT. QEMU is GPL-2.0; proot is GPL-2.0; libtalloc is LGPL-3.0; NetKVM driver is BSD-3-Clause. See upstream notices and bundled driver license.

Build target: `gradle --no-daemon :app:assembleDebug` from this directory.

Dependency resolution uses a Central mirror with Maven Central fallback.

Notification icon uses the Android platform resource to keep the port self-contained.
