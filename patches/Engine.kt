package io.github.jherobred.pane

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.security.MessageDigest

/** Alpine Linux under proot, with QEMU from Alpine packages. Installation is resumable. */
object Engine {
    private const val ALPINE = "v3.24"
    private const val VERSION = "3.24.5-arm64-i386-optional"
    private val installLock = Mutex()
    @Volatile private var activeLog: File? = null

    private fun log(line: String) {
        val target = activeLog ?: return
        synchronized(target) { target.appendText("${System.currentTimeMillis()} $line\n") }
    }

    fun logText(ctx: Context): String = File(ctx.filesDir, "engine-install.log").let {
        if (it.isFile) it.readText() else "No engine installation log exists yet."
    }
    private val ROOTFS = mapOf(
        "aarch64" to ("alpine-minirootfs-3.24.3-aarch64.tar.gz" to "4d3f80afaebd447c5591a63a73bde380a149fe8b2d85488cafabb2ff97551f50"),
        "x86_64" to ("alpine-minirootfs-3.24.3-x86_64.tar.gz" to "f8e1cafba9b1b283b5d30d06f9885c8d2bc161ffe9083ade8e2e157813a53407"),
    )
    private val BASE_PACKAGES = listOf("qemu-system-aarch64", "qemu-system-x86_64", "qemu-img", "xorriso", "wimlib", "libusb")
    // Alpine does not publish qemu-system-i386 for every host architecture.
    // The x86_64 system emulator can boot 32-bit x86 guests too.
    private fun packagesFor(hostArch: String) =
        if (hostArch == "x86_64") BASE_PACKAGES + "qemu-system-i386" else BASE_PACKAGES

    sealed interface State {
        data object Missing : State
        data class Working(val step: String, val progress: Float) : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    val state = MutableStateFlow<State>(State.Missing)
    fun root(ctx: Context) = File(ctx.filesDir, "alpine")
    private fun marker(ctx: Context) = File(ctx.filesDir, "engine.version")

    private fun rootfsUsable(root: File): Boolean =
        File(root, "etc/alpine-release").isFile &&
        (File(root, "sbin/apk").exists() || File(root, "usr/sbin/apk").exists() || File(root, "usr/bin/apk").exists()) &&
        File(root, "bin/busybox").exists() &&
        File(root, "etc/apk").isDirectory

    private fun toolsUsable(root: File, hostArch: String): Boolean =
        File(root, "usr/bin/qemu-system-aarch64").exists() &&
        File(root, "usr/bin/qemu-system-x86_64").exists() &&
        (hostArch != "x86_64" || File(root, "usr/bin/qemu-system-i386").exists()) &&
        File(root, "usr/bin/qemu-img").exists() &&
        File(root, "usr/bin/wimlib-imagex").exists() &&
        (File(root, "usr/lib/libusb-1.0.so.0").exists() || File(root, "usr/lib/libusb-1.0.so").exists()) &&
        File(root, "usr/bin/xorriso").exists()

    private fun hostArch(): String? = when (Build.SUPPORTED_ABIS.firstOrNull()) {
        "x86_64" -> "x86_64"
        "arm64-v8a" -> "aarch64"
        else -> null // ARMv7 can install the app, but this Windows VM engine is 64-bit only.
    }

    fun isReady(ctx: Context): Boolean {
        val hostArch = hostArch() ?: return false
        val r = root(ctx)
        if (!rootfsUsable(r) || !toolsUsable(r, hostArch)) return false
        // Recover the marker if Android killed the app after apk completed but before marker commit.
        if (marker(ctx).let { !it.isFile || runCatching { it.readText() }.getOrNull() != VERSION }) {
            runCatching { writeMarker(ctx) }
        }
        return marker(ctx).let { it.isFile && runCatching { it.readText() }.getOrNull() == VERSION }
    }

    fun refresh(ctx: Context) {
        if (state.value !is State.Working) state.value = if (isReady(ctx)) State.Ready else State.Missing
    }

