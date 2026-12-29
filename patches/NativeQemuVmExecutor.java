package com.max2idea.android.qube.jni;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.IOException;

/** JNI ABI shim. QEMU system libraries are selected and loaded by the native bridge. */
public final class VMExecutor {
    private final Context context;
    static {
        System.loadLibrary("compat-qube");
        System.loadLibrary("compat-musl");
        System.loadLibrary("glib-2.0");
        System.loadLibrary("pixman-1");
        try { System.loadLibrary("epoxy"); System.loadLibrary("virglrenderer"); }
        catch (UnsatisfiedLinkError optionalGpuUnavailable) { }
        System.loadLibrary("qube");
    }
    public VMExecutor(Context context) { this.context = context.getApplicationContext(); }
    public native String start(String storageDir, String baseDir, String libraryFilename,
                               String libraryPath, Object[] args);
    public native String stop(int restart);
    public native void nativeRefreshScreen(int value);

    public int get_fd(String path) {
        if (path == null || path.isEmpty()) return -1;
        ParcelFileDescriptor pfd = null;
        try {
            if (path.startsWith("/content//") || path.startsWith("content://")) {
                String u = path.startsWith("/content//")
                        ? path.replace("/content//", "content://").replace("^^^", "%") : path;
                pfd = context.getContentResolver().openFileDescriptor(Uri.parse(u), "r");
            } else {
                File f = new File(path);
                if (!f.isFile()) return -1;
                pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
            }
            return pfd.detachFd();
        } catch (Exception e) { return -1; }
        finally { if (pfd != null) try { pfd.close(); } catch (IOException ignored) {} }
    }
    public int close_fd(int fd) {
        try { ParcelFileDescriptor.adoptFd(fd).close(); return 0; }
        catch (IOException | IllegalArgumentException e) { return -1; }
    }
}
