#!/usr/bin/env python3
"""Remove mismatched Home/Pro product-key injection from WinDroid's unattended setup."""
from pathlib import Path
import sys

if len(sys.argv) != 2:
    raise SystemExit("usage: remove_product_key_injection.py PANE_SOURCE")
pane = Path(sys.argv[1]).resolve()
vm = pane / "app/src/main/java/io/github/jherobred/pane/WindowsVm.kt"
setup = pane / "app/src/main/java/io/github/jherobred/pane/Setup.kt"
if not vm.is_file() or not setup.is_file():
    raise SystemExit("Pane WindowsVm.kt or Setup.kt is missing")

s = vm.read_text()
old = """    enum class Edition(val label: String, val key: String) {
        // Microsoft's generic install keys. They pick the edition; they don't activate Windows.
        HOME("Home", "YTMG3-N6DKC-DKB77-7M9GH-8HVX7"),
        PRO("Pro", "VK7JG-NPHTM-C97JM-9MPGT-3V66T"),
    }"""
new = """    // Let the selected Microsoft ISO determine its actual edition.
    enum class Edition(val label: String) {
        SOURCE("From ISO"),
    }"""
if old in s:
    s = s.replace(old, new, 1)
elif new not in s:
    raise SystemExit("Could not safely identify WindowsVm edition/key declaration")
key_xml = '<ProductKey><Key>${edition.key}</Key><WillShowUI>OnError</WillShowUI></ProductKey>'
if key_xml in s:
    s = s.replace(key_xml, "", 1)
elif "<ProductKey>" in s or "edition.key" in s:
    raise SystemExit("Unexpected ProductKey XML remains")
for token in ("YTMG3-N6DKC-DKB77-7M9GH-8HVX7", "VK7JG-NPHTM-C97JM-9MPGT-3V66T", "edition.key", "<ProductKey>"):
    if token in s:
        raise SystemExit("Product-key injection remains: " + token)
vm.write_text(s)

u = setup.read_text()
u = u.replace("mutableStateOf(WindowsVm.Edition.HOME)", "mutableStateOf(WindowsVm.Edition.SOURCE)")
u = u.replace('"Windows 11 ${e.label}"', '"Edition: ${e.label}"')
u = u.replace('Text("Edition", color = Pane.Dim, fontSize = 13.sp)', 'Text("Windows edition", color = Pane.Dim, fontSize = 13.sp)')
if "WindowsVm.Edition.HOME" in u or "WindowsVm.Edition.PRO" in u:
    raise SystemExit("Setup UI still references Home/Pro")
setup.write_text(u)
assert "<ProductKey>" not in vm.read_text() and "edition.key" not in vm.read_text()
assert "WindowsVm.Edition.SOURCE" in u
print("PASS: no product key is injected; the selected ISO supplies the edition.")
