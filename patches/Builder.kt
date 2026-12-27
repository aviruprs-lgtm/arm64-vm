package io.github.jherobred.pane

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

private const val GH_REPO = "aviruprs-lgtm/arm64-vm"
private const val GH_BRANCH = "windroid-native-engine"
private const val GH_WORKFLOW = "build-win11-lite-iso.yml"
private const val MS_EVAL_PAGE = "https://www.microsoft.com/en-us/evalcenter/download-windows-11-iot-enterprise-ltsc-eval"
private const val MS_ARM64_LINK = "https://go.microsoft.com/fwlink/?linkid=2269595&clcid=0x409&culture=en-us"

@Composable
fun BuilderScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var sourceUrl by remember { mutableStateOf(MS_ARM64_LINK) }
    var status by remember { mutableStateOf("Ready. No image has been downloaded or modified yet.") }
    var running by remember { mutableStateOf(false) }
    var runUrl by remember { mutableStateOf<String?>(null) }
    var artifactUrl by remember { mutableStateOf<String?>(null) }
    var tokenHelp by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }

    val saveIso = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-iso9660-image")) { uri ->
        val download = artifactUrl
        if (uri != null && download != null) {
            scope.launch {
                running = true
                status = "Downloading the finished ISO from the build artifact…"
                runCatching {
                    withContext(Dispatchers.IO) {
                        val connection = (URL(download).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 30000
                            readTimeout = 120000
                            instanceFollowRedirects = true
                            setRequestProperty("Authorization", "Bearer $token")
                            setRequestProperty("Accept", "application/vnd.github+json")
                            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                            setRequestProperty("User-Agent", "WinDroid-Image-Builder")
                        }
                        try {
                            check(connection.responseCode in 200..299) {
                                "Artifact download failed: HTTP ${connection.responseCode}"
                            }
                            val output = context.contentResolver.openOutputStream(uri)
                                ?: error("Could not open the selected destination.")
                            output.use { out ->
                                ZipInputStream(BufferedInputStream(connection.inputStream)).use { zip ->
                                    var entry = zip.nextEntry
                                    while (entry != null && !entry.name.endsWith(".iso", ignoreCase = true)) {
                                        zip.closeEntry()
                                        entry = zip.nextEntry
                                    }
                                    check(entry != null) { "The artifact did not contain an ISO file." }
                                    zip.copyTo(out, 1024 * 1024)
                                    zip.closeEntry()
                                }
                            }
                        } finally {
                            connection.disconnect()
                        }
                    }
                }.onSuccess {
                    status = "ISO saved to the location you selected. Verify its SHA-256 using the accompanying build artifact."
                    artifactUrl = null
                }.onFailure {
                    failure = it.message ?: it.toString()
                    status = "ISO download failed."
                }
                running = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("WinDroid Image Builder", color = Pane.Ink, fontSize = 24.sp)
            TextButton(onClick = onBack) { Text("Back") }
        }
        Text(
            "Build a smaller, bootable Windows 11 ARM64 ISO without uploading the multi-gigabyte source from your tablet.",
            color = Pane.Dim
        )
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("1 · Official source image", style = MaterialTheme.typography.titleMedium)
                Text("Windows 11 IoT Enterprise LTSC 2024 · ARM64 · English", color = Pane.Ink)
                Text("Register on Microsoft's Evaluation Center first. The build runner downloads the image directly from Microsoft's servers.", color = Pane.Dim, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(MS_EVAL_PAGE)))
                }) { Text("Open Microsoft registration and download page") }
                OutlinedTextField(
                    value = sourceUrl, onValueChange = { sourceUrl = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("Microsoft ARM64 ISO download URL") },
                    supportingText = { Text("Paste the direct Microsoft download URL if the default link requires your registration session.") },
                    singleLine = true
                )
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("2 · Preset", style = MaterialTheme.typography.titleMedium)
                Text("IoT LTSC · Conservative", color = Pane.Ink)
                Text(
                    "Removes only selected consumer inbox apps and promotional packages. Keeps the Windows desktop, Start menu, Explorer, Settings, Defender, Firewall, Windows Update, recovery, Edge/WebView2, .NET, drivers, networking, accessibility and language support.",
                    color = Pane.Dim, style = MaterialTheme.typography.bodySmall
                )
                Text("No Tiny11 Core mode, no WinSxS pruning, no ResetBase, and no removal of security or servicing components.", color = Pane.Dim, style = MaterialTheme.typography.bodySmall)
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("3 · Connect your GitHub build runner", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = token, onValueChange = { token = it },
                    modifier = Modifier.fillMaxWidth(), label = { Text("GitHub fine-grained token") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true
                )
                TextButton(onClick = { tokenHelp = true }) { Text("What permissions are needed?") }
                Text("The token is kept only in this screen's memory and is not saved to disk.", color = Pane.Dim, style = MaterialTheme.typography.bodySmall)
            }
        }
        Button(
            enabled = !running && token.isNotBlank() && sourceUrl.isNotBlank(),
            onClick = {
                failure = null
                runUrl = null
                artifactUrl = null
                running = true
                status = "Checking GitHub access and starting the image build…"
                scope.launch {
                    runCatching {
                        withContext(Dispatchers.IO) {
                            dispatchAndWait(token.trim(), sourceUrl.trim()) { message ->
                                scope.launch { status = message }
                            }
                        }
                    }.onSuccess { result ->
                        runUrl = result.first
                        artifactUrl = result.second
                        status = "Build succeeded. The ISO is ready to download."
                    }.onFailure {
                        failure = it.message ?: it.toString()
                        status = "Build did not complete."
                    }
                    running = false
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            if (running) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
            Text(if (running) "Building…" else "Download source and build ISO")
        }
        if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(status, color = Pane.Ink, style = MaterialTheme.typography.bodyMedium)
        failure?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        runUrl?.let { url ->
            TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }) {
                Text("View detailed GitHub build log")
            }
        }
        if (artifactUrl != null) {
            Button(onClick = { saveIso.launch("WinDroid-IoT-LTSC-ARM64-custom.iso") }, modifier = Modifier.fillMaxWidth()) {
                Text("Save finished ISO to tablet")
            }
        }
        Text(
            "Builds run on GitHub-hosted Windows infrastructure. The app must remain open while it waits. GitHub's artifact retention is temporary; download the ISO when the build finishes. The source ISO is evaluated/licensed by Microsoft, not by WinDroid.",
            color = Pane.Faint, style = MaterialTheme.typography.bodySmall
        )
        Tiny11StudioCard()
    }

    if (tokenHelp) AlertDialog(
        onDismissRequest = { tokenHelp = false },
        title = { Text("GitHub token permissions") },
        text = {
            Text(
                "Create a fine-grained personal access token for aviruprs-lgtm/arm64-vm. Grant Actions: Read and write, and Contents: Read-only. The token is sent directly to api.github.com over HTTPS to dispatch and monitor this repository's workflow. It is not embedded in the APK or stored by WinDroid."
            )
        },
        confirmButton = { TextButton(onClick = { tokenHelp = false }) { Text("OK") } }
    )
}

