package io.github.jherobred.pane

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private data class TinyPart(
    val id: String, val name: String, val simple: String, val technical: String,
    val effect: String, val risk: String, val danger: Int = 0
)

private val tinyParts = listOf(
    TinyPart("consumer_apps","Consumer apps","Removes optional inbox apps such as casual games and consumer shortcuts.","Removes selected provisioned Appx packages from the offline image; package dependencies and per-user registrations must be checked.","Can reduce preinstalled-app clutter and some image payload.","Some apps may be dependencies for shell experiences or user workflows. Keep Store frameworks and shared runtimes."),
    TinyPart("edge_webview","Edge and WebView","Removes the browser and embedded web-view components.","The upstream classic script removes Edge-related binaries and registration. WebView2 is a runtime dependency for many desktop apps.","Can reduce image size.","High compatibility risk: sign-in panels, widgets, help views and third-party apps may stop working.",2),
    TinyPart("onedrive","OneDrive","Removes OneDrive integration and sync client.","Removes OneDrive binaries/integration and may alter shell policy or scheduled setup behavior.","Stops OneDrive background sync and removes its payload.","Cloud backup and known-folder sync will be unavailable; files already synced are not deleted from the cloud."),
    TinyPart("telemetry","Diagnostic data and advertising","Reduces optional diagnostics, tailored experiences and advertising suggestions.","Changes offline registry policy values and disables selected diagnostic services/tasks. This does not make Windows telemetry-free.","Less consumer content and fewer optional diagnostics.","Some diagnostics and feedback features stop working; policy behavior can vary by Windows release."),
    TinyPart("scheduled_tasks","Selected scheduled tasks","Removes selected feedback and compatibility-reporting tasks.","Deletes selected task definitions from the offline Windows Task Scheduler store.","Reduces selected background scheduled activity.","Do not remove update, servicing, maintenance, security or hardware tasks without understanding dependencies.",1),
    TinyPart("reserved_storage","Reserved storage","Stops Windows reserving disk space for future updates.","Changes ReserveManager ShippedWithReserves in the offline SOFTWARE hive.","May make more space appear available initially.","Updates may need more free space and can fail on a nearly full disk."),
    TinyPart("device_encryption","Automatic device encryption","Prevents automatic device encryption from being enabled by supported setup flows.","Sets the offline BitLocker PreventDeviceEncryption policy value.","Avoids surprise automatic encryption on supported devices.","This weakens data-at-rest protection. It does not decrypt an already encrypted volume.",2),
    TinyPart("hardware_checks","Setup hardware checks","Relaxes selected Windows 11 setup compatibility checks.","Adds LabConfig and MoSetup values to offline setup registry hives.","Can allow installation on hardware Microsoft does not support.","Does not add missing CPU instructions, drivers, RAM or firmware capabilities. Unsupported devices may be unstable.",2),
    TinyPart("copilot_suggestions","Copilot and consumer suggestions","Hides selected Copilot, promotional and suggested-content entry points.","Applies policy values for Windows Copilot, Edge sidebar and consumer content suggestions.","Less promotional UI and background consumer content.","Features may return or behave differently after feature updates; policies are version-dependent."),
    TinyPart("update_cache_cleanup","Temporary files and update cache","Cleans selected temporary and superseded files after servicing.","Uses servicing-aware cleanup of safe temporary locations; never blindly deletes WinSxS manifests or pending transactions.","Can reduce the final image size.","Unsafe manual deletion can corrupt component servicing. Preserve pending update payloads and servicing metadata.",1),
    TinyPart("defender","Microsoft Defender","Keeps built-in antivirus and its platform components.","Defender platform, signatures, services and security center integration are part of the protected baseline.","Maintains built-in malware protection.","Removing or disabling Defender sharply reduces security. Tiny11's normal preset keeps it.",3),
    TinyPart("windows_update","Windows Update","Keeps the ability to receive security and feature updates.","Preserves servicing stack, CBS packages, update services and component-store metadata.","Keeps the image serviceable and patchable.","Core-style component-store pruning or ResetBase can make updates and feature servicing impossible.",3),
    TinyPart("winre","Windows Recovery Environment","Keeps built-in recovery and repair tools.","Preserves WinRE.wim, recovery configuration and reagentc registration.","Allows Startup Repair, recovery and reset workflows where supported.","Removing it makes recovery harder and may require external installation media.",3),
    TinyPart("winsxs_core","Windows component store (Core mode)","An extreme reduction that removes many Windows component payloads.","Deletes most WinSxS component directories after retaining a limited runtime/servicing allowlist; normally followed by ResetBase.","Can dramatically reduce disk footprint.","Irreversible and unserviceable: updates, optional features, language packs and repairs can fail. Use only disposable test VMs.",3),
    TinyPart("drivers_fonts","Driver, font and language payloads","Removes selected hardware drivers, fonts and language/input support.","Prunes offline driver packages, font files, language capabilities and related CBS payloads.","Reduces storage use when those languages/devices are never needed.","Missing Wi-Fi, touch, display, printer, accessibility, keyboard or language support can make the system unusable.",2),
)

