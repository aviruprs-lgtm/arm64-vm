#!/usr/bin/env python3
"""Integrate the isolated AFX W^X capability probe into the WinDroid diagnostic UI."""
from pathlib import Path

root = Path("pane-source")
app = root / "app"
pkg = app / "src/main/java/io/github/jherobred/pane"
jni = app / "src/main/jniLibs"
pkg.mkdir(parents=True, exist_ok=True)
(jni / "arm64-v8a").mkdir(parents=True, exist_ok=True)
(jni / "x86_64").mkdir(parents=True, exist_ok=True)

cpp = Path("../afx/probe/jit_probe.cpp").read_text()
cpp = cpp.replace("Java_com_windroid_afx_AfxProbe_run", "Java_io_github_jherobred_pane_AfxProbe_runNative")
(app / "src/main/cpp").mkdir(parents=True, exist_ok=True)
(app / "src/main/cpp/afx_jit_probe.cpp").write_text(cpp)

kotlin = r'''package io.github.jherobred.pane

object AfxProbe {
    init { System.loadLibrary("afx_jit_probe") }
    @JvmStatic external fun runNative(): String
}
'''
(pkg / "AfxProbe.kt").write_text(kotlin)

card = r'''package io.github.jherobred.pane

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight

@Composable
fun AfxProbeCard() {
    var result by remember { mutableStateOf("Not tested on this device yet.") }
    var tested by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(20.dp)) {
        Text("AFX · Native execution probe", color = Pane.Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text("Tests whether Android permits a tiny ARM64 code page to transition from writable to executable (W^X). This is a prerequisite check, not a VM accelerator.", color = Pane.Dim, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Text(result, color = Pane.Faint, fontSize = 12.sp)
        TextButton(onClick = {
            result = runCatching { AfxProbe.runNative() }.getOrElse { "Probe unavailable: " + (it.message ?: it.javaClass.simpleName) }
            tested = true
        }) {
            Text(if (tested) "Run probe again" else "Test native JIT permissions")
        }
    }
}
'''
(pkg / "AfxProbeCard.kt").write_text(card)

home = pkg / "Home.kt"
s = home.read_text()
marker = '            Stagger(3) { DeviceStrip() }'
if "AfxProbeCard()" not in s:
    if marker not in s:
        raise SystemExit("Home.kt insertion marker missing; refusing unsafe patch")
    s = s.replace(marker, marker + '\n            Spacer(Modifier.height(16.dp))\n            Stagger(4) { AfxProbeCard() }', 1)
home.write_text(s)
print("AFX diagnostic UI and JNI source integrated.")
