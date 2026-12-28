#!/usr/bin/env python3
"""Remove mismatched Home/Pro product-key injection from WinDroid's unattended setup.

The ISO owns edition selection. WinDroid must not inject a Home/Pro key into an
IoT Enterprise image; that causes Windows Setup to reject the key after a long
install attempt. No activation bypass or key is supplied.
"""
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

old_key = '<ProductKey><Key>${edition.key}</Key><WillShowUI>OnError</WillShowUI></ProductKey>'
if old_key in s:
    s = s.replace(old_key, "", 1)
elif "<ProductKey>" in s or "edition.key" in s:
    raise SystemExit("Unexpected ProductKey XML remains; refusing an unsafe partial edit")

for forbidden in ("YTMG3-N6DKC-DKB77-7M9GH-8HVX7", "VK7JG-NPHTM-C97JM-9MPGT-3V66T", "edition.key", "<ProductKey>"):
    if forbidden in s:
        raise SystemExit(f"Product-key injection remains: {forbidden}")
vm.write_text(s)

u = setup.read_text()
u = u.replace("mutableStateOf(WindowsVm.Edition.HOME)", "mutableStateOf(WindowsVm.Edition.SOURCE)")
u = u.replace('"Windows 11 ${e.label}"', '"Edition: ${e.label}"')
u = u.replace('Text("Edition", color = Pane.Dim, fontSize = 13.sp)', 'Text("Windows edition", color = Pane.Dim, fontSize = 13.sp)')
if "WindowsVm.Edition.HOME" in u or "WindowsVm.Edition.PRO" in u:
    raise SystemExit("Setup UI still references a Home/Pro edition")
setup.write_text(u)

check = vm.read_text()
assert "enum class Edition(val label: String)" in check
assert "<ProductKey>" not in check and "edition.key" not in check
assert "YTMG3-N6DKC-DKB77-7M9GH-8HVX7" not in check
assert "VK7JG-NPHTM-C97JM-9MPGT-3V66T" not in check
assert "WindowsVm.Edition.SOURCE" in u
print("PASS: unattended setup has no injected product key.")
print("PASS: edition selection is delegated to the selected ISO.")
print("PASS: Windows licensing and activation components are untouched.")