    suspend fun install(ctx: Context) = withContext(Dispatchers.IO) {
        installLock.withLock {
            if (isReady(ctx)) {
                state.value = State.Ready
                return@withLock
            }
            activeLog = File(ctx.filesDir, "engine-install.log").also {
                it.writeText("WinDroid engine installation\nAndroid API: ${Build.VERSION.SDK_INT}\nABIs: ${Build.SUPPORTED_ABIS.joinToString()}\n")
            }
            log("Starting engine install; Alpine=$ALPINE version=$VERSION")
            state.value = State.Working("Preparing Alpine Linux", -1f)
            try {
                val arch = hostArch() ?: error("This device can install WinDroid, but Windows virtualization currently requires a 64-bit Android system (ARM64 or x86_64). ARMv7 Windows support is not available in this build.")
                val (archiveName, expectedSha) = ROOTFS.getValue(arch)
                val root = root(ctx)
                if (!rootfsUsable(root)) {
                    state.value = State.Working("Downloading Alpine Linux", -1f)
                    val staging = File(ctx.filesDir, "alpine.installing")
                    deleteTree(staging)
                    staging.mkdirs()
                    val archive = File(ctx.cacheDir, "$archiveName.part")
                    archive.delete()
                    download("https://dl-cdn.alpinelinux.org/alpine/$ALPINE/releases/$arch/$archiveName", archive, expectedSha)
                    state.value = State.Working("Unpacking Alpine Linux", -1f)
                    run(ProcessBuilder("tar", "xzf", archive.path, "-C", staging.path))
                    archive.delete()
                    check(rootfsUsable(staging)) { "Alpine root filesystem extraction is incomplete." }
                    File(staging, "etc/resolv.conf").writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
                    File(staging, "etc/apk/repositories").writeText(
                        "https://dl-cdn.alpinelinux.org/alpine/$ALPINE/main\nhttps://dl-cdn.alpinelinux.org/alpine/$ALPINE/community\n"
                    )
                    if (root.exists()) deleteTree(root)
                    check(staging.renameTo(root)) { "Could not finalize Alpine root filesystem." }
                }

                // Reuse a valid rootfs and installed packages after activity/process recreation.
                File(root, "etc/resolv.conf").writeText("nameserver 1.1.1.1\nnameserver 8.8.8.8\n")
                File(root, "etc/apk/repositories").writeText(
                    "https://dl-cdn.alpinelinux.org/alpine/$ALPINE/main\nhttps://dl-cdn.alpinelinux.org/alpine/$ALPINE/community\n"
                )
                if (!toolsUsable(root, arch)) {
                    state.value = State.Working("Refreshing Alpine package indexes", -1f)
                    log("Refreshing APK indexes")
                    run(proot(ctx, listOf("apk", "update")))
                    val packages = packagesFor(arch)
                    packages.forEachIndexed { index, pkg ->
                        if (pkg == "qemu-system-aarch64" && File(root, "usr/bin/qemu-system-aarch64").isFile) return@forEachIndexed
                        state.value = State.Working("Installing $pkg", index.toFloat() / packages.size)
                        log("Installing package: $pkg")
                        try {
                            run(proot(ctx, listOf("apk", "add", "--no-progress", pkg))) { line ->
                                log(line)
                            }
                        } catch (failure: Exception) {
                            log("PACKAGE FAILURE [$pkg]: ${failure.message}")
                            throw IllegalStateException("Could not install $pkg. Tap Copy log and send the diagnostic text.\\n${failure.message}", failure)
                        }
                        log("Installed package: $pkg")
                    }
                }
                check(toolsUsable(root, arch)) {
                    "QEMU installation is incomplete: expected qemu-system-aarch64, qemu-img and xorriso."
                }
                writeMarker(ctx)
                state.value = State.Ready
            } catch (e: Exception) {
                log("INSTALL FAILED: ${e.stackTraceToString()}")
                state.value = State.Failed(e.message ?: e.toString())
            } finally {
                log("Installer finished; state=${state.value::class.simpleName}")
                activeLog = null
            }
        }
    }

    private fun writeMarker(ctx: Context) {
        val tmp = File(ctx.filesDir, "engine.version.tmp")
        tmp.writeText(VERSION)
        val target = marker(ctx)
        if (target.exists()) target.delete()
        check(tmp.renameTo(target)) { "Could not save QEMU engine completion marker." }
    }

    fun proot(ctx: Context, cmd: List<String>, binds: List<String> = emptyList()): ProcessBuilder {
        val lib = ctx.applicationInfo.nativeLibraryDir
        val tmp = File(ctx.filesDir, "tmp").apply { mkdirs() }
        val args = mutableListOf(
            "$lib/libproot.so", "--kill-on-exit", "--link2symlink", "-0",
            "-r", root(ctx).path, "-b", "/dev", "-b", "/proc", "-b", "/sys", "-w", "/root",
        )
        binds.forEach { args += listOf("-b", it) }
        args += listOf("/usr/bin/env", "-i", "PATH=/usr/sbin:/usr/bin:/sbin:/bin", "HOME=/root", "TMPDIR=/tmp", "LANG=C.UTF-8")
        args += cmd
        return ProcessBuilder(args).redirectErrorStream(true).apply {
            environment()["LD_LIBRARY_PATH"] = lib
            environment()["PROOT_LOADER"] = "$lib/libproot-loader.so"
            environment()["PROOT_TMP_DIR"] = tmp.path
        }
    }

    fun run(pb: ProcessBuilder, onLine: (String) -> Unit = {}) {
        log("COMMAND: ${pb.command().joinToString(" ")}")
        val p = pb.start()
        val tail = ArrayDeque<String>()
        p.inputStream.bufferedReader().forEachLine {
            log(it)
            onLine(it)
            tail.addLast(it)
            if (tail.size > 20) tail.removeFirst()
        }
        val code = p.waitFor()
        log("COMMAND EXIT: $code")
        check(code == 0) { "Command ${pb.command().last()} failed (exit $code):\n" + tail.joinToString("\n") }
    }

    fun deleteTree(dir: File) {
        if (!dir.exists() && !Files.isSymbolicLink(dir.toPath())) return
        Files.walk(dir.toPath()).use { s -> s.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
    }

    private fun download(url: String, to: File, sha256: String) {
        val md = MessageDigest.getInstance("SHA-256")
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 30_000
            conn.readTimeout = 120_000
            conn.setRequestProperty("User-Agent", "WinDroid-Engine/2")
            check(conn.responseCode in 200..299) { "Alpine download returned HTTP ${conn.responseCode}" }
            conn.inputStream.use { input ->
                to.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (n == 0) continue
                        md.update(buf, 0, n)
                        out.write(buf, 0, n)
                    }
                    out.flush()
                    out.fd.sync()
                }
            }
        } finally {
            conn.disconnect()
        }
        check(md.digest().joinToString("") { "%02x".format(it) } == sha256) {
            "Alpine download checksum failed; the incomplete archive was discarded."
        }
    }
}
