#!/usr/bin/env python3
"""Integrate the experimental QubeVM native QEMU libraries into the Pane-based WinDroid app."""
from pathlib import Path
import shutil
import sys

ROOT = Path(__file__).resolve().parents[1]
PANE = Path(sys.argv[1]).resolve()
NATIVE = Path(sys.argv[2]).resolve()

def replace_once(text: str, old: str, new: str, label: str) -> str:
    count = text.count(old)
    if count != 1:
        raise SystemExit(f"{label}: expected one match, found {count}")
    return text.replace(old, new, 1)

src_libs = NATIVE / "qubevm/src/main/libs/arm64-v8a"
dst_libs = PANE / "app/src/main/jniLibs/arm64-v8a"
if not src_libs.is_dir():
    raise SystemExit(f"Native library output directory missing: {src_libs}")
required = ("libqube.so", "libcompat-qube.so", "libcompat-musl.so",
            "libqemu-system-aarch64.so", "libqemu-system-x86_64.so")
for name in required:
    source = src_libs / name
    if not source.is_file() or source.stat().st_size == 0:
        raise SystemExit(f"Required native QEMU component missing: {source}")
dst_libs.mkdir(parents=True, exist_ok=True)
for source in src_libs.glob("*.so"):
    shutil.copy2(source, dst_libs / source.name)

# Preserve third-party notices inside the APK alongside the native libraries.
assets = PANE / "app/src/main/assets"
license_dir = assets / "licenses"
license_dir.mkdir(parents=True, exist_ok=True)
license_sources = (
    (NATIVE / "COPYING", "QubeVM-COPYING.txt"),
    (NATIVE / "qubevm/src/main/jni/qemu/COPYING", "QEMU-COPYING.txt"),
    (NATIVE / "qubevm/src/main/jni/glib/COPYING", "GLib-COPYING.txt"),
    (NATIVE / "qubevm/src/main/jni/pixman/COPYING", "Pixman-COPYING.txt"),
    (NATIVE / "qubevm/src/main/jni/libffi/LICENSE", "libffi-LICENSE.txt"),
    (NATIVE / "qubevm/src/main/jni/libepoxy/COPYING", "libepoxy-COPYING.txt"),
    (NATIVE / "qubevm/src/main/jni/virglrenderer/COPYING", "Virglrenderer-COPYING.txt"),
    (NATIVE / "qubevm/src/main/jni/qemu/subprojects/libslirp/COPYING", "libslirp-COPYING.txt"),
)
for source, name in license_sources:
    if source.is_file():
        shutil.copy2(source, license_dir / name)
for required_license in ("QubeVM-COPYING.txt", "QEMU-COPYING.txt"):
    if not (license_dir / required_license).is_file():
        raise SystemExit(f"Required third-party license missing: {required_license}")
(assets / "THIRD_PARTY_NOTICES.txt").write_text("""WinDroid Native Engine includes QEMU 11.2.0 and the Android native build/JNI integration from QubeVM.
QubeVM source: https://github.com/rhn-1k/QubeVM/tree/d0e26e98edc79a9862e8044781c0e9e1e0a5b062
Pane source: https://github.com/jherobred/Windows11-On-Mobile/tree/4dde754cc6d1f1992f083317fe3dc6eb68e1d7d0
QEMU source: https://download.qemu.org/qemu-11.2.0.tar.xz
The build workflow and WinDroid integration modifications are in the aviruprs-lgtm/arm64-vm repository, branch windroid-native-engine.
Applicable license texts are in the licenses/ directory.
""")

java_dst = PANE / "app/src/main/java/com/max2idea/android/qube/jni/VMExecutor.java"
java_dst.parent.mkdir(parents=True, exist_ok=True)
shutil.copy2(ROOT / "patches/NativeQemuVmExecutor.java", java_dst)
kotlin_dst = PANE / "app/src/main/java/io/github/jherobred/pane/NativeQemu.kt"
shutil.copy2(ROOT / "patches/NativeQemu.kt", kotlin_dst)

