package com.max2idea.android.qube.jni;

import android.content.ContentResolver;
import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * Minimal JNI ABI shim for the QubeVM Android QEMU bridge.
 * SAF descriptors are detached so the native side owns them until close_fd().
 */
public final class VMExecutor {
    private final Context context;

    static {
        // Load dependencies before the JNI bridge and QEMU shared object.
        System.loadLibrary("compat-qube");
        System.loadLibrary("compat-musl");
        System.loadLibrary("glib-2.0");
        System.loadLibrary("pixman-1");
        try {
            System.loadLibrary("epoxy");
            System.loadLibrary("virglrenderer");
        } catch (UnsatisfiedLinkError optionalGpuUnavailable) {
            // CPU/VNC mode remains usable without the optional VirGL stack.
        }
        System.loadLibrary("qube");
        // The JNI bridge dlopens the selected QEMU target at VM start (ARM64 or x86_64).
    }

    public VMExecutor(Context context) {
        this.context = context.getApplicationContext();
    }

    public native String start(
            String storageDir,
            String baseDir,
            String libraryFilename,
            String libraryPath,
            Object[] args
    );

    public native String stop(int restart);

    public native void nativeRefreshScreen(int value);

    // Exact method names/signatures consumed by QubeVM's native filesystem bridge.
    public int get_fd(String path) {
        if (path == null || path.isEmpty()) return -1;
        ParcelFileDescriptor pfd = null;
        try {
            if (path.startsWith("/content//") || path.startsWith("content://")) {
                String uriText = path.startsWith("/content//")
                        ? path.replace("/content//", "content://").replace("^^^", "%")
                        : path;
                Uri uri = Uri.parse(uriText);
                String mode = path.toLowerCase(java.util.Locale.ROOT).endsWith(".iso") ? "r" : "rw";
                pfd = context.getContentResolver().openFileDescriptor(uri, mode);
            } else {
                File file = new File(path);
                boolean readOnly = path.toLowerCase(java.util.Locale.ROOT).endsWith(".iso");
                if (!readOnly && !file.exists()) {
                    File parent = file.getParentFile();
                    if (parent != null && !parent.exists() && !parent.mkdirs()) return -1;
                    if (!file.createNewFile()) return -1;
                }
                int mode = readOnly
                        ? ParcelFileDescriptor.MODE_READ_ONLY
                        : ParcelFileDescriptor.MODE_READ_WRITE;
                pfd = ParcelFileDescriptor.open(file, mode);
            }
            // Transfer descriptor ownership to native QEMU; close_fd() adopts and closes it.
            return pfd.detachFd();
        } catch (Exception e) {
            return -1;
        } finally {
            if (pfd != null) {
                try { pfd.close(); } catch (IOException ignored) {}
            }
        }
    }

    public int close_fd(int fd) {
        try {
            ParcelFileDescriptor.adoptFd(fd).close();
            return 0;
        } catch (IOException | IllegalArgumentException e) {
            return -1;
        }
    }
}
