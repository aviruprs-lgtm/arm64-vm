# Component policy

## Non-negotiable protected components

The builder must preserve:

1. **User interface:** Explorer, desktop shell, Start menu, taskbar, Settings, search/shell dependencies, accessibility framework, and sign-in experience.
2. **Servicing:** servicing stack, component store (WinSxS), CBS, DISM servicing metadata, cumulative update prerequisites, and Windows Update.
3. **Security:** Microsoft Defender platform, Windows Firewall, security center dependencies, and secure boot support where supplied by the image.
4. **Recovery and boot:** Windows Recovery Environment, boot manager, EFI boot files, BCD, setup dependencies, and reset/recovery prerequisites.
5. **Compatibility:** ARM64 native execution, Microsoft-supplied x64 emulation components, Win32 subsystem, required .NET components, and app deployment infrastructure.
6. **Hardware:** ACPI, PCI, USB, storage, display, graphics, audio, networking, Wi-Fi and Bluetooth driver frameworks. Do not assume a driver is unused because it is absent from the build machine.
7. **App platform:** Store infrastructure, AppX deployment services, licensing dependencies, and framework packages.

## Permitted optimization approach

- Inventory packages, capabilities, optional features, languages, and image metadata first.
- Remove only individually named, documented, nonessential provisioned consumer apps after a profile explicitly opts in.
- Never use wildcard package removal or broad regex deletion.
- Keep an audit log of every package considered and action taken.
- Export/rebuild the image using DISM rather than editing WIM internals.
- Compare final media against source and run the acceptance plan.

## Current implementation boundary

All profiles initially have an empty removal allowlist. This is intentional: IoT LTSC media already differs from consumer editions, and blindly applying a debloat list can break servicing or hardware support. Candidate removals can be introduced one at a time after evidence from real ARM64 and QEMU tests.

## Explicitly prohibited

- Removing Edge WebView/runtime components required by applications.
- Removing Store or AppX deployment infrastructure.
- Removing Defender, Firewall, Windows Update, recovery, shell, Settings, or accessibility.
- Removing ARM64/x64 compatibility layers.
- Removing drivers by matching a generic list or current host inventory.
- Disabling services indiscriminately.
- Applying undocumented or hard-to-reverse registry tweaks.
- Bypassing activation, Secure Boot, hardware requirements, or Microsoft licensing.
