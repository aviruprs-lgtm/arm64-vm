# WinDroid AFX — isolated development track

AFX is developed independently of the production QEMU APK. Nothing under this directory is injected into the QEMU build unless a separately reviewed integration change is made.

## Current implementation: A1 Android ARM64 JIT capability probe

`probe/` contains a minimal JNI/NDK probe. On arm64-v8a it:
- allocates a writable, non-executable page;
- emits a two-instruction AArch64 function (`mov x0, #42; ret`);
- flushes the instruction cache;
- changes the page to read+execute (never RWX);
- invokes it and verifies the return value;
- reports errno if executable memory is denied.

The JNI entry point is `com.windroid.afx.AfxProbe.run()`. The host app must load `afx_jit_probe` and declare a matching bridge class to call it. This source is not yet integrated into the APK and is not a VM or QEMU accelerator.

## Next gates

1. Package this probe in a dedicated diagnostic APK and test on the Galaxy Tab A9+.
2. Add a dual-mapped memfd strategy only if ordinary W^X transitions are blocked and Android policy permits it.
3. Build a correctness-first AArch64 interpreter, then differential tests.
4. Implement Tier-1 translation only after the interpreter passes tests.
5. Integrate neither with Windows boot nor QEMU until guest state, MMU, exceptions and interrupts are modelled.

No performance claims until measured against the same QEMU build and Windows image on the target tablet.
