# Document durability fix: root 400 isolated handoff

This is the complete isolated implementation for confirmed BUG-1/2/3. It has **428 passing JVM/core tests (400 existing + 28 coordinator regressions), Java 11 app/native-test compilation and lintDebug PASS**. All **nine native workflows passed on genuine API 36 emulator-5560 in 23.612s on the first run**, against frozen debug APK 3925e56a… and test APK 5fd782be… with installed bytes matched before and after. Root integration/release and API24 binary qualification remain later phases.

## Integration scope

The exact paths, base hashes, patched hashes and patch hashes are in `handoff-manifest.json`. Root400 Main remains `c5e879df5f50bf5559b360a3478ef9aa28f54108604caebe8a0c32b9f7d8c532`. Apply only the three narrow patches for MainActivity, ProjectRepository and EditorSession, plus owned new DocumentPersistence, ProjectStore and the two test files. Do not replace Main wholesale. The Main patch changes fields/imports, retained workspace state, startup, Save copy, switch/openLocal/project actions, edit/history gates, refresh/save/completion, KiCad PCB activation and onRetain. Pair UI fields/menu additions are independent but require context reconciliation. No controller/Host/routing/policy API changes occur. `saveTask` is removed; performance fixtures should await `ProjectStore.retainedRequests()==0`, a clean current session and the positive marker, rather than reflect the removed Future.

## Persistence and navigation invariants

One process ProjectStore owns a separate private repository worker. The existing Activity `io` lane now contains only provider import/export work. Rotation shuts down that provider executor as before; the private process worker survives and drains ordered repository operations. All direct ProjectRepository instances share one process lock around load/save/list/summary/delete, including the complete AtomicFile transaction. Static provider stream reading remains independent.

SavePoint retains a private authoritative immutable project and exact editor token, with only a weak editor reference. Its public `project()` always returns a detached copy. It does not retain the State, undo title, editor history or Activity. A successful writer marks the captured token through its editor identity, never through an old Activity revision. A later edit remains dirty; undo to the saved token becomes clean. Existing `EditorSession.markSaved()` and all public controller APIs remain available.

Only pending checkpoints of the same editor identity may coalesce, and only within the suffix after the last semantic fence. Repository metadata mutation, delete, target read and navigation barriers cannot be crossed or replaced. Running writes are never canceled. A failed operation completes exceptionally, releases capacity and allows later operations to continue. Deleted live editor identities cannot recreate the file through later stale saves; explicit new editor identities remain independent.

Navigation reserves source and target snapshots, keeps the source editor/history active, and freezes mutation/undo/redo while source commit and target preparation run in the same ordered request. The destination preferences/session change only after success. A source write failure or target read failure leaves the source editor/history active and exposes a native error. Current-ID local picker selection keeps the current editor and never reloads stale disk state. Save copy follows the same barrier. PCB import switches mode after actual destination activation.

Pending navigation and revision are retained through configuration change. A new Activity observes the same data-only navigation future independently of bootstrap admission, so a busy bootstrap cannot strand the retained navigation. Source state is retained by the live/retained workspace, not by the storage worker or completion observer.

## Callback ownership audit

| Storage work or observer | Retained inputs | Activity/history ownership |
| --- | --- | --- |
| Startup operation | last-ID string and restoring boolean | no Activity |
| Startup completion | primitive restoring flag | weak Main owner; current Activity parameter |
| Ordinary save writer | SavePoint + process ProjectStore | private project/token; weak editor; no history |
| Ordinary save completion | SavePoint for identity test | weak Main owner; no strong EditorSession |
| Navigation work | target SavePoint + source point + ID/delete strings + process store | no NavigationRequest, Activity or history |
| Navigation completion | weak NavigationRequest | weak Main; live retained workspace owns the request/history |
| List/rename/delete operations | method reference or metadata/name/ID | no Main bound method reference in the worker |
| UI delivery | Handler plus value/failure and consumers | weak Main checked at execution, also rejects destroyed owner |

