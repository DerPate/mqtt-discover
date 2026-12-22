# JSON Folding Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Fold objects and arrays in the Formatted payload view.

**Architecture:** `JsonStreamFormatter` feeds each token to an optional `JsonBlocks.Recorder`. `JsonFolds` holds the user's rules by block id (a 64-bit hash of the block's path), and `FoldedRows` maps visible rows to rows of the unchanged `RowIndex`. The viewer draws through that mapping.

**Tech Stack:** Kotlin, Compose Desktop, Jackson streaming

**Spec:** `docs/superpowers/specs/2026-12-22-json-folding-design.md` (D49)

## Global Constraints

- Formatted view only; compare and export pass no recorder.
- At most 500,000 blocks; blocks count toward the storage budget with the formatted copy; otherwise text without folding.
- Rows stay in `PaintedRowText`; the list stays virtualized.
- `./gradlew check` passes before each commit; no new detekt findings.

## Review Focus

- Brackets and escaped quotes inside strings don't open blocks (Task 1).
- A key longer than the wrap width: the block folds as a whole (Task 1).
- An array that grew since the last message: new items follow Collapse all (Task 1).
- Folding again after Find opened a block: the next live message must not reopen it (Task 2).
- No storage for the blocks: the formatted text still shows (Task 1).

### Task 1: Blocks, folds and visible rows

**Files:** Create `payload/JsonBlocks.kt`, `payload/JsonFolds.kt`, `JsonBlocksTest.kt`, `JsonFoldsTest.kt`. Modify `payload/JsonStreamFormatter.kt`, `payload/PayloadJobs.kt`, `payload/PayloadView.kt`, `PayloadJobsTest.kt`.

**Interfaces — produces:** `JsonStreamFormatter.format(src, budgetBytes, isActive, blocks: JsonBlocks.Recorder? = null)`; `JsonBlocks` (`count`, `firstLine/lastLine/size/id/isArray(block)`, `blockAtLine(line)`, `enclosing(line)`, `bytes`); `JsonFolds.set(blocks, block, folded, inside)`, `JsonFolds.COLLAPSED`; `FoldedRows.of(blocks, index, folds)` (`rowCount`, `rowAt(visible)`, `visibleOf(row)`, `foldAt(row)`); `PayloadView.Ready.blocks: JsonBlocks?`.

- [x] Tests, fail, implement, pass, commit.

### Task 2: Viewer

**Files:** Create `ui/inspect/JsonFoldState.kt`, `ui/Triangle.kt` (moved from `TreeRow.kt`), `JsonFoldingUiTest.kt`. Modify `ui/inspect/{PayloadViewer,InspectPane}.kt`, `workspace/WorkspaceUiState.kt`, `ui/App.kt`.

- [x] UI tests for every goal of the design, fail, implement, pass, commit.

### Task 3: Measure and verify

- [x] `viewerProbe` variant `folding`: about 16 MB formatted, scrolled open and while folding; numbers in `docs/evidence/memory.md`.
- [x] Render against the mockup; `./gradlew check`.