@Composable
fun Tiny11StudioCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var sourceStatus by remember { mutableStateOf("Upstream source not yet fetched") }
    var sourceText by remember { mutableStateOf<String?>(null) }
    var sourceDialog by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var selectedPart by remember { mutableStateOf<TinyPart?>(null) }
    var saveStatus by remember { mutableStateOf("No recipe exported") }

    val saveRecipe = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val json = JSONObject()
                    json.put("format", "windroid-tiny11-recipe-v1")
                    json.put("sourceRepository", "https://github.com/ntdevlabs/tiny11builder")
                    json.put("sourceRef", "winui-preview")
                    json.put("createdUtc", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(Date()))
                    json.put("selectedRemovals", JSONArray(selected.toList()))
                    val parts = JSONArray()
                    tinyParts.forEach { part ->
                        parts.put(JSONObject().put("id", part.id).put("remove", selected.contains(part.id)))
                    }
                    json.put("components", parts)
                    context.contentResolver.openOutputStream(uri)?.use { it.write(json.toString(2).toByteArray()) }
                        ?: error("Could not open the selected destination.")
                }
            }.onSuccess { saveStatus = "Recipe exported. It is a plan, not a built ISO." }
                .onFailure { saveStatus = "Export failed: ${it.message}" }
        }
    }

    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
      Column(Modifier.padding(20.dp)) {
        Text("Tiny11 Studio", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text("Explore every change before deciding what to remove. Fetches the builder source from GitHub and saves your own removal recipe.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { open = true }) { Text("Explore components") }
            OutlinedButton(enabled = !loading, onClick = {
                loading = true
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            val url = URL("https://raw.githubusercontent.com/ntdevlabs/tiny11builder/winui-preview/tiny11maker.ps1")
                            val connection = (url.openConnection() as HttpURLConnection).apply {
                                connectTimeout = 20000; readTimeout = 30000
                                setRequestProperty("User-Agent", "WinDroid-Tiny11Studio")
                            }
                            try {
                                check(connection.responseCode == 200) { "GitHub returned HTTP ${connection.responseCode}" }
                                connection.inputStream.bufferedReader().use { it.readText() }
                            } finally { connection.disconnect() }
                        }
                    }.onSuccess {
                        sourceText = it
                        context.openFileOutput("tiny11maker-upstream.ps1", Context.MODE_PRIVATE).use { out -> out.write(it.toByteArray()) }
                        sourceStatus = "Fetched upstream tiny11maker.ps1 (${it.length} characters)"
                    }.onFailure { sourceStatus = "Fetch failed: ${it.message}" }
                    loading = false
                }
            }) { Text(if (loading) "Fetching…" else "Fetch GitHub source") }
        }
        Spacer(Modifier.height(8.dp))
        Text(sourceStatus, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        if (sourceText != null) TextButton(onClick = { sourceDialog = true }) { Text("Inspect downloaded PowerShell source") }
        TextButton(onClick = { saveRecipe.launch("tiny11-custom-recipe.json") }) { Text("Export my recipe") }
        Text(saveStatus, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(8.dp))
        Text("Build execution: the Image Builder above downloads the official Microsoft source and applies its built-in conservative preset through DISM before rebuilding the bootable ISO. This guide and recipe exporter let you inspect and save removal plans; exported custom recipes are not yet applied to the build job.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
      }
    }

    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Understand the removal plan") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                Text("Tick a component to mark it for removal. Everything starts as KEEP. Tap a component name for the simple explanation, technical operation and risks.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                tinyParts.forEach { part ->
                    Row(Modifier.fillMaxWidth().clickable { selectedPart = part }.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Checkbox(checked = part.id in selected, onCheckedChange = { checked -> selected = if (checked) selected + part.id else selected - part.id })
                        Column(Modifier.weight(1f)) {
                            Text(part.name, fontWeight = FontWeight.Medium)
                            Text(if (part.danger >= 2) "High risk · tap for details" else "Tap for details", color = if (part.danger >= 2) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Done") } },
        dismissButton = { TextButton(onClick = { selected = emptySet() }) { Text("Clear all") } }
    )

    selectedPart?.let { part ->
        AlertDialog(
            onDismissRequest = { selectedPart = null },
            title = { Text(part.name) },
            text = {
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                    Text("IN PLAIN LANGUAGE", fontWeight = FontWeight.Bold)
                    Text(part.simple)
                    Spacer(Modifier.height(10.dp))
                    Text("WHAT THE BUILDER DOES", fontWeight = FontWeight.Bold)
                    Text(part.technical)
                    Spacer(Modifier.height(10.dp))
                    Text("WHY REMOVE IT?", fontWeight = FontWeight.Bold)
                    Text(part.effect)
                    Spacer(Modifier.height(10.dp))
                    Text("WHAT CAN BREAK", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                    Text(part.risk)
                    Spacer(Modifier.height(10.dp))
                    Text("Recommendation: ${if (part.danger >= 2) "KEEP unless you have a tested reason" else "KEEP by default; remove only if you understand the trade-off"}.", fontWeight = FontWeight.SemiBold)
                }
            },
            confirmButton = { TextButton(onClick = { selected = selected + part.id; selectedPart = null }) { Text("Mark for removal") } },
            dismissButton = { TextButton(onClick = { selectedPart = null }) { Text("Close") } }
        )
    }

    if (sourceDialog && sourceText != null) AlertDialog(
        onDismissRequest = { sourceDialog = false },
        title = { Text("Upstream PowerShell source") },
        text = { Text(sourceText!!.take(12000), modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
        confirmButton = { TextButton(onClick = { sourceDialog = false }) { Text("Close") } }
    )
}
