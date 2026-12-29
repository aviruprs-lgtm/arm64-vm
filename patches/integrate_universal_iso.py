#!/usr/bin/env python3
"""Wire the existing Android ARM64-host QEMU ARM64 and x86-64 guest libraries."""
from pathlib import Path
import shutil, sys

if len(sys.argv) != 3:
    raise SystemExit("usage: integrate_universal_iso.py PANE_SOURCE NATIVE_SOURCE")
pane, native = Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve()
root = Path(__file__).resolve().parents[1]
shutil.copy2(root / "patches/NativeQemu.kt",
    pane / "app/src/main/java/io/github/jherobred/pane/NativeQemu.kt")
shutil.copy2(root / "patches/NativeQemuVmExecutor.java",
    pane / "app/src/main/java/com/max2idea/android/qube/jni/VMExecutor.java")

# Keep the BIOS ROM with the app. QEMU's standard SeaBIOS supports legacy x86 guests.
bios = native / "qubevm/src/main/assets/roms/bios-256k.bin"
if not bios.is_file():
    raise SystemExit(f"SeaBIOS image missing from native build: {bios}")
dst = pane / "app/src/main/assets/native-roms/bios-256k.bin"
dst.parent.mkdir(parents=True, exist_ok=True)
shutil.copy2(bios, dst)

# Extend Engine's asset copier to include the x86 BIOS.
engine = pane / "app/src/main/java/io/github/jherobred/pane/Engine.kt"
e = engine.read_text()
e = e.replace('name == "QUBE_ARM_EFI.fd" || name == "QUBE_ARM_VARS.fd"',
              'name == "QUBE_ARM_EFI.fd" || name == "QUBE_ARM_VARS.fd" || name == "bios-256k.bin"')
if 'name == "bios-256k.bin"' not in e:
    raise SystemExit("Could not extend firmware allow-list")
e = e.replace('firmware(ctx, "QUBE_ARM_VARS.fd")\n                true',
              'firmware(ctx, "QUBE_ARM_VARS.fd")\n                firmware(ctx, "bios-256k.bin")\n                true')
e = e.replace('firmware(ctx, "QUBE_ARM_VARS.fd")\n        }.onSuccess',
              'firmware(ctx, "QUBE_ARM_VARS.fd")\n            firmware(ctx, "bios-256k.bin")\n        }.onSuccess')
engine.write_text(e)

vm = pane / "app/src/main/java/io/github/jherobred/pane/WindowsVm.kt"
s = vm.read_text()
start = s.index("    fun qemuArgs(ctx: Context): List<String> {")
end = s.index("\n    /** Windows display language", start)
replacement = r'''    enum class GuestArch { ARM64, X64, X86 }

    fun guestArch(ctx: Context): GuestArch {
        val n = iso(ctx)?.name?.lowercase().orEmpty()
        return when {
            listOf("arm64", "aarch64", "arm_64").any(n::contains) -> GuestArch.ARM64
            listOf("x86_64", "amd64", "x64", "_64", "64bit").any(n::contains) -> GuestArch.X64
            listOf("i386", "i486", "i586", "i686", "x86", "32bit").any(n::contains) -> GuestArch.X86
            else -> GuestArch.ARM64
        }
    }

    fun qemuArgs(ctx: Context): List<String> {
        val s = settings(ctx)
        val d = dir(ctx).path
        val tb = if (s.ramMb >= 6144) 512 else 128
        val arch = guestArch(ctx)
        val args = when (arch) {
            GuestArch.ARM64 -> mutableListOf(
                "qemu-system-aarch64", "-name", "WinDroid ARM64",
                "-M", "virt,gic-version=3", "-accel", "tcg,thread=multi,tb-size=$tb",
                "-cpu", "max,pauth-impdef=on", "-smp", "${s.cpus}", "-m", "${s.ramMb}M",
                "-drive", "if=pflash,format=raw,readonly=on,file=${Engine.firmware(ctx, "QUBE_ARM_EFI.fd").absolutePath}",
                "-drive", "if=pflash,format=raw,file=$d/vars.fd",
                "-device", "ramfb", "-device", "qemu-xhci", "-device", "usb-kbd", "-device", "usb-tablet",
                "-device", "nvme,drive=disk",
                "-drive", "if=none,id=disk,format=qcow2,file=$d/disk.qcow2,cache=writeback,aio=threads",
            )
            GuestArch.X64, GuestArch.X86 -> mutableListOf(
                "qemu-system-x86_64", "-name", "WinDroid x86",
                "-M", "q35", "-accel", "tcg,thread=multi,tb-size=$tb",
                "-cpu", if (arch == GuestArch.X86) "qemu32" else "qemu64",
                "-smp", "${s.cpus.coerceAtMost(if (arch == GuestArch.X86) 2 else 4)}",
                "-m", "${s.ramMb}M", "-bios", Engine.firmware(ctx, "bios-256k.bin").absolutePath,
                "-device", "qemu-xhci", "-device", "usb-kbd", "-device", "usb-tablet",
                "-device", "virtio-vga",
                "-drive", "if=none,id=disk,format=qcow2,file=$d/disk.qcow2,cache=writeback,aio=threads",
                "-device", "nvme,drive=disk",
            )
        }
        args += listOf("-rtc", "base=localtime", "-nic", "user,model=virtio-net-pci",
            "-vnc", "unix:$d/vnc.sock", "-qmp", "unix:$d/qmp.sock,server=on,wait=off",
            "-monitor", "none", "-serial", "none")
        iso(ctx)?.let { args += listOf("-device", "usb-storage,drive=install",
            "-drive", "if=none,id=install,format=raw,media=cdrom,readonly=on,file=${it.path}") }
        if (File(d, "setup.iso").exists() && arch == GuestArch.ARM64) {
            args += listOf("-device", "usb-storage,drive=setup",
                "-drive", "if=none,id=setup,format=raw,media=cdrom,readonly=on,file=$d/setup.iso")
        }
        return args
    }
'''
s = s[:start] + replacement + s[end:]
vm.write_text(s)

libs = pane / "app/src/main/jniLibs/arm64-v8a"
for name in ("libqemu-system-aarch64.so", "libqemu-system-x86_64.so"):
    f = libs / name
    if not f.is_file() or f.stat().st_size == 0:
        raise SystemExit(f"Missing native QEMU library: {f}")
print("Integrated native ARM64, x86-64 and 32-bit x86 guest selection.")
