package io.github.jherobred.pane

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONObject

/**
 * Experimental ARM64 ReactOS bring-up VM. This is NOT Microsoft Windows XP.
 * The live image is kept separate from the Windows 11 VM and is booted read-only.
 */
object XpArm64Vm {
    private const val RELEASE_API = "https://api.github.com/repos/kero990/reactos-arm64-prebuild/releases/latest"
    private data class ReleaseAsset(val tag: String, val url: String, val size: Long, val sha256: String)

    fun dir(ctx: Context) = File(ctx.filesDir, "vms/reactos-arm64").apply { mkdirs() }
    fun iso(ctx: Context) = File(dir(ctx), "reactos-arm64-livecd.iso")
    fun disk(ctx: Context) = File(dir(ctx), "data.qcow2")
    fun vars(ctx: Context) = File(dir(ctx), "vars.fd")
    fun vnc(ctx: Context) = File(dir(ctx), "vnc.sock")
    fun qmp(ctx: Context) = File(dir(ctx), "qmp.sock")
    fun log(ctx: Context) = File(dir(ctx), "qemu.log")

    fun isPrepared(ctx: Context): Boolean =
        iso(ctx).let { it.isFile && it.length() > 100L * 1024 * 1024 } &&
        disk(ctx).let { it.isFile && it.length() > 0L } &&
        vars(ctx).isFile

    suspend fun prepare(ctx: Context, progress: (String, Float) -> Unit) = withContext(Dispatchers.IO) {
        check(Engine.isReady(ctx)) { "Install the QEMU engine first." }
        val d = dir(ctx)
        check(d.usableSpace > 700L * 1024 * 1024) { "At least 700 MB of free storage is required for the ARM64 live image and VM files." }

        val asset = latestLiveImage()
        val image = iso(ctx)
        if (!image.exists() || image.length() != asset.size || sha256(image) != asset.sha256) {
            val part = File(d, "reactos-arm64-livecd.iso.part")
            progress("Downloading ReactOS ARM64 ${asset.tag}", -1f)
            download(asset.url, part) { done ->
                progress("Downloading ARM64 live image · %.0f / %.0f MB".format(done / 1e6, asset.size / 1e6), done.toFloat() / asset.size)
            }
            check(part.length() == asset.size) { "The downloaded image size differs from the GitHub release metadata." }
            check(sha256(part) == asset.sha256) { "The live image SHA-256 check failed; refusing to boot it." }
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
            "-device", "usb-storage,drive=livecd,bootindex=1",
            "-drive", "if=none,id=livecd,format=raw,media=cdrom,readonly=on,file=${iso(ctx).path}",
            "-device", "virtio-blk-pci,drive=data,bootindex=2",
            "-drive", "if=none,id=data,format=qcow2,file=${disk(ctx).path},cache=writeback",
            "-nic", "user,model=virtio-net-pci",
            "-vnc", "unix:${vnc(ctx).path}",
            "-qmp", "unix:${qmp(ctx).path},server=on,wait=off",
            "-monitor", "none", "-serial", "stdio"
        )
    }

    private fun latestLiveImage(): ReleaseAsset {
        val c = URL(RELEASE_API).openConnection() as HttpURLConnection
        val body = try {
            c.connectTimeout = 20000
            c.readTimeout = 30000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            c.setRequestProperty("User-Agent", "WinDroid-ARM64")
            check(c.responseCode in 200..299) { "GitHub release lookup returned HTTP ${c.responseCode}" }
            c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
        val release = JSONObject(body)
        val tag = release.getString("tag_name")
        val assets = release.getJSONArray("assets")
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name") == "livecd.iso") {
                val url = a.getString("browser_download_url")
                val size = a.getLong("size")
                val digest = a.optString("digest")
                check(url.startsWith("https://github.com/kero990/reactos-arm64-prebuild/releases/download/")) {
                    "GitHub returned an unexpected live image URL."
                }
                check(size in (100L * 1024 * 1024)..(1024L * 1024 * 1024)) {
                    "The latest ARM64 live image has an unexpected size."
                }
                check(digest.startsWith("sha256:") && digest.length == 71) {
                    "The latest release does not publish a SHA-256 digest; refusing an unverifiable image."
                }
                return ReleaseAsset(tag, url, size, digest.removePrefix("sha256:"))
            }
        }
        error("The latest ReactOS ARM64 release does not contain livecd.iso.")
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
