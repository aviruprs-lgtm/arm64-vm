#define WIN32_LEAN_AND_MEAN
#define _WIN32_WINNT 0x0501
#include <windows.h>
#include <objbase.h>
#include <stdio.h>
#include <string.h>

static int failures = 0;
static void report(const char *name, BOOL ok) {
    printf("[%s] %s\n", ok ? "PASS" : "FAIL", name);
    if (!ok) failures++;
}
static DWORD WINAPI worker(LPVOID p) {
    InterlockedIncrement((volatile LONG *)p);
    return 0;
}
int main(void) {
    OSVERSIONINFOW version;
    SYSTEM_INFO info;
    WCHAR temp[MAX_PATH];
    char pathA[MAX_PATH];
    HANDLE file, thread, mutex, event;
    DWORD written = 0, read = 0;
    char payload[] = "NT51-ARM64-COMPAT";
    char buffer[64] = {0};
    LONG count = 0;
    HKEY key;
    LONG reg;
    HDC screen, memory;
    HBITMAP bitmap;
    HRESULT com;

    ZeroMemory(&version, sizeof(version));
    version.dwOSVersionInfoSize = sizeof(version);
    report("GetVersionExW", GetVersionExW(&version));
    GetNativeSystemInfo(&info);
    report("GetNativeSystemInfo", info.dwPageSize != 0 && info.dwNumberOfProcessors != 0);

    reg = RegOpenKeyExW(HKEY_LOCAL_MACHINE,
        L"SOFTWARE\\Microsoft\\Windows NT\\CurrentVersion",
        0, KEY_QUERY_VALUE, &key);
    report("Registry open: NT CurrentVersion", reg == ERROR_SUCCESS);
    if (reg == ERROR_SUCCESS) RegCloseKey(key);

    report("GetTempPathW", GetTempPathW(MAX_PATH, temp) > 0);
    if (GetTempPathA(MAX_PATH, pathA) > 0) {
        if (lstrlenA(pathA) + (int)sizeof("windroid-nt51-test.tmp") > MAX_PATH) {
            report("Temporary path capacity", FALSE);
        } else {
        lstrcatA(pathA, "windroid-nt51-test.tmp");
        file = CreateFileA(pathA, GENERIC_READ | GENERIC_WRITE, 0, NULL,
                           CREATE_ALWAYS, FILE_ATTRIBUTE_TEMPORARY, NULL);
        report("CreateFile / write / read", file != INVALID_HANDLE_VALUE);
        if (file != INVALID_HANDLE_VALUE) {
            WriteFile(file, payload, (DWORD)sizeof(payload), &written, NULL);
            SetFilePointer(file, 0, NULL, FILE_BEGIN);
            ReadFile(file, buffer, (DWORD)sizeof(payload), &read, NULL);
            report("File round-trip", written == sizeof(payload) &&
                   read == sizeof(payload) && memcmp(payload, buffer, sizeof(payload)) == 0);
            CloseHandle(file);
            report("DeleteFile", DeleteFileA(pathA));
        }
        }
    } else report("GetTempPathA", FALSE);

    thread = CreateThread(NULL, 0, worker, &count, 0, NULL);
    report("CreateThread", thread != NULL);
    if (thread) {
        WaitForSingleObject(thread, 5000);
        report("Thread scheduling / wait", count == 1);
        CloseHandle(thread);
    }

    mutex = CreateMutexW(NULL, FALSE, L"Global\\WinDroidNT51CompatMutex");
    report("CreateMutexW", mutex != NULL);
    if (mutex) {
        report("Mutex wait/release", WaitForSingleObject(mutex, 1000) == WAIT_OBJECT_0);
        ReleaseMutex(mutex);
        CloseHandle(mutex);
    }
    event = CreateEventW(NULL, TRUE, FALSE, NULL);
    report("CreateEventW / SetEvent", event != NULL && SetEvent(event));
    if (event) CloseHandle(event);

    screen = GetDC(NULL);
    memory = screen ? CreateCompatibleDC(screen) : NULL;
    bitmap = memory ? CreateCompatibleBitmap(screen, 16, 16) : NULL;
    report("GDI compatible DC/bitmap", screen && memory && bitmap);
    if (bitmap) DeleteObject(bitmap);
    if (memory) DeleteDC(memory);
    if (screen) ReleaseDC(NULL, screen);

    com = CoInitializeEx(NULL, COINIT_APARTMENTTHREADED);
    report("COM apartment initialization", SUCCEEDED(com) || com == RPC_E_CHANGED_MODE);
    if (SUCCEEDED(com)) CoUninitialize();

    printf("OS version reported: %lu.%lu build %lu; architecture=%u\n",
           (unsigned long)version.dwMajorVersion,
           (unsigned long)version.dwMinorVersion,
           (unsigned long)version.dwBuildNumber,
           (unsigned)info.wProcessorArchitecture);
    printf("RESULT: %d failures\n", failures);
    return failures ? 1 : 0;
}
