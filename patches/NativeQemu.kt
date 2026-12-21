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

    @Volatile private var executor: VMExecutor? = null

    fun isAvailable(ctx: Context): Boolean {
        if (Build.SUPPORTED_ABIS.firstOrNull() != "arm64-v8a") return false
        val dir = File(ctx.applicationInfo.nativeLibraryDir)
        return File(dir, "libqube.so").isFile &&
            File(dir, "libcompat-qube.so").isFile &&
            File(dir, "libcompat-musl.so").isFile &&
            File(dir, QEMU_LIBRARY).isFile
    }

    private fun bridge(): VMExecutor =
        executor ?: synchronized(this) {
            executor ?: VMExecutor().also { executor = it }
        }

    /**
     * Blocks until QEMU exits. Call from a dedicated background thread.
     * [args] must include qemu's argv[0] as its first element.
     */
    fun run(ctx: Context, args: List<String>): String {
        require(isAvailable(ctx)) { "Native ARM64 QEMU libraries are not installed." }
        require(args.isNotEmpty()) { "QEMU argument list is empty." }
        val libraryPath = File(ctx.applicationInfo.nativeLibraryDir, QEMU_LIBRARY).absolutePath
        return bridge().start(
            ctx.filesDir.absolutePath,
            ctx.filesDir.absolutePath,
            QEMU_LIBRARY,
            libraryPath,
            args.toTypedArray()
        )
    }

    fun stop() {
        executor?.stop(0)
    }
}
