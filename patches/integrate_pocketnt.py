#!/usr/bin/env python3
"""Integrate PocketNT as an optional native ARM64 Windows-app engine in WinDroid.

PocketNT is kept as a separate Android library module and process. The existing
QEMU VM remains the full-Windows path. The local setup path accepts WIM/ESD
files and selects an ARM64 IoT Client edition; it never downloads an image.
"""
from pathlib import Path
import re
import shutil
import sys
import xml.etree.ElementTree as ET

if len(sys.argv) != 3:
    raise SystemExit("usage: integrate_pocketnt.py PANE_SOURCE POCKETNT_SOURCE")

PANE = Path(sys.argv[1]).resolve()
PNT = Path(sys.argv[2]).resolve()
MODULE = PANE / "pocketnt"
JAVA_SRC = PNT / "app/src/com/pocketnt/app"
RES_SRC = PNT / "app/res"
BUILD = PNT / "build"
ANDROID_OUT = BUILD / "android"
GUEST_OUT = BUILD / "guest"

for required in (
    PANE / "settings.gradle.kts",
    PANE / "app/build.gradle.kts",
    JAVA_SRC,
    RES_SRC,
    ANDROID_OUT / "pocketnt",
    ANDROID_OUT / "pntsetup",
    ANDROID_OUT / "pntgpu",
    ANDROID_OUT / "pntsound",
    PNT / "LICENSE",
):
    if not required.exists():
        raise SystemExit(f"required PocketNT/Pane input missing: {required}")

def replace_method(source: str, signature: str, replacement: str) -> str:
    """Replace one Java method using brace matching that skips comments and literals."""
    start = source.find(signature)
    if start < 0:
        raise SystemExit(f"PocketNT integration: method not found: {signature}")
    brace = source.find("{", start)
    if brace < 0:
        raise SystemExit(f"PocketNT integration: method body not found: {signature}")
    depth = 0
    state = "code"
    escaped = False
    i = brace
    while i < len(source):
        ch = source[i]
        nxt = source[i + 1] if i + 1 < len(source) else ""
        if state == "code":
            if ch == "/" and nxt == "/":
                state = "line"
                i += 1
            elif ch == "/" and nxt == "*":
                state = "block"
                i += 1
            elif ch == '"':
                state = "string"
            elif ch == "'":
                state = "char"
            elif ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
                if depth == 0:
                    return source[:start] + replacement + source[i + 1:]
        elif state == "line":
            if ch == "\n":
                state = "code"
        elif state == "block":
            if ch == "*" and nxt == "/":
                state = "code"
                i += 1
        elif state in ("string", "char"):
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif (state == "string" and ch == '"') or (state == "char" and ch == "'"):
                state = "code"
        i += 1
    raise SystemExit(f"PocketNT integration: unterminated method: {signature}")

# Keep PocketNT's own package and resource namespace isolated from Pane.
if MODULE.exists():
    shutil.rmtree(MODULE)
java_dst = MODULE / "src/main/java/com/pocketnt/app"
res_dst = MODULE / "src/main/res"
jni_dst = MODULE / "src/main/jniLibs/arm64-v8a"
assets_dst = MODULE / "src/main/assets"
java_dst.mkdir(parents=True)
jni_dst.mkdir(parents=True)
assets_dst.mkdir(parents=True)
shutil.copytree(JAVA_SRC, java_dst, dirs_exist_ok=True)
shutil.copytree(RES_SRC, res_dst, dirs_exist_ok=True)

# PocketNT's app self-updater targets a different application ID and signing key.
# WinDroid updates the embedded engine together with the parent APK instead.
updates = java_dst / "Updates.java"
u = updates.read_text()
u = replace_method(u, "static void look(Activity a)", """static void look(Activity a) {
        // Embedded engine updates ship with WinDroid; no separate APK download.
    }""")
u = replace_method(u, "static void lookNow(Activity a)", """static void lookNow(Activity a) {
        Toast.makeText(a, "Update WinDroid to update Native mode.", Toast.LENGTH_LONG).show();
    }""")
updates.write_text(u)

# Make the native mode offline-first and accept the user's own Windows IoT image.
setup = java_dst / "Setup.java"
s = setup.read_text()
s = replace_method(s, "private void get()", """private void get() {
        title(R.string.get_title);
        about("Offline setup. Select install.wim or install.esd from a Windows 11 ARM64 image. "
                + "For an ISO, extract sources/install.wim or sources/install.esd first.");
        option("Local Windows image", "No Windows image is downloaded. The original WIM/ESD is read in place.",
                button(R.string.get_own_button, v -> pick()));
    }""")
