#!/usr/bin/env python3
"""Move QubeVM's started flag past all dlopen/dlsym failure exits."""
from pathlib import Path
import re
import sys

root = Path(sys.argv[1])
if root.is_file():
    candidates = [root]
else:
    candidates = [p for p in root.rglob("vm-executor-jni.c")
                  if "static int started" in p.read_text(errors="ignore")]
if len(candidates) != 1:
    raise SystemExit(f"Expected one JNI executor source, found {len(candidates)}")
p = candidates[0]
s = p.read_text()
pattern = r'(printf\s*\(\s*"Starting VM"\s*\)\s*;\s*)started\s*=\s*1\s*;'
s2, n = re.subn(pattern, r'\1', s, count=1)
if n != 1:
    raise SystemExit("Premature started flag not found after Starting VM")
s = s2
# Set the state only after dlopen and all required symbols have resolved.
needle = '        qemu_main(argc, argv, NULL);'
positions = [m.start() for m in re.finditer(re.escape(needle), s)]
if len(positions) != 2:
    raise SystemExit(f"Expected two QEMU entry-point calls, found {len(positions)}")
# Insert immediately before the first entry point and keep it set for the active VM.
s = s[:positions[0]] + '        started = 1;\n' + s[positions[0]:]
p.write_text(s)
print(f"Repaired JNI startup state in {p}")
