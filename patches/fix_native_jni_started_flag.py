#!/usr/bin/env python3
"""Repair QubeVM JNI startup state after a failed QEMU dlopen/symbol lookup."""
from pathlib import Path
import sys

p = Path(sys.argv[1])
s = p.read_text()
old = '    printf("Starting VM");\n    started = 1;\n'
if s.count(old) != 1:
    raise SystemExit(f"Expected one premature started flag, found {s.count(old)}")
s = s.replace(old, '    printf("Starting VM");\n', 1)

old_fallback = '''        qemu_main(argc, argv, NULL);
    } else { // new versions of qemu
'''
new_fallback = '''        started = 1;
        qemu_main(argc, argv, NULL);
    } else { // new versions of qemu
'''
if s.count(old_fallback) != 1:
    raise SystemExit(f"Expected one legacy QEMU entry point, found {s.count(old_fallback)}")
s = s.replace(old_fallback, new_fallback, 1)

old_current = '''        qemu_main(argc, argv, NULL);
        qemu_main_loop();
'''
new_current = '''        started = 1;
        qemu_main(argc, argv, NULL);
        qemu_main_loop();
'''
if s.count(old_current) != 1:
    raise SystemExit(f"Expected one current QEMU entry point, found {s.count(old_current)}")
s = s.replace(old_current, new_current, 1)
p.write_text(s)
print("JNI startup flag now becomes active only after QEMU library and entry points load.")
