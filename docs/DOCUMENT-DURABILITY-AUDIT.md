# Document durability: confirmed release blockers

The 400-test checkpoint is a verified development baseline, not a release-qualified build. A separate focused sequential Recon/Hunter/Skeptic/Referee review confirmed three persistence defects below. Controlled Java 11 scenarios use exact extracted production methods and real core snapshots; native fix qualification remains pending. No production patch was applied during the audit.

# Bug Hunter Report

- Findings reviewed: 3
- Confirmed: 3
- Dismissed: 0
- Manual review: 0

## Confirmed Bugs
- BUG-1 | Critical | app/src/main/java/com/ccs/pcbcreator/MainActivity.java | Switching projects discards the source editor before its save finishes; a later global save cancels its queued write, or a write failure leaves no source session to recover.
  Confidence: 99 (high) | INDEPENDENTLY_VERIFIED
  Analysis: Independent third source read confirms UI switch is unconditional before save result. Provider/output or generation can occupy the singleIO lane while new/open buttons remain usable. Exact extracted methods on actual ThreadPoolExecutor reproduce queued A canceled by B checkpoint and by B onPause, with A repository body never called; neither AtomicFile nor revision callbacks can recover it. An injected source-write failure also leaves only replacementB/empty undo after visible error. Severity elevated for unrecoverable document edits lost by ordinary allowed operations.
- BUG-2 | Critical | app/src/main/java/com/ccs/pcbcreator/MainActivity.java | A rotated Activity drains its old IO queue while the replacement owns a new queue; an old source snapshot can overwrite newer saved retained-session edits.
  Confidence: 99 (high) | INDEPENDENTLY_VERIFIED
  Analysis: Independent third source read confirms old/new Activity have separate IO executors and retention shares only editor/navigation. Old shutdown drains queued saves; replacement can save new retained-session edits before old blocked provider releases. Proof intentionally completes new disk write first then old one, demonstrating valid older JSON overwriting newer JSON while current memory is newer and marked clean. Existing destroyed callback guard correctly prevents old markSaved callbacks; it does not stop stale disk writes. No AndroidAtomicFile race assumption is needed.
- BUG-3 | High | app/src/main/java/com/ccs/pcbcreator/MainActivity.java | Opening the currently edited local project reads a stale disk snapshot before saving current changes, then loads and autosaves that stale snapshot over those changes.
  Confidence: 98 (high) | INDEPENDENTLY_VERIFIED
  Analysis: Independent third source read confirms current project appears in summaries and click reads target before source-save callback. When currentID is not yet persisted, even a successfully completed departure save cannot change the already-read older target. Replacing editor and running its normal checkpoint overwrites saved latest data with older content, with no undo recovery. Proof does not depend on cancellation/provider delay and distinguishes it from BUG-1. Timing/previous-save-failure precondition bounds severity.

## Manual Review
- None

## Dismissed Findings
- None

# Bounded document persistence proposal

This is a read-only design handoff for the three confirmed durability defects. No implementation or migration was applied. Findings refer to the frozen MainActivity SHA256 `c5e879df5f50bf5559b360a3478ef9aa28f54108604caebe8a0c32b9f7d8c532`, repository SHA256 `62abd0d0841745b276d83bf77cc438a658e752ad5bbafe1e3b8926fef636401c`, and EditorSession SHA256 `92b4f676f0a1036f56ff65724a8a0ba974f4a09e95c8836f576dc94cd0458815`.

## Required invariants

- A document's pending save cannot be cancelled because another document becomes active.
- A complete older snapshot cannot be written after a newer accepted snapshot for the same editor generation, including after rotation.
- Repository reads, writes, listing, rename, and delete share one process ordering and file ownership. AtomicFile handles interrupted writes; it does not provide that ordering.
- A failed departing save leaves the source editor, undo history, selection, and last-project preference available for recovery.
- A saved marker refers to the exact captured document/session state. An edit or undo made after capture stays dirty until its own state is saved.
- External provider work cannot occupy the private repository save lane.
- Queue and detached snapshot retention have explicit bounds; overload never silently drops a departing document.

## Small implementation boundary