s = replace_method(s, "void picked(Uri file)", """void picked(Uri file) {
        if (working || page != Page.GET) return;
        String name = WindowsFiles.nameOf(activity, file).toLowerCase(Locale.ROOT);
        if (!name.endsWith(".wim") && !name.endsWith(".esd")) {
            fail("Choose install.wim or install.esd. Direct ISO import is not part of Native mode yet.", false);
            return;
        }
        beginLocal(file);
    }

    /** Builds a PocketNT root from the local image without downloading or modifying its source. */
    private void beginLocal(Uri file) {
        long need = ROOT;
        if (need > free()) {
            fail(string(R.string.error_space, gb(need), gb(free())), true);
            return;
        }
        activity.askForNotifications();
        kept = null;
        run(false, () -> {
            List<String[]> iot = new ArrayList<>();
            List<String> available = new ArrayList<>();
            for (String line : tool(file, null, "list", "-")) {
                String[] f = line.split("\t", -1); // index, edition, name, language, architecture, build, type
                if (f.length < 7 || !f[4].equals("12") || !f[6].equals("Client")) continue;
                available.add(f[1] + " (" + f[2] + ")");
                String id = (f[1] + " " + f[2]).toLowerCase(Locale.ROOT);
                if (id.contains("iot")) iot.add(f);
            }
            if (iot.isEmpty()) {
                throw new IOException("No Windows IoT ARM64 Client edition was found. "
                        + "Available ARM64 Client editions: " + String.join(", ", available));
            }
            String[] selected = iot.get(0);
            for (String[] candidate : iot) {
                if ((candidate[1] + " " + candidate[2]).toLowerCase(Locale.ROOT).contains("ltsc")) {
                    selected = candidate;
                    break;
                }
            }
            install(file, selected[0]);
            prefs.edit().putString("windows version", "Local Windows IoT ARM64: " + selected[2]).apply();
        });
    }""")
s = replace_method(s, "private void install(Uri file, String edition)", """private void install(Uri file, String edition) throws IOException, InterruptedException {
        File tmp = fresh();
        long[] total = {0};
        tool(file, line -> {
            if (line.startsWith("total ")) total[0] = Long.parseLong(line.substring(6));
            else if (line.startsWith("done ") && total[0] > 0) progress(2, Long.parseLong(line.substring(5)), total[0], false);
        }, "install", "-", edition, tmp.getAbsolutePath());
        kernel.replaceRoot(tmp);
    }""")
setup.write_text(s)

# Add a dedicated Android library module manifest; no second launcher icon is created.
manifest = MODULE / "src/main/AndroidManifest.xml"
manifest.write_text("""<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.CAPTURE_KEYBOARD" />
    <uses-permission android:name="android.permission.WAKE_LOCK" />
    <uses-permission android:name="android.permission.RECORD_AUDIO" />
    <uses-permission android:name="android.permission.MANAGE_EXTERNAL_STORAGE" />
    <uses-permission android:name="android.permission.WRITE_EXTERNAL_STORAGE" android:maxSdkVersion="29" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE" />
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
    <uses-feature android:name="android.hardware.touchscreen" android:required="false" />
    <uses-feature android:name="android.hardware.microphone" android:required="false" />
    <application>
        <activity
            android:name="com.pocketnt.app.MainActivity"
            android:enabled="@bool/fits"
            android:exported="false"
            android:launchMode="singleTask"
            android:screenOrientation="sensorLandscape"
            android:resizeableActivity="true"
            android:configChanges="orientation|screenSize|screenLayout|keyboard|keyboardHidden|navigation|touchscreen|uiMode|smallestScreenSize|density|locale|layoutDirection"
            android:windowSoftInputMode="adjustResize|stateHidden"
            android:theme="@style/App" />
        <activity
            android:name="com.pocketnt.app.OldAndroid"
            android:enabled="@bool/too_old"
            android:exported="false"
            android:theme="@android:style/Theme.DeviceDefault.NoActionBar" />
        <activity
            android:name="com.pocketnt.app.AppsActivity"
            android:enabled="@bool/fits"
            android:exported="false"
            android:icon="@drawable/ic_start"
            android:label="@string/apps_title"
            android:launchMode="singleTask"
            android:taskAffinity="io.github.jherobred.pane.pocketnt.apps"
            android:theme="@style/Apps"
            android:windowSoftInputMode="adjustResize|stateHidden" />
        <activity
            android:name="com.pocketnt.app.ProgramActivity"
            android:exported="false"
            android:documentLaunchMode="intoExisting"
            android:taskAffinity=""
            android:resizeableActivity="true"
            android:configChanges="orientation|screenSize|screenLayout|keyboard|keyboardHidden|navigation|touchscreen|uiMode|smallestScreenSize|density|locale|layoutDirection"
            android:windowSoftInputMode="adjustResize|stateHidden" />
        <service
            android:name="com.pocketnt.app.SessionService"
            android:exported="false"
            android:foregroundServiceType="specialUse">
            <property
                android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE"
                android:value="Runs the user's native Windows application session" />
        </service>
        <provider
            android:name="com.pocketnt.app.WindowsFiles"
            android:authorities="@APPLICATION_ID@.files"
            android:exported="false"
            android:grantUriPermissions="true" />
    </application>
</manifest>
""")
manifest.write_text(manifest.read_text().replace("@APPLICATION_ID@", chr(36) + "{applicationId}"))

