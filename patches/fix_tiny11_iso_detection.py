#!/usr/bin/env python3
"""Fix Tiny11/x64 ISO recognition and choose guest architecture from ISO boot metadata."""
from pathlib import Path
import sys

repo = Path(sys.argv[1]).resolve()
pane = Path(sys.argv[2]).resolve()
inspector = (repo / "patches/WindowsIsoInspector.kt").read_text()

old = '''            require(arm) {
                if (x64) "This is x64 Windows media, not ARM64. Select a Windows 11 ARM64 ISO."
                else "No valid ARM64 UEFI bootloader (EFI/BOOT/BOOTAA64.EFI) was found."
            }
            return Report("ARM64", setup, bootWim, install, arm, x64)'''
new = '''            require(arm || x64 || x86) {
                "No supported Windows UEFI bootloader was found (expected BOOTAA64.EFI, BOOTX64.EFI, or BOOTIA32.EFI)."
            }
            val architecture = when { arm -> "ARM64"; x64 -> "X64"; else -> "X86" }
            return Report(architecture, setup, bootWim, install, arm, x64, x86)'''
if old not in inspector:
    raise SystemExit("WindowsIsoInspector architecture gate did not match; refusing a partial patch")
inspector = inspector.replace(old, new, 1)
inspector_dest = pane / "app/src/main/java/io/github/jherobred/pane/WindowsIsoInspector.kt"
inspector_dest.parent.mkdir(parents=True, exist_ok=True)
inspector_dest.write_text(inspector)

setup = pane / "app/src/main/java/io/github/jherobred/pane/Setup.kt"
s = setup.read_text()
old = '''            val arm = f.name.contains("arm64", true) || f.name.contains("aarch64", true)
            Row(
                Modifier.fillMaxWidth().padding(vertical = 5.dp).pressable(arm) { onPick(f) }.glass(RoundedCornerShape(20.dp)).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Glyphs.Disc, null, tint = if (arm) Pane.Accent else Pane.Faint)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(f.name, color = if (arm) Pane.Ink else Pane.Faint, fontSize = 15.sp)
                    Text(
                        "%.1f GB".format(f.length() / 1e9) + if (arm) "" else " · x64 ISOs can't run here, get the Arm64 one",
                        color = Pane.Faint, fontSize = 12.sp,
                    )
                }
                if (arm) Text("Use", color = Pane.Accent, fontWeight = FontWeight.SemiBold)
            }'''
new = '''            val report = remember(f, f.lastModified(), f.length()) {
                runCatching { WindowsIsoInspector.inspect(f) }.getOrNull()
            }
            val supported = report != null
            val architecture = report?.architecture ?: "Unrecognised Windows ISO"
            Row(
                Modifier.fillMaxWidth().padding(vertical = 5.dp).pressable(supported) { onPick(f) }.glass(RoundedCornerShape(20.dp)).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Glyphs.Disc, null, tint = if (supported) Pane.Accent else Pane.Faint)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(f.name, color = if (supported) Pane.Ink else Pane.Faint, fontSize = 15.sp)
                    Text(
                        "%.1f GB".format(f.length() / 1e9) + " · " + architecture,
                        color = Pane.Faint, fontSize = 12.sp,
                    )
                }
                if (supported) Text("Use", color = Pane.Accent, fontWeight = FontWeight.SemiBold)
            }'''
if old not in s:
    raise SystemExit("Setup ISO picker block did not match; refusing a partial patch")
s = s.replace(old, new, 1)
setup.write_text(s)

vm = pane / "app/src/main/java/io/github/jherobred/pane/WindowsVm.kt"
s = vm.read_text()
old = '''    fun guestArch(ctx: Context): GuestArch {
        val n = iso(ctx)?.name?.lowercase().orEmpty()
        return when {
            listOf("arm64", "aarch64", "arm_64").any(n::contains) -> GuestArch.ARM64
            listOf("x86_64", "amd64", "x64", "_64", "64bit").any(n::contains) -> GuestArch.X64
            listOf("i386", "i486", "i586", "i686", "x86", "32bit").any(n::contains) -> GuestArch.X86
            else -> GuestArch.ARM64
        }
    }'''
new = '''    fun guestArch(ctx: Context): GuestArch {
        val selected = iso(ctx) ?: return GuestArch.ARM64
        return when (runCatching { WindowsIsoInspector.inspect(selected).architecture }.getOrNull()) {
            "X64" -> GuestArch.X64
            "X86" -> GuestArch.X86
            "ARM64" -> GuestArch.ARM64
            else -> GuestArch.ARM64
        }
    }'''
if old not in s:
    raise SystemExit("WindowsVm guestArch block did not match; refusing a partial patch")
s = s.replace(old, new, 1)
old_call = 'unattend(edition, user, password, language(iso.name))'
new_call = 'unattend(edition, user, password, language(iso.name), when (runCatching { WindowsIsoInspector.inspect(iso).architecture }.getOrNull()) { "X64" -> "amd64"; "X86" -> "x86"; else -> "arm64" })'
if old_call not in s:
    raise SystemExit("Windows unattended call did not match; refusing a partial patch")
s = s.replace(old_call, new_call, 1)
old_sig = 'private fun unattend(edition: Edition, user: String, password: String, lang: String?): String {'
new_sig = 'private fun unattend(edition: Edition, user: String, password: String, lang: String?, processorArchitecture: String): String {'
if old_sig not in s:
    raise SystemExit("Windows unattended signature did not match; refusing a partial patch")
s = s.replace(old_sig, new_sig, 1)
old_arch = 'val c = """processorArchitecture="arm64" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS""""'
new_arch = 'val c = """processorArchitecture="$processorArchitecture" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS""""'
if old_arch not in s:
    raise SystemExit("Windows unattended component architecture did not match; refusing a partial patch")
s = s.replace(old_arch, new_arch, 1)
vm.write_text(s)
print("Tiny11 ISO fix applied: x64/ARM64 bootloader inspection, ISO picker, QEMU routing, and unattended architecture.")