No new persistence worker uses `this::error`, `MainActivity.this`, the old `post` wrapper or a bound load method. Existing provider/calculation callbacks are unchanged by this cluster. Future results and the live workspace are caller-owned; queue accounting ends when a job finishes. Main permits one pending navigation per workspace, and UI delivery releases stale owner results. This accounting is not a claim that arbitrary external callers can retain unlimited completed futures without memory cost.

## Bounded retention and memory implications

Normal admission caps **32 requests and 64 MiB of conservative queued + active captured project estimates**. Above that estimate, only one exclusive request may occupy an otherwise empty lane: up to 512 MiB for one supported document, or 1024 MiB for the source + target pair. Busy admission rejects visibly and keeps the source; after drain, a supported single document/pair has a viable retry path. The enlarged values are admission estimates, not allocations, measured ART heap use or safe device heap ceilings.

The coarse exclusive ceiling uses 64 times the 8 MiB codec limit for one project. ProjectContent deliberately overcounts object headers, list capacities and repeated immutable strings. Empty-list overhead has the largest obvious model/JSON ratio (80 estimated bytes versus two serialized delimiters); maps/strings/points/object fields leave margin under 64. SavePoint excludes unserialized undo titles. The pair ceiling is twice the single-project allowance; independently supported source/target estimates are not rejected permanently by the ordinary 64 MiB aggregate. Fixtures verify the single/pair exclusive path using small deterministic budgets instead of allocating hundreds of MiB.

Actual peak working memory includes more than captured project estimates: the live current/history (existing 32 MiB history policy), a writer's detached Project copy, ProjectCodec's maps/lists/boxed scalars, JSON builder/String, and UTF-8 bytes (at most 8 MiB for accepted serialized output). Target loading also needs its input String, parsed codec structures, decoded project and editor detachment. A completed result or pending UI delivery temporarily retains its value. Read-only summaries decode one project at a time. These transient allocations and ordinary app UI caches are not counted as queued snapshots. The single worker bounds simultaneous private storage computations; it does not make very large boards safe on every low-RAM device. No low-RAM native peak-memory measurement or power-loss/process-death guarantee is claimed by this handoff.

The real near-limit geometry fixture serialized **8,381,390 bytes**, with detached model estimate **22,511,480 bytes** after excluding history title. It contains 200,000 polyline points plus near-limit label content. Its existing EditorSession history policy evicts large prior states before save; the coordinator does not clear the current document. Another near-limit fixture creates a large state after a small state, saves it while preserving the existing undo entry, then proves undo is dirty and redo to the committed large state is clean. Successful writes use the real ProjectCodec in JVM fixtures.

## Verification and preserved failures

