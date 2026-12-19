package io.github.jherobred.pane

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import kotlin.concurrent.thread

/** Separate foreground QEMU process; it never touches WindowsVm or its firmware/disk. */
class XpArm64Service : Service() {
    companion object {
        val state = MutableStateFlow<VmState>(VmState.Stopped)
        private const val STOP = "stop_xp_arm64"
        fun start(ctx: Context) {
            state.value = VmState.Starting
            ctx.startForegroundService(Intent(ctx, XpArm64Service::class.java))
        }
        fun stop(ctx: Context) = ctx.startService(Intent(ctx, XpArm64Service::class.java).setAction(STOP))
    }

    @Volatile private var process: Process? = null
    @Volatile private var stopping = false
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            stopping = true
            val running = process
            if (running != null) running.destroyForcibly()
            else {
                state.value = VmState.Stopped
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }
        if (process == null) {
            stopping = false
            startForeground(2, notification("Starting Windows XP x86 translated on ARM64"))
            state.value = VmState.Starting
            thread(name = "xp-arm64-qemu") { launch() }
        }
        return START_NOT_STICKY
    }

    private fun launch() {
        val d = XpArm64Vm.dir(this)
        XpArm64Vm.vnc(this).delete()
        XpArm64Vm.qmp(this).delete()
        val p = try {
            Engine.proot(this, XpArm64Vm.qemuArgs(this), listOf(d.path, "/storage")).start()
        } catch (e: Exception) {
            finish("Could not start x86-to-ARM64 QEMU: ${e.message}")
            return
        }
        process = p
        if (stopping) {
            p.destroyForcibly()
            finish(null)
            return
        }
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "windroid:reactos-arm64").apply { acquire() }

        thread(name = "xp-arm64-log") {
            val tail = ArrayDeque<String>()
            XpArm64Vm.log(this).bufferedWriter().use { out ->
                runCatching {
                    p.inputStream.bufferedReader().forEachLine {
                        out.appendLine(it); out.flush()
                        tail.addLast(it); if (tail.size > 30) tail.removeFirst()
                    }
                }
            }
            val code = p.waitFor()
            finish(if (code == 0 || stopping) null else "x86-to-x86-to-ARM64 QEMU exited ($code).\n\n" + tail.joinToString("\n"))
        }

        thread(name = "xp-arm64-ready") {
            repeat(600) {
                if (process !== p) return@thread
                if (XpArm64Vm.vnc(this).exists()) {
                    state.value = VmState.Running(System.currentTimeMillis())
                    getSystemService(NotificationManager::class.java).notify(2, notification("Windows XP x86 is running"))
                    return@thread
                }
                Thread.sleep(100)
            }
            if (process === p) finish("QEMU did not create its VNC socket. Check qemu.log.")
        }
    }

    private fun finish(error: String?) {
        process = null
        wakeLock?.takeIf { it.isHeld }?.release()
        state.value = error?.let { VmState.Failed(it) } ?: VmState.Stopped
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        process?.destroyForcibly()
        super.onDestroy()
    }

    private fun notification(message: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("xp-arm64", "Windows XP x86", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 3, Intent(this, XpArm64Service::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "xp-arm64")
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Windows XP x86 · ARM64 host")
            .setContentText(message)
            .setContentIntent(open).setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build()).build()
    }
}
