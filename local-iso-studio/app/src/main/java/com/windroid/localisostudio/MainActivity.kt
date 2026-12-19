package com.windroid.localisostudio

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { StudioScreen() }
    }

    @Composable
    private fun StudioScreen() {
        val scope = rememberCoroutineScope()
        var uri by remember { mutableStateOf<Uri?>(null) }
        var fileName by remember { mutableStateOf("No ISO selected") }
        var status by remember { mutableStateOf("Select the Windows ARM64 ISO already stored on this tablet.") }
        var details by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked ->
            if (picked != null) {
                uri = picked
                runCatching { contentResolver.takePersistableUriPermission(picked, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                fileName = queryName(picked)
                details = ""
                status = "ISO selected. Tap Inspect ISO."
            }
        }

        MaterialTheme(colorScheme = darkColorScheme()) {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("WinDroid Local ISO Studio", style = MaterialTheme.typography.headlineSmall)
                    Text("On-device Windows image workspace", style = MaterialTheme.typography.titleMedium)
                    Text("The source ISO is opened read-only. Any future output will be a separate file.")
                    Button(onClick = { picker.launch(arrayOf("application/x-iso9660-image", "application/octet-stream", "*/*")) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Select existing ISO") }
                    Text(fileName, style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = {
                        val selected = uri ?: return@Button
                        busy = true
                        status = "Inspecting ISO directory..."
                        scope.launch {
                            val result = withContext(Dispatchers.IO) { inspectIso(selected) }
                            status = result.first
                            details = result.second
                            busy = false
                        }
                    }, enabled = uri != null && !busy, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Working..." else "Inspect ISO") }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(status, style = MaterialTheme.typography.bodyMedium)
                    if (details.isNotBlank()) Card(Modifier.fillMaxWidth()) { Text(details, Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall) }
                    Divider()
                    Text("Local processing status", style = MaterialTheme.typography.titleMedium)
                    Text("This first build includes the on-device ISO reader and source-image locator. It does not yet remove Windows components or rewrite the ISO. That requires a tested ARM64 WIM servicing and ISO mastering engine; the app will not alter or corrupt your source image by pretending otherwise.")
                    Text("Protected baseline for the eventual builder: Defender, Windows Update, servicing stack, recovery, drivers, networking and Store frameworks.")
                }
            }
        }
    }

    private fun queryName(u: Uri): String = contentResolver.query(u, null, null, null, null)?.use { c ->
        val ix = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
        if (c.moveToFirst() && ix >= 0) c.getString(ix) ?: "Selected ISO" else "Selected ISO"
    } ?: "Selected ISO"

    private fun inspectIso(u: Uri): Pair<String, String> {
        val pfd = contentResolver.openFileDescriptor(u, "r") ?: return "Could not open selected file." to ""
        pfd.use { descriptor ->
            val channel = java.io.FileInputStream(descriptor.fileDescriptor).channel
            val size = channel.size()
            if (size < 17L * 2048L) return "File is too small to be a valid ISO." to ""
            val sector = java.nio.ByteBuffer.allocate(2048)
            channel.position(16L * 2048L)
            while (sector.hasRemaining() && channel.read(sector) > 0) {}
            val b = sector.array()
            if (b[1].toInt().toChar() != 'C' || b[2].toInt().toChar() != 'D' || b[3].toInt().toChar() != '0' || b[4].toInt().toChar() != '0' || b[5].toInt().toChar() != '1') {
                return "No ISO9660 primary volume descriptor found at sector 16. This ISO may use a layout the current reader does not support." to "File size: ${size / (1024*1024)} MiB"
            }
            val rootLen = b[156].toInt() and 0xff
            if (rootLen < 34) return "ISO root directory record is invalid." to ""
            val rootExtent = le32(b, 158)
            val rootSize = le32(b, 166)
            val found = mutableListOf<String>()
            val visited = mutableSetOf<Long>()
            fun walk(extent: Long, length: Long, prefix: String, depth: Int) {
                if (depth > 8 || !visited.add(extent) || length <= 0 || length > 64L*1024*1024) return
                var pos = 0L
                while (pos < length) {
                    val sectorOffset = extent * 2048L + pos
                    val one = java.nio.ByteBuffer.allocate(1)
                    channel.position(sectorOffset)
                    if (channel.read(one) <= 0) break
                    val recLen = one.array()[0].toInt() and 0xff
                    if (recLen == 0) { pos = ((pos / 2048L) + 1L) * 2048L; continue }
                    if (recLen < 34 || pos + recLen > length) { pos += 1; continue }
                    val rec = java.nio.ByteBuffer.allocate(recLen)
                    channel.position(sectorOffset)
                    while (rec.hasRemaining() && channel.read(rec) > 0) {}
                    val r = rec.array()
                    val ext = le32(r, 2)
                    val len = le32(r, 10)
                    val flags = r[25].toInt() and 0xff
                    val n = r[32].toInt() and 0xff
                    if (33+n <= r.size && n > 0) {
                        val raw = String(r, 33, n, Charsets.US_ASCII).substringBefore(";")
                        if (raw != "\u0000" && raw != "\u0001") {
                            val path = if (prefix.isEmpty()) raw else "$prefix/$raw"
                            if (raw.equals("INSTALL.WIM", true) || raw.equals("INSTALL.ESD", true)) {
                                found.add("$path | ${len/(1024*1024)} MiB | extent $ext")
                            } else if ((flags and 2) != 0 && raw != "." && raw != "..") {
                                walk(ext, len, path, depth+1)
                            }
                        }
                    }
                    pos += recLen
                }
            }
            walk(rootExtent, rootSize, "", 0)
            val sha = MessageDigest.getInstance("SHA-256")
            val buf = java.nio.ByteBuffer.allocate(1024*1024)
            channel.position(0)
            while (channel.read(buf) > 0) { buf.flip(); sha.update(buf); buf.clear() }
            val hash = sha.digest().joinToString("") { "%02x".format(it) }
            val out = buildString {
                append("Size: ${size/(1024*1024)} MiB\n")
                append("SHA-256: $hash\n")
                append("ISO9660 descriptor: valid\n")
                if (found.isEmpty()) append("install.wim/install.esd: not found in the ISO9660 directory tree. UDF/Joliet-only media needs a fuller reader.")
                else append("Windows image candidate(s):\n").append(found.joinToString("\n"))
            }
            return "Inspection completed." to out
        }
    }

    private fun le32(a: ByteArray, offset: Int): Long =
        (a[offset].toLong() and 255) or ((a[offset+1].toLong() and 255) shl 8) or
        ((a[offset+2].toLong() and 255) shl 16) or ((a[offset+3].toLong() and 255) shl 24)
}
