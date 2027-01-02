#!/usr/bin/env python3
"""Replace Pane's Alpine/PRoot QEMU host with native Android QEMU.

Run after integrate_native_qemu.py (and after integrate_pocketnt.py in the hybrid
workflow). ARM64 Linux guests remain bootable directly in QEMU; no nested QEMU.
"""
from pathlib import Path
import re
import shutil
import sys

if len(sys.argv) != 3:
    raise SystemExit("usage: remove_alpine_runtime.py PANE_SOURCE NATIVE_SOURCE")
PANE = Path(sys.argv[1]).resolve()
NATIVE = Path(sys.argv[2]).resolve()
ROOT = Path(__file__).resolve().parents[1]

def replace_once(text, old, new, label):
    n = text.count(old)
    if n != 1:
        raise SystemExit(f"{label}: expected one match, found {n}")
    return text.replace(old, new, 1)

# Ship QubeVM's ARM64 UEFI firmware as app assets, not from an Alpine rootfs.
roms = NATIVE / "qubevm/src/main/assets/roms"
assets = PANE / "app/src/main/assets/native-roms"
assets.mkdir(parents=True, exist_ok=True)
for name in ("QUBE_ARM_EFI.fd", "QUBE_ARM_VARS.fd"):
    source = roms / name
    if not source.is_file() or source.stat().st_size == 0:
        raise SystemExit(f"Native ARM64 firmware missing: {source}")
    shutil.copy2(source, assets / name)

# x64 UEFI and x86 BIOS are shipped as app assets as well.
firmware = NATIVE / "firmware"
for name in ("QUBE_X64_CODE.fd", "QUBE_X64_VARS.fd", "QUBE_X86_BIOS.bin"):
    source = firmware / name
    if not source.is_file() or source.stat().st_size == 0:
        raise SystemExit(f"Required x86 guest firmware missing: {source}")
    shutil.copy2(source, assets / name)

# Replace the Alpine installer with a small native-engine readiness/firmware manager.
shutil.copy2(ROOT / "patches/Engine.kt",
             PANE / "app/src/main/java/io/github/jherobred/pane/Engine.kt")
shutil.copy2(ROOT / "patches/NativeVmService.kt",
             PANE / "app/src/main/java/io/github/jherobred/pane/VmService.kt")

# Keep Windows setup, but create a sparse raw disk and use QEMU's built-in FAT
# directory backend for autounattend.xml and NetKVM drivers (no qemu-img/xorriso).
vm_path = PANE / "app/src/main/java/io/github/jherobred/pane/WindowsVm.kt"
w = vm_path.read_text()
w = replace_once(w,
    'fun isCreated(ctx: Context) = File(dir(ctx), "disk.qcow2").exists()',
    'fun isCreated(ctx: Context) = File(dir(ctx), "disk.raw").exists()',
    "Windows raw disk detection")
w = replace_once(w,
    'fun isDiskFresh(ctx: Context) = File(dir(ctx), "disk.qcow2").length() < 200L shl 20',
    'fun isDiskFresh(ctx: Context) = !isInstalled(ctx)',
    "Windows fresh-disk detection")
w = replace_once(w,
    'File(Engine.root(ctx), "usr/share/qemu/edk2-arm-vars.fd").copyTo(File(dir(ctx), "vars.fd"), overwrite = true)',
    'Engine.firmware(ctx, "QUBE_ARM_VARS.fd").copyTo(File(dir(ctx), "vars.fd"), overwrite = true)',
    "Windows UEFI variables")
w = replace_once(w,
    'File(Engine.root(ctx), "usr/share/qemu/edk2-arm-vars.fd").copyTo(File(dir, "vars.fd"))\n        Engine.run(Engine.proot(ctx, listOf("qemu-img", "create", "-f", "qcow2", "${dir.path}/disk.qcow2", "128G"), listOf(dir.path)))\n        prepareSetupDisc(ctx)',
    'Engine.firmware(ctx, "QUBE_ARM_VARS.fd").copyTo(File(dir, "vars.fd"), overwrite = true)\n        java.io.RandomAccessFile(File(dir, "disk.raw"), "rw").use { it.setLength(128L * 1024L * 1024L * 1024L) }\n        prepareSetupDisc(ctx)',
    "Windows disk creation without qemu-img")
