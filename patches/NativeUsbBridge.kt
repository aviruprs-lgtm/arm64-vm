package io.github.jherobred.pane

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Process
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/** Bridges Android-granted USB file descriptors to QEMU's libusb usb-host backend. */
object NativeUsbBridge {
    data class Entry(val device: UsbDevice, val label: String)
    private data class OpenDevice(
        val device: UsbDevice,
        val connection: UsbDeviceConnection,
        val fd: Int,
        val path: String,
        val qemuId: String,
    )

    private const val ACTION_PERMISSION = "com.windroid.eleven.USB_PERMISSION"
    private val devices = mutableStateListOf<Entry>()
    private val opened = ConcurrentHashMap<String, OpenDevice>()
    private val statuses = mutableStateMapOf<String, String>()
    private var app: Context? = null
    private var receiverRegistered = false

    fun entries(): List<Entry> = devices.toList()
    fun status(device: UsbDevice): String = statuses[device.deviceName] ?: "Not connected"
    fun isConnected(device: UsbDevice): Boolean = opened.containsKey(device.deviceName)

    @Synchronized
    fun initialize(context: Context) {
        val ctx = context.applicationContext
        app = ctx
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(ACTION_PERMISSION)
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            }
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    when (intent.action) {
                        ACTION_PERMISSION -> {
                            @Suppress("DEPRECATION")
                            val device = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                            if (device != null && intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                                connectGranted(ctx, device)
                            } else if (device != null) {
                                statuses[device.deviceName] = "Permission denied"
                            }
                            refresh(ctx)
                        }
                        UsbManager.ACTION_USB_DEVICE_ATTACHED -> refresh(ctx)
                        UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                            @Suppress("DEPRECATION")
                            val device = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                            if (device != null) disconnect(ctx, device)
                            refresh(ctx)
                        }
                    }
                }
            }
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else @Suppress("DEPRECATION") ctx.registerReceiver(receiver, filter)
            receiverRegistered = true
        }
        refresh(ctx)
    }

    fun refresh(context: Context) {
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        val found = manager.deviceList.values.map { device ->
            val product = device.productName?.takeIf { it.isNotBlank() } ?: "USB device"
            val maker = device.manufacturerName?.takeIf { it.isNotBlank() }?.let { "$it " } ?: ""
            Entry(device, "$maker$product · %04X:%04X".format(device.vendorId, device.productId))
        }
        devices.clear()
        devices.addAll(found)
    }

    fun requestConnect(context: Context, device: UsbDevice) {
        val ctx = context.applicationContext
        initialize(ctx)
        val manager = ctx.getSystemService(Context.USB_SERVICE) as UsbManager
        if (manager.hasPermission(device)) {
            connectGranted(ctx, device)
            return
        }
        val intent = Intent(ACTION_PERMISSION).setPackage(ctx.packageName)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val permissionIntent = PendingIntent.getBroadcast(ctx, device.deviceId, intent, flags)
        manager.requestPermission(device, permissionIntent)
        statuses[device.deviceName] = "Waiting for Android permission"
    }

    private fun connectGranted(context: Context, device: UsbDevice) {
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        val connection = manager.openDevice(device)
        if (connection == null) {
            statuses[device.deviceName] = "Android could not open this device"
            return
        }
        val fd = connection.fileDescriptor
        if (fd < 0) {
            connection.close()
            statuses[device.deviceName] = "Android returned an invalid USB descriptor"
            return
        }
        val qemuId = "androidusb" + device.deviceId
        // QEMU's usb-host hostdevice property opens this procfs descriptor and wraps it with libusb.
        // The UsbDeviceConnection stays open for the lifetime of the guest attachment.
        val path = "/proc/${Process.myPid()}/fd/$fd"
        val openedDevice = OpenDevice(device, connection, fd, path, qemuId)
        val old = opened.put(device.deviceName, openedDevice)
        old?.connection?.close()
        statuses[device.deviceName] = "Granted · preparing QEMU bridge"

        val ctx = context.applicationContext
        if (VmService.state.value is VmState.Running) {
            thread(name = "usb-bridge-add") {
                try {
                    VmService.qmp(ctx, "device_add",
                        """{"driver":"usb-host","hostdevice":"$path","id":"$qemuId"}""")
                    statuses[device.deviceName] = "Connected to Windows"
                } catch (e: Exception) {
                    statuses[device.deviceName] = "Bridge failed: ${e.message ?: "QEMU rejected the device"}"
                    opened.remove(device.deviceName)?.connection?.close()
                }
            }
        } else {
            statuses[device.deviceName] = "Ready · starts with Windows"
        }
    }

    fun disconnect(context: Context, device: UsbDevice) {
        val active = opened.remove(device.deviceName) ?: run {
            statuses[device.deviceName] = "Not connected"
            return
        }
        if (VmService.state.value is VmState.Running) {
            thread(name = "usb-bridge-remove") {
                runCatching { VmService.qmp(context.applicationContext, "device_del", """{"id":"${active.qemuId}"}""") }
                Thread.sleep(500)
                active.connection.close()
                statuses[device.deviceName] = "Disconnected"
            }
        } else {
            active.connection.close()
            statuses[device.deviceName] = "Disconnected"
        }
    }

    /** Appended to the VM command line for devices connected before Windows starts. */
    fun qemuDeviceArgs(): List<String> = opened.values.flatMap { active ->
        listOf("-device", "usb-host,hostdevice=${active.path},id=${active.qemuId}")
    }

    fun closeAll() {
        opened.values.forEach { runCatching { it.connection.close() } }
        opened.clear()
    }
}

@Composable
fun NativeUsbBridgeCard() {
    val ctx = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf<List<NativeUsbBridge.Entry>>(emptyList()) }
    LaunchedEffect(Unit) {
        NativeUsbBridge.initialize(ctx)
        while (true) {
            NativeUsbBridge.refresh(ctx)
            entries = NativeUsbBridge.entries()
            revision++
            delay(1800)
        }
    }
    Column(
        Modifier.fillMaxWidth().widthIn(max = 620.dp).glass(RoundedCornerShape(24.dp)).padding(18.dp)
    ) {
        Text("Native USB device bridge", color = Pane.Ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(5.dp))
        Text(
            "Connect compatible physical USB peripherals directly to Windows: storage, keyboards, mice, serial adapters, controllers, smart-card readers and other USB devices.",
            color = Pane.Dim, fontSize = 12.sp
        )
        Spacer(Modifier.height(12.dp))
        if (entries.isEmpty()) {
            Text("No USB devices detected. Connect a device using a USB-C OTG adapter or powered hub.", color = Pane.Faint, fontSize = 12.sp)
        }
        entries.forEach { entry ->
            val device = entry.device
            val connected = NativeUsbBridge.isConnected(device)
            Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
                Text(entry.label, color = Pane.Ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                Text(
                    "Device ${device.deviceId} · interfaces ${device.interfaceCount} · ${NativeUsbBridge.status(device)}",
                    color = Pane.Faint, fontSize = 11.sp
                )
                Spacer(Modifier.height(5.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (connected) {
                        GhostButton("Disconnect", icon = Glyphs.Close) { NativeUsbBridge.disconnect(ctx, device) }
                    } else {
                        GhostButton("Connect to Windows", icon = Glyphs.Open) { NativeUsbBridge.requestConnect(ctx, device) }
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Android displays a permission prompt before access. A connected device is released from Android and assigned to Windows. Support depends on the device's USB protocol, Android host support and its Windows driver; Android system-reserved devices cannot be redirected.",
            color = Pane.Amber, fontSize = 11.sp
        )
    }
}
