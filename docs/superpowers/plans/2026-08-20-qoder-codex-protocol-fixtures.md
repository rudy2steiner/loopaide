# Qoder and Codex Protocol Fixtures Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** Capture representative Qoder and Codex coding NDJSON streams and use them as stable backend protocol and frontend SSE replay fixtures.

**Architecture:** Keep production protocol unchanged. Store sanitized native NDJSON under Java test resources, parse each line through the existing `ChatDisplayParser`, and assert the canonical event sequence. Convert the expected canonical events into frontend test data and exercise the existing `appendItem` reducer, including tool lifecycle merging and history replay.

**Tech Stack:** Java 21, JUnit 5, Jackson, TypeScript, Vitest.

**Spec:** User-approved chat design in the conversation: real CLI samples first, then deterministic backend/frontend replay tests.

## Global Constraints

- Only Qoder and Codex are in scope; Cursor remains unchanged.
- Use the exact command shapes already used by `QoderCliSubAgent` and `CodexSubAgent`.
- Fixtures must be sanitized and must not contain source secrets or full file bodies.
- Production SSE event names remain `assistant`, `thinking`, `tool`, `user`, `result`, `activity`, and `error`.

### Task 1: Add sanitized native protocol fixtures

**Files:**
- Create: `src/test/resources/protocol-fixtures/qoder-complex.ndjson`
- Create: `src/test/resources/protocol-fixtures/codex-complex.ndjson`

- [ ] Record representative initialize/thinking/tool/result sequences from the real Qoder persistent command and Codex `exec --json` command.
- [ ] Replace session IDs, paths, commands, and outputs with deterministic sanitized values while preserving event shape and ordering.
- [ ] Validate every line is a single JSON object and the files contain no absolute local paths.

### Task 2: Add backend fixture contract tests

**Files:**
- Modify: `src/test/java/com/loopaide/workers/ChatDisplayParserTest.java`
- Create: `src/test/java/com/loopaide/workers/ProtocolFixtureTest.java`

- [ ] Write a failing test that loads each fixture and asserts the canonical event types in order.
- [ ] Assert Qoder initialize/control lines are lifecycle-only, tool use/result share `callId`, and text/thinking are preserved.
- [ ] Assert Codex command start/completion share `item.id`, and the final `agent_message` is selected as the assistant snapshot.
- [ ] Run the fixture test and verify it fails for any uncovered parser shape.
- [ ] Add only the parser mapping needed for the captured events, then rerun until green.

### Task 3: Add canonical SSE replay fixtures for the web

**Files:**
- Create: `web/src/fixtures/qoder-complex-sse.ts`
- Create: `web/src/fixtures/codex-complex-sse.ts`
- Create: `web/src/protocolReplay.ts`
- Test: `web/src/protocolReplay.test.ts`

- [ ] Define a small loader that returns `LogEvent[]` from a fixture without changing runtime API behavior.
- [ ] Write failing tests for realtime append order and history restore order.
- [ ] Assert tool started/completed collapse to one card by `callId`, completed cards expose duration, and assistant text is not duplicated.
- [ ] Implement the minimal replay helper and reducer assertions.

### Task 4: Verify and document the baseline

**Files:**
- Modify: `.qoder/agents/qodercli-protocol.md`

- [ ] Document the two fixture sources and the exact command shapes used to obtain them.
- [ ] Run `./mvnw -q test`.
- [ ] Run `npm test -- --run src/protocolReplay.test.ts src/ChatUi.test.ts`.
- [ ] Run `npm run build`.
