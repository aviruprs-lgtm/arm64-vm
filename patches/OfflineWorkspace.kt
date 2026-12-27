package io.github.jherobred.pane

import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Safe first-stage offline intake. It does not service WIM/ESD or rebuild an ISO. */
@Composable
fun OfflineWorkspaceCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Select a Windows ARM64 ISO on this device or a USB drive.") }
    var detail by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            busy = true
            detail = null
            status = "Importing and checking the source…"
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                        var name = "windows-source.iso"
                        var expected = -1L
                        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                            if (c.moveToFirst()) {
                                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                                val si = c.getColumnIndex(OpenableColumns.SIZE)
                                if (ni >= 0) name = c.getString(ni) ?: name
                                if (si >= 0 && !c.isNull(si)) expected = c.getLong(si)
                            }
                        }
                        require(name.endsWith(".iso", true)) { "Choose an .iso file." }
                        require(expected != 0L) { "The selected source is empty." }
                        val root = File(context.getExternalFilesDir(null) ?: context.filesDir, "offline-image-builder")
                        check(root.mkdirs() || root.isDirectory) { "Cannot create the offline workspace." }
                        if (expected > 0) {
                            val free = StatFs(root.absolutePath).availableBytes
                            require(free >= expected + 256L * 1024L * 1024L) { "Insufficient free space for a safe working copy." }
                        }
                        val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                        val target = File(root, "source-" + safe)
                        val temp = File(root, "source-" + safe + ".partial")
                        val sha = MessageDigest.getInstance("SHA-256")
                        var count = 0L
                        try {
                            val input = context.contentResolver.openInputStream(uri) ?: error("Android could not open this file. Copy it from USB to internal storage and retry.")
                            input.use { src ->
                                temp.outputStream().buffered(1024 * 1024).use { out ->
                                    val buf = ByteArray(1024 * 1024)
                                    while (true) {
                                        val n = src.read(buf)
                                        if (n < 0) break
                                        out.write(buf, 0, n)
                                        sha.update(buf, 0, n)
                                        count += n
                                    }
                                }
                            }
                            require(count > 0L) { "The selected ISO could not be read." }
                            if (expected > 0) require(count == expected) { "Incomplete copy: expected " + expected + " bytes, received " + count + "." }
                            // Atlas-inspired preflight: reject wrong-architecture or incomplete
                            // setup media before replacing a previously imported workspace image.
                            val inspection = WindowsIsoInspector.inspect(temp)
                            if (target.exists()) {
                                val previous = File(root, target.name + ".previous")
                                if (previous.exists()) previous.delete()
                                check(target.renameTo(previous)) { "Could not preserve the previous workspace copy." }
                                if (!temp.renameTo(target)) {
                                    previous.renameTo(target)
                                    error("Could not finalize the imported ISO.")
                                }
                                previous.delete()
                            } else check(temp.renameTo(target)) { "Could not finalize the imported ISO." }
                            val hash = sha.digest().joinToString("") { "%02x".format(it) }
                            File(root, target.name + ".sha256").writeText(hash + "  " + target.name + "\n")
                            "Imported " + target.name + " (" + (count / (1024L * 1024L)) + " MiB). SHA-256: " + hash + "\n" + inspection.summary()
                        } catch (e: Exception) {
                            temp.delete()
                            throw e
                        }
                    }
                }.onSuccess {
                    status = "Source imported, integrity-checked and validated as ARM64 Windows setup media. Original file was not modified."
                    detail = it
                }.onFailure {
                    status = "Import failed: " + (it.message ?: it.javaClass.simpleName)
                }
                busy = false
            }
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Offline workspace · ISO preflight", style = MaterialTheme.typography.titleMedium)
            Text("Import a local ISO from internal storage or USB. WinDroid creates a private working copy, checks its length and SHA-256, then validates the ISO9660 directory, Windows setup payload and ARM64 UEFI bootloader.", style = MaterialTheme.typography.bodySmall)
            Button(enabled = !busy, onClick = { picker.launch(arrayOf("application/x-iso9660-image", "application/octet-stream", "*/*")) }) {
                Text(if (busy) "Importing…" else "Choose local Windows ISO")
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(status, style = MaterialTheme.typography.bodySmall)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Text("This first stage does not yet service WIM/ESD files or reconstruct a bootable ISO; it does not claim to create a smaller image.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}
