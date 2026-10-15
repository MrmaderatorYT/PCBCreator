# Editor history performance and memory limits

The Java core now compares transaction candidates directly instead of serializing
both the candidate and current project for every no-op check. The comparison is
exact across model fields, lists, and maps; it ignores modification time and does
not rely on hashes. Validation, connectivity rebuilding, isolated snapshots, and
saved-state tokens still apply to every transaction.

History retains at most 100 past/future states. A conservative 32 MiB retention
budget includes the current snapshot and a small container allowance, so rotating
a differently sized state between undo, current, and redo cannot increase the
combined estimate. A real edit evicts the oldest past snapshots first. Immutable
strings and points are deliberately charged to every snapshot that refers to
them, and object/container allowances assume generous 64-bit layouts. This is a
deterministic estimate rather than a claim about a particular VM's measured heap.
The current document is never discarded to meet the history budget.

Ordinary edits do not call the JSON encoder. An allocation-free upper bound counts
escaped text, scalar fields, collection entries, and points. If that bound exceeds
8 MiB, the transaction calls the codec once to verify its actual UTF-8 output
limit. A conservative bound alone never rejects a document. Constructors and
commits reject content that cannot be persisted, while preserving the previous
document, undo/redo states, and saved token when a commit fails. Large valid
documents can therefore remain editable without accumulating unbounded history.

## Reproducible JVM measurement

`EditorSessionBenchmark` is an executable benchmark in the core test sources. It
retains the former edit pipeline as a local baseline: identical structural
validation, connectivity rebuilding, and snapshot isolation, with twice-JSON
content comparison and a 100-state count limit. The benchmark uses the current
codec for both implementations, 12 warm-up transactions and 60 measured
transactions for each scenario. It reports sorted median and 95th-percentile
durations; timing is not asserted by unit tests.

Compile the core main and test sources with the project's Java 11 target, then
run the following command with the compiled class directory on the class path:

```sh
java -Xms256m -Xmx512m -cp <core-classes> \
  com.ccs.pcbcreator.core.EditorSessionBenchmark
```

Measurement on 2026-10-02 used macOS and OpenJDK 64-Bit Server VM 23.0.1. Values
below are one complete run and should be reproduced on the target device before
setting Android frame-time expectations.

| Document / transaction | Former JSON median / p95 | Structural median / p95 | Median speedup |
| --- | ---: | ---: | ---: |
| 100 components / no-op | 1.663 / 4.555 ms | 0.334 / 0.692 ms | 4.98× |
| 100 components / content edit | 0.908 / 3.768 ms | 0.285 / 2.287 ms | 3.19× |
| 1,000 components and 10,000 track points / no-op | 6.058 / 8.921 ms | 1.107 / 1.283 ms | 5.47× |
| 1,000 components and 10,000 track points / content edit | 5.754 / 9.542 ms | 1.179 / 1.611 ms | 4.88× |

The 100-component snapshot estimate was 53,328 bytes. After 72 real transactions,
the optimized editor retained 72 history states and 3,906,944 estimated bytes in
total. The larger snapshot estimate was 1,008,872 bytes; its editor retained the
32 most recent history states with 33,301,360 estimated bytes in total, below the
33,554,432-byte limit. No-op transactions retained no history states.

These are JVM core timings. They do not measure Android ART, rendering, storage,
NDK execution, thermal behavior, or on-device peak memory. The code does not use
JNI for editor history; native optimization is not needed for this comparison.
The benchmark is intentionally small enough to take the fast path without JSON
size checks, while separate correctness tests exercise the exact persistence
guard near the 8 MiB boundary.

## Regression evidence

The editor tests cover byte-based eviction with 200,000 track points, constant
retention across undo/redo for differently sized documents, metadata-only no-ops,
saved tokens, hash-collision strings, complete structural fields, map ordering,
transaction rollback, callback isolation, and saturated timestamps. Persistence
tests accept a near-limit document and reject a growing edit atomically; they also
prove that a large conservative size bound does not reject smaller actual JSON.
The complete core suite passed 107 tests at this measurement checkpoint.

