# Wrap Payload Rows at the Pane Width

**Goal:** Raw, Formatted and the publisher's read-only payload use the width of their pane (D50).

**Architecture:** The UI measures the pane in monospace characters and reports a `RowWrap`. `PayloadJobs` and `PublisherController` turn it into columns for the shown text and rebuild only the `RowIndex`, 150 ms after the last change. A search result carries the index it belongs to, so it is never applied to other rows. Rows wider than the pane are painted with a shared horizontal offset (`RowPan`).

**Spec:** `mqtt-discover-design-spec.md` §5 and §14 (D50)

## Review Focus

- The gutter's width depends on the wrap and the wrap on the gutter: the calculation must not alternate between two widths.
- A resize while a message is being formatted: the new view gets the new width.
- A search result for the old rows must not be used on the new ones.
- A match beyond the right edge is scrolled into view.
- A payload line that wraps differently keeps its place at the top.

## Tasks

- [x] Mockup, spec and decision log.
- [x] Core: `RowWrap`, `RowIndex.wrapColumns/widestRow/rowOf`, rewrapping in `PayloadJobs` and `PublisherController`.
- [x] UI: measuring, sideways scrolling, keeping the top line and the search position.
- [x] Measure rewrapping 25 MB; `./gradlew check`.