w = replace_once(w,
    'Engine.run(Engine.proot(ctx, listOf("xorriso", "-as", "mkisofs", "-quiet", "-J", "-R", "-V", "PANE_SETUP", "-o", "${d.path}/setup.iso", setup.path), listOf(d.path)))',
    '// QEMU exposes this directory as a writable FAT volume; no ISO builder is required.',
    "Windows setup media without xorriso")
firmware_start = w.find("        val firmwareCode = if (NativeQemu.isAvailable(ctx)) {")
firmware_end_marker = '        } else "/usr/share/qemu/edk2-aarch64-code.fd"\n'
if firmware_start >= 0:
    firmware_end = w.find(firmware_end_marker, firmware_start)
    if firmware_end < 0:
        raise SystemExit("Native firmware selector block changed")
    w = w[:firmware_start] + '        val firmwareCode = Engine.firmware(ctx, "QUBE_ARM_EFI.fd").absolutePath\n' + w[firmware_end + len(firmware_end_marker):]
elif 'file=$firmwareCode' not in w:
    w = replace_once(w,
        '"-drive", "if=pflash,format=raw,readonly=on,file=/usr/share/qemu/edk2-aarch64-code.fd",',
        '"-drive", "if=pflash,format=raw,readonly=on,file=${Engine.firmware(ctx, "QUBE_ARM_EFI.fd").absolutePath}",',
        "Windows UEFI code firmware")
disk_old = [
    '"-drive", "if=none,id=disk,format=qcow2,file=$d/disk.qcow2,cache=writeback,discard=unmap,detect-zeroes=unmap",',
    '"-drive", "if=none,id=disk,format=qcow2,file=$d/disk.qcow2,cache=writeback,aio=threads,discard=unmap,detect-zeroes=unmap",'
]
disk_new = '"-drive", "if=none,id=disk,format=raw,file=$d/disk.raw,cache=writeback,aio=threads",'
matches = [candidate for candidate in disk_old if w.count(candidate) == 1]
if len(matches) == 1:
    w = w.replace(matches[0], disk_new, 1)
elif disk_new not in w:
    raise SystemExit("Windows disk QEMU argument changed; refusing unsafe rewrite")
w = replace_once(w,
    'if (File(d, "setup.iso").exists()) {\n            args += listOf("-device", "usb-storage,drive=setup", "-drive", "if=none,id=setup,format=raw,media=cdrom,readonly=on,file=$d/setup.iso")\n        }',
    'if (File(d, "setup/autounattend.xml").isFile) {\n            args += listOf("-device", "usb-storage,drive=setup", "-drive", "if=none,id=setup,format=raw,file=fat:rw:$d/setup")\n        }',
    "Windows setup FAT drive")

# Select the matching guest architecture, QEMU target and firmware from the inspected ISO.
w = w.replace(
    '        val dir = dir(ctx)\n        Engine.deleteTree(dir)',
    '        val dir = dir(ctx)\n        val architecture = WindowsIsoInspector.inspect(iso).architecture\n        Engine.deleteTree(dir)', 1)
w = w.replace('unattend(edition, user, password, language(iso.name))',
              'unattend(edition, user, password, language(iso.name), architecture)', 1)
w = w.replace(
    'prefs(ctx).edit().putString("iso", iso.canonicalPath).putBoolean("installed", false).apply()',
    'prefs(ctx).edit().putString("iso", iso.canonicalPath).putString("architecture", architecture).putBoolean("installed", false).apply()', 1)
