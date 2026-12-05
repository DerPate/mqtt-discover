# Hex and Base64 views of a 25 MB payload

Windows, December 5, 2026. OpenJDK 25.0.1, Gradle 9.8.2, application JVM options (`appJvmArgs`). `viewerProbe` renders the viewer off-screen with Skia (`ImageComposeScene`, 1200×900 at density 1.5) and scrolls it with 3,000 in-scene wheel events over the probe's 25,000,000-byte minified JSON. `styled` is the existing text viewer on the same machine, as a baseline for the same run.

| Variant | Rows | Peak RSS | Heap used at end | Duration |
| --- | ---: | ---: | ---: | ---: |
| `hex` (16 bytes per row) | 1,562,493 | 1,155 MB | 346 MB | 11 s |
| `base64` (48 bytes per row) | 520,831 | 1,139 MB | 685 MB | 12 s |
| `styled` text, baseline | 249,999 | 1,178 MB | 962 MB | 20 s |

The byte views stay at the text viewer's level: rows are encoded when they are drawn, and no full Hex or Base64 string of the payload exists. Heap use rises and falls with collection, up to the 1 GB soft target. These are single in-process samples, not window measurements.

Reproduce in PowerShell with a JDK 25 toolchain:

```powershell
foreach ($v in 'hex','base64','styled') { .\gradlew.bat viewerProbe "-Pvariant=$v" -Pframes=3000 }
```
