package io.github.jherobred.pane

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Experimental ARM64 ReactOS bring-up VM. This is NOT Microsoft Windows XP.
 * The live image is kept separate from the Windows 11 VM and is booted read-only.
 */
object XpArm64Vm {
    private const val LIVE_URL = "https://github.com/kero990/reactos-arm64-prebuild/releases/download/arm64-202607311230-c1f88eb2/livecd.iso"
    private const val LIVE_SHA256 = "0f6209f55f45d2bb90825c0f46316eb7f47af9f5603e0684e472edc3929884f8"
    private const val LIVE_BYTES = 197773312L

    fun dir(ctx: Context) = File(ctx.filesDir, "vms/reactos-arm64").apply { mkdirs() }
    fun iso(ctx: Context) = File(dir(ctx), "reactos-arm64-livecd.iso")
    fun disk(ctx: Context) = File(dir(ctx), "data.qcow2")
    fun vars(ctx: Context) = File(dir(ctx), "vars.fd")
    fun vnc(ctx: Context) = File(dir(ctx), "vnc.sock")
    fun qmp(ctx: Context) = File(dir(ctx), "qmp.sock")
    fun log(ctx: Context) = File(dir(ctx), "qemu.log")

    fun isPrepared(ctx: Context): Boolean =
        iso(ctx).let { it.isFile && it.length() == LIVE_BYTES } &&
        disk(ctx).let { it.isFile && it.length() > 0L } &&
        vars(ctx).isFile

    suspend fun prepare(ctx: Context, progress: (String, Float) -> Unit) = withContext(Dispatchers.IO) {
        check(Engine.isReady(ctx)) { "Install the QEMU engine first." }
        val d = dir(ctx)
        check(d.usableSpace > 700L * 1024 * 1024) { "At least 700 MB of free storage is required for the ARM64 live image and VM files." }

        val image = iso(ctx)
        if (!image.exists() || image.length() != LIVE_BYTES || sha256(image) != LIVE_SHA256) {
            val part = File(d, "reactos-arm64-livecd.iso.part")
            progress("Downloading experimental ARM64 live image", -1f)
            download(LIVE_URL, part) { done ->
                progress("Downloading ReactOS ARM64 · %.0f / 198 MB".format(done / 1e6), done.toFloat() / LIVE_BYTES)
            }
            check(part.length() == LIVE_BYTES) { "The live image size does not match the published release." }
            check(sha256(part) == LIVE_SHA256) { "The live image SHA-256 check failed; refusing to boot it." }
            if (image.exists()) image.delete()
            check(part.renameTo(image)) { "Could not finalize the ARM64 live image." }
        }

        val firmware = File(Engine.root(ctx), "usr/share/qemu/edk2-aarch64-vars.fd")
        val firmwareCode = File(Engine.root(ctx), "usr/share/qemu/edk2-aarch64-code.fd")
        check(firmwareCode.isFile) { "QEMU ARM64 UEFI firmware is missing from the engine." }
        if (!vars(ctx).exists()) {
            val candidates = listOf(firmware, File(Engine.root(ctx), "usr/share/qemu/edk2-arm-vars.fd"))
            val source = candidates.firstOrNull { it.isFile }
                ?: error("QEMU ARM64 UEFI variable template is missing.")
            source.copyTo(vars(ctx), overwrite = true)
        }
        if (!disk(ctx).exists()) {
            progress("Creating isolated 8 GB virtual disk", -1f)
            Engine.run(Engine.proot(ctx, listOf("qemu-img", "create", "-f", "qcow2", disk(ctx).path, "8G"), listOf(d.path)))
        }
        progress("ARM64 live image verified", 1f)
    }

    fun qemuArgs(ctx: Context): List<String> {
        val d = dir(ctx)
        return listOf(
            "qemu-system-aarch64", "-name", "WinDroid XP ARM64 (ReactOS)",
            "-M", "virt,gic-version=3",
            "-accel", "tcg,thread=multi,tb-size=128",
            "-cpu", "max", "-smp", "2", "-m", "2048M",
            "-drive", "if=pflash,format=raw,readonly=on,file=/usr/share/qemu/edk2-aarch64-code.fd",
            "-drive", "if=pflash,format=raw,file=${vars(ctx).path}",
            "-rtc", "base=localtime",
            "-device", "ramfb",
            "-device", "qemu-xhci", "-device", "usb-kbd", "-device", "usb-tablet",
            "-device", "usb-storage,drive=livecd",
            "-drive", "if=none,id=livecd,format=raw,media=cdrom,readonly=on,file=${iso(ctx).path}",
            "-device", "virtio-blk-pci,drive=data",
            "-drive", "if=none,id=data,format=qcow2,file=${disk(ctx).path},cache=writeback",
            "-nic", "user,model=virtio-net-pci",
            "-vnc", "unix:${vnc(ctx).path},audiodev=snd",
            "-audiodev", "none,id=snd",
            "-qmp", "unix:${qmp(ctx).path},server=on,wait=off",
            "-monitor", "none", "-serial", "stdio"
        )
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val b = ByteArray(1024 * 1024)
            while (true) { val n = input.read(b); if (n < 0) break; md.update(b, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private fun download(url: String, file: File, progress: (Long) -> Unit) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 30000
            c.readTimeout = 120000
            c.instanceFollowRedirects = true
            c.setRequestProperty("User-Agent", "WinDroid/1.0")
            check(c.responseCode in 200..299) { "ARM64 image server returned HTTP ${c.responseCode}" }
            c.inputStream.use { input ->
                file.outputStream().use { output ->
                    val b = ByteArray(1024 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(b)
                        if (n < 0) break
                        if (n == 0) continue
                        output.write(b, 0, n)
                        total += n
                        progress(total)
                    }
                    output.fd.sync()
                }
            }
        } finally { c.disconnect() }
    }
}
