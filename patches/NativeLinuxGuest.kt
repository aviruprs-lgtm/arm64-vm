package io.github.jherobred.pane

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import kotlin.concurrent.thread

/** Direct ARM64 Linux guest. QEMU runs natively on Android; Linux is the guest, not its host layer. */
object NativeLinuxGuest {
    fun dir(ctx: Context) = File(ctx.filesDir, "vms/linux-arm64").apply { mkdirs() }
    fun iso(ctx: Context) = File(dir(ctx), "linux-arm64.iso")
    fun disk(ctx: Context) = File(dir(ctx), "linux-root.raw")
    fun vnc(ctx: Context) = File(dir(ctx), "vnc.sock")
    fun qmp(ctx: Context) = File(dir(ctx), "qmp.sock")

    suspend fun importIso(ctx: Context, uri: Uri): File = withContext(Dispatchers.IO) {
        val target = iso(ctx)
        val temp = File(dir(ctx), "linux-arm64.iso.partial")
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            temp.outputStream().buffered(1024 * 1024).use { output -> input.copyTo(output, 1024 * 1024) }
        } ?: error("Android could not read the selected Linux ISO.")
        check(temp.length() > 32L * 1024L) { "The selected ISO is empty or incomplete." }
        check(temp.renameTo(target) || run {
            target.delete()
            temp.renameTo(target)
        }) { "Could not save the Linux ISO." }
        if (!disk(ctx).exists()) {
            java.io.RandomAccessFile(disk(ctx), "rw").use { it.setLength(32L * 1024L * 1024L * 1024L) }
        }
        target
    }

    fun qemuArgs(ctx: Context): List<String> {
        val d = dir(ctx)
        val code = Engine.firmware(ctx, "QUBE_ARM_EFI.fd").absolutePath
        val vars = File(d, "vars.fd")
        if (!vars.isFile) Engine.firmware(ctx, "QUBE_ARM_VARS.fd").copyTo(vars, overwrite = true)
        return listOf(
            "qemu-system-aarch64",
            "-name", "Linux ARM64",
            "-machine", "virt,gic-version=3",
            "-accel", "tcg,thread=multi,tb-size=256",
            "-cpu", "max,sve=off,pauth-impdef=on",
            "-smp", "2",
            "-m", "2048M",
            "-drive", "if=pflash,format=raw,readonly=on,file=$code",
            "-drive", "if=pflash,format=raw,file=${vars.absolutePath}",
            "-device", "ramfb",
            "-device", "qemu-xhci",
            "-device", "usb-kbd",
            "-device", "usb-tablet",
            "-drive", "if=none,id=linuxdisk,format=raw,file=${disk(ctx).absolutePath},cache=writeback,aio=threads",
            "-device", "virtio-blk-device,drive=linuxdisk",
            "-device", "usb-storage,drive=linuxcd",
            "-drive", "if=none,id=linuxcd,media=cdrom,format=raw,readonly=on,file=${iso(ctx).absolutePath}",
            "-nic", "user,model=virtio-net-pci",
            "-vnc", "unix:${vnc(ctx).absolutePath}",
            "-qmp", "unix:${qmp(ctx).absolutePath},server=on,wait=off",
            "-monitor", "none",
            "-serial", "stdio"
        )
    }
}

class LinuxGuestService : Service() {
    companion object {
        val state = MutableStateFlow<VmState>(VmState.Stopped)
        private const val STOP = "stop-linux"
        fun start(ctx: Context) {
            state.value = VmState.Starting
            ctx.startForegroundService(Intent(ctx, LinuxGuestService::class.java))
        }
        fun stop(ctx: Context) = ctx.startService(Intent(ctx, LinuxGuestService::class.java).setAction(STOP))
    }

