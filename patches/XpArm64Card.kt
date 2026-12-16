package io.github.jherobred.pane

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
    var status by remember { mutableStateOf("Experimental ARM64 compatibility build") }
    var error by remember { mutableStateOf<String?>(null) }

    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp)).padding(22.dp)) {
        Text("Windows XP · ARM64 experiment", color = Pane.Ink, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            "Native ARM64 ReactOS research build with an XP-era compatibility goal. This is not Microsoft's Windows XP.",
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
        PrimaryButton(if (busy) "Preparing…" else "Download and boot ARM64 image", icon = Glyphs.Play, enabled = !busy) {
            busy = true
            error = null
            scope.launch {
                try {
                    if (!Engine.isReady(ctx)) {
                        status = "Installing QEMU engine"
                        Engine.install(ctx)
                        check(Engine.isReady(ctx)) {
                            (Engine.state.value as? Engine.State.Failed)?.message ?: "QEMU engine installation failed."
                        }
                    }
                    XpArm64Vm.prepare(ctx) { message, value ->
                        status = message
                        progress = value
                    }
                    status = "Starting experimental ARM64 system"
                    XpArm64Service.start(ctx)
                    onOpen()
                } catch (e: Exception) {
                    error = e.message ?: e.toString()
                    status = "Could not prepare the ARM64 image"
                } finally { busy = false }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("Runs separately from Windows 11. The first boot is a live session; installation and XP compatibility are not yet implemented.", color = Pane.Faint, fontSize = 11.sp, lineHeight = 16.sp)
    }
}
