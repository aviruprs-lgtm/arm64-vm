#!/usr/bin/env python3
"""Apply conservative Snapdragon-class Android performance defaults to Pane's Windows VM."""
from pathlib import Path
import sys

if len(sys.argv) != 2:
    raise SystemExit("usage: optimize_windows_vm.py PANE_SOURCE")

vm = Path(sys.argv[1]).resolve() / "app/src/main/java/io/github/jherobred/pane/WindowsVm.kt"
s = vm.read_text()

def once(old: str, new: str, label: str) -> None:
    global s
    count = s.count(old)
    if count != 1:
        raise SystemExit(f"{label}: expected one match, found {count}")
    s = s.replace(old, new, 1)

# Leave Android enough headroom: 8 GB class devices default to 3 GB guest RAM;
# larger devices can use 4 or 6 GB. User overrides remain stored in preferences.
once("""        val ram = when {
            totalMb >= 11_000 -> 6144
            totalMb >= 7_000 -> 4096
            else -> 3072
        }""", """        val ram = when {
            totalMb >= 14_000 -> 6144
            totalMb >= 10_000 -> 4096
            else -> 3072
        }""", "RAM defaults")

# Start with two vCPUs to avoid saturating the two performance cores and starving Android.
# The existing settings UI can still raise this after device-specific testing.
once('Runtime.getRuntime().availableProcessors().coerceAtMost(4)',
     'Runtime.getRuntime().availableProcessors().coerceAtMost(2)', "vCPU default")

# Keep a moderate translation cache on 3 GB devices; allow larger caches only when
# the guest has enough RAM. Oversized caches can trigger Android memory pressure.
once('val tb = if (s.ramMb >= 6144) 512 else 256',
     'val tb = when { s.ramMb >= 6144 -> 512; s.ramMb >= 4096 -> 256; else -> 128 }',
     "TCG translation cache")

once('"max,pauth-impdef=on"',
     '"max,sve=off,pauth-impdef=on"',
     "CPU feature profile")

# Entropy source avoids early-boot stalls on systems with a weak virtual RNG.
once('''            "-cpu", "max,sve=off,pauth-impdef=on",
            "-smp", "${s.cpus}", "-m", "${s.ramMb}M",''',
     '''            "-cpu", "max,sve=off,pauth-impdef=on",
            "-smp", "${s.cpus}", "-m", "${s.ramMb}M",
            "-object", "rng-random,id=rng0,filename=/dev/urandom",
            "-device", "virtio-rng-pci,rng=rng0",''',
     "virtio RNG")

# Parallel host-side I/O workers for the qcow2 virtual disk.
once('cache=writeback,discard=unmap,detect-zeroes=unmap',
     'cache=writeback,aio=threads,discard=unmap,detect-zeroes=unmap',
     "disk I/O mode")

# Keep the silent audio backend for VNC compatibility, but do not emulate a USB sound
# card unless the user explicitly adds audio support later.
once('''            "-audiodev", "none,id=snd", "-device", "usb-audio,audiodev=snd",''',
     '''            "-audiodev", "none,id=snd",''',
     "disable unused USB audio device")

vm.write_text(s)
print("Applied WinDroid balanced-fast defaults: 2 vCPUs, memory headroom, bounded TB cache, parallel disk I/O.")