`final-verification.log` records :core:test, :app:compileDebugAndroidTestJavaWithJavac and :app:lintDebug success. `verification.json` records 428/428 core, 28 own regressions, nine native source methods and 9/9 native executions. Java source/target remains 11. Android CompletableFuture methods used here are available at API 24 ([official reference](https://developer.android.com/reference/java/util/concurrent/CompletableFuture)); AtomicFile requires caller locking ([official reference](https://developer.android.com/reference/android/util/AtomicFile)).

The original eight pre-fix controlled scenarios and their losses remain untouched in the audit directory. Initial isolated test failures are also preserved: four Java 23 `join()` fixture assertions (Java 23 wraps CancellationException; whenComplete exposes the actual Superseded), the first near-limit size fixture, and a fixture that incorrectly expected a second large snapshot to survive the existing 32 MiB history eviction. The corrected tests preserve all production invariants; those corrections did not weaken loss assertions. The cancellation probe and logs remain under this directory.

The 28 core regressions cover source barrier survival, owner-specific coalescing, barriers/fences, running/queued old writes, source/target/write/delete failures, exact save tokens, detached copies, history-title retention, bounded request/snapshot admission/retry, source+target exclusive admission, near 8 MiB serialization/history preservation and executor failure recovery.

## Native qualification and subsequent integration run order

1. Integrate narrow production patches into the chosen frozen source, adapt test fixtures that assume synchronous navigation or reflect saveTask, and build debug + androidTest APKs.
2. Obtain the exclusive isolated emulator lease; install matching APKs and record file hashes/installed byte matches.
3. **Completed:** `com.ccs.pcbcreator.DocumentDurabilityWorkflowTest` through AndroidJUnitRunner: 9/9 PASS, 23.612s, first run. Full log/logcat/footer and artifact proof are under `native-proof/`. The nine methods cover provider-lane stall, navigation barrier + rotation, queued and running old saves + rotation, current-ID selection through the real local picker, actual filesystem write failure/recovery, missing target failure, finish/relaunch ordering, and cross-instance AtomicFile read exclusion.
4. Run relevant existing Main workflows with positive bounded readiness after asynchronous navigation. Re-run pending-export/minified black-box flows after release rebuild; existing provider lifecycle source is unchanged, but an older AAB proof does not qualify this modified binary.
5. Run genuine API 24 source/target/recreation smoke when that lease is available. API 24 support is static/compile checked here, not runtime checked for this durability change.

Native fixtures control real production executors and use ActivityScenario lifecycle, actual ProjectRepository/AtomicFile files and native picker/error dialogs. They add no production QA hooks. A provider stall is simulated work on its executor, not a successful external SAF provider write. The filesystem failure temporarily renames the emulator app's projects directory, restores it in a finally block, then verifies retry. Fixtures delete only their generated project IDs and restore last-project preference; never run them on a user's normal device.

The API36 native run completed without failed cases or fixture repairs. Before APKs exactly matched root minified 949c7ddde2295db2b6a3ec99a7c5f2882c913fee253dfe520cc249eb645d3e6b and test 895c74365bf91f399bfd062e884824920bd9af37bd00d36a4118a78dd4f27f97. Final normal footer shows both SCH status and Base assembly; screenshots before/after are retained. No 5556 commands, guest settings changes, emulator restart or production-root edits occurred; emulator 5560 remains running.

## Root integration checkpoint

The three narrow production patches and owned coordinator files were integrated with the qualified pair/length native controller. Root replay passed all 428 core tests; the combined Java11 debug APK, instrumentation APK and lintDebug build passed. Two existing Main fixtures now wait for the actual target name and completed navigation before asserting their unchanged workflows. The frame-profile fixture now waits for an empty process storage lane, clean current session and the positive saved marker. Root combined159 native, rebuilt R8 release, API24 and process-death qualification remain pending at this source checkpoint. Original isolated and historical400 proofs are unchanged.

## Source-bound428 checkpoint evidence

The unchanged134 production/build inputs passed428 core tests and the complete159 Android scenarios on private API36 emulator5560 (796.946s). Original full159 ran157 pass/2 failures because the pair fixture wrote pre-API33 language preferences; the test-only repair selects actual LocaleManager locales on33+, preserves both Ukrainian assertions and restores the prior locale. The repaired full159 passed against debug3fbf50be… and instrumentation7a5ceb5b…, exact installed APK bytes checked before/after. The same production source produced unsignedAAB639aa5c6… / debug-key QA APKd225e4d1…; five advanced public flows passed151.522s and four historical flows76.998s, with independent actual saved ZIP semantic comparison. The one debug fixture seed is separate.

Actual process death remains unqualified: the first staged probe stopped before READY because its exact canvas description omitted the tool/gesture suffix; its failed logs/bytes are retained. A test-only selector repair has compiled, with source ownership and production inputs unchanged. Two separately reproduced provider-preparation lifecycle defects affect prepared-export reachability and filename/MIME/content binding; no project-save loss is demonstrated for those findings. The process export repair is isolated pending integration/runtime verification. Native artwork sources and authoritative multi-unit core are separate pending tranches. Full release qualification remains incomplete.