w = w.replace(
    'Engine.firmware(ctx, "QUBE_ARM_VARS.fd").copyTo(File(dir(ctx), "vars.fd"), overwrite = true)',
    'val arch = prefs(ctx).getString("architecture", "ARM64")\n        if (arch == "X64") Engine.firmware(ctx, "QUBE_X64_VARS.fd").copyTo(File(dir(ctx), "vars.fd"), overwrite = true)\n        else if (arch == "ARM64") Engine.firmware(ctx, "QUBE_ARM_VARS.fd").copyTo(File(dir(ctx), "vars.fd"), overwrite = true)', 1)
w = w.replace(
    'Engine.firmware(ctx, "QUBE_ARM_VARS.fd").copyTo(File(dir, "vars.fd"), overwrite = true)\n        java.io.RandomAccessFile',
    'if (architecture == "X64") Engine.firmware(ctx, "QUBE_X64_VARS.fd").copyTo(File(dir, "vars.fd"), overwrite = true)\n        else if (architecture == "ARM64") Engine.firmware(ctx, "QUBE_ARM_VARS.fd").copyTo(File(dir, "vars.fd"), overwrite = true)\n        java.io.RandomAccessFile', 1)
w = w.replace(
    'private fun unattend(edition: Edition, user: String, password: String, lang: String?): String {',
    'private fun unattend(edition: Edition, user: String, password: String, lang: String?, architecture: String): String {', 1)
w = w.replace(
    'val c = """processorArchitecture="arm64" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS""""',
    'val setupArch = when (architecture) { "ARM64" -> "arm64"; "X64" -> "amd64"; "X86" -> "x86"; else -> error("Unsupported architecture: $architecture") }\n        val c = """processorArchitecture="$setupArch" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS""""', 1)
w = w.replace(
    '        val c = """processorArchitecture="$setupArch" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS""""',
    '''        val c = """processorArchitecture="$setupArch" publicKeyToken="31bf3856ad364e35" language="neutral" versionScope="nonSxS""""
        val diskConfig = if (architecture == "X86") """<DiskConfiguration><Disk wcm:action="add"><DiskID>0</DiskID><WillWipeDisk>true</WillWipeDisk><CreatePartitions><CreatePartition wcm:action="add"><Order>1</Order><Type>Primary</Type><Size>100</Size></CreatePartition><CreatePartition wcm:action="add"><Order>2</Order><Type>Primary</Type><Extend>true</Extend></CreatePartition></CreatePartitions><ModifyPartitions><ModifyPartition wcm:action="add"><Order>1</Order><PartitionID>1</PartitionID><Active>true</Active><Label>System</Label><Format>NTFS</Format></ModifyPartition><ModifyPartition wcm:action="add"><Order>2</Order><PartitionID>2</PartitionID><Label>Windows</Label><Letter>C</Letter><Format>NTFS</Format></ModifyPartition></ModifyPartitions></Disk></DiskConfiguration>""" else """<DiskConfiguration><Disk wcm:action="add"><DiskID>0</DiskID><WillWipeDisk>true</WillWipeDisk><CreatePartitions><CreatePartition wcm:action="add"><Order>1</Order><Type>EFI</Type><Size>300</Size></CreatePartition><CreatePartition wcm:action="add"><Order>2</Order><Type>MSR</Type><Size>16</Size></CreatePartition><CreatePartition wcm:action="add"><Order>3</Order><Type>Primary</Type><Extend>true</Extend></CreatePartition></CreatePartitions><ModifyPartitions><ModifyPartition wcm:action="add"><Order>1</Order><PartitionID>1</PartitionID><Label>System</Label><Format>FAT32</Format></ModifyPartition><ModifyPartition wcm:action="add"><Order>2</Order><PartitionID>3</PartitionID><Label>Windows</Label><Letter>C</Letter><Format>NTFS</Format></ModifyPartition></ModifyPartitions></Disk></DiskConfiguration>"""''', 1)
