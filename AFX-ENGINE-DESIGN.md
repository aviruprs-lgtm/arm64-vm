# WinDroid AFX — Adaptive Fast Execution
Status: research and prototype specification; not a working VM backend yet.
Target: Android ARM64 host, Windows 11 ARM64 guest, no KVM/Gunyah/other hypervisor.

## Objective
Develop an experimental full-system ARM64 dynamic binary translation (DBT) engine that can outperform the current QEMU TCG configuration on selected workloads. Keep QEMU as the compatibility fallback until AFX passes correctness and performance gates. No performance claim is made before measurement on the target tablet.

## Hard constraint
Android owns EL1/EL2 and the host runs this app at EL0. AFX cannot directly execute a Windows guest kernel as a native privileged kernel. Guest privileged instructions, exceptions, address translation, interrupts, timers, and device accesses must be virtualised in software. AFX is therefore a specialised DBT system emulator, not a hypervisor and not native execution of the Windows kernel.

## Proposed architecture
1. **ARM64 front end** — decode AArch64 instructions into a compact intermediate representation (IR), preserving architectural flags, exception points, memory ordering, and precise guest PC state.
2. **Tier 0 interpreter** — correctness-first interpreter for cold blocks and unsupported instructions. It is also the reference implementation for differential tests.
3. **Tier 1 block JIT** — emit host AArch64 code for common integer, logical, shift, compare, branch, and load/store operations. Rewrite privileged/system-register operations and guest exceptions to checked helper calls. Never emit a host instruction that can alter the Android process's privileged state.
4. **Tier 2 hot-block compiler** — count block executions, optimise hot blocks, perform constant propagation and dead-code elimination, and link compatible translated blocks directly. Keep precise exit points for interrupts and exceptions.
5. **Code cache** — bounded executable cache with generation tags, guest-page invalidation, safe reclamation, and a non-JIT fallback if Android rejects executable mappings. Enforce W^X; never leave generated pages writable and executable simultaneously.
6. **Software MMU** — guest virtual-to-physical translation, permissions, TLB, page-table-walk emulation, and invalidation. Guest memory accesses must be bounds-checked against the VM's allocated RAM.
7. **System/device layer** — virtual exception levels, GIC/interrupt controller, generic timers, PSCI, firmware interface, and virtio block/net/gpu devices. Device emulation remains separate from CPU translation.
8. **QEMU compatibility bridge (later phase)** — retain QEMU for firmware boot and devices initially. Only consider a CPU execution bridge after proving that AFX can preserve QEMU's CPU state, MMU, interrupt, and exception semantics. Do not claim a QEMU accelerator until this bridge exists and is tested.

## Android-specific execution strategy
- Compile the native backend for arm64-v8a with the Android NDK.
- Probe executable-memory/JIT capability at runtime. If unavailable, use the interpreter or QEMU fallback.
- Keep the JIT cache bounded and expose its memory usage.
- Use a worker pool sized from measured big/LITTLE core behaviour, not simply the reported CPU count.
- Apply thermal-aware scheduling and reduce compilation effort when the device is hot or memory constrained.
- Avoid PRoot for the eventual native backend. The existing Alpine/PRoot QEMU installation remains available during development.

## Correctness-first milestones
### A0 — Baseline and benchmark
Record QEMU version/build flags, guest configuration, boot time, guest CPU score, disk throughput, UI frame latency, memory pressure, and sustained performance after thermal soak. Repeat each test and report median plus spread.

### A1 — Native ARM64 execution probe
Build a small NDK library that tests executable memory, W^X transitions, cache flushes, signal/exception behaviour, and generated-code invocation on Android. This is a capability test, not a VM.

### A2 — Instruction core
Implement a documented AArch64 subset in the interpreter and JIT. Differential-test every instruction against a trusted reference/emulator, including flags, alignment, endianness, and fault cases. Unsupported instructions must trap to the interpreter, never silently misexecute.

### A3 — Tiered execution
Add hot-block counters, code cache, IR optimisation, block chaining, invalidation, and deterministic replay tests.

### A4 — Virtual CPU and MMU
Implement exception levels, system registers, guest page tables, TLB, exceptions, timers, and interrupt delivery. This milestone is substantial and must precede booting a general-purpose guest OS.

### A5 — Windows ARM64 boot and devices
Integrate firmware and virtio devices, then attempt Windows boot. Compare boot and workload correctness against QEMU.

### A6 — Performance gate
AFX becomes the default only if it:
- boots and runs the same Windows image reliably;
- passes the same guest correctness tests;
- improves at least two repeatable CPU-bound benchmarks by 20% or more versus the current QEMU TCG baseline;
- does not regress interactive latency, disk integrity, or sustained thermal performance;
- remains stable through a minimum 60-minute workload.
Otherwise retain QEMU and publish the measured bottleneck.

## Initial performance hypotheses
Potential gains: lower dispatch overhead, specialisation for ARM64 guest-on-ARM64 host, hot-block compilation, direct block chaining, reduced PRoot overhead, and a smaller device model.
Risks: QEMU TCG is already a mature DBT; generated code may be limited by Android executable-memory policy; software MMU and device emulation may dominate; tier-2 compilation can cost more than it saves on short workloads; thermal throttling may erase short-run gains.

## Non-goals
- No claim of KVM-equivalent performance.
- No execution of guest EL1 instructions directly at host EL1.
- No x86 translation path in the first prototype.
- No removal of QEMU until AFX is demonstrably compatible and faster.
- No use of proprietary or copied emulator code without licence review.

## Required benchmark report
For each build record: device model/SoC, Android build, QEMU/AFX commit, guest image hash, RAM/vCPU/display settings, ambient/device temperature, battery state, warm-up duration, test command, run count, median, p90, and logs. Compare identical guest images and settings.
