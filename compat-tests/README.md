# NT 5.1 / XP-era Win32 compatibility baseline

This directory contains a clean-room, 32-bit x86 PE test program for the future XP-compatibility layer. It is not copied from Microsoft Windows XP and contains no Microsoft XP binaries.

## What it checks

- NT version reporting and native system information
- NT CurrentVersion registry access
- Win32 temporary-file create/write/read/delete
- thread creation, scheduling and wait
- named mutex and event objects
- GDI device context and bitmap creation
- COM apartment initialization

The test deliberately does not assert that the OS must report exactly version 5.1. The purpose is to record observed behaviour, not to make a cosmetic version string appear compatible.

## Build

On the native ARM64 CI runner, the RosBE toolchain provides the i686 MinGW cross compiler:

```sh
i686-w64-mingw32-gcc -O2 -Wall -Wextra -D_WIN32_WINNT=0x0501 \
  xp-nt51-baseline-x86.c -o xp-nt51-baseline-x86.exe \
  -lole32 -lgdi32 -ladvapi32
```

## Execution status

The binary can be compiled as a 32-bit Windows PE file. It cannot yet be claimed to run on the ARM64 ReactOS port: the 32-bit x86 user-mode translation integration and a booted ARM64 OS are separate gates. When that runtime exists, preserve the complete stdout/stderr and exit code as acceptance evidence.