windows_vm = PANE / "app/src/main/java/io/github/jherobred/pane/WindowsVm.kt"
w = windows_vm.read_text()
needle = '        val tb = if (s.ramMb >= 6144) 512 else 256\n'
insert = needle + '''        val firmwareCode = if (NativeQemu.isAvailable(ctx)) {
            val target = File(dir(ctx), "native-qemu/edk2-aarch64-code.fd")
            if (!target.isFile) {
                val source = File(Engine.root(ctx), "usr/share/qemu/edk2-aarch64-code.fd")
                check(source.isFile) { "UEFI firmware is missing: ${source.path}" }
                target.parentFile?.mkdirs()
                source.copyTo(target, overwrite = true)
            }
            target.absolutePath
        } else "/usr/share/qemu/edk2-aarch64-code.fd"
'''
w = replace_once(w, needle, insert, "WindowsVm firmware selector")
w = replace_once(w,
    '"-drive", "if=pflash,format=raw,readonly=on,file=/usr/share/qemu/edk2-aarch64-code.fd",',
    '"-drive", "if=pflash,format=raw,readonly=on,file=$firmwareCode",',
    "WindowsVm native UEFI path")
windows_vm.write_text(w)

service = PANE / "app/src/main/java/io/github/jherobred/pane/VmService.kt"
s = service.read_text()
s = replace_once(s,
    '    @Volatile private var process: Process? = null\n',
    '    @Volatile private var process: Process? = null\n'
    '    @Volatile private var nativeThread: Thread? = null\n'
    '    @Volatile private var nativeRunning = false\n',
    "VmService native session state")
s = replace_once(s,
    '            KILL -> {\n'
    '                killed = true\n'
    '                // proot shrugs off SIGTERM. Ask QEMU to quit; SIGKILL proot (and its children) if that fails.\n'
    '                thread {\n'
    '                    runCatching { qmp(this, "quit") }\n'
    '                    Thread.sleep(3000)\n'
    '                    process?.destroyForcibly()\n'
    '                }\n'
    '            }\n',
    '            KILL -> {\n'
    '                killed = true\n'
    '                if (nativeRunning) {\n'
    '                    thread { runCatching { NativeQemu.stop() } }\n'
    '                } else {\n'
    '                    thread {\n'
    '                        runCatching { qmp(this, "quit") }\n'
    '                        Thread.sleep(3000)\n'
    '                        process?.destroyForcibly()\n'
    '                    }\n'
    '                }\n'
    '            }\n',
    "VmService native stop handling")
s = replace_once(s,
    '            else -> if (process == null && !launching) {\n',
    '            else -> if (process == null && !nativeRunning && nativeThread == null && !launching) {\n',
    "VmService duplicate-start guard")

