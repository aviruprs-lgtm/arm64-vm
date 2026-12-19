package io.github.jherobred.pane

import android.app.Activity
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.delay
import java.io.File

@Composable
fun XpArm64Screen(onHome: () -> Unit) {
    val ctx = LocalContext.current
    val vm by XpArm64Service.state.collectAsState()
    var view by remember { mutableStateOf<VncView?>(null) }
    var frame by remember { mutableStateOf(false) }
    var bar by remember { mutableStateOf(true) }
    var keyboard by remember { mutableStateOf(false) }
    val activity = ctx as Activity

    DisposableEffect(Unit) {
        onDispose {
            if (XpArm64Service.state.value !is VmState.Stopped) XpArm64Service.stop(ctx)
        }
    }
    DisposableEffect(Unit) {
        val w = activity.window
        val c = WindowCompat.getInsetsController(w, w.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
        w.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { c.show(WindowInsetsCompat.Type.systemBars()); w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    LaunchedEffect(vm) { if (vm is VmState.Stopped) { delay(350); onHome() } }
    LaunchedEffect(bar) { if (bar) { delay(7000); bar = false } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(
            factory = { c ->
                VncView(c).apply {
                    trackpad = false
                    onFirstFrame = { frame = true }
                    connect(File(XpArm64Vm.dir(c), "vnc.sock").path)
                    view = this
                    requestFocus()
                }
            },
            modifier = Modifier.fillMaxSize()
        )
        if (!frame || vm is VmState.Failed) {
            Column(Modifier.align(Alignment.Center).padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Windows XP x86 · ARM64 host", color = Color.White, fontSize = 22.sp)
                Spacer(Modifier.height(12.dp))
                Text(
                    when (vm) {
                        is VmState.Failed -> (vm as VmState.Failed).log
                        VmState.Starting -> "Starting genuine Windows XP x86 under ARM64 translation…"
                        else -> "Waiting for the Windows XP desktop…"
                    },
                    color = Color.LightGray, fontSize = 13.sp
                )
            }
        }
        Column(Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (bar) Row(Modifier.glass(RoundedCornerShape(22.dp), strong = true).padding(5.dp)) {
                IconChip(Glyphs.Back) { XpArm64Service.stop(ctx); onHome() }
                IconChip(Glyphs.Keyboard, active = keyboard) {
                    keyboard = !keyboard
                    val imm = ctx.getSystemService(InputMethodManager::class.java)
                    if (keyboard) { view?.requestFocus(); view?.let { imm.showSoftInput(it, 0) } }
                    else view?.let { imm.hideSoftInputFromWindow(it.windowToken, 0) }
                }
                IconChip(Glyphs.Power) { XpArm64Service.stop(ctx); onHome() }
            } else {
                Box(Modifier.pressable { bar = true }.glass(RoundedCornerShape(50)).size(width = 64.dp, height = 20.dp))
            }
        }
        if (vm is VmState.Failed) {
            Text("Log: ${XpArm64Vm.log(ctx).path}", color = Color.LightGray, modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp), fontSize = 10.sp)
        }
    }
}
