# Named Loop Creation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Require a meaningful loop name, workspace, and main agent when creating loops.

**Architecture:** Extend the loop/store contract with immutable name-as-ID and workspace fields. Add a localhost directory-list API and update the React creation dialog to browse and submit all required inputs.

**Tech Stack:** Java 21, Spring Boot MockMvc, React 19, TypeScript, Vite.

**Spec:** `docs/superpowers/specs/2026-08-18-named-loop-creation-design.md`

## Global Constraints

- New names match `[a-z][a-z0-9]*(?:-[a-z0-9]+)*` and are not pure hexadecimal.
- Existing random-ID loops remain readable.
- Artifacts live at `<workspace>/loopspec/loops/<name>/`.
- No git commit is created unless the user explicitly requests one.

---

### Task 1: Named creation contract

**Files:**
- Modify: `src/main/java/com/loopaide/store/Loop.java`
- Modify: `src/main/java/com/loopaide/store/Store.java`
- Modify: `src/main/java/com/loopaide/store/FileStore.java`
- Modify: `src/main/java/com/loopaide/orchestrator/LoopService.java`
- Modify: `src/main/java/com/loopaide/orchestrator/DefaultLoopService.java`
- Test: `src/test/java/com/loopaide/store/FileStoreTest.java`
- Test: `src/test/java/com/loopaide/orchestrator/DefaultLoopServiceTest.java`

- [ ] Write failing tests for valid names, invalid names, duplicates, workspace persistence, and task cwd inheritance.
- [ ] Run the focused tests and confirm contract failures.
- [ ] Add `workspace` to Loop and named create/plan parameters.
- [ ] Validate and persist the name and workspace.
- [ ] Run focused tests to green.

### Task 2: Directory browser API

**Files:**
- Create: `src/main/java/com/loopaide/daemon/DirectoryBrowse.java`
- Modify: `src/main/java/com/loopaide/daemon/ApiController.java`
- Test: `src/test/java/com/loopaide/daemon/DaemonApiTest.java`

- [ ] Write failing tests for default, child, and invalid directory listing.
- [ ] Implement directory-only listing with parent metadata.
- [ ] Add `GET /api/directories`.
- [ ] Validate `/api/plan` fields and pass them to the service.
- [ ] Run daemon API tests to green.

### Task 3: New Loop dialog

**Files:**
- Modify: `web/src/api.ts`
- Modify: `web/src/App.tsx`
- Modify: `web/src/index.css`

- [ ] Add typed directory-list client support.
- [ ] Add name validation, goal, directory browser, and always-visible agent selector.
- [ ] Submit `name`, `workspace`, `goal`, `main`, and `new`.
- [ ] Run TypeScript and frontend tests.

### Task 4: End-to-end verification

**Files:**
- Modify: `openspec/changes/mvp/specs/loop-control-plane/spec.md`
- Modify: `openspec/changes/mvp/specs/cli-web-surfaces/spec.md`

- [ ] Run the complete Maven and frontend test suites.
- [ ] Restart the daemon.
- [ ] Create a test loop through Chrome and verify its named workspace path.
- [ ] Remove the test loop if creation is only for verification.