w = w.replace(
    '''<DiskConfiguration><Disk wcm:action="add"><DiskID>0</DiskID><WillWipeDisk>true</WillWipeDisk><CreatePartitions>
<CreatePartition wcm:action="add"><Order>1</Order><Type>EFI</Type><Size>300</Size></CreatePartition>
<CreatePartition wcm:action="add"><Order>2</Order><Type>MSR</Type><Size>16</Size></CreatePartition>
<CreatePartition wcm:action="add"><Order>3</Order><Type>Primary</Type><Extend>true</Extend></CreatePartition>
</CreatePartitions><ModifyPartitions>
<ModifyPartition wcm:action="add"><Order>1</Order><PartitionID>1</PartitionID><Label>System</Label><Format>FAT32</Format></ModifyPartition>
<ModifyPartition wcm:action="add"><Order>2</Order><PartitionID>3</PartitionID><Label>Windows</Label><Letter>C</Letter><Format>NTFS</Format></ModifyPartition>
</ModifyPartitions></Disk></DiskConfiguration>''',
    '$diskConfig', 1)
qa = w.find("    fun qemuArgs(ctx: Context): List<String> {")
qe = w.find("    /** Windows display language", qa)
if qa < 0 or qe < 0:
    raise SystemExit("Could not locate WindowsVm.qemuArgs block")
qemu = '''    fun qemuArgs(ctx: Context): List<String> {
        val s = settings(ctx)
        val d = dir(ctx).path
        val architecture = prefs(ctx).getString("architecture", "ARM64") ?: "ARM64"
        val legacyBios = prefs(ctx).getBoolean("legacyBios", false)
        val arm = architecture == "ARM64"
        val qemu = if (arm) "qemu-system-aarch64" else "qemu-system-x86_64"
        val args = mutableListOf(
            qemu, "-name", "WinDroid Windows $architecture",
            "-M", if (arm) "virt,gic-version=3" else "pc",
            "-accel", "tcg,thread=multi,tb-size=256",
            "-cpu", if (arm) "max,pauth-impdef=on" else if (legacyBios) "pentium3" else "max",
            "-smp", if (legacyBios) "1" else "\${s.cpus}", "-m", if (legacyBios) "1024M" else "\${s.ramMb}M",
        )
        when (architecture) {
            "ARM64" -> {
                val code = Engine.firmware(ctx, "QUBE_ARM_EFI.fd").absolutePath
                args += listOf("-drive", "if=pflash,format=raw,readonly=on,file=$code",
                    "-drive", "if=pflash,format=raw,file=$d/vars.fd", "-device", "ramfb")
            }
            "X64" -> {
                val code = Engine.firmware(ctx, "QUBE_X64_CODE.fd").absolutePath
                args += listOf("-drive", "if=pflash,format=raw,readonly=on,file=$code",
                    "-drive", "if=pflash,format=raw,file=$d/vars.fd", "-vga", "std")
            }
            "X86" -> args += listOf("-bios", Engine.firmware(ctx, "QUBE_X86_BIOS.bin").absolutePath, "-vga", "std")
            else -> throw IllegalArgumentException("Unsupported Windows guest architecture: $architecture")
        }
        if (architecture == "X86") {
            args += listOf("-drive", "if=ide,index=0,media=disk,format=raw,file=$d/disk.raw,cache=writeback")
        } else {
            args += listOf("-device", "nvme,drive=disk,serial=windroid0",
                "-drive", "if=none,id=disk,format=raw,file=$d/disk.raw,cache=writeback,aio=threads")
        }
        args += listOf("-rtc", "base=localtime")
        if (!legacyBios) {
            args += listOf("-device", "qemu-xhci", "-device", "usb-kbd", "-device", "usb-tablet",
                "-audiodev", "none,id=snd", "-device", "usb-audio,audiodev=snd")
        }
        args += listOf("-nic", if (legacyBios) "user,model=rtl8139" else "user,model=virtio-net-pci",
            "-vnc", if (legacyBios) "unix:$d/vnc.sock" else "unix:$d/vnc.sock,audiodev=snd",
            "-qmp", "unix:$d/qmp.sock,server=on,wait=off", "-monitor", "none", "-serial", "none")
        iso(ctx)?.let {
            if (legacyBios) args += listOf("-drive", "file=\${it.path},media=cdrom,if=ide,index=2,readonly=on", "-boot", "order=d,menu=on")
            else args += listOf("-device", "usb-storage,drive=install", "-drive", "if=none,id=install,format=raw,media=cdrom,readonly=on,file=\${it.path}")
        }
        if (File(d, "setup/autounattend.xml").isFile) args += listOf("-device", "usb-storage,drive=setup", "-drive", "if=none,id=setup,format=raw,file=fat:rw:$d/setup")
        return args
    }

'''
w = w[:qa] + qemu + w[qe:]

