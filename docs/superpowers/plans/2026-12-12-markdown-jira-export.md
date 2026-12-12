# Readable (Markdown) Jira Export Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The "For sharing (Jira)" export can write a readable Markdown file as well as JSON Lines.

**Architecture:** `ExportMode` gains `SHARING_MARKDOWN`, carrying `sharing` and the file extension. A new pure
`ExportMarkdown` object writes the summary and the message sections to an `Appendable`. `JsonLinesExporter` keeps its
snapshot, `.part` file, progress and cancel pipeline and only picks the writer by mode. The sharing card in the dialog
gets a two-option format choice.

**Tech Stack:** Kotlin, Compose Desktop, Jackson streaming (`JsonStreamFormatter` for pretty-printing), JUnit 5,
Compose UI tests.

**Spec:** `docs/superpowers/specs/2026-12-12-markdown-jira-export-design.md` (builds on
`docs/superpowers/specs/2026-11-28-slice-5-diff-export-design.md` §6)

## Global Constraints

- Never write the client ID, the username, passwords or certificate/key paths. `ExportSource` has no such fields; keep
  it that way.
- Never log payloads or property values; the existing `log.infof("Export of %s: %s", …)` line stays as it is.
- Times in UTC ISO-8601 (`Instant.toString()`), as in JSON Lines.
- Shorten payloads over **10 KB = 10_240 UTF-8 bytes** (after formatting) at a line boundary.
- File extensions: `.md` for Markdown, `.jsonl` otherwise.
- UI copy comes from the mockup the user approves in Task 1. Don't change dialog code before that.
- `./gradlew check` passes before every commit. One commit per task, with conventional prefixes.

## Review Focus

- A payload containing ```` ``` ```` (or longer backtick runs) must not end the code block early → the fence is one
  backtick longer than the longest run (Task 2 test).
- A topic or user property containing `|`, `*`, `_`, `#`, `<` or `[` must not break tables or headings → escaped
  (Task 2 test).
- A 25 MB JSON payload must not be fully pretty-printed in memory → format only payloads ≤ 1 MiB (the D4 view-only
  limit); larger ones are cut raw (Task 2 test).
- Cutting inside a multi-byte UTF-8 sequence → cut at the last `\n` before the limit, or at a code-point boundary when
  there is no newline (Task 2 test).
- Cancelling a Markdown export leaves no `.md` or `.md.part` file (Task 3 test).

---

### Task 1: Mockup, spec text and decision D41 (docs, needs the user's agreement)

**Files:**
- Modify: `mockup/layout-mockup.html` (`exportName`, `renderExportDialog`, around lines 870–900)
- Modify: `mqtt-discover-design-spec.md` (the Export bullet in §14, line ~365)
- Modify: `docs/superpowers/plans/2026-11-03-mqtt-discover-master.md` (decision log: add D41)

- [ ] **Step 1:** In the mockup, add a format choice under the sharing card's text: two small radio options
  **Readable (Markdown)** (default) · **Technical (JSON Lines)**, enabled only while the sharing card is selected.
  `exp.mode` takes `scripts | sharing-md | sharing-jsonl`, and `exportName` ends in `.md` for `sharing-md`. The
  sharing card text depends on the format:
  - Markdown: "A summary of the app version, the environment {profile} ({host}), the subscriptions, the time range
    and any missing messages, then each message with its payload. It never includes the client ID, the username,
    passwords or key files."
  - JSON Lines: today's text.
  - The note under the file name for Markdown: "Binary payloads are not shown, and payloads over 10 KB are shortened.
    History is session-only: export what you need before you close the app."
- [ ] **Step 2:** Open the mockup in a browser and check that switching cards and formats updates the text and the
  file name.
- [ ] **Step 3:** Show the user the mockup and get agreement on the copy. **Stop here until they agree.** Apply
  their changes to the copy above and use the final copy in Steps 4 and 5 and in Task 4.
- [ ] **Step 4:** Spec §14 Export bullet: add the format choice and the Markdown summary in one sentence, in the
  bullet's style.
- [ ] **Step 5:** Master plan: add the row
  `| D41 | Readable Jira export: "For sharing (Jira)" offers Readable (Markdown, default) · Technical (JSON Lines). Markdown: summary table, one section per message oldest first, JSON pretty-printed, binary not shown, payloads over 10 KB shortened, same privacy rules as D33. Design: docs/superpowers/specs/2026-12-12-markdown-jira-export-design.md | Decided 2026-12-12 (user; mockup approved <date>) | ExportMarkdownTest, JsonLinesExporterTest, ExportDialogUiTest |`
- [ ] **Step 6:** Commit: `docs: mockup, spec and D41 for the Markdown Jira export`

