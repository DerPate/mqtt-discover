# Folding JSON in the payload viewer — design

Status: Decided 2026-12-22 (D49); the user approved this design and the mockup. The user asked for collapsible JSON, agreed to the behavior below, and asked to follow other editors and to use the block positions known while the JSON is rendered. Mockup: `mockup/layout-mockup.html`, Inspect → Formatted.

## Intent

Formatted JSON can't be collapsed, so in a nested payload the interesting part is lost between long arrays and objects.

## Goals

- In **Formatted**, every non-empty object and array has a ▼/▶ triangle in its own column between line number and text. Folded, the block is one line with its size: `"axes": [ … 2 items ],` or `{ … 3 keys }`. Clicking the size opens it too. Line numbers don't change.
- Shift+click folds or opens the block with everything inside it.
- One button next to Copy all: **Collapse all** keeps the top level visible; **Expand all** appears as soon as anything is folded.
- Folds stay when the next message arrives on the topic, known by their place in the JSON (`axes[0]`). They are forgotten when another topic is selected.
- Find counts matches inside folded blocks. Its first match is opened and scrolled to; other folds stay.
- Copy all copies the whole payload.

## Non-goals

- Folding in Raw, Hex, Base64, Changes and the publisher.
- Folding above the 16 MB formatting budget, where there is no Formatted view.
- Fold levels and keyboard shortcuts: the viewer has no text cursor they could refer to.

## What other editors do

- VS Code: fold icons in the gutter between line numbers and line start; Shift+click folds the region and all regions inside; Fold All and Unfold All ([docs](https://code.visualstudio.com/docs/editing/codebasics#_folding)). Taken over.
- CodeMirror's JSON demo: the folded block shows its number of keys ([demo](https://codemirror.net/5/demo/folding.html)). Taken over.
- Firefox's JSON viewer starts collapsed ([docs](https://firefox-source-docs.mozilla.org/devtools-user/json_viewer/index.html)). Not taken over: MQTT payloads are mostly small, and today's view shows everything.

## Approaches considered

1. **The formatter records the blocks while it writes (chosen, the user's idea).** It sees every bracket in order and starts every line itself, so first line, last line, size and parent of each block need no second pass, and brackets inside strings can't confuse it.
2. A separate scan of the formatted text. Same result, one more pass over up to 16 MB, and string handling again.
3. A JSON tree view with one object per value. Too heavy at this size, and the text view with its line numbers would be lost.

## Constraints

- Blocks are kept in primitive arrays, not objects, and counted in the storage budget together with the formatted copy (D34). If they don't fit, the text is shown without folding.
- The viewer stays virtualized, and rows stay painted by `PaintedRowText`. Folding maps visible rows to text rows; nothing is formatted again. A long line wrapped into several rows folds as one.
- Compare and Markdown export use the same formatter and must not pay for the blocks.
- Memory and scrolling are measured with a formatted payload near 16 MB before and after, recorded in `docs/evidence/memory.md`.

## Left to the builder

- The shape of the block arrays and of the visible-row mapping, with unit tests: empty containers, nested arrays, brackets in strings, wrapped lines, duplicate keys.
- UI tests: triangle, size label, Shift+click, both states of the button, folds kept across messages and dropped on another topic, find inside a fold, copy.
