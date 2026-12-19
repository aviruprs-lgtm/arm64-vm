#include <cerrno>
#include <cstdint>
#include <cstring>
#include <cstdio>
#include <string>
#include <sys/mman.h>
#include <unistd.h>
#include <jni.h>
#include <android/log.h>

#define AFX_LOG(...) __android_log_print(ANDROID_LOG_INFO, "AFXProbe", __VA_ARGS__)

extern "C" JNIEXPORT jstring JNICALL
Java_com_windroid_afx_AfxProbe_run(JNIEnv* env, jclass) {
#if !defined(__aarch64__)
    return env->NewStringUTF("unsupported: AFX native JIT probe requires arm64-v8a");
#else
    const long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) return env->NewStringUTF("failed: sysconf page size");
    void* page = mmap(nullptr, static_cast<size_t>(page_size),
                      PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (page == MAP_FAILED) {
        const int e = errno;
        char out[160]; snprintf(out, sizeof(out), "mmap_rw=denied errno=%d (%s)", e, strerror(e));
        return env->NewStringUTF(out);
    }

    // AArch64: mov x0, #42 ; ret. Emit while writable, then enforce W^X.
    const uint32_t code[] = {0xD2800540u, 0xD65F03C0u};
    std::memcpy(page, code, sizeof(code));
    __builtin___clear_cache(static_cast<char*>(page),
                            static_cast<char*>(page) + sizeof(code));

    if (mprotect(page, static_cast<size_t>(page_size), PROT_READ | PROT_EXEC) != 0) {
        const int e = errno;
        munmap(page, static_cast<size_t>(page_size));
        char out[192]; snprintf(out, sizeof(out),
            "mmap_rw=ok; mprotect_rx=denied errno=%d (%s); W^X preserved", e, strerror(e));
        return env->NewStringUTF(out);
    }

    using ProbeFn = uint64_t (*)();
    const auto fn = reinterpret_cast<ProbeFn>(page);
    const uint64_t value = fn();
    munmap(page, static_cast<size_t>(page_size));

    char out[192];
    snprintf(out, sizeof(out),
        "abi=arm64-v8a; mmap_rw=ok; mprotect_rx=ok; icache_flush=ok; "
        "generated_code_result=%llu; jit=%s; W^X=ok",
        static_cast<unsigned long long>(value), value == 42 ? "PASS" : "FAIL");
    AFX_LOG("%s", out);
    return env->NewStringUTF(out);
#endif
}