### Task 2: `ExportMode` and `ExportMarkdown` writer

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/export/ExportModel.kt`, `ExportNames.kt`
- Modify: `src/main/kotlin/app/mqttdiscover/ui/export/ExportController.kt` (`mode == ExportMode.SHARING` → `mode.sharing`)
- Create: `src/main/kotlin/app/mqttdiscover/export/ExportMarkdown.kt`
- Test: `src/test/kotlin/app/mqttdiscover/export/ExportNamesTest.kt`, create `ExportMarkdownTest.kt`

**Interfaces:**
- Produces:
  - `enum class ExportMode(val sharing: Boolean, val extension: String) { SCRIPTS(false, "jsonl"), SHARING(true, "jsonl"), SHARING_MARKDOWN(true, "md") }`
  - `internal object ExportMarkdown { fun header(out: Appendable, request: ExportRequest, records: List<MessageRecord>, exportedAt: Instant); fun message(out: Appendable, r: MessageRecord): Boolean }`.
    `message` returns false when the payload was no longer held, like `ExportLines.message`.
  - `const val SHORTEN_BYTES = 10_240`, `const val FORMAT_LIMIT_BYTES = 1_048_576` in `ExportMarkdown`.

- [ ] **Step 1: Failing tests.** `ExportNamesTest`: `SHARING_MARKDOWN` with profile "staging" and Subtree
  "plant/line-2/press" gives `staging-plant_line-2_press-<stamp>.md`. Existing cases stay as they are.
  `ExportMarkdownTest` (build records with `rec(...)` from `runtime/Records.kt`, render into a `StringBuilder`):
  - `header names source, scope, counts, time range and gaps`: starts with `# Export: plant/a`. Contains rows
    `| Environment | staging |`, `| Broker | mqtt.staging.internal:8883 |`, `| Transport | TCP, mTLS |`,
    `| MQTT version | 5 |`, `| Subscriptions | plant/# |` (escaped: `plant/\#`), `| Messages | 2 |`, the time range
    `<oldest> → <newest>`, and `| Missing messages | 5 evicted from history, 2 dropped before processing, 1 payload rejected (counted since session start or last clear) |`.
    With all-zero gaps it reads `none`.
  - `header never contains client ID or username`: the output contains neither "secret-client-42" nor "user-7".
  - `JSON payload is pretty-printed in a json fence`: payload `{"a":1}` gives `"```json\n{\n  \"a\": 1\n}\n```"`.
  - `text payload is in a plain fence`; `binary payload is not shown`: bytes `0xff 0xfe` give
    `Binary payload, 2 bytes, not shown.` and no fence; `missing payload`: `payload = null` gives
    `Payload no longer in history.` and `message` returns false.
  - `fence is longer than any backtick run in the payload`: payload ``a ```` b`` gives a fence of 5 backticks.
  - `long payload is shortened at a line boundary`: 2_000 lines of `"line-NNNN\n"` (20_000 bytes). The block holds
    whole lines only, ≤ 10_240 bytes, followed by
    `… shortened: <shown> of 20,000 bytes shown. The JSON Lines export has the full payload.`
  - `shortening without newlines keeps whole code points`: 6_000 × `"é"`. The shown text decodes with strict UTF-8.
  - `payload over 1 MiB is not formatted`: a 1.2 MB JSON array is shortened raw (no `\n  ` indentation in the block).
  - `topic and properties are escaped`: topic `a|b*c` appears as `a\|b\*c` in the heading. A user property
    `k|1 = v_2` appears as the row `| k\|1 | v\_2 |`.
  - `MQTT 5 properties`: content type, payload format, expiry and response topic as `- Content type: …` list lines;
    correlation data as `- Correlation data: 4 bytes`; `propertiesDropped = true` gives
    `MQTT 5 properties were not retained because of the memory limit.`
  - `message heading`: `## 2026-11-28T10:44:00Z · plant/a`, then `QoS 1 · retained · 7 bytes` (`not retained` when
    false).
- [ ] **Step 2:** Run `./gradlew test --tests "*ExportMarkdownTest" --tests "*ExportNamesTest"`. Expect compile
  failure or FAIL on the missing `SHARING_MARKDOWN` / `ExportMarkdown`.
- [ ] **Step 3:** Implement. `ExportNames` uses `mode.sharing` and `mode.extension`. `ExportMarkdown` decides UTF-8
  with `ExportLines.isUtf8`. Pretty-print via `JsonStreamFormatter.format(ByteArraySource(bytes), FORMAT_LIMIT_BYTES * 2) { true }`
  only when `bytes.size ≤ FORMAT_LIMIT_BYTES`. Use the `Formatted` output, otherwise the raw text in a plain fence.
  The `json` tag appears only when formatting succeeded. Escape `\ | * _ ` [ ] < > #` in table cells and headings.
  Section layout follows the design doc, with a blank line between blocks.
