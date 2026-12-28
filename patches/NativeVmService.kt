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
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import kotlin.concurrent.thread

sealed interface VmState {
    data object Stopped : VmState
    data object Starting : VmState
    data class Running(val since: Long) : VmState
    data class Failed(val log: String) : VmState
}


/** Owns native Android QEMU directly. There is no Alpine or PRoot fallback. */
class VmService : Service() {
    companion object {
        val state = MutableStateFlow<VmState>(VmState.Stopped)
        private const val SHUTDOWN = "shutdown"
        private const val KILL = "kill"
        fun start(ctx: Context) = ctx.startForegroundService(Intent(ctx, VmService::class.java))
        fun shutdown(ctx: Context) = ctx.startService(Intent(ctx, VmService::class.java).setAction(SHUTDOWN))
        fun kill(ctx: Context) = ctx.startService(Intent(ctx, VmService::class.java).setAction(KILL))

        fun qmp(ctx: Context, command: String, args: String = "{}") {
            LocalSocket().use { socket ->
                socket.connect(LocalSocketAddress(File(WindowsVm.dir(ctx), "qmp.sock").path, LocalSocketAddress.Namespace.FILESYSTEM))
                val reader = socket.inputStream.bufferedReader()
                val writer = socket.outputStream.bufferedWriter()
                reader.readLine()
                for (line in listOf("""{"execute":"qmp_capabilities"}""", """{"execute":"$command","arguments":$args}""")) {
                    writer.write(line + "\n")
                    writer.flush()
                    while (true) {
                        val response = reader.readLine() ?: return
                        if ("\"return\"" in response || "\"error\"" in response) break
                    }
                }
            }
        }
    }

    @Volatile private var nativeThread: Thread? = null
    @Volatile private var killed = false
    @Volatile private var launching = false
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            SHUTDOWN -> thread { runCatching { qmp(this, "system_powerdown") } }
            KILL -> {
                killed = true
                thread { runCatching { NativeQemu.stop() } }
            }
            else -> if (nativeThread == null && !launching) {
                launching = true
                killed = false
                startForeground(1, notification("Starting Windows 11"))
                state.value = VmState.Starting
                thread(name = "native-qemu-launch") { launch(); launching = false }
            }
        }
        return START_NOT_STICKY
    }

    private fun launch() {
        val dir = WindowsVm.dir(this).apply { mkdirs() }
        File(dir, "vnc.sock").delete()
        File(dir, "qmp.sock").delete()
        val fresh = WindowsVm.isDiskFresh(this)
        try {
            if (fresh) WindowsVm.resetFirmware(this)
            WindowsVm.prepareSetupDisc(this)
        } catch (e: Exception) {
            finish("Could not prepare the VM: ${e.message}")
            return
        }

        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "windroid:windows").apply { acquire() }

        val worker = thread(start = false, name = "native-qemu") {
            val result = runCatching {
                NativeQemu.run(this@VmService, WindowsVm.qemuArgs(this@VmService))
            }.fold({ output ->
                if (output.startsWith("Error") || output.startsWith("Cannot") || output == "VM Already started") output else null
            }, { it.message ?: it.toString() })
            nativeThread = null
            finish(if (killed) null else result)
        }
        nativeThread = worker
        worker.start()

        thread(name = "native-qemu-ready") {
            val vnc = File(dir, "vnc.sock")
            repeat(600) {
                if (nativeThread == null) return@thread
                if (vnc.exists()) {
                    state.value = VmState.Running(System.currentTimeMillis())
                    getSystemService(NotificationManager::class.java).notify(1, notification("Windows 11 is running"))
                    if (fresh) repeat(200) {
                        if (nativeThread == null) return@thread
                        runCatching { qmp(this, "send-key", """{"keys":[{"type":"qcode","data":"ret"}]}""") }
                        Thread.sleep(1500)
                    }
                    return@thread
                }
                Thread.sleep(100)
            }
        }
    }

    private fun finish(error: String?) {
        nativeThread = null
        wakeLock?.takeIf { it.isHeld }?.release()
        state.value = error?.let { VmState.Failed(it) } ?: VmState.Stopped
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (nativeThread != null) runCatching { NativeQemu.stop() }
        super.onDestroy()
    }

    private fun notification(text: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("vm", "Windows", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, VmService::class.java).setAction(SHUTDOWN), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "vm")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("WinDroid")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Shut down", stop).build())
            .build()
    }
}


