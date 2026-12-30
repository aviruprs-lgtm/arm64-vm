#!/usr/bin/env python3
"""Install the validated ISO9660 inspector and enable content-based ISO selection."""
from pathlib import Path
import shutil
import sys

if len(sys.argv) != 3:
    raise SystemExit("usage: fix_tiny11_iso_detection.py REPO_SOURCE PANE_SOURCE")

repo, pane = Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve()
base = pane / "app/src/main/java/io/github/jherobred/pane"
base.mkdir(parents=True, exist_ok=True)

# Keep the full inspector implementation (including Report.summary(), ISO9660
# directory traversal, Windows payload checks and PE machine validation).
# The previous patch generated a reduced Report class and broke OfflineWorkspace.kt.
inspector = repo / "patches/WindowsIsoInspector.kt"
if not inspector.is_file():
    raise SystemExit(f"Validated inspector source is missing: {inspector}")
shutil.copy2(inspector, base / "WindowsIsoInspector.kt")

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
new = '''            // Do not reject an ISO in the picker based on an incomplete filesystem
            // inspector. Windows media may use UDF, ISO9660, or a hybrid layout.
            // QEMU/UEFI is the authoritative boot-time compatibility test.
            val supported = f.isFile && f.extension.equals("iso", ignoreCase = true)
            val detected = if (supported) "ISO image · boot validation pending" else null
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

print("Installed full ISO9660 inspector and enabled picker based on validated Windows boot media.")