- [ ] **Step 4:** Run the same tests, then expect PASS. Run `./gradlew check`.
- [ ] **Step 5:** Commit: `feat(export): Markdown writer for the sharing export`

### Task 3: Exporter writes Markdown for `SHARING_MARKDOWN`

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/export/JsonLinesExporter.kt` (`write`)
- Test: `src/test/kotlin/app/mqttdiscover/export/JsonLinesExporterTest.kt`

**Interfaces:** Consumes `ExportMarkdown.header/message` and `ExportMode.sharing` from Task 2.

- [ ] **Step 1: Failing tests.** In `request(...)`, pass the source when `mode.sharing`. Add:
  - `markdown sharing export writes summary then messages oldest first`: receive `plant/a` "1" and "2", export with
    `SHARING_MARKDOWN` to `out.md`. `Done.records == 2`. The text starts with `# Export: plant/a`, and the section for
    "1" comes before the one for "2". It contains neither "secret-client-42" nor "user-7".
  - `markdown export counts unavailable payloads`: a record with `payload = null` gives `payloadsUnavailable == 1`.
  - `cancelled markdown export leaves no file`: copy the existing cancel test with mode `SHARING_MARKDOWN`, then check
    that neither `out.md` nor `out.md.part` exists.
- [ ] **Step 2:** Run `./gradlew test --tests "*JsonLinesExporterTest"`. Expect the new tests to FAIL (the output is
  JSON).
- [ ] **Step 3:** In `write`, when the mode is `SHARING_MARKDOWN`, wrap the buffered stream in
  `OutputStreamWriter(out, UTF_8)`. Call `ExportMarkdown.header` once, then `ExportMarkdown.message` per record, with
  the same `ensureActive`, progress and unavailable counting as the JSON loop. Otherwise keep the current JSON branch.
  The JSON header check stays `request.mode == ExportMode.SHARING`, because that header belongs only to JSON Lines.
- [ ] **Step 4:** Run `./gradlew test --tests "*JsonLinesExporterTest"`, then expect PASS. Run `./gradlew check`.
- [ ] **Step 5:** Commit: `feat(export): write Markdown sharing exports`

### Task 4: Format choice in the export dialog

**Files:**
- Modify: `src/main/kotlin/app/mqttdiscover/ui/export/ExportDialog.kt`
- Test: `src/test/kotlin/app/mqttdiscover/ui/export/ExportDialogUiTest.kt`

**Interfaces:** Consumes `ExportMode.SHARING_MARKDOWN`. `onSave(ExportMode)` and `fileName(ExportMode)` keep their
signatures.

- [ ] **Step 1: Failing test.** Extend `subtree dialog shows scope, modes and saves with the chosen mode`, using the
  copy approved in Task 1:
  - Clicking "For sharing (Jira)" shows "Readable (Markdown)" and "Technical (JSON Lines)". The file name is
    `staging-plant_line-2-2026-11-28T10-44Z.md`, and the Markdown card text and note are shown.
  - "Save to file…" calls `onSave(SHARING_MARKDOWN)`.
  - Clicking "Technical (JSON Lines)" shows the `.jsonl` name and today's sharing text. Saving calls
    `onSave(SHARING)`.
  - Add `format options are disabled while For scripts is selected`: `assertIsNotEnabled()` on both options.
- [ ] **Step 2:** Run `./gradlew test --tests "*ExportDialogUiTest"`. Expect FAIL (no such text).
- [ ] **Step 3:** Implement. The dialog holds `sharingFormat` state (default Markdown) beside the card choice. The
  effective mode is `SCRIPTS`, `SHARING_MARKDOWN` or `SHARING`. `ModeCard` takes an optional `content` slot for the
  two options: Material 3 `RadioButton` rows with the same colors as the cards, `Role.RadioButton`, and
  `enabled = sharing selected`. The card text and the note depend on the effective mode.
- [ ] **Step 4:** Run `./gradlew test --tests "*ExportDialogUiTest"`, then expect PASS.
- [ ] **Step 5:** Commit: `feat(ui): Markdown or JSON Lines choice for the Jira export`

### Task 5: Full verification

- [ ] **Step 1:** Run `./gradlew check` and `./gradlew test`. Count the results from `build/test-results/test/*.xml`
  and quote any failure in full. Rerun the `UiBridgeTest` timing test once if it alone fails.
- [ ] **Step 2:** Run `./gradlew integrationTest` (`WorkspaceIsolationIT` uses the exporter). It needs Docker. If
  Docker isn't available, say so.
- [ ] **Step 3:** Update the slice-5 status note in the master plan only if the user asks. Tell the user that the
  OpenWiki pages for export can be refreshed with the local OpenWiki tools, and that GUI checks on Linux/Windows are
  theirs.