# Legacy Windows (XP/2000/2003) is BIOS/MBR + IDE + El Torito CD boot,
# not modern WinPE/UEFI + NVMe. Preserve its native text-mode setup flow.
w = w.replace(
    'val architecture = WindowsIsoInspector.inspect(iso).architecture',
    'val media = WindowsIsoInspector.inspect(iso)\n        val architecture = media.architecture\n        val legacyBios = media.isLegacyBiosMedia', 1)
w = w.replace(
    'File(dir, "setup").mkdirs()\n        File(dir, "setup/autounattend.xml").writeText(unattend(edition, user, password, language(iso.name), architecture))',
    'if (!legacyBios) {\n            File(dir, "setup").mkdirs()\n            File(dir, "setup/autounattend.xml").writeText(unattend(edition, user, password, language(iso.name), architecture))\n        }', 1)
w = w.replace(
    '.putString("architecture", architecture).putBoolean("installed", false)',
    '.putString("architecture", architecture).putBoolean("legacyBios", legacyBios).putBoolean("installed", false)', 1)
w = w.replace(
    'val architecture = prefs(ctx).getString("architecture", "ARM64") ?: "ARM64"\n        val arm = architecture == "ARM64"',
    'val architecture = prefs(ctx).getString("architecture", "ARM64") ?: "ARM64"\n        val legacyBios = prefs(ctx).getBoolean("legacyBios", false)\n        val arm = architecture == "ARM64"', 1)
w = w.replace(
    '"-cpu", if (arm) "max,pauth-impdef=on" else "max",\n            "-smp", "\${s.cpus}", "-m", "\${s.ramMb}M",',
    '"-cpu", if (arm) "max,pauth-impdef=on" else if (legacyBios) "pentium3" else "max",\n            "-smp", if (legacyBios) "1" else "\${s.cpus}", "-m", if (legacyBios) "1024M" else "\${s.ramMb}M",', 1)
w = w.replace(
    'if (architecture == "X86") {\n            args += listOf("-drive", "if=ide,index=0,media=disk,format=raw,file=$d/disk.raw,cache=writeback")',
    'if (architecture == "X86") {\n            args += listOf("-drive", "if=ide,index=0,media=disk,format=raw,file=$d/disk.raw,cache=writeback")', 1)
w = w.replace(
    'prepareSetupDisc(ctx)',
    'if (!legacyBios) prepareSetupDisc(ctx)', 1)
w = w.replace(
    'java.io.RandomAccessFile(File(dir, "disk.raw"), "rw").use { it.setLength(128L * 1024L * 1024L * 1024L) }',
    'java.io.RandomAccessFile(File(dir, "disk.raw"), "rw").use { it.setLength((if (legacyBios) 32L else 128L) * 1024L * 1024L * 1024L) }', 1)
w = w.replace(
    '"-audiodev", "none,id=snd", "-device", "usb-audio,audiodev=snd",\n            "-nic", "user,model=virtio-net-pci",',
    'if (!legacyBios) args += listOf("-audiodev", "none,id=snd", "-device", "usb-audio,audiodev=snd")\n        args += listOf("-nic", if (legacyBios) "user,model=rtl8139" else "user,model=virtio-net-pci")', 1)
vm_path.write_text(w)
vm_path.write_text(w)

