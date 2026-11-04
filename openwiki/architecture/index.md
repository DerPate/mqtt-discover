# Files

- [Architecture overview](overview.md) - How the MQTT Explorer desktop app is put together — one process, a one-way data flow from HiveMQ callbacks through a bounded ingress queue, a single-threaded state owner and a periodic UI bridge to Compose, with connection generations isolating environments.
