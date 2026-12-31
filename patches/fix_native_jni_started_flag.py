#!/usr/bin/env python3
"""Set QubeVM's started flag only after dlopen and QEMU symbol resolution succeed."""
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
s, n = re.subn(pattern, r'\1', s, count=1)
if n != 1:
    raise SystemExit("Premature started flag not found after Starting VM")
needle = '        qemu_main(argc, argv, NULL);'
count = s.count(needle)
if count != 2:
    raise SystemExit(f"Expected two QEMU entry-point calls, found {count}")
s = s.replace(needle, '        started = 1;\n' + needle)
p.write_text(s)
print(f"Repaired both JNI QEMU entry paths in {p}")
