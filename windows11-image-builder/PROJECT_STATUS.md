# Project status

Updated: 2026-12-28

## Current stage

**Foundation committed; static CI validation passed its substantive steps.** The GitHub Actions job successfully completed PowerShell syntax parsing and profile-policy validation. The runner cleanup step was still in progress at the last check.

## Repository location

Repository: aviruprs-lgtm/arm64-vm  
Project directory: windows11-image-builder/

## Implemented

- PowerShell builder entry point with Administrator check, ARM64 image check, source hash, DISM inventory, guarded profile selection, WIM export, boot-file checks, oscdimg ISO reconstruction, and output hash.
- Four profiles: audit, native-arm64, windroid, balanced.
- Protected component policy and conservative empty removal allowlists.
- Build guide, acceptance plan, and .gitignore.
- GitHub Actions static validation workflow.

## Not yet done

- No licensed Windows ARM64 ISO has been supplied to the build process.
- No actual Windows image has been serviced, exported, or booted.
- No native ARM64 device validation.
- No QEMU/WinDroid validation.
- No measured ISO-size reduction yet.
- No optional component has been removed; this is deliberate until package inventory and compatibility evidence exist.

## Next engineering steps

1. Improve source-media handling (including ESD and split-WIM support) with explicit checks.
2. Validate oscdimg boot parameters against genuine ARM64 installation media.
3. Run a full image audit on the actual licensed IoT LTSC ARM64 source.
4. Identify only low-risk removable components from the real package inventory.
5. Test each candidate removal independently, including Windows Update, Store infrastructure, UI, recovery, Defender, and QEMU guest boot.
6. Produce separate native and WinDroid build reports and compare installed size, ISO size, idle RAM, boot time, and functional regression.

## Release rule

Do not call any ISO stable or ready until the image and device-level acceptance cases pass. Static CI is not a Windows boot test.