start = s.index("    private fun launch() {")
end = s.index("\n    private fun finish(error: String?) {", start)
launch = '''    private fun launch() {
        val dir = WindowsVm.dir(this)
        File(dir, "vnc.sock").delete()
        File(dir, "qmp.sock").delete()
        val fresh = WindowsVm.isDiskFresh(this)
        try {
            if (fresh) {
                WindowsVm.resetFirmware(this)
                WindowsVm.prepareSetupDisc(this)
            }
        } catch (e: Exception) {
            finish("Couldn't prepare Windows boot media: ${e.message}")
            return
        }

        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pane:windows").apply { acquire() }

        if (NativeQemu.isAvailable(this)) {
            nativeRunning = true
            val worker = thread(start = false, name = "native-qemu") {
                val nativeError = runCatching {
                    val result = NativeQemu.run(this@VmService, WindowsVm.qemuArgs(this@VmService))
                    if (result.startsWith("Error") || result.startsWith("Cannot") ||
                        result == "VM Already started") result else null
                }.getOrElse { it.message ?: it.toString() }

                if (nativeError != null && !killed) {
                    // If dlopen/JNI startup fails, retain a working PRoot path instead of stranding the VM.
                    val fallback = try {
                        Engine.proot(this@VmService, WindowsVm.qemuArgs(this@VmService),
                            WindowsVm.binds(this@VmService)).start()
                    } catch (e: Exception) {
                        nativeRunning = false
                        finish("Native QEMU failed: $nativeError\\nPRoot fallback failed: ${e.message}")
                        return@thread
                    }
                    process = fallback
                    nativeRunning = false
                    val tail = ArrayDeque<String>()
                    File(dir, "qemu.log").bufferedWriter().use { log ->
                        runCatching {
                            fallback.inputStream.bufferedReader().forEachLine {
                                log.appendLine(it)
                                log.flush()
                                tail.addLast(it)
                                if (tail.size > 15) tail.removeFirst()
                            }
                        }
                    }
                    val code = fallback.waitFor()
                    finish(
                        when {
                            code == 0 || killed -> null
                            code == 137 -> "Android stopped Windows in the background. In Developer options, turn on " +
                                "\\"Disable child process restrictions\\", then start Windows again.\\n\\n" + tail.joinToString("\\n")
                            else -> "QEMU stopped with code $code.\\n\\n" + tail.joinToString("\\n")
                        }
                    )
                } else {
                    nativeRunning = false
                    nativeThread = null
                    finish(if (killed) null else nativeError)
                }
            }
            nativeThread = worker
            worker.start()
        } else {
            val p = try {
                Engine.proot(this, WindowsVm.qemuArgs(this), WindowsVm.binds(this)).start()
            } catch (e: Exception) {
                finish("Couldn't start QEMU: ${e.message}")
                return
            }
            process = p
            thread(name = "qemu-output") {
                val tail = ArrayDeque<String>()
                File(dir, "qemu.log").bufferedWriter().use { log ->
                    runCatching {
                        p.inputStream.bufferedReader().forEachLine {
                            log.appendLine(it)
                            log.flush()
                            tail.addLast(it)
                            if (tail.size > 15) tail.removeFirst()
                        }
                    }
                }
                val code = p.waitFor()
                finish(
                    when {
                        code == 0 || killed -> null
                        code == 137 -> "Android stopped Windows in the background. In Developer options, turn on " +
                            "\\"Disable child process restrictions\\", then start Windows again.\\n\\n" + tail.joinToString("\\n")
                        else -> "QEMU stopped with code $code.\\n\\n" + tail.joinToString("\\n")
                    }
                )
            }
        }

        thread(name = "qemu-ready") {
            val vnc = File(dir, "vnc.sock")
            repeat(600) {
                if (!isSessionActive()) return@thread
                if (vnc.exists()) {
                    state.value = VmState.Running(System.currentTimeMillis())
                    getSystemService(NotificationManager::class.java).notify(1, notification("Windows 11 is running"))
                    if (fresh) repeat(200) {
                        if (!isSessionActive()) return@thread
                        runCatching { qmp(this, "send-key", """{"keys":[{"type":"qcode","data":"ret"}]}""") }
                        Thread.sleep(1500)
                    }
                    return@thread
                }
                Thread.sleep(100)
            }
        }
    }

    private fun isSessionActive(): Boolean = process != null || nativeRunning
'''
s = s[:start] + launch + s[end:]
s = replace_once(s,
    '    private fun finish(error: String?) {\n        process = null\n',
    '    private fun finish(error: String?) {\n        process = null\n        nativeRunning = false\n        nativeThread = null\n',
    "VmService finish state")
s = replace_once(s,
    '    override fun onDestroy() {\n        process?.destroyForcibly()\n',
    '    override fun onDestroy() {\n        process?.destroyForcibly()\n        if (nativeRunning) runCatching { NativeQemu.stop() }\n',
    "VmService destruction")
service.write_text(s)


# Replace the upstream installer with WinDroid's resumable, diagnostic-aware Alpine installer.
engine_dst = PANE / "app/src/main/java/io/github/jherobred/pane/Engine.kt"
shutil.copy2(ROOT / "patches/Engine.kt", engine_dst)

