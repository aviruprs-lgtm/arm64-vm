package io.github.jherobred.pane

import android.content.Context
import android.os.Build
import com.max2idea.android.qube.jni.VMExecutor
import java.io.File

/**
 * Native QEMU backend. The ARM64 Android host selects ARM64 or x86_64 guest QEMU through the JNI bridge.
 * The engine is launched directly by Android; no Alpine or PRoot runtime is involved.
 */
object NativeQemu {

    // QEMU runs directly on Android; x86 and x64 guests use the x86_64 TCG target.
    // It bypasses PRoot for VM execution but still uses TCG software translation; KVM is disabled.
    private const val ENABLE_NATIVE_BACKEND = true

    @Volatile private var executor: VMExecutor? = null

    fun isAvailable(ctx: Context): Boolean {
        if (!ENABLE_NATIVE_BACKEND) return false
        // QubeVM's native bridge is built against Android API 30. Older APK-compatible
        // systems keep using the existing PRoot/QEMU engine.
        if (Build.VERSION.SDK_INT < 30) return false
        if (Build.SUPPORTED_ABIS.firstOrNull() != "arm64-v8a") return false
        val dir = File(ctx.applicationInfo.nativeLibraryDir)
        if (!File(dir, "libqube.so").isFile ||
            !File(dir, "libcompat-qube.so").isFile ||
            !File(dir, "libcompat-musl.so").isFile ||
            !File(dir, "libqemu-system-aarch64.so").isFile ||
            !File(dir, "libqemu-system-x86_64.so").isFile) return false
        // Verify the JNI bridge and its dynamic dependencies before selecting this backend.
        return runCatching { bridge(ctx); true }.getOrDefault(false)
    }

    private fun bridge(ctx: Context): VMExecutor =
        executor ?: synchronized(this) {
            executor ?: VMExecutor(ctx).also { executor = it }
        }

    /**
     * Blocks until QEMU exits. Call from a dedicated background thread.
     * [args] must include qemu's argv[0] as its first element.
     */
    fun run(ctx: Context, args: List<String>): String {
        require(isAvailable(ctx)) { "Native ARM64/x86_64 QEMU libraries are not installed." }
        require(args.isNotEmpty()) { "QEMU argument list is empty." }
        val qemuLibrary = when (args.firstOrNull()) {
            "qemu-system-aarch64" -> "libqemu-system-aarch64.so"
            "qemu-system-x86_64", "qemu-system-i386" -> "libqemu-system-x86_64.so"
            else -> throw IllegalArgumentException("Unsupported QEMU guest target: ${args.firstOrNull()}")
        }
        val libraryPath = File(ctx.applicationInfo.nativeLibraryDir, qemuLibrary).absolutePath
        val logDir = File(ctx.filesDir, "native-qemu").apply { mkdirs() }
        val logFile = File(logDir, "qemu.log")
        // Capture QEMU guest errors/unimplemented operations independently of Android logcat.
        val nativeArgs = args.toMutableList().apply {
            addAll(listOf("-D", logFile.absolutePath, "-d", "guest_errors,unimp"))
        }
        return bridge(ctx).start(
            ctx.filesDir.absolutePath,
            ctx.filesDir.absolutePath,
            qemuLibrary,
            libraryPath,
            nativeArgs.toTypedArray()
        )
    }

    fun stop() {
        executor?.stop(0)
    }
}
