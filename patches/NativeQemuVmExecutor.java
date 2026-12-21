package com.max2idea.android.qube.jni;

import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.IOException;

/**
 * Minimal JNI ABI shim for the QubeVM Android QEMU bridge.
 * The native library is built from the pinned QubeVM source in CI.
 */
public final class VMExecutor {
    static {
        // Match QubeVM's required native dependency load order.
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
        System.loadLibrary("qemu-system-aarch64");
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

    // QubeVM's optional Android-storage bridge looks up these exact JNI method names.
    public int get_fd(String path) {
        try {
            return ParcelFileDescriptor.open(new File(path), ParcelFileDescriptor.MODE_READ_ONLY).detachFd();
        } catch (IOException e) {
            return -1;
        }
    }

    public int close_fd(int fd) {
        try {
            ParcelFileDescriptor.adoptFd(fd).close();
            return 0;
        } catch (IOException e) {
            return -1;
        }
    }
}
