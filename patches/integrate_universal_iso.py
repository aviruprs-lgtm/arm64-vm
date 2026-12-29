#!/usr/bin/env python3
"""Wire ARM64, x86-64 and 32-bit x86 guest boot into the Android ARM64 app."""
from pathlib import Path
import shutil, sys
if len(sys.argv) != 3:
    raise SystemExit("usage: integrate_universal_iso.py PANE_SOURCE NATIVE_SOURCE")
pane, native = Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve()
root = Path(__file__).resolve().parents[1]
shutil.copy2(root / "patches/NativeQemu.kt", pane / "app/src/main/java/io/github/jherobred/pane/NativeQemu.kt")
shutil.copy2(root / "patches/NativeQemuVmExecutor.java", pane / "app/src/main/java/com/max2idea/android/qube/jni/VMExecutor.java")

assets = pane / "app/src/main/assets/native-roms"
assets.mkdir(parents=True, exist_ok=True)
for name in ("bios-256k.bin", "OVMF_CODE_4M.fd", "OVMF_VARS_4M.fd"):
    source = native / "qubevm/src/main/assets/roms" / name
    if not source.is_file() or source.stat().st_size == 0:
        raise SystemExit(f"Required x86 firmware missing: {source}")
    shutil.copy2(source, assets / name)

engine = pane / "app/src/main/java/io/github/jherobred/pane/Engine.kt"
e = engine.read_text()
e = e.replace('name == "QUBE_ARM_EFI.fd" || name == "QUBE_ARM_VARS.fd"',
              'name in setOf("QUBE_ARM_EFI.fd", "QUBE_ARM_VARS.fd", "bios-256k.bin", "OVMF_CODE_4M.fd", "OVMF_VARS_4M.fd")')
if 'OVMF_CODE_4M.fd' not in e:
    raise SystemExit("Could not extend native firmware allow-list")
e = e.replace('firmware(ctx, "QUBE_ARM_VARS.fd")\n                true',
              'firmware(ctx, "QUBE_ARM_VARS.fd")\n                firmware(ctx, "bios-256k.bin")\n                firmware(ctx, "OVMF_CODE_4M.fd")\n                firmware(ctx, "OVMF_VARS_4M.fd")\n                true')
e = e.replace('firmware(ctx, "QUBE_ARM_VARS.fd")\n        }.onSuccess',
              'firmware(ctx, "QUBE_ARM_VARS.fd")\n            firmware(ctx, "bios-256k.bin")\n            firmware(ctx, "OVMF_CODE_4M.fd")\n            firmware(ctx, "OVMF_VARS_4M.fd")\n        }.onSuccess')
engine.write_text(e)

vm = pane / "app/src/main/java/io/github/jherobred/pane/WindowsVm.kt"
s = vm.read_text()
s = s.replace('''    fun resetFirmware(ctx: Context) {
        Engine.firmware(ctx, "QUBE_ARM_VARS.fd").copyTo(File(dir(ctx), "vars.fd"), overwrite = true)
    }''',
'''    fun resetFirmware(ctx: Context) {
        val vars = if (guestArch(ctx) == GuestArch.ARM64) "QUBE_ARM_VARS.fd" else "OVMF_VARS_4M.fd"
        Engine.firmware(ctx, vars).copyTo(File(dir(ctx), "vars.fd"), overwrite = true)
    }''')
s = s.replace('''        val dir = dir(ctx)
        Engine.deleteTree(dir)
        File(dir, "setup").mkdirs()''',
'''        val dir = dir(ctx)
        Engine.deleteTree(dir)
        prefs(ctx).edit().putString("iso", iso.canonicalPath).putBoolean("installed", false).apply()
        File(dir, "setup").mkdirs()''')
s = s.replace('''        Engine.firmware(ctx, "QUBE_ARM_VARS.fd").copyTo(File(dir, "vars.fd"), overwrite = true)
        java.io.RandomAccessFile''',
'''        resetFirmware(ctx)
        java.io.RandomAccessFile''')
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
                "-drive", "if=none,id=disk,format=raw,file=$d/disk.raw,cache=writeback,aio=threads",
            )
            GuestArch.X64 -> mutableListOf(
                "qemu-system-x86_64", "-name", "WinDroid x64",
                "-M", "q35", "-accel", "tcg,thread=multi,tb-size=$tb",
                "-cpu", "qemu64", "-smp", "${s.cpus.coerceAtMost(4)}", "-m", "${s.ramMb}M",
                "-drive", "if=pflash,format=raw,readonly=on,file=${Engine.firmware(ctx, "OVMF_CODE_4M.fd").absolutePath}",
                "-drive", "if=pflash,format=raw,file=$d/vars.fd",
                "-device", "qemu-xhci", "-device", "usb-kbd", "-device", "usb-tablet",
                "-device", "virtio-vga",
                "-drive", "if=none,id=disk,format=raw,file=$d/disk.raw,cache=writeback,aio=threads",
                "-device", "nvme,drive=disk",
            )
            GuestArch.X86 -> mutableListOf(
                "qemu-system-x86_64", "-name", "WinDroid x86",
                "-M", "pc", "-accel", "tcg,thread=multi,tb-size=$tb",
                "-cpu", "qemu32", "-smp", "${s.cpus.coerceAtMost(2)}", "-m", "${s.ramMb}M",
                "-bios", Engine.firmware(ctx, "bios-256k.bin").absolutePath,
                "-device", "qemu-xhci", "-device", "usb-kbd", "-device", "usb-tablet",
                "-device", "virtio-vga",
                "-drive", "if=none,id=disk,format=raw,file=$d/disk.raw,cache=writeback,aio=threads",
                "-device", "ide-hd,drive=disk",
            )
        }
        args += listOf("-rtc", "base=localtime", "-nic", "user,model=virtio-net-pci",
            "-vnc", "unix:$d/vnc.sock", "-qmp", "unix:$d/qmp.sock,server=on,wait=off",
            "-monitor", "none", "-serial", "none")
        iso(ctx)?.let {
            args += listOf("-device", "usb-storage,drive=install",
                "-drive", "if=none,id=install,format=raw,media=cdrom,readonly=on,file=${it.path}")
            if (!isInstalled(ctx)) args += listOf("-boot", "order=d")
        }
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
print("Integrated ARM64, x86-64 and 32-bit x86 guest ISO support.")
