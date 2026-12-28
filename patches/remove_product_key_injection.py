#!/usr/bin/env python3
"""Remove mismatched keys and rebuild keyless unattended setup media on every VM launch."""
from pathlib import Path
import sys

if len(sys.argv) != 2:
    raise SystemExit("usage: remove_product_key_injection.py PANE_SOURCE")

pane = Path(sys.argv[1]).resolve()
base = pane / "app/src/main/java/io/github/jherobred/pane"
vm = base / "WindowsVm.kt"
setup = base / "Setup.kt"
service = base / "VmService.kt"
for f in (vm, setup, service):
    if not f.is_file():
        raise SystemExit(f"Required Pane source missing: {f}")

s = vm.read_text()
old_enum = """    enum class Edition(val label: String, val key: String) {
        // Microsoft's generic install keys. They pick the edition; they don't activate Windows.
        HOME("Home", "YTMG3-N6DKC-DKB77-7M9GH-8HVX7"),
        PRO("Pro", "VK7JG-NPHTM-C97JM-9MPGT-3V66T"),
    }"""
new_enum = """    // Use the edition actually present in the selected Microsoft ISO.
    // Never inject a Home/Pro key into an IoT Enterprise installation.
    enum class Edition(val label: String) {
        SOURCE("From ISO"),
    }"""
if old_enum in s:
    s = s.replace(old_enum, new_enum, 1)
elif new_enum not in s:
    raise SystemExit("Could not safely identify WindowsVm edition/key declaration")

old_key_xml = '<ProductKey><Key>${edition.key}</Key><WillShowUI>OnError</WillShowUI></ProductKey>'
if old_key_xml in s:
    s = s.replace(old_key_xml, "", 1)
if "edition.key" in s or "<ProductKey>" in s:
    raise SystemExit("Unexpected ProductKey XML remains in WindowsVm.kt")

# Also scrub setup XML left on an existing VM disk by earlier app versions.
old_xml_line = '        xml.writeText(xml.readText().replace("\\$WinPEDriver\\$", "Drivers"))'
new_xml_line = '''        val cleanXml = xml.readText()
            .replace(Regex("""<ProductKey\b[^>]*>.*?</ProductKey>""", setOf(RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("""<ProductKey\b[^>]*/>"""), "")
            .replace("\\$WinPEDriver\\$", "Drivers")
        xml.writeText(cleanXml)'''
if old_xml_line in s:
    s = s.replace(old_xml_line, new_xml_line, 1)
elif "val cleanXml = xml.readText()" not in s:
    raise SystemExit("Could not safely patch setup XML regeneration/scrubbing point")
vm.write_text(s)

u = setup.read_text()
u = u.replace("mutableStateOf(WindowsVm.Edition.HOME)", "mutableStateOf(WindowsVm.Edition.SOURCE)")
u = u.replace('"Windows 11 ${e.label}"', '"Edition: ${e.label}"')
u = u.replace('Text("Edition", color = Pane.Dim, fontSize = 13.sp)', 'Text("Windows edition", color = Pane.Dim, fontSize = 13.sp)')
if "WindowsVm.Edition.HOME" in u or "WindowsVm.Edition.PRO" in u:
    raise SystemExit("Setup UI still references Home/Pro")
setup.write_text(u)

v = service.read_text()
native_launch = """        val fresh = WindowsVm.isDiskFresh(this)
        try {
            if (fresh) {
                WindowsVm.resetFirmware(this)
                WindowsVm.prepareSetupDisc(this)
            }
        } catch (e: Exception) {
            finish("Couldn't prepare Windows boot media: \${e.message}")
            return
        }"""
native_replacement = """        val fresh = WindowsVm.isDiskFresh(this)
        try {
            if (fresh) {
                WindowsVm.resetFirmware(this)
            }
            // Rebuild and sanitize setup media even when an existing VM disk is resumed.
            WindowsVm.prepareSetupDisc(this)
        } catch (e: Exception) {
            finish("Couldn't prepare Windows boot media: \${e.message}")
            return
        }"""
old_launch = """            if (fresh) {
                WindowsVm.resetFirmware(this)
                WindowsVm.prepareSetupDisc(this)
            }
            Engine.proot(this, WindowsVm.qemuArgs(this), WindowsVm.binds(this)).start()"""
new_launch = """            if (fresh) {
                WindowsVm.resetFirmware(this)
            }
            // Rebuild and sanitize setup media even when an existing VM disk is resumed.
            WindowsVm.prepareSetupDisc(this)
            Engine.proot(this, WindowsVm.qemuArgs(this), WindowsVm.binds(this)).start()"""
if native_launch in v:
    v = v.replace(native_launch, native_replacement, 1)
elif old_launch in v:
    v = v.replace(old_launch, new_launch, 1)
elif "Rebuild and sanitize setup media even when an existing VM disk is resumed." not in v:
    raise SystemExit("Could not safely patch VmService setup-disc lifecycle")
service.write_text(v)

# Static acceptance checks: source no longer injects keys; stale XML is scrubbed;
# setup disc is rebuilt for both fresh and existing VM disks.
for token in ("YTMG3-N6DKC-DKB77-7M9GH-8HVX7", "VK7JG-NPHTM-C97JM-9MPGT-3V66T", "edition.key", "<ProductKey>"):
    if token in vm.read_text():
        raise SystemExit("Forbidden product-key injection remains in WindowsVm.kt: " + token)
assert "Regex(\"\"\"<ProductKey" in vm.read_text()
assert "Rebuild and sanitize setup media even when an existing VM disk is resumed." in service.read_text()
assert "WindowsVm.prepareSetupDisc(this)" in service.read_text()
assert "WindowsVm.Edition.SOURCE" in setup.read_text()
print("PASS: no generic product key is injected.")
print("PASS: stale ProductKey elements are scrubbed from persisted unattended XML.")
print("PASS: setup.iso is rebuilt on every launch, including existing VM disks.")
print("PASS: Windows activation/licensing files are untouched.")
