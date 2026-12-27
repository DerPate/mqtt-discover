# Files

- [Mutation testing (PIT)](mutation-testing.md) - How PIT mutation testing is set up (D52, D54) — the pitest Gradle task run only locally for the packages a change touches (no CI job), which tests count, the Kotlin filter, memory settings, full-run measurements and what the payload spike found.
- [Testing and code quality](test-strategy.md) - How MQTT Discover is tested and checked — the check task (Spotless/ktlint, detekt with a frozen baseline, unit and Compose UI tests), integration tests against HiveMQ CE, test fixtures, scaled wall-clock budgets, and which tests guard which invariant.