# Remove the Alpine description and make the setup action prepare native QEMU.
setup = PANE / "app/src/main/java/io/github/jherobred/pane/Setup.kt"
ss = setup.read_text()
# Use Android's Storage Access Framework instead of legacy shared-storage
# permission + Downloads listFiles(), which is blocked by scoped storage.
# OpenDocument accepts any provider MIME type; inspect the ISO after selection.
picker_import = "import androidx.activity.result.contract.ActivityResultContracts"
if "kotlinx.coroutines.Dispatchers" not in ss:
    ss = ss.replace("import kotlinx.coroutines.delay", "import kotlinx.coroutines.Dispatchers\nimport kotlinx.coroutines.delay")
if "import kotlinx.coroutines.withContext" not in ss:
    ss = ss.replace("import kotlinx.coroutines.launch", "import kotlinx.coroutines.launch\nimport kotlinx.coroutines.withContext")
iso_start = ss.find("@Composable\nprivate fun IsoStep(")
iso_end = ss.find("@Composable\nprivate fun AccountStep(", iso_start)
if iso_start < 0 or iso_end < 0:
    raise SystemExit("Could not locate IsoStep/AccountStep boundaries in Setup.kt")
iso_picker = r'''@Composable
private fun IsoStep(onPick: (File) -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedName by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val freeGb = remember { StatFs(ctx.filesDir.path).availableBytes / 1e9 }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            error = null
            scope.launch(Dispatchers.IO) {
                runCatching {
                    val folder = File(ctx.filesDir, "selected-isos").apply { mkdirs() }
                    folder.listFiles()?.filter { it.isFile }?.forEach { it.delete() }
                    val target = File(folder, "selected-windows.iso")
                    ctx.contentResolver.openInputStream(uri)?.use { input ->
                        target.outputStream().buffered().use { output -> input.copyTo(output, 1024 * 1024) }
                    } ?: throw IllegalStateException("Android could not open the selected file")
                    if (target.length() == 0L) throw IllegalStateException("The selected file is empty")
                    target
                }.onSuccess { file ->
                    withContext(Dispatchers.Main) {
                        busy = false
                        selectedName = file.name
                        onPick(file)
                    }
                }.onFailure { failure ->
                    withContext(Dispatchers.Main) {
                        busy = false
                        error = failure.message ?: "Could not read the selected ISO"
                    }
                }
            }
        }
    }

    Panel(
        "Choose a Windows ISO",
        "Browse internal storage, Downloads, USB storage or any Android file provider. ARM64, x64, x86 and legacy ISO files can be selected; WinDroid inspects the image after selection.",
    ) {
        PrimaryButton("Browse for ISO", icon = Glyphs.Disc, enabled = !busy) {
            picker.launch(arrayOf("*/*"))
        }
        if (busy) {
            Spacer(Modifier.height(14.dp))
            Text("Importing ISO into WinDroid…", color = Pane.Ink, fontSize = 14.sp)
            Spacer(Modifier.height(10.dp))
            Progress(-1f)
        }
        selectedName?.let {
            Spacer(Modifier.height(12.dp))
            Text("Selected: $it", color = Pane.Ink, fontSize = 13.sp)
        }
        error?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = Pane.Danger, fontSize = 13.sp)
        }
        Spacer(Modifier.height(14.dp))
        Text(
            "The ISO is copied into app storage before inspection. %.1f GB currently free.".format(freeGb),
            color = if (freeGb < 10) Pane.Amber else Pane.Faint, fontSize = 13.sp,
        )
    }
}

'''
ss = ss[:iso_start] + iso_picker + ss[iso_end:]
# Update copy and labels without relying on filename-filter snippets.
ss = ss.replace('"Windows image"', '"Windows ISO"')
setup.write_text(ss)

# Add a Linux ARM64 guest screen using the same native QEMU process.
linux_src = ROOT / "patches/NativeLinuxGuest.kt"
if not linux_src.is_file():
    raise SystemExit(f"Missing native Linux guest implementation: {linux_src}")