## Android ART and real-window measurement, 2026-10-02

`NativePerformanceTest` records 30 measured transactions after six warm-up edits,
then samples `Window.OnFrameMetricsAvailableListener` during45 pan gestures with
1,000 visible PCB components. Timings are observations rather than test thresholds.
The saved raw report is `docs/native-performance-android36.json`. This run used
Android36 ARM64 on the official AOSP emulator with SwiftShader software rendering;
it is not a physical-device performance qualification.

| ART document / transaction | Median | p95 | Retained estimate |
| --- | ---: | ---: | ---: |
|100 components / no-op|2.606 ms|7.761 ms|58,360 B|
|100 components / content edit|3.302 ms|16.199 ms|2,013,016 B|
|1,000 components +10,000 points / no-op|23.416 ms|88.694 ms|1,021,144 B|
|1,000 components +10,000 points / content edit|22.191 ms|27.837 ms|32,550,656 B|

The larger real-edit scenario retained31 undo states and remained below32MiB.
Measured draw duration was17.181 ms median/48.340 ms p95. Total frame duration was
422.087 ms median/742.662 ms p95 in this software emulator; it includes the entire
window/rendering pipeline and must not be reported as production-device frame time.
This baseline exposed unconditional full-size reference labels at small zoom.
Rendering optimization and separate before/after measurements remain in progress.

## View optimization after the measured baseline

The PCB and schematic canvas now suppresses reference/value labels at scales where
small bodies would produce overlapping full-size text; selected objects retain
their labels. A footprint-bound cache includes every real pad, so distant pads in
custom definitions remain visible, selectable and included by Fit. Display skips
only pads smaller than0.75screen pixels; manufacturing and selection keep their
exact geometry.

An immediate rerun on the same Android36 ARM64 SwiftShader emulator measured draw
median6.21ms/p9524.12ms, against17.18ms/48.34ms before this view change. The raw
report is `native-performance-android36-after-lod.json`. Total window frame median
remained381ms, with a742ms p95, showing that this software rendering environment
still has a large complete-pipeline cost. Large-document ART edit median22.58ms
remained similar to22.19ms; this change optimizes display, not transactions.
All18 canvas instrumentation scenarios passed after the change, including a
custom-pad visibility/fit/selection regression. Physical-device frame, energy and
maximum-memory qualification remains required.

## Integrated hierarchy and board contours, 209-test checkpoint

The full native integration run repeated the same ART and real-window measurements.
The exact report is `native-performance-android36-integrated-209.json`. For 1,000
components and 10,000 track points, no-op median/p95 was 22.83/35.19 ms and content
edit median/p95 was 25.15/32.43 ms. The larger edit retained 29 history states and
32,929,456 conservatively estimated bytes, below the 32 MiB budget. New sheet and
contour metadata is included in the estimate rather than omitted for speed.

Canvas draw median/p95 was 8.38/34.85 ms across 46 real-window samples. Complete
window frame median/p95 was 595.61/2343.37 ms on the same SwiftShader emulator while
other development checks were active. These observations show substantial host
and software-renderer variability; they do not establish a regression or certify
physical-device frame time. Physical-device frame, startup, peak-memory and idle
energy measurements remain open release gates.

## Combined350 model with rich metadata

The executable JVM benchmark now also covers 1,000 components, 10,000 track points,
an eight-layer physical stack, 64 explicit bus members/classes and 4,000 assembly
override rows. All metadata enters the same validation, connectivity, exact content
comparison, copy and retained-history pipeline. Policies are assigned only after
the bus members have their canonical net identities, as in the native controller.
The original invalid fixture attempt and its orphan-policy diagnostic are retained;
no production change was required to repair that fixture.

Fresh Java11 compilation and measurement on OpenJDK23.0.1, 2026-10-02, used the same
12 warmups/60 samples and 512 MiB JVM heap. Raw output and exact source/JTS/command/log
hashes are in `jvm-performance-combined-350.txt` and
`jvm-performance-combined-350-proof.json`.

