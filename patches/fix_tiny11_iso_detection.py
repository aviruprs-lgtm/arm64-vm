#!/usr/bin/env python3
"""Detect Windows guest architecture from UEFI boot filenames inside the ISO, not its title."""
from pathlib import Path
import sys

repo, pane = Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve()
base = pane / "app/src/main/java/io/github/jherobred/pane"
inspector = base / "WindowsIsoInspector.kt"
inspector.write_text(r'''package io.github.jherobred.pane

import java.io.File
import java.io.RandomAccessFile

object WindowsIsoInspector {
    data class Report(val architecture: String)
    fun inspect(file: File): Report {
        require(file.isFile && file.length() > 0) { "ISO is missing or empty" }
        val names = listOf("BOOTAA64.EFI", "BOOTX64.EFI", "BOOTIA32.EFI")
        val found = mutableSetOf<String>()
        RandomAccessFile(file, "r").use { raf ->
            val buf = ByteArray(1024 * 1024)
            var carry = ByteArray(0)
            while (true) {
                val n = raf.read(buf)
                if (n <= 0) break
                val data = carry + buf.copyOf(n)
                val text = data.toString(Charsets.US_ASCII).uppercase()
                names.forEach { if (text.contains(it)) found.add(it) }
                carry = data.copyOfRange((data.size - 32).coerceAtLeast(0), data.size)
                if (found.size == names.size) break
            }
        }
        val arch = when {
            "BOOTAA64.EFI" in found -> "ARM64"
            "BOOTX64.EFI" in found -> "X64"
            "BOOTIA32.EFI" in found -> "X86"
            else -> throw IllegalArgumentException("No supported UEFI bootloader found in ISO (ARM64, x64 or x86).")
        }
        return Report(arch)
    }
}
''')

setup = base / "Setup.kt"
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
new = '''            val detected = remember(f, f.length(), f.lastModified()) {
                runCatching { WindowsIsoInspector.inspect(f).architecture }.getOrNull()
            }
            val supported = detected != null
            Row(
                Modifier.fillMaxWidth().padding(vertical = 5.dp).pressable(supported) { onPick(f) }.glass(RoundedCornerShape(20.dp)).padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Glyphs.Disc, null, tint = if (supported) Pane.Accent else Pane.Faint)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(f.name, color = if (supported) Pane.Ink else Pane.Faint, fontSize = 15.sp)
                    Text("%.1f GB".format(f.length() / 1e9) + " · " + (detected ?: "Unsupported / unreadable ISO"),
                        color = Pane.Faint, fontSize = 12.sp)
                }
                if (supported) Text("Use", color = Pane.Accent, fontWeight = FontWeight.SemiBold)
            }'''
if old not in s:
    raise SystemExit("Actual ISO picker block not found; no partial source edit made")
setup.write_text(s.replace(old, new, 1))

print("Added ISO-content UEFI architecture scanner and enabled picker based on detected bootloader.")
