package com.max2idea.android.qube.jni;

/**
 * Minimal JNI ABI shim for the QubeVM Android QEMU bridge.
 * The native library is built from the pinned QubeVM source in CI.
 */
public final class VMExecutor {
    static {
        System.loadLibrary("qube");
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
}
