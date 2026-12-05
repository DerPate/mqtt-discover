# Files

- [Shared resource budget across workspaces](shared-resource-budget.md) - How up to four workspaces stay inside one process memory ceiling — the application-wide AppResourceBudget envelopes for storage, ingress, history, topics, structure and transient work, the two-job heavy-work limiter, and asynchronous cross-workspace reclaim.
- [Workspaces and tabs](workspace-runtime-and-tabs.md) - How MQTT Discover runs up to four profiles side by side (D34) — the WorkspaceRegistry that opens, selects, restores and closes tabs, the WorkspaceRuntime that owns one connection with its state and jobs, intents that keep late results in their own tab, client-ID reservations, and the tab UI.
