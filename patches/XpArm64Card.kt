package io.github.jherobred.pane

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
import kotlinx.coroutines.launch

@Composable
fun XpArm64Card(onOpen: () -> Unit) {
    val ctx = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(-1f) }
    var status by remember { mutableStateOf("Real Windows XP x86 · translated to ARM64 at runtime") }
    var error by remember { mutableStateOf<String?>(null) }
    var prepared by remember { mutableStateOf(XpArm64Vm.isPrepared(ctx)) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            error = null
            scope.launch {
                try {
                    if (!Engine.isReady(ctx)) {
                        status = "Installing x86 and ARM64 QEMU engines"
                        Engine.install(ctx)
                        check(Engine.isReady(ctx)) {
                            (Engine.state.value as? Engine.State.Failed)?.message ?: "QEMU engine installation failed."
                        }
                    }
                    XpArm64Vm.prepare(ctx, uri) { message, value ->
                        status = message
                        progress = value
                    }
                    prepared = true
                    status = "XP ISO verified · separate virtual disk ready"
                } catch (e: Exception) {
                    error = e.message ?: e.toString()
                    status = "Could not prepare Windows XP"
                } finally {
                    busy = false
                }
            }
        }
    }

    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(22.dp)) {
        Text("Windows XP · x86 translated on ARM64", color = Pane.Ink, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            "Boots your actual Microsoft Windows XP x86 installation ISO. QEMU's TCG dynamically translates x86 CPU instructions into ARM64 host code; this is not ReactOS or an XP-themed desktop.",
            color = Pane.Dim, fontSize = 14.sp, lineHeight = 20.sp
        )
        Spacer(Modifier.height(14.dp))
        Text(status, color = Pane.Faint, fontSize = 12.sp)
        if (busy) {
            Spacer(Modifier.height(10.dp))
            Progress(progress)
        }
        error?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, color = Pane.Danger, fontSize = 12.sp)
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            PrimaryButton(
                if (busy) "Preparing…" else if (prepared) "Start Windows XP" else "Select XP ISO",
                icon = Glyphs.Play,
                enabled = !busy
            ) {
                if (prepared) {
                    XpArm64Service.start(ctx)
                    onOpen()
                } else {
                    picker.launch(arrayOf("application/x-iso9660-image", "application/octet-stream", "*/*"))
                }
            }
            if (prepared && !busy) {
                GhostButton("Replace ISO", icon = Glyphs.Disc) { picker.launch(arrayOf("*/*")) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Requires your own Windows XP x86 ISO. Uses a separate 16 GB virtual disk. x86 system emulation is slower than native ARM64; the speed-up path is hardware KVM if the Android kernel exposes it.",
            color = Pane.Faint, fontSize = 11.sp, lineHeight = 16.sp
        )
    }
}
