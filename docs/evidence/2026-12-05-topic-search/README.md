# Topic search at 100,000 observed topics

Windows, December 5, 2026. OpenJDK 25.0.5.8, Gradle 9.8.2, application defaults. The measurement populated the state owner with 100,000 distinct root topics, then offered 20 updates to existing topics every 10 ms while changing the filter. Counts below cover matching paths only. The handoff includes queueing the query and building the revision. Allocation is measured on the owner thread during the build.

| Query and state | Matches | Handoff | Allocated on owner |
| --- | ---: | ---: | ---: |
| `99999`, first search | 1 | 78 ms | 2,680,864 B |
| `sensor-`, changed search | 100,000 | 243 ms | 103,613,792 B |
| `sensor-`, same query and topology | 100,000 | 10 ms | 1,289,032 B |

These are individual in-process samples. Full-window display latency and combined workspace memory require separate measurements.

Reproduce in PowerShell with a JDK 25 toolchain.

```powershell
$env:MQTTDISCOVER_TOPIC_PROBE = '1'
.\gradlew.bat test --tests '*TopicFilterLoadTest*' --rerun
```

Read the output in `build/test-results/test/TEST-app.mqttdiscover.runtime.TopicFilterLoadTest.xml`.
