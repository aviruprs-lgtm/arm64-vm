package io.github.jherobred.pane

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile

/**
 * Genuine Windows XP x86 guest. QEMU TCG dynamically translates its x86 instructions
 * to AArch64 host instructions. This is system emulation, not an XP-themed replacement.
 */
object XpArm64Vm {
    fun dir(ctx: Context) = File(ctx.filesDir, "vms/windows-xp-x86").apply { mkdirs() }
    fun iso(ctx: Context) = File(dir(ctx), "windows-xp-x86.iso")
    fun disk(ctx: Context) = File(dir(ctx), "disk.qcow2")
    fun vnc(ctx: Context) = File(dir(ctx), "vnc.sock")
    fun qmp(ctx: Context) = File(dir(ctx), "qmp.sock")
    fun log(ctx: Context) = File(dir(ctx), "qemu.log")

    fun isPrepared(ctx: Context): Boolean =
        iso(ctx).let { it.isFile && it.length() > 100L * 1024 * 1024 } &&
        disk(ctx).let { it.isFile && it.length() > 0L }

    suspend fun prepare(ctx: Context, source: Uri, progress: (String, Float) -> Unit) = withContext(Dispatchers.IO) {
        check(Engine.isReady(ctx)) { "Install the QEMU engine first." }
        val d = dir(ctx)
        check(d.usableSpace > 3L * 1024 * 1024 * 1024) {
            "At least 3 GB of free storage is required for the XP ISO and virtual disk."
        }
        val part = File(d, "windows-xp-x86.iso.part")
        progress("Importing your Windows XP x86 ISO", -1f)
        val length = ctx.contentResolver.openAssetFileDescriptor(source, "r")?.use { it.length } ?: -1L
        check(length > 100L * 1024 * 1024) { "The selected file is too small to be a complete Windows XP installation ISO." }
        ctx.contentResolver.openInputStream(source)?.use { input ->
            part.outputStream().use { output ->
                val buffer = ByteArray(1024 * 1024)
                var copied = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n == 0) continue
                    output.write(buffer, 0, n)
                    copied += n
                    progress("Copying XP ISO · %.0f / %.0f MB".format(copied / 1e6, length / 1e6),
                        if (length > 0) copied.toFloat() / length else -1f)
                }
                output.fd.sync()
                check(copied == length || length <= 0L) { "The ISO copy was incomplete." }
            }
        } ?: error("Android could not read the selected ISO.")
        check(validIso(part)) { "The selected file is not a valid ISO9660 image. Choose the original Windows XP x86 ISO." }
        val target = iso(ctx)
        if (target.exists()) target.delete()
        check(part.renameTo(target)) { "Could not save the Windows XP ISO." }

        if (!disk(ctx).exists()) {
            progress("Creating a separate 16 GB XP virtual disk", -1f)
            Engine.run(Engine.proot(ctx, listOf("qemu-img", "create", "-f", "qcow2", disk(ctx).path, "16G"), listOf(d.path)))
        }
        progress("Windows XP ISO verified · ready to boot", 1f)
    }

    private fun validIso(file: File): Boolean = runCatching {
        RandomAccessFile(file, "r").use { f ->
            if (f.length() < 32774L) return@use false
            f.seek(32769L)
            val magic = ByteArray(5)
            f.readFully(magic)
            magic.contentEquals("CD001".toByteArray(Charsets.US_ASCII))
        }
    }.getOrDefault(false)

    fun qemuArgs(ctx: Context): List<String> {
        val d = dir(ctx)
        return listOf(
            "qemu-system-i386",
            "-name", "Windows XP x86 · ARM64 translated",
            "-machine", "pc",
            "-accel", "tcg,thread=multi,tb-size=512",
            "-cpu", "pentium3",
            "-smp", "1",
            "-m", "1024M",
            "-rtc", "base=localtime",
            "-vga", "std",
            "-drive", "file=${disk(ctx).path},if=ide,index=0,media=disk,format=qcow2,cache=writeback",
            "-drive", "file=${iso(ctx).path},if=ide,index=1,media=cdrom,readonly=on,format=raw",
            "-boot", "order=dc,menu=on",
            "-netdev", "user,id=net0",
            "-device", "rtl8139,netdev=net0",
            "-vnc", "unix:${vnc(ctx).path}",
            "-qmp", "unix:${qmp(ctx).path},server=on,wait=off",
            "-monitor", "none",
            "-serial", "stdio"
        )
    }
}
