package io.github.jherobred.pane

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files

/** Native Android QEMU runtime. No Linux userspace wrapper, PRoot or nested QEMU. */
object Engine {
    sealed interface State {
        data object Missing : State
        data class Working(val step: String, val progress: Float) : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    val state = MutableStateFlow<State>(State.Missing)
    fun root(ctx: Context) = File(ctx.filesDir, "native-qemu")
    fun logText(ctx: Context): String = File(root(ctx), "qemu.log").let {
        if (it.isFile) it.readText() else "No native QEMU log exists yet."
    }

    fun firmware(ctx: Context, name: String): File {
        require(name in setOf("QUBE_ARM_EFI.fd", "QUBE_ARM_VARS.fd", "QUBE_X64_CODE.fd", "QUBE_X64_VARS.fd", "QUBE_X86_BIOS.bin")) { "Unknown guest firmware asset." }
        val target = File(root(ctx), name)
        if (!target.isFile || target.length() == 0L) {
            target.parentFile?.mkdirs()
            ctx.assets.open("native-roms/$name").use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            check(target.isFile && target.length() > 0L) { "Could not prepare $name." }
        }
        return target
    }

    fun isReady(ctx: Context): Boolean =
        NativeQemu.isAvailable(ctx) &&
            runCatching {
                listOf("QUBE_ARM_EFI.fd", "QUBE_ARM_VARS.fd", "QUBE_X64_CODE.fd", "QUBE_X64_VARS.fd", "QUBE_X86_BIOS.bin")
                    .forEach { firmware(ctx, it) }
                true
            }.getOrDefault(false)

    fun refresh(ctx: Context) {
        if (state.value !is State.Working) state.value = if (isReady(ctx)) State.Ready else State.Missing
    }

    suspend fun install(ctx: Context) = withContext(Dispatchers.IO) {
        state.value = State.Working("Preparing native Android QEMU", -1f)
        runCatching {
            check(Build.VERSION.SDK_INT >= 30) {
                "This native QEMU build requires Android 11 or later. An Android 8-compatible native build is not included yet."
            }
            check(NativeQemu.isAvailable(ctx)) {
                "Native QEMU libraries for ARM64 and x86 guests are unavailable on this device."
            }
            firmware(ctx, "QUBE_ARM_EFI.fd")
            firmware(ctx, "QUBE_ARM_VARS.fd")
        }.onSuccess { state.value = State.Ready }
            .onFailure { state.value = State.Failed(it.message ?: it.toString()) }
    }

    fun deleteTree(dir: File) {
        if (!dir.exists() && !Files.isSymbolicLink(dir.toPath())) return
        Files.walk(dir.toPath()).use { stream ->
            stream.sorted(Comparator.reverseOrder()).forEach(Files::delete)
        }
    }
}
