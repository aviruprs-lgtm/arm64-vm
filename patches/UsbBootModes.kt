package io.github.jherobred.pane

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

@Composable
fun UsbBootModesCard() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var installerTree by remember { mutableStateOf<Uri?>(null) }
    var status by remember { mutableStateOf("Select a pre-formatted FAT32 installer partition. A separate partition can remain available for ordinary files.") }
    val installerPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { ctx.contentResolver.takePersistableUriPermission(uri, 3) }
            installerTree = uri
            status = "Installer partition selected. Existing files will not be erased."
        }
    }
    val bootPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { status = importDisk(ctx, uri, "usb-boot") }
    }
    val dataPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { status = importDisk(ctx, uri, "usb-data") }
    }
    Column(Modifier.fillMaxWidth().widthIn(max = 620.dp).glass(RoundedCornerShape(24.dp)).padding(18.dp)) {
        Text("Bootable USB · two modes", color = Pane.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text("Create a Windows 11 ARM64 installer for a compatible PC, or attach disk-image files as virtual USB drives inside the Windows VM.", color = Pane.Dim, fontSize = 12.sp)
        Spacer(Modifier.height(12.dp))
        Text("A. Windows installer for a PC", color = Pane.Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        GhostButton("Choose FAT32 installer partition", icon = Glyphs.Open) { installerPicker.launch(null) }
        Spacer(Modifier.height(8.dp))
        GhostButton("Build Windows ARM64 installer USB", icon = Glyphs.Refresh) {
            val tree = installerTree
            if (tree == null) status = "Choose the installer partition first."
            else scope.launch {
                status = runCatching {
                    withContext(Dispatchers.IO) { buildInstaller(ctx, tree) }
                    "Installer files copied and ARM64 EFI bootloader verified."
                }.getOrElse { "Installer creation failed: " + (it.message ?: it.javaClass.simpleName) }
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("B. USB disks inside the VM", color = Pane.Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text("Import a bootable disk image and an optional data-disk image. They will appear as USB mass-storage devices in QEMU on the next start.", color = Pane.Dim, fontSize = 12.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton("VM boot disk image", icon = Glyphs.Open) { bootPicker.launch(arrayOf("*/*")) }
            GhostButton("VM data disk image", icon = Glyphs.Open) { dataPicker.launch(arrayOf("*/*")) }
        }
        Spacer(Modifier.height(10.dp))
        Text(status, color = Pane.Faint, fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
        Text("Important: Android's file picker cannot repartition a physical USB stick or expose its raw partitions to QEMU. Pre-create the FAT32 installer partition and separate data partition with a partition tool. VM disks are image-backed virtual USB devices, not raw physical-drive passthrough. PC installer media does not boot Windows natively on the Tab A9+.", color = Pane.Amber, fontSize = 11.sp)
    }
}

private suspend fun importDisk(ctx: Context, uri: Uri, key: String): String = withContext(Dispatchers.IO) {
    val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: "disk.img"
    val ext = name.substringAfterLast('.', "img").lowercase().let { if (it == "qcow2") "qcow2" else "img" }
    val dir = File(ctx.filesDir, "usb-vm-disks").apply { mkdirs() }
    val target = File(dir, key + "." + ext)
    val tmp = File(dir, key + "." + ext + ".part")
    val length = ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    check(length >= 16L * 1024 * 1024) { "Selected disk image is too small." }
    ctx.contentResolver.openInputStream(uri)?.use { input ->
        FileOutputStream(tmp).use { output -> input.copyTo(output, 1024 * 1024); output.fd.sync() }
    } ?: error("Cannot read selected disk image.")
    check(length <= 0 || tmp.length() == length) { "Disk image copy is incomplete." }
    if (target.exists()) target.delete()
    check(tmp.renameTo(target)) { "Could not save disk image." }
    ctx.getSharedPreferences("windows11", Context.MODE_PRIVATE).edit()
        .putString(key + ".path", target.absolutePath)
        .putString(key + ".format", ext)
        .apply()
    "Imported " + name + " (" + target.length() / 1048576 + " MiB). Attached at next VM start."
}

private suspend fun buildInstaller(ctx: Context, tree: Uri) = withContext(Dispatchers.IO) {
    val p = ctx.getSharedPreferences("windows11", Context.MODE_PRIVATE)
    val iso = p.getString("iso", null)?.let(::File)?.takeIf { it.isFile }
        ?: File(ctx.filesDir, "windows11-arm64.iso").takeIf { it.isFile }
        ?: File(ctx.filesDir, "windows11-arm64-manual.iso").takeIf { it.isFile }
        ?: error("Import a complete Windows 11 ARM64 ISO first.")
    check(iso.length() > 2_000_000_000L) { "ISO is too small." }
    val stage = File(ctx.cacheDir, "usb-installer-stage")
    if (stage.exists()) Engine.deleteTree(stage)
    stage.mkdirs()
    Engine.run(Engine.proot(ctx, listOf("xorriso", "-osirrox", "on", "-indev", iso.absolutePath, "-extract", "/", stage.absolutePath), listOf(iso.parentFile!!.absolutePath, stage.absolutePath)))
    check(File(stage, "EFI/BOOT/BOOTAA64.EFI").isFile) { "ISO does not contain the ARM64 UEFI bootloader." }
    val wim = File(stage, "sources/install.wim")
    if (wim.isFile && wim.length() > 4L * 1024 * 1024 * 1024) {
        Engine.run(Engine.proot(ctx, listOf("wimlib-imagex", "split", wim.absolutePath, File(wim.parentFile, "install.swm").absolutePath, "3800"), listOf(stage.absolutePath)))
        check(File(wim.parentFile, "install.swm").isFile) { "WIM splitting failed." }
        wim.delete()
    }
    val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    stage.listFiles().orEmpty().forEach { copyNode(ctx, it, root) }
    val boot = findPath(ctx, tree, "EFI/BOOT/BOOTAA64.EFI")
    check(boot != null) { "Copied installer is missing its ARM64 bootloader." }
    "Prepared from " + iso.name
}

private fun copyNode(ctx: Context, file: File, parent: Uri) {
    if (file.isDirectory) {
        val child = DocumentsContract.createDocument(ctx.contentResolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, file.name)
            ?: error("Cannot create USB folder " + file.name + ". Check free space and permissions.")
        file.listFiles().orEmpty().forEach { copyNode(ctx, it, child) }
    } else {
        val uri = DocumentsContract.createDocument(ctx.contentResolver, parent, "application/octet-stream", file.name)
            ?: error("Cannot create USB file " + file.name + ". Check free space.")
        try {
            file.inputStream().use { input ->
                ctx.contentResolver.openOutputStream(uri, "w")?.use { output -> input.copyTo(output, 1024 * 1024); output.flush() }
                    ?: error("Cannot write USB file " + file.name)
            }
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, uri) }
            throw e
        }
    }
}

private fun findPath(ctx: Context, tree: Uri, path: String): Uri? {
    var current = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
    for (part in path.split('/')) {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(current))
        val next = ctx.contentResolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            var found: Uri? = null
            while (c.moveToNext()) if (c.getString(1) == part) {
                found = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                break
            }
            found
        } ?: return null
        current = next
    }
    return current
}