| Document / transaction | Former JSON median / p95 | Structural median / p95 | Median speedup |
| --- | ---: | ---: | ---: |
| 100 components / no-op | 1.041 / 2.403 ms | 0.350 / 1.201 ms | 2.97× |
| 100 components / edit | 0.851 / 2.023 ms | 0.305 / 0.957 ms | 2.79× |
| 1,000 components + 10,000 points / no-op | 6.868 / 10.188 ms | 1.514 / 7.788 ms | 4.54× |
| 1,000 components + 10,000 points / edit | 6.643 / 9.965 ms | 1.686 / 3.694 ms | 3.94× |
| Rich metadata fixture / no-op | 16.457 / 34.564 ms | 2.879 / 4.762 ms | 5.72× |
| Rich metadata fixture / edit | 12.342 / 21.054 ms | 3.260 / 6.109 ms | 3.79× |

The rich snapshot's conservative estimate is 3,435,248 bytes. A sequence of real
edits retains eight history states and 30,922,552 estimated bytes, below the 32 MiB
budget. No-op transactions retain zero history states. This measurement ran on the
development computer with other work active. It does not establish Android frame
times, physical-device performance, startup latency or energy use; those gates
retain their separate ART/window/hardware qualification.

## Combined 400 native measurement

The exact debug APK `e1876e869ca274d29adb9963ad1d6fadc7a9c5b140d73804012869a195ebd711` passed 126 ordinary native tests. Its ART observation on the API 36 software-rendered emulator recorded 1,000 components/10,000 track points: no-op median/p95 24.360/25.636 ms; edit 40.125/64.336 ms, 23 retained history states and 33,271,744 estimated bytes below the 32 MiB bound. The actual window frame total was 493.975/936.208 ms and draw time 10.033/49.417 ms. These high frame delays are recorded as a performance concern; concurrent host/R8 work and software GPU prevent a hardware conclusion. They are not converted into a passing speed claim. A separate physical Samsung tablet measurement is in progress.

Raw measurement and source/artifact closure: `.pcbcreator-recovery/combined-400-qualification/native-performance-api36.json`, `native-performance-proof.json`, `native-debug-proof.json`. Physical hardware, minified performance, startup, peak heap and idle/active energy still require separate evidence.

## Physical Samsung SM-T720, API 30, combined 400

The same exact debug APK was installed for the first time on the physical tablet. One native ART/frame test passed in 10.782 s and its installed app/test APK bytes matched before and after. For 1,000 components/10,000 track points, no-op median/p95 was 67.590/74.164 ms and edit 75.038/85.573 ms, with the same bounded 23-state/33,271,744-byte estimate. The first frame observation included setup and asynchronous work: total 30.197/223.706 ms; draw 4.229/9.687 ms. It is preserved without discarding slow frames.

A separate instrumented frame profile passed in 7.136 s on unchanged production. It records every startup, warmup and settled frame; settlement requires the actual local-save marker, completed save/fill/analysis futures, clean session and window focus. After warmup, 61 frames had total median/p95 28.029/47.087 ms, draw 3.835/7.995 ms, command issue 20.226/32.812 ms, UI-thread delay 0.597/0.941 ms and layout 0.267/0.447 ms. This observation points to rendering command issue as the largest measured stage in this fixture. It does not certify 60 fps, startup time, energy, minified performance or all mixed-board scenarios. The fixture has 1,000 top-side unrotated resistor footprints; broader fixtures remain necessary before generalizing an optimization. Phase labels use callback delivery time, and all raw records, first-draw flags and callback drop counts remain available.

The platform [FrameMetrics reference](https://developer.android.com/reference/android/view/FrameMetrics?authuser=01) defines these separate timing stages; total duration can include concurrent stages and is not assumed to equal their sum. Raw/proof artifacts: `.pcbcreator-recovery/combined-400-qualification/physical-tablet/` and `physical-frame-profile/`.
