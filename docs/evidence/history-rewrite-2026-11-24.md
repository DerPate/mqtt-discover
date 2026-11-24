# History rewrite, 2026-11-24

Before the move to GitHub, every commit's author and committer address was rewritten to the
maintainer's private address (`git filter-repo --mailmap`); the work address had been set by
mistake. Contents are unchanged, but every commit hash changed. Evidence files are history and
keep their original hashes; this table maps the ones they cite to the rewritten commits.

| Old | New | Commit |
|---|---|---|
| `0fb1291` (`0fb12917fd946c3db2c4ed9e9d96d5afa6264f74`) | `782dc24` (`782dc248e336354084cd028cbd354d4ad4ad1331`) | docs(wiki): Windows operations page |
| `ea05224` | `aa9d683` | test: scale wall-clock budgets on slower machines; CI uses x10 |
| `05d6a61` | `406e365` | fix(runtime): bound structural topic allocations |
| `13459dc` | `4bfa75d` | test(publisher): property-only broker traffic stays within the storage budget |
| `f421913` | `0b840fb` | docs: agreed spec updates, layout mockup, implementation plans |
| `ebb6ff6` | `41cd11d` | fix: review findings — stuck Connecting, credential retry, cancelled-connect leak, loss race, connect deadline, top bar overflow |
| `b7acece` | `f5cb421` | docs: slice 3 task 0 carry-over (counts, preview whitespace, OSHI) |
| `7f25755` | `a9865fc` | style: format all Kotlin sources with ktlint (spotlessApply) |

`.git-blame-ignore-revs` was updated to the new hash of the formatting commit. The OpenWiki
manifests (`openwiki/.last-update.json`, `openwiki/.page-manifest.json`) still name pre-rewrite
commits, so the next OpenWiki update has to run as a full review.