Introduce one process-owned persistence coordinator backed by the application context. It owns the private ProjectRepository and a serial storage lane; every private repository operation enters that lane. The Activity's provider streams and export preparation use a separate lane. The coordinator retains no Activity or View references.

Give each live editor generation a stable owner identity that survives configuration recreation. Capture a detached snapshot together with its owner identity, current state token, and a monotonic submission sequence. Do not use Activity.revision as a process ordering key: it resets on recreation. Do not compare Project.modified to reject older saves: a legitimate undo restores an older document timestamp while representing a newer user operation.

Allow same-owner saves to replace only the owner's not-started ordinary checkpoint snapshot. Keep at most one active write and one pending latest snapshot per live editor owner; enforce a global retained-byte limit before accepting additional detached snapshots. A document switch must be a persistence barrier, so it cannot accumulate arbitrary dirty departed editors. If the budget cannot accept the barrier, keep the source editor and report a retryable busy state; never cancel a different owner's write to make room. Snapshot accounting should use existing estimated heap/serialized bounds plus request overhead, with a documented maximum compatible with the 8 MiB document limit and 32 MiB editor history budget.

A barrier is not a replaceable checkpoint. It waits until the exact source state required for switching has successfully committed. If edits remain permitted during that wait, compare the source owner/state token before activation and request the newly current state; otherwise expose a short transition state while preserving the editor. Do not block the UI thread while waiting.

Opening the active ID keeps the current editor and history. For a different ID, save the source first, read the target through the same coordinator, validate it, then activate it and update lastProject. If target load fails, leave the source open. Save copy should explicitly preserve the original editor's pending save, write the copy, and activate it only according to the product's intended copy behavior. Current-project delete and background rename must use the same ordering, with delete preventing a queued stale save from recreating the intentionally deleted file.

On configuration recreation, retain owner/session state and reattach the current Activity to the coordinator's completion state. Destroying the old Activity unsubscribes its UI listener; it does not create a second independent private writer. On an ordinary finish, request a final checkpoint through the same coordinator without clearing an unsaved failure state. Process death cannot preserve in-memory queues: a durable recovery checkpoint or journal must be separately designed and qualified if the app promises recovery before successful atomic save.

On failure, keep dirty state and offer Retry or Save copy/export of the same detached/current source document. Keep the failed request bounded, replacing it only with a newer state of the same owner. Do not signal successful switching or a clean saved marker until the relevant atomic commit has completed. When a result reaches an attached Activity, compare owner identity and the captured state token before marking saved; stale results can update coordinator durability metadata without marking a newer UI state clean.

## Insufficient fixes

- Removing cancel(false) preserves queued departed snapshots but leaves unbounded detached copies and multiple Activity writers after rotation.
- A per-project Future map does not serialize repository access across Activity instances or preserve failed source sessions.
- A static repository lock can prevent overlapping AtomicFile writes but still allows a late older snapshot to overwrite a newer one.
- Moving saves to another Activity-owned executor fixes provider starvation but retains the rotation overwrite.
- shutdownNow() on the old Activity discards its pending source saves; it cannot replace a persistence protocol.

## Required regression proof for an implementation

Keep the eight controlled cases in `reproduction/run.log` as the pre-fix baseline. After implementation, assert source preservation instead of the five demonstrated loss outcomes. Retain the three protection controls. Add coordinator tests for reads behind writes, pending delete/rename ordering, same-ID opening, queue byte limits and overload, repeated edits while a transition is pending, failure followed by retry/save copy, undo/redo saved tokens, and reattachment with no stale Activity callback.

Native qualification should use an isolated test DocumentsProvider that can deterministically hold open/read/write/flush/close, then verify actual JSON reopening after project switches and rotation. Test framework timing and provider failure must be controlled by events rather than sleeps. The current proof is Java headless source-flow verification; it does not claim a successful provider write, actual Android AtomicFile concurrency testing, or process-death recovery qualification.


Canonical evidence is retained in `.pcbcreator-recovery/document-durability-audit/.bug-hunter/`; schema-valid JSON and source/proof hashes are listed in `handoff-manifest.json`. Existing rotation callbacks correctly reject destroyed owners; the confirmed stale disk-write race is a separate failure.
