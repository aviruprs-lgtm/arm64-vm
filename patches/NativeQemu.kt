package io.github.jherobred.pane

import android.content.Context
import android.os.Build
import com.max2idea.android.qube.jni.VMExecutor
import java.io.File

object NativeQemu {
    private const val ARM64 = "libqemu-system-aarch64.so"
    private const val X86_64 = "libqemu-system-x86_64.so"
    private const val ENABLE_NATIVE_BACKEND = true
    @Volatile private var executor: VMExecutor? = null

    fun isAvailable(ctx: Context): Boolean {
        if (!ENABLE_NATIVE_BACKEND || Build.VERSION.SDK_INT < 30) return false
        if (Build.SUPPORTED_ABIS.firstOrNull() != "arm64-v8a") return false
        val dir = File(ctx.applicationInfo.nativeLibraryDir)
        return listOf("libqube.so", "libcompat-qube.so", "libcompat-musl.so", ARM64, X86_64)
            .all { File(dir, it).isFile } && runCatching { bridge(ctx); true }.getOrDefault(false)
    }

    private fun bridge(ctx: Context): VMExecutor = executor ?: synchronized(this) {
        executor ?: VMExecutor(ctx).also { executor = it }
    }

    fun run(ctx: Context, args: List<String>): String {
        require(isAvailable(ctx)) { "Native multi-architecture QEMU libraries are unavailable." }
        require(args.isNotEmpty()) { "QEMU argument list is empty." }
        val library = when (args.first()) {
            "qemu-system-aarch64" -> ARM64
            "qemu-system-x86_64", "qemu-system-i386" -> X86_64
            else -> error("Unsupported QEMU target: ${args.first()}")
        }
        val file = File(ctx.applicationInfo.nativeLibraryDir, library)
        check(file.isFile) { "Missing QEMU backend: $library" }
        val log = File(ctx.filesDir, "native-qemu/qemu-${args.first()}.log")
        log.parentFile?.mkdirs()
        val nativeArgs = args.toMutableList().apply {
            addAll(listOf("-D", log.absolutePath, "-d", "guest_errors,unimp"))
        }
        return bridge(ctx).start(ctx.filesDir.absolutePath, ctx.filesDir.absolutePath,
            library, file.absolutePath, nativeArgs.toTypedArray())
    }

    fun stop() { executor?.stop(0) }
}
