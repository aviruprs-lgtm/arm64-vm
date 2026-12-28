package io.github.jherobred.pane

import android.content.Context
import android.os.Build
import com.max2idea.android.qube.jni.VMExecutor
import java.io.File

/**
 * Experimental native QEMU backend. QEMU runs on a worker thread through the QubeVM JNI bridge.
 * The Alpine/PRoot engine remains available for image utilities and as a rollback path.
 */
object NativeQemu {
    private const val QEMU_LIBRARY = "libqemu-system-aarch64.so"

    // Native QEMU is enabled for the experimental ARM64 execution path.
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
            !File(dir, QEMU_LIBRARY).isFile) return false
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
        require(isAvailable(ctx)) { "Native ARM64 QEMU libraries are not installed." }
        require(args.isNotEmpty()) { "QEMU argument list is empty." }
        val libraryPath = File(ctx.applicationInfo.nativeLibraryDir, QEMU_LIBRARY).absolutePath
        val logDir = File(ctx.filesDir, "native-qemu").apply { mkdirs() }
        val logFile = File(logDir, "qemu.log")
        // Capture QEMU guest errors/unimplemented operations independently of Android logcat.
        val nativeArgs = args.toMutableList().apply {
            addAll(listOf("-D", logFile.absolutePath, "-d", "guest_errors,unimp"))
        }
        return bridge(ctx).start(
            ctx.filesDir.absolutePath,
            ctx.filesDir.absolutePath,
            QEMU_LIBRARY,
            libraryPath,
            nativeArgs.toTypedArray()
        )
    }

    fun stop() {
        executor?.stop(0)
    }
}
