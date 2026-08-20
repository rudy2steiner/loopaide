# Session Deep-Link Recovery Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Restore workspace context and authoritative messages when a URL contains a pre-bind local session ID.

**Architecture:** Preserve the local ID in `SessionRecord.pending` after native binding and expose it from the session list as an alias. Resolve aliases in both the backend store and frontend session selection, then canonicalize the browser URL to the native ID and avoid synthetic fallback sessions.

**Tech Stack:** Java 17, Spring Boot, JUnit 5, React, TypeScript, Vitest

**Spec:** `docs/superpowers/plans/2026-08-20-session-deep-link-design.md`

## Global Constraints

- Preserve existing dirty-worktree changes.
- Keep `sessionId` as the only conversation URL parameter.
- Do not redirect an unknown session ID to another conversation.

---

### Task 1: Preserve and resolve the local session alias

**Files:**
- Modify: `src/main/java/com/loopaide/session/SessionStore.java`
- Modify: `src/main/java/com/loopaide/session/SessionListItem.java`
- Test: `src/test/java/com/loopaide/session/SessionStoreTest.java`
- Test: `src/test/java/com/loopaide/daemon/SessionApiTest.java`

**Interfaces:**
- Consumes: `SessionRecord.pending` created by `SessionStore.create`.
- Produces: alias-aware `SessionStore.get/find` and `SessionListItem.pending`.

- [ ] Write a failing store test that binds a session, reloads the store, and reads the transcript through the original local ID.
- [ ] Run the focused JUnit test and confirm that the alias lookup returns no events.
- [ ] Preserve `localId` in the bound record and add it to `SessionListItem`.
- [ ] Add an API assertion that `/api/logs?sessionId=<localId>` returns the bound transcript.
- [ ] Run the focused store and API tests.

### Task 2: Hydrate and canonicalize alias deep links

**Files:**
- Modify: `web/src/api.ts`
- Modify: `web/src/sessionId.ts`
- Modify: `web/src/App.tsx`
- Test: `web/src/sessionId.test.ts`
- Test: `web/src/api.test.ts`

**Interfaces:**
- Consumes: `SessionInfo.pending?: string` returned by `/api/sessions`.
- Produces: `sessionFromList` matching canonical or local IDs and canonical native URL state.

- [ ] Write failing Vitest cases for parsing the alias and selecting a session through it.
- [ ] Run the focused frontend tests and confirm the alias assertions fail.
- [ ] Parse `pending`, match it in `sessionFromList`, and select the returned full session in `App`.
- [ ] Remove the synthetic empty-session fallback and keep unknown deep links unselected.
- [ ] Run the focused frontend tests and production build.

### Task 3: Regression verification

**Files:**
- Verify only; no additional production files.

**Interfaces:**
- Consumes: the backend and frontend behavior from Tasks 1 and 2.
- Produces: fresh test and build evidence.

- [ ] Run the full Maven test suite.
- [ ] Run the full Vitest suite.
- [ ] Run the frontend production build.
- [ ] Query the local API with the reported alias after restarting the updated daemon when available; otherwise report that runtime restart remains necessary.