linux_dst = PANE / "app/src/main/java/io/github/jherobred/pane/NativeLinuxGuest.kt"
shutil.copy2(linux_src, linux_dst)

# Add a Linux guest card to the home screen and route it to the Linux guest UI.
home = PANE / "app/src/main/java/io/github/jherobred/pane/Home.kt"
h = home.read_text()
home_start = h.find("fun HomeScreen(")
if home_start < 0:
    raise SystemExit("Could not locate HomeScreen declaration")
home_line_end = h.find("\n", home_start)
if home_line_end < 0:
    home_line_end = len(h)
home_line = h[home_start:home_line_end]
if "onLinux" not in home_line:
    close = home_line.rfind(")")
    if close < 0:
        raise SystemExit("HomeScreen parameter list is malformed")
    home_line = home_line[:close] + ", onLinux: () -> Unit" + home_line[close:]
    h = h[:home_start] + home_line + h[home_line_end:]
if "LinuxGuestCard(onLinux)" not in h:
    anchor = re.search(r'(?m)^\s*Stagger\(\d+\) \{ DeviceStrip\(\) \}', h)
    if not anchor:
        raise SystemExit("Could not locate HomeScreen DeviceStrip for Linux guest card")
    h = h[:anchor.start()] + '            Stagger(4) { LinuxGuestCard(onLinux) }\n' + h[anchor.start():]
home.write_text(h)

manifest = PANE / "app/src/main/AndroidManifest.xml"
manifest_text = manifest.read_text()
if "android.permission.FOREGROUND_SERVICE_SPECIAL_USE" not in manifest_text:
    manifest_text = manifest_text.replace(
        '<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />',
        '<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />\n    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE" />'
    )
manifest_text = manifest_text.replace(
    '<service\n            android:name=".VmService"\n            android:exported="false" />',
    '<service android:name=".VmService" android:exported="false" android:foregroundServiceType="specialUse">\n'
    '            <property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="Runs the Windows ARM64 virtual machine" />\n'
    '        </service>'
)
if 'android:name=".LinuxGuestService"' not in manifest_text:
    service_decl = """
        <service android:name=".LinuxGuestService" android:exported="false" android:foregroundServiceType="specialUse">
            <property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="Runs a user-selected Linux ARM64 virtual machine" />
        </service>
"""
    manifest_text = manifest_text.replace("</application>", service_decl + "    </application>")
manifest.write_text(manifest_text)

activity = PANE / "app/src/main/java/io/github/jherobred/pane/MainActivity.kt"
a = activity.read_text()
if '"linux" -> LinuxGuestScreen' not in a:
    a = replace_once(a,
        '                        "machine" -> MachineScreen(onHome = { screen = "home" })',
        '                        "machine" -> MachineScreen(onHome = { screen = "home" })\n                        "linux" -> LinuxGuestScreen(onBack = { screen = "home" })',
        "Linux guest navigation")
# Adapt the current HomeScreen call regardless of whether PocketNT added onNative.
for line in a.splitlines():
    if 'else -> HomeScreen(onSetup = { screen = "setup" }, onOpen = { screen = "machine" }' in line and "onLinux" not in line:
        old = line
        close = old.rfind(")")
        if close < 0:
            raise SystemExit("MainActivity HomeScreen call is malformed")
        new = old[:close] + ', onLinux = { screen = "linux" })' + old[close + 1:]
        a = a.replace(old, new, 1)
        break
activity.write_text(a)

# No launch path may invoke the old Alpine/PRoot host runtime.
service = (PANE / "app/src/main/java/io/github/jherobred/pane/VmService.kt").read_text()
engine = (PANE / "app/src/main/java/io/github/jherobred/pane/Engine.kt").read_text()
if "Engine.proot" in service or "ALPINE =" in engine or "proot(" in engine:
    raise SystemExit("Alpine/PRoot references remain in the Windows engine path")
print("Replaced Alpine/PRoot runtime with native Android QEMU; retained direct Linux ARM64 guest support.")
