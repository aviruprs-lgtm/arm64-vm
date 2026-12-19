from pathlib import Path
import shutil

root = Path("app/src/main")
java = root / "java/io/github/jherobred/pane"
java.mkdir(parents=True, exist_ok=True)
# Replace the upstream engine with the resumable installer maintained in this patch set.
shutil.copy2(Path("../patches") / "Engine.kt", java / "Engine.kt")
for name in ("XpArm64Vm.kt", "XpArm64Service.kt", "XpArm64Screen.kt", "XpArm64Card.kt"):
    shutil.copy2(Path("../patches") / name, java / name)


# If a device exposes /dev/kvm but QEMU rejects KVM at startup, retry the ARM64
# Windows guest with multi-threaded TCG instead of leaving the user with a dead VM.
vm_service = java / "VmService.kt"
v = vm_service.read_text()
launch = "Engine.proot(this, WindowsVm.qemuArgs(this), WindowsVm.binds(this)).start()"
fallback = """run {
                var candidate = Engine.proot(this, WindowsVm.qemuArgs(this), WindowsVm.binds(this)).start()
                if (WindowsVm.preferKvm(this) && WindowsVm.kvmDeviceAccessible()) {
                    Thread.sleep(1200)
                    if (!candidate.isAlive) {
                        candidate = Engine.proot(this, WindowsVm.qemuArgs(this, forceTcg = true), WindowsVm.binds(this)).start()
                    }
                }
                candidate
            }"""
if "forceTcg = true" not in v:
    if launch not in v:
        raise SystemExit("VmService QEMU launch insertion point missing")
    v = v.replace(launch, fallback, 1)
    vm_service.write_text(v)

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