# The binaries are static Android executables, deliberately stored as lib*.so so
# Android extracts them into nativeLibraryDir, the executable location PocketNT uses.
binary_map = {
    "pocketnt": "libpocketnt.so",
    "pntsetup": "libpntsetup.so",
    "pntgpu": "libpntgpu.so",
    "pntsound": "libpntsound.so",
}
for source_name, apk_name in binary_map.items():
    source = ANDROID_OUT / source_name
    if not source.is_file() or source.stat().st_size == 0:
        raise SystemExit(f"PocketNT native output missing: {source}")
    shutil.copy2(source, jni_dst / apk_name)

for name in (
    "pntshell.exe", "pntd3d.dll", "pntaudio.dll",
    "pntd3d64.dll", "pntaudio64.dll", "pntd3d32.dll", "pntaudio32.dll",
):
    source = GUEST_OUT / name
    if source.is_file():
        shutil.copy2(source, assets_dst / name)

license_dst = assets_dst / "licenses"
license_dst.mkdir(parents=True, exist_ok=True)
shutil.copy2(PNT / "LICENSE", license_dst / "PocketNT-GPL-3.0.txt")
notices = assets_dst / "THIRD_PARTY_NOTICES.txt"
existing = notices.read_text() if notices.exists() else ""
addition = """
WinDroid Native mode includes PocketNT 0.2.5 (GPL-3.0).
Upstream source: https://github.com/everettjf/PocketNT/tree/9e699bc24ab556db337dc28504276a7ca8b27ad3
WinDroid integration changes: local WIM/ESD-only setup, IoT ARM64 edition selection,
embedded update handling, and Android library-module packaging. These changes are
maintained in aviruprs-lgtm/arm64-vm, branch windroid-pocketnt-engine.
The PocketNT GPL-3.0 license is in licenses/PocketNT-GPL-3.0.txt.
"""
if "WinDroid Native mode includes PocketNT" not in existing:
    notices.write_text(existing.rstrip() + "\n" + addition.lstrip())

# Register the Android library module and its dependency.
settings = PANE / "settings.gradle.kts"
st = settings.read_text()
if 'include(":pocketnt")' not in st:
    st = st.rstrip() + '\ninclude(":pocketnt")\n'
settings.write_text(st)

versions = (PANE / "gradle/libs.versions.toml").read_text()
match = re.search(r'(?m)^agp\s*=\s*"([^"]+)"', versions)
if not match:
    raise SystemExit("could not determine Android Gradle Plugin version")
agp = match.group(1)
(MODULE / "build.gradle.kts").write_text(f"""plugins {{
    id("com.android.library") version "{agp}"
}}

android {{
    namespace = "com.pocketnt.app"
    compileSdk = 36
    defaultConfig {{
        minSdk = 26
    }}
    buildFeatures {{
        buildConfig = true
    }}
    compileOptions {{
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }}
    packaging {{
        jniLibs {{
            useLegacyPackaging = true
        }}
    }}
}}
""")
app_gradle = PANE / "app/build.gradle.kts"
ag = app_gradle.read_text()
dependency = '    implementation(project(":pocketnt"))'
if dependency not in ag:
    pos = ag.rfind("}")
    if pos < 0:
        raise SystemExit("app/build.gradle.kts has no dependencies block")
    ag = ag[:pos] + dependency + "\n" + ag[pos:]
app_gradle.write_text(ag)

# Add the Native mode card to WinDroid's home screen.
home = PANE / "app/src/main/java/io/github/jherobred/pane/Home.kt"
h = home.read_text()
old_sig = "fun HomeScreen(onSetup: () -> Unit, onOpen: () -> Unit)"
new_sig = "fun HomeScreen(onSetup: () -> Unit, onOpen: () -> Unit, onNative: () -> Unit)"
builder_sig = "fun HomeScreen(onSetup: () -> Unit, onOpen: () -> Unit, onBuilder: () -> Unit)"
builder_native_sig = "fun HomeScreen(onSetup: () -> Unit, onOpen: () -> Unit, onBuilder: () -> Unit, onNative: () -> Unit)"
if old_sig in h:
    h = h.replace(old_sig, new_sig, 1)
