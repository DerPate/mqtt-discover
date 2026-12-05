# Files

- [Publisher and outcomes](publishing-and-outcomes.md) - How the Publish tab builds, validates and sends one draft — the draft model and Copy from incoming, the 1,000,000-byte edit limit, broker capability checks, PublishService binding a send to the connection captured at send time, the outcome texts including how QoS 2 is reported, and why a draft can never cross environments.
- [Recent sends, saved messages and payload files](recent-sends-and-saved-messages.md) - How the publisher reuses messages — session-only recent sends in a shared bounded pool, named saved messages per profile in their own JSON file, and loading or saving raw payload bytes through bounded, atomic file I/O — and how late loads are kept from overwriting newer edits.
