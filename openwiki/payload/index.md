# Files

- [JSON folding and wrap to width](json-folding-and-wrap.md) - How the Formatted view folds JSON objects and arrays (D49) from blocks recorded while formatting, how folds survive the next message, and how payload rows wrap at the pane width with sideways scrolling (D50), with the measured costs.
- [Payload viewer, formatting and search](viewer-formatting-search.md) - How the Inspect pane shows a payload raw or formatted — PayloadJobs on two workers, the streaming JSON formatter and its budget, the linear row index for virtualized rows, byte-level search, cancellation and stale-result guards, rows painted by PaintedRowText, and the handoff to the Changes view.