elif builder_sig in h:
    h = h.replace(builder_sig, builder_native_sig, 1)
elif builder_native_sig not in h and new_sig not in h:
    raise SystemExit("HomeScreen signature changed; refusing a fuzzy patch")
old_strip = "            Spacer(Modifier.height(20.dp))\n            Stagger(3) { DeviceStrip() }"
new_strip = """            Spacer(Modifier.height(20.dp))
            if (Build.VERSION.SDK_INT >= 29 && Build.SUPPORTED_ABIS.contains("arm64-v8a")) {
                Stagger(3) { NativeCard(onClick = onNative) }
                Spacer(Modifier.height(20.dp))
            }
            Stagger(4) { DeviceStrip() }"""
if old_strip in h:
    h = h.replace(old_strip, new_strip, 1)
elif "NativeCard(onClick = onNative)" not in h:
    marker = "            Stagger(4) { DeviceStrip() }"
    if marker not in h:
        raise SystemExit("HomeScreen device strip insertion point missing")
    h = h.replace(marker, "            if (Build.VERSION.SDK_INT >= 29 && Build.SUPPORTED_ABIS.contains(\"arm64-v8a\")) {\n                Stagger(3) { NativeCard(onClick = onNative) }\n                Spacer(Modifier.height(20.dp))\n            }\n" + marker, 1)
native_card = """
@Composable
private fun NativeCard(onClick: () -> Unit) {
    Column(
        Modifier.widthIn(max = 620.dp).fillMaxWidth()
            .pressable(onClick = onClick).glass(RoundedCornerShape(28.dp)).padding(22.dp),
    ) {
        Text("Native ARM64 mode", color = Pane.Ink, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        Text(
            "PocketNT runs compatible Windows applications directly on the device, with shared-memory display and optional Vulkan graphics. This is an app-compatibility environment, not a complete Windows 11 IoT virtual machine.",
            color = Pane.Dim, fontSize = 14.sp,
        )
        Spacer(Modifier.height(16.dp))
        PrimaryButton("Open Native mode", icon = Glyphs.Open, onClick = onClick)
    }
}

"""
if "private fun NativeCard(" not in h:
    marker = "@Composable\nprivate fun DeviceStrip()"
    if marker not in h:
        raise SystemExit("Home.kt DeviceStrip insertion point missing")
    h = h.replace(marker, native_card + marker, 1)
home.write_text(h)

main = PANE / "app/src/main/java/io/github/jherobred/pane/MainActivity.kt"
m = main.read_text()
old_call = 'else -> HomeScreen(onSetup = { screen = "setup" }, onOpen = { screen = "machine" })'
new_call = 'else -> HomeScreen(onSetup = { screen = "setup" }, onOpen = { screen = "machine" }, onNative = { startActivity(android.content.Intent(this, com.pocketnt.app.MainActivity::class.java)) })'
builder_call = 'else -> HomeScreen(onSetup = { screen = "setup" }, onOpen = { screen = "machine" }, onBuilder = { screen = "builder" })'
builder_native_call = 'else -> HomeScreen(onSetup = { screen = "setup" }, onOpen = { screen = "machine" }, onBuilder = { screen = "builder" }, onNative = { startActivity(android.content.Intent(this, com.pocketnt.app.MainActivity::class.java)) })'
if old_call in m:
    m = m.replace(old_call, new_call, 1)
elif builder_call in m:
    m = m.replace(builder_call, builder_native_call, 1)
elif new_call not in m and builder_native_call not in m:
    raise SystemExit("MainActivity HomeScreen call insertion point missing")
main.write_text(m)

# Ensure the Android package extracts executable native payloads.
app_manifest = PANE / "app/src/main/AndroidManifest.xml"
if app_manifest.exists():
    xml = ET.parse(app_manifest)
    root = xml.getroot()
    application = root.find("application")
    if application is None:
        raise SystemExit("Pane manifest has no application element")
    key = "{http://schemas.android.com/apk/res/android}extractNativeLibs"
    application.set(key, "true")
    xml.write(app_manifest, encoding="utf-8", xml_declaration=True)

print("Integrated PocketNT native ARM64 mode, local IoT WIM/ESD setup, shared-framebuffer UI, Vulkan/audio binaries, and GPL-3.0 notices.")
