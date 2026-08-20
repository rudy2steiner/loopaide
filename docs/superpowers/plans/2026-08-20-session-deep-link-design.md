# Session Deep-Link Recovery Design

Deep links may contain the local session ID generated before a CLI process reports its native session ID. Binding must retain that local ID as an alias so existing links continue to resolve to the canonical session.

The session list exposes the alias alongside the canonical `workerId`. The frontend matches either value, hydrates the complete session record (including `cwd` and `kind`), and replaces alias URLs with the canonical native ID. An unknown ID remains unselected instead of fabricating an empty session or switching to an unrelated conversation.

The log endpoint uses the same alias-aware store lookup, so deep-linked messages come from the durable transcript rather than a stale client cache.