private data class BuildResult(val runUrl: String, val artifactUrl: String)

private fun githubRequest(url: String, token: String, method: String = "GET", body: String? = null): String {
    val c = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = 30000
        readTimeout = 120000
        setRequestProperty("Authorization", "Bearer $token")
        setRequestProperty("Accept", "application/vnd.github+json")
        setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        setRequestProperty("User-Agent", "WinDroid-Image-Builder")
        if (body != null) {
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
        }
    }
    try {
        if (body != null) c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        check(code in 200..299) { "GitHub API HTTP $code: ${response.take(1200)}" }
        return response
    } finally { c.disconnect() }
}

private suspend fun dispatchAndWait(
    token: String,
    downloadUrl: String,
    onProgress: (String) -> Unit
): Pair<String, String> {
    val uri = Uri.parse(downloadUrl)
    val allowed = setOf(
        "go.microsoft.com", "www.microsoft.com", "software.download.prss.microsoft.com",
        "download.microsoft.com", "dl.delivery.mp.microsoft.com"
    )
    require(uri.scheme == "https" && uri.host in allowed) {
        "Use a direct HTTPS download URL hosted by Microsoft."
    }
    val startMillis = System.currentTimeMillis()
    val dispatchBody = JSONObject()
        .put("ref", GH_BRANCH)
        .put("inputs", JSONObject()
            .put("download_url", downloadUrl)
            .put("preset", "iot-conservative"))
        .toString()
    githubRequest("https://api.github.com/repos/$GH_REPO/actions/workflows/$GH_WORKFLOW/dispatches", token, "POST", dispatchBody)
    onProgress("Workflow dispatched. Waiting for GitHub to allocate a Windows runner…")

    var runId = 0L
    var runHtml = "https://github.com/$GH_REPO/actions"
    for (attempt in 0 until 90) {
        delay(10000)
        val json = JSONObject(githubRequest(
            "https://api.github.com/repos/$GH_REPO/actions/runs?branch=$GH_BRANCH&event=workflow_dispatch&per_page=20",
            token
        ))
        val runs = json.getJSONArray("workflow_runs")
        for (i in 0 until runs.length()) {
            val r = runs.getJSONObject(i)
            val path = r.optString("path")
            val created = r.optString("created_at")
            if (path.contains(GH_WORKFLOW) && created.isNotBlank()) {
                val parsed = runCatching { java.time.Instant.parse(created).toEpochMilli() }.getOrDefault(0L)
                if (parsed >= startMillis - 30000) {
                    runId = r.getLong("id")
                    runHtml = r.optString("html_url", runHtml)
                    break
                }
            }
        }
        if (runId != 0L) break
        onProgress("Waiting for the Windows build runner…")
    }
    check(runId != 0L) { "GitHub accepted the request but no matching workflow run appeared. Check repository Actions permissions." }

    var completed = false
    var conclusion = ""
    for (attempt in 0 until 540) {
        delay(20000)
        val r = JSONObject(githubRequest("https://api.github.com/repos/$GH_REPO/actions/runs/$runId", token))
        val state = r.optString("status")
        conclusion = r.optString("conclusion")
        runHtml = r.optString("html_url", runHtml)
        onProgress(when (state) {
            "queued" -> "Build queued. Waiting for a Windows runner…"
            "in_progress" -> "Windows runner is downloading and servicing the ARM64 image. This can take a while…"
            "completed" -> "Image build completed: $conclusion"
            else -> "Build status: $state"
        })
        completed = state == "completed"
        if (completed) break
    }
    check(completed) { "The build is still running. Open the GitHub Actions log to check progress: $runHtml" }
    check(conclusion == "success") { "GitHub image build failed ($conclusion). Open the run log: $runHtml" }

    val artifacts = JSONObject(githubRequest(
        "https://api.github.com/repos/$GH_REPO/actions/runs/$runId/artifacts", token
    )).getJSONArray("artifacts")
    var artifact = ""
    for (i in 0 until artifacts.length()) {
        val a = artifacts.getJSONObject(i)
        if (a.optString("name") == "WinDroid-Lite-ARM64-ISO" && !a.optBoolean("expired")) {
            artifact = a.getString("archive_download_url")
            break
        }
    }
    check(artifact.isNotBlank()) { "Build succeeded, but the ISO artifact was not found. Open: $runHtml" }
    onProgress("Build succeeded. The ISO artifact is ready.")
    return runHtml to artifact
}
