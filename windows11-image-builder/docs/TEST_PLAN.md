# Acceptance and test plan

A script passing CI is not proof that Windows boots. Track script validation, image validation, and device validation separately.

## Static/script checks

- [ ] PowerShell parser reports no syntax errors.
- [ ] Profile JSON parses and all required protected categories are present.
- [ ] Unknown profile names fail closed.
- [ ] Missing source ISO, missing install.wim, missing ADK tool, and insufficient privileges produce clear errors.
- [ ] Audit mode makes no modifications to the mounted image.
- [ ] No wildcard package, capability, feature, driver, or service removal is performed.
- [ ] Source ISO is never overwritten.
- [ ] Build report records source hash, selected index, profile, actions, output path, and final hash.

## Windows image checks

- [ ] DISM reports image health.
- [ ] Image boots through UEFI.
- [ ] OOBE/sign-in completes.
- [ ] Desktop, Start menu, taskbar, Explorer, Settings and search open.
- [ ] Device Manager has no unexplained critical devices.
- [ ] Network, Wi-Fi, Bluetooth, USB, storage, display, audio and graphics work where hardware supports them.
- [ ] Windows Update scans and installs an applicable update.
- [ ] Defender opens and updates.
- [ ] Store/app deployment infrastructure remains functional.
- [ ] Recovery environment is present and can be invoked.
- [ ] ARM64 applications run; x64 emulation is tested on supported Windows on ARM hardware.
- [ ] A cumulative update can be applied after image creation.

## Native ARM64 matrix

Record exact device model, firmware, RAM, storage, driver state, Windows edition/build, and evidence. Do not claim universal device compatibility based on one board.

## WinDroid/QEMU matrix

Record QEMU version, machine type, CPU model, acceleration mode (TCG/KVM), RAM, vCPU count, graphics backend, storage backend, and guest build. Test boot, display, input, storage, networking, suspend/resume if supported, and sustained stability.

## Release gate

A profile is not tested until the relevant image and device matrix has evidence. Publish limitations and known failures. Never label a build stable based only on PowerShell/JSON checks.
