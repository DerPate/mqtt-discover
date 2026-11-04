# Files

- [Diagnostics and logging](diagnostics-and-logging.md) - What the status strip shows, where resident process memory is measured (OSHI), the latency stages, frame-gap and callback-rate recorders, the JSON diagnostics report enabled by -Dmqttexplorer.report, and the rotating JBoss log that never contains payloads or secrets.
- [Load harness and release gates](load-harness-and-release-gates.md) - The loadtest source set that reproduces the spec §17 runs — scenarios, the paced load generator, the scenario runner that starts the app as a child JVM with autoconnect and a diagnostics report — and how to read run.json and report.json against the release gates.
- [Packaging](packaging.md) - How the Linux and Windows app images are built with Compose Desktop createDistributable, which runtime modules and JVM options they bundle, and the platform smoke checklist each release build goes through.