# Add a one-tap diagnostic copy action to the Alpine/QEMU engine failure screen.
setup = PANE / "app/src/main/java/io/github/jherobred/pane/Setup.kt"
ss = setup.read_text()
# Use fully qualified Android framework names so this patch is independent of the
# upstream Setup.kt import list and cannot create unresolved imports.
failure = '''                    Text(engine.message, color = Pane.Danger, fontSize = 13.sp)
                    Spacer(Modifier.height(16.dp))'''
replacement = '''                    Text(engine.message, color = Pane.Danger, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    GhostButton("Copy log") {
                        val clipboard = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("WinDroid engine installation log", Engine.logText(ctx)))
                        android.widget.Toast.makeText(ctx, "Installation log copied", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    Spacer(Modifier.height(16.dp))'''
if failure not in ss:
    raise SystemExit("Setup engine failure UI insertion point not found")
ss = ss.replace(failure, replacement, 1)
setup.write_text(ss)

# Add the in-app Windows image builder and retain the Tiny11 component guide.
builder_dst = PANE / "app/src/main/java/io/github/jherobred/pane/Builder.kt"
shutil.copy2(ROOT / "patches/Builder.kt", builder_dst)
tiny_dst = PANE / "app/src/main/java/io/github/jherobred/pane/Tiny11Studio.kt"
shutil.copy2(ROOT / "patches/Tiny11Studio.kt", tiny_dst)

# Add the local SAF-based offline ISO intake/workspace screen.
offline_dst = PANE / "app/src/main/java/io/github/jherobred/pane/OfflineWorkspace.kt"
shutil.copy2(ROOT / "patches/OfflineWorkspace.kt", offline_dst)
inspector_dst = PANE / "app/src/main/java/io/github/jherobred/pane/WindowsIsoInspector.kt"
shutil.copy2(ROOT / "patches/WindowsIsoInspector.kt", inspector_dst)
builder_text = builder_dst.read_text()
builder_text = replace_once(builder_text,
    "        Tiny11StudioCard()",
    "        OfflineWorkspaceCard()\n        Tiny11StudioCard()",
    "Builder offline workspace card")
builder_dst.write_text(builder_text)

home = PANE / "app/src/main/java/io/github/jherobred/pane/Home.kt"
hs = home.read_text()
hs = replace_once(hs,
    "fun HomeScreen(onSetup: () -> Unit, onOpen: () -> Unit) {",
    "fun HomeScreen(onSetup: () -> Unit, onOpen: () -> Unit, onBuilder: () -> Unit) {",
    "HomeScreen image builder callback")
hs = replace_once(hs,
    "            Spacer(Modifier.height(20.dp))\n            Stagger(3) { DeviceStrip() }",
    "            Spacer(Modifier.height(20.dp))\n"
    '            Stagger(3) { PrimaryButton("Build custom Windows image", onClick = onBuilder) }\n'
    "            Spacer(Modifier.height(20.dp))\n"
    "            Stagger(4) { DeviceStrip() }",
    "HomeScreen image builder entry")
home.write_text(hs)

activity = PANE / "app/src/main/java/io/github/jherobred/pane/MainActivity.kt"
ms = activity.read_text()
ms = replace_once(ms,
    '                        "machine" -> MachineScreen(onHome = { screen = "home" })',
    '                        "machine" -> MachineScreen(onHome = { screen = "home" })\n'
    '                        "builder" -> BuilderScreen(onBack = { screen = "home" })',
    "MainActivity builder route")
ms = replace_once(ms,
    '                        else -> HomeScreen(onSetup = { screen = "setup" }, onOpen = { screen = "machine" })',
    '                        else -> HomeScreen(onSetup = { screen = "setup" }, onOpen = { screen = "machine" }, onBuilder = { screen = "builder" })',
    "MainActivity builder navigation")
activity.write_text(ms)

print("Integrated native QEMU, PRoot fallback, Tiny11 guide, and Windows image builder.")
print(f"Packaged {len(list(dst_libs.glob('*.so')))} ARM64 shared libraries.")
