from pathlib import Path
import shutil

root = Path("app/src/main")
java = root / "java/io/github/jherobred/pane"
java.mkdir(parents=True, exist_ok=True)
# Replace the upstream engine with the resumable installer maintained in this patch set.
shutil.copy2(Path("../patches") / "Engine.kt", java / "Engine.kt")
# Prefer hardware virtualization for the native ARM64 Windows 11 guest when Android
# exposes a usable KVM device. x86 XP remains TCG because ARM KVM cannot execute x86.
windows_vm = java / "WindowsVm.kt"
w = windows_vm.read_text()
if "val kvmAvailable = File(\"/dev/kvm\")" not in w:
    tb_line = '        val tb = if (s.ramMb >= 6144) 512 else 256'
    if tb_line not in w:
        raise SystemExit("WindowsVm TCG code-cache insertion point missing")
    w = w.replace(tb_line, tb_line + '''
        // KVM can accelerate the ARM64 guest only; it cannot accelerate the x86 XP guest.
        val kvmAvailable = File("/dev/kvm").let { it.exists() && it.canRead() && it.canWrite() }''', 1)
    w = w.replace('''            "-accel", "tcg,thread=multi,tb-size=$tb",
            // pauth-impdef swaps the costly standard pointer-auth cipher for a cheap one under emulation.
            "-cpu", "max,pauth-impdef=on",''', '''            "-accel", if (kvmAvailable) "kvm" else "tcg,thread=multi,tb-size=$tb",
            // KVM uses host CPU features; TCG uses the portable emulated ARM CPU.
            "-cpu", if (kvmAvailable) "host" else "max,pauth-impdef=on",''', 1)
    windows_vm.write_text(w)

for name in ("XpArm64Vm.kt", "XpArm64Service.kt", "XpArm64Screen.kt", "XpArm64Card.kt"):
    shutil.copy2(Path("../patches") / name, java / name)

home = java / "Home.kt"
s = home.read_text()
old_sig = "fun HomeScreen(onSetup: () -> Unit, onOpen: () -> Unit) {"
new_sig = "fun HomeScreen(onSetup: () -> Unit, onOpen: () -> Unit, onXpOpen: () -> Unit) {"
if old_sig in s:
    s = s.replace(old_sig, new_sig, 1)
elif new_sig not in s:
    raise SystemExit("HomeScreen signature not found")
marker = "Stagger(8) { Tiny11StudioCard() }"
if marker not in s:
    raise SystemExit("Tiny11 Studio insertion point missing")
if "XpArm64Card(onOpen = onXpOpen)" not in s:
    s = s.replace(marker, marker + """
            Spacer(Modifier.height(18.dp))
            Stagger(9) { XpArm64Card(onOpen = onXpOpen) }""", 1)
home.write_text(s)

activity = java / "MainActivity.kt"
s = activity.read_text()
if '"xp" -> XpArm64Screen(onHome = { screen = "home" })' not in s:
    needle = '"machine" -> MachineScreen(onHome = { screen = "home" })'
    if needle not in s: raise SystemExit("MainActivity machine route missing")
    s = s.replace(needle, needle + '\n                        "xp" -> XpArm64Screen(onHome = { screen = "home" })', 1)
needle = "HomeScreen(onSetup = { screen = \"setup\" }, onOpen = { screen = \"machine\" })"
replacement = "HomeScreen(onSetup = { screen = \"setup\" }, onOpen = { screen = \"machine\" }, onXpOpen = { screen = \"xp\" })"
if needle in s:
    s = s.replace(needle, replacement, 1)
elif replacement not in s:
    raise SystemExit("HomeScreen invocation not found")
activity.write_text(s)

manifest = root / "AndroidManifest.xml"
s = manifest.read_text()
service = '<service android:name=".XpArm64Service" android:exported="false" />'
if service not in s:
    needle = '<service\n            android:name=".VmService"\n            android:exported="false" />'
    if needle not in s: raise SystemExit("VmService manifest declaration missing")
    s = s.replace(needle, needle + "\n\n        " + service, 1)
manifest.write_text(s)
print("Integrated genuine XP x86 guest using ARM64-hosted TCG, plus KVM probing for the native ARM64 VM.")
