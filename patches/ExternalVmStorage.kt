package io.github.jherobred.pane

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Portable VM package workflow for USB/SD destinations exposed by Android's Storage Access Framework.
 * QEMU uses an app-private working disk; export/import is performed only while the guest is stopped.
 */
object ExternalVmStorage {
    private fun running() = VmService.state.value.let { it is VmState.Running || it is VmState.Starting }

    suspend fun export(ctx: Context, destination: Uri) = withContext(Dispatchers.IO) {
        check(!running()) { "Shut Windows down before exporting its disk." }
        val source = WindowsVm.dir(ctx)
        val disk = File(source, "disk.qcow2")
        check(disk.isFile && disk.length() > 0) { "There is no Windows virtual disk to export." }
        check(Engine.isReady(ctx)) { "Install the QEMU engine before exporting." }

        val work = File(ctx.cacheDir, "windroid-external-export")
        if (work.exists()) Engine.deleteTree(work)
        work.mkdirs()
        val compact = File(work, "disk.qcow2")
        val archive = File(work, "WinDroid-VM.windroid")
        Engine.run(Engine.proot(ctx,
            listOf("qemu-img", "convert", "-p", "-c", "-O", "qcow2", disk.path, compact.path),
            listOf(source.path, work.path)))
        File(source, "vars.fd").takeIf { it.isFile }?.copyTo(File(work, "vars.fd"), true)
        File(source, "setup.iso").takeIf { it.isFile }?.copyTo(File(work, "setup.iso"), true)
        File(work, "vm-state.txt").writeText(
            "format=windroid-portable-v1\ninstalled=${WindowsVm.isInstalled(ctx)}\n"
        )
        ZipOutputStream(archive.outputStream().buffered()).use { zip ->
            work.listFiles().orEmpty().filter { it.isFile && it.name in setOf("disk.qcow2", "vars.fd", "setup.iso", "vm-state.txt") }
                .forEach { file ->
                    zip.putNextEntry(ZipEntry(file.name))
                    file.inputStream().buffered().use { it.copyTo(zip) }
                    zip.closeEntry()
                }
        }
        ctx.contentResolver.openOutputStream(destination, "w")?.use { output ->
            archive.inputStream().buffered().use { it.copyTo(output) }
        } ?: error("Android could not write to the selected external-storage destination.")
        "Portable VM saved. Windows was not running during export."
    }

    suspend fun import(ctx: Context, sourceUri: Uri) = withContext(Dispatchers.IO) {
        check(!running()) { "Shut Windows down before importing a VM." }
        check(Engine.isReady(ctx)) { "Install the QEMU engine before importing." }
        val work = File(ctx.cacheDir, "windroid-external-import")
        if (work.exists()) Engine.deleteTree(work)
        work.mkdirs()
        val archive = File(work, "incoming.windroid")
        ctx.contentResolver.openInputStream(sourceUri)?.use { input ->
            archive.outputStream().buffered().use { input.copyTo(it) }
        } ?: error("Android could not read the selected external VM package.")
        val unpack = File(work, "unpacked").apply { mkdirs() }
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                check(!entry.isDirectory && !entry.name.contains("/") && !entry.name.contains("\\") && entry.name in setOf("disk.qcow2", "vars.fd", "setup.iso", "vm-state.txt")) {
                    "The VM package contains an unexpected path or file."
                }
                val out = File(unpack, entry.name)
                out.outputStream().buffered().use { zip.copyTo(it) }
                zip.closeEntry()
            }
        }
        val importedDisk = File(unpack, "disk.qcow2")
        check(importedDisk.isFile && importedDisk.length() > 1024 * 1024) { "The package does not contain a valid Windows virtual disk." }
        val targetDir = WindowsVm.dir(ctx).apply { mkdirs() }
        val stagedDisk = File(targetDir, "disk.importing.qcow2")
        stagedDisk.delete()
        Engine.run(Engine.proot(ctx,
            listOf("qemu-img", "convert", "-p", "-O", "qcow2", importedDisk.path, stagedDisk.path),
            listOf(unpack.path, targetDir.path)))
        check(stagedDisk.isFile && stagedDisk.length() > 1024 * 1024) { "QEMU could not reconstruct the imported virtual disk." }

        val disk = File(targetDir, "disk.qcow2")
        val backup = File(targetDir, "disk.before-import.qcow2")
        if (backup.exists()) backup.delete()
        if (disk.exists()) check(disk.renameTo(backup)) { "Could not preserve the existing VM disk; import cancelled." }
        if (!stagedDisk.renameTo(disk)) {
            if (backup.exists()) backup.renameTo(disk)
            error("Could not activate the imported VM disk.")
        }
        File(unpack, "vars.fd").takeIf { it.isFile }?.copyTo(File(targetDir, "vars.fd"), true)
            ?: runCatching { WindowsVm.resetFirmware(ctx) }
        File(unpack, "setup.iso").takeIf { it.isFile }?.copyTo(File(targetDir, "setup.iso"), true)
        val installed = File(unpack, "vm-state.txt").takeIf { it.isFile }?.readText()?.contains("installed=true") == true
        ctx.getSharedPreferences("windows11", Context.MODE_PRIVATE).edit().putBoolean("installed", installed).apply()
        backup.delete()
        "Portable VM imported. Start Windows from the WinDroid home screen."
    }
}

@Composable
fun ExternalVmStorageCard(onImportComplete: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Save a portable Windows VM package to a USB SSD, USB drive or SD card, then restore it on another WinDroid installation.") }
    var busy by remember { mutableStateOf(false) }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/vnd.windroid.vm")) { uri ->
        if (uri != null) scope.launch {
            busy = true
            status = runCatching { ExternalVmStorage.export(ctx, uri) }.getOrElse { "Export failed: ${it.message ?: it}" }
            busy = false
        }
    }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            status = runCatching { ExternalVmStorage.import(ctx, uri) }.getOrElse { "Import failed: ${it.message ?: it}" }
            if (status.startsWith("Portable VM imported")) onImportComplete()
            busy = false
        }
    }
    val isRunning = VmService.state.value.let { it is VmState.Running || it is VmState.Starting }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("External storage · portable VM", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
        Text(status, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
        Button(onClick = { exportPicker.launch("WinDroid-Windows11.windroid") }, enabled = !busy && !isRunning && WindowsVm.isCreated(ctx)) {
            Text(if (busy) "Working…" else "Export VM to external storage")
        }
        OutlinedButton(onClick = { importPicker.launch(arrayOf("application/octet-stream", "application/zip", "application/vnd.windroid.vm")) }, enabled = !busy && !isRunning) {
            Text("Import VM from external storage")
        }
        Text("Important: shut Windows down first. The portable package uses compact QCOW2 conversion; the active VM runs from local working storage for reliability.", style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
    }
}