    @Volatile private var worker: Thread? = null
    @Volatile private var stopping = false
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopping = true
            thread { runCatching { NativeQemu.stop() } }
            return START_NOT_STICKY
        }
        if (worker == null) {
            stopping = false
            startForeground(3, notification("Starting Linux ARM64"))
            worker = thread(name = "linux-arm64-qemu") { launch() }
        }
        return START_NOT_STICKY
    }

    private fun launch() {
        val d = NativeLinuxGuest.dir(this)
        NativeLinuxGuest.vnc(this).delete()
        NativeLinuxGuest.qmp(this).delete()
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "windroid:linux").apply { acquire() }
        thread(name = "linux-vnc-ready") {
            repeat(600) {
                if (worker == null) return@thread
                if (NativeLinuxGuest.vnc(this).exists()) {
                    state.value = VmState.Running(System.currentTimeMillis())
                    getSystemService(NotificationManager::class.java).notify(3, notification("Linux ARM64 is running"))
                    return@thread
                }
                Thread.sleep(100)
            }
        }
        val error = runCatching { NativeQemu.run(this, NativeLinuxGuest.qemuArgs(this)) }
            .fold({ output ->
                if (output.startsWith("Error") || output.startsWith("Cannot") || output == "VM Already started") output else null
            }, { it.message ?: it.toString() })
        worker = null
        finish(if (stopping) null else error)
    }

    private fun finish(error: String?) {
        worker = null
        wakeLock?.takeIf { it.isHeld }?.release()
        state.value = error?.let { VmState.Failed(it) } ?: VmState.Stopped
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (worker != null) runCatching { NativeQemu.stop() }
        super.onDestroy()
    }

    private fun notification(message: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("linux-guest", "Linux guest", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 4, Intent(this, LinuxGuestService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "linux-guest")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("WinDroid · Linux ARM64")
            .setContentText(message)
            .setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build()).build()
    }
}

@Composable
fun LinuxGuestCard(onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().glass(androidx.compose.foundation.shape.RoundedCornerShape(24.dp)).padding(20.dp)) {
        Text("Linux ARM64", color = Pane.Ink, fontSize = 20.sp)
        Spacer(Modifier.height(6.dp))
        Text("Boot a Linux ARM64 ISO directly in native Android QEMU. No Alpine host or nested emulation.", color = Pane.Dim, fontSize = 13.sp)
        Spacer(Modifier.height(12.dp))
        PrimaryButton("Open Linux guest", onClick = onClick)
    }
}

@Composable
fun LinuxGuestScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val vm by LinuxGuestService.state.collectAsState()
    var selected by remember { mutableStateOf(NativeLinuxGuest.iso(ctx).takeIf { it.isFile }) }
    var busy by remember { mutableStateOf(false) }
    var view by remember { mutableStateOf<VncView?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            busy = true
            error = null
            scope.launch {
                runCatching { NativeLinuxGuest.importIso(ctx, uri) }
                    .onSuccess { selected = it }
                    .onFailure { error = it.message ?: it.toString() }
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize().padding(18.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Linux ARM64 guest", color = Pane.Ink, fontSize = 22.sp)
            Text("Back", color = Pane.Accent, modifier = Modifier.pressable { onBack() }.padding(8.dp))
        }
        Spacer(Modifier.height(12.dp))
        if (vm is VmState.Running) {
            AndroidView(
                factory = { c -> VncView(c).apply { connect(NativeLinuxGuest.vnc(c).path); view = this } },
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            PrimaryButton("Stop Linux", onClick = { LinuxGuestService.stop(ctx) })
        } else {
            Text("Select a bootable Linux ARM64 ISO. It will be copied into the app's private VM storage; the original file is not modified.", color = Pane.Dim)
            Spacer(Modifier.height(12.dp))
            selected?.let { Text("Selected: ${it.name}", color = Pane.Ink) }
            if (busy) Text("Importing ISO…", color = Pane.Dim)
            error?.let { Text(it, color = Pane.Danger) }
            Spacer(Modifier.height(12.dp))
            PrimaryButton("Choose Linux ARM64 ISO", enabled = !busy, onClick = { picker.launch(arrayOf("application/x-iso9660-image", "application/octet-stream")) })
            Spacer(Modifier.height(10.dp))
            PrimaryButton("Boot Linux", enabled = selected != null && vm !is VmState.Starting && !busy, onClick = {
                scope.launch {
                    Engine.install(ctx)
                    if (Engine.state.value is Engine.State.Ready) LinuxGuestService.start(ctx)
                    else error = (Engine.state.value as? Engine.State.Failed)?.message ?: "Native QEMU is not ready."
                }
            })
            if (vm is VmState.Failed) Text((vm as VmState.Failed).log, color = Pane.Danger, fontSize = 12.sp)
        }
    }
}
