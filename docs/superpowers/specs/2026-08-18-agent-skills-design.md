# Agent Skills Support Design

## Goal

Loopaide exposes the skills already available to the currently selected Cursor or Codex agent. Users see one syntax, `/skill-name`, while the backend deterministically resolves and injects the selected `SKILL.md` without exposing agent-specific invocation syntax.

## Supported roots

The catalog scans only directories natively supported by the selected agent.

### Cursor

Workspace roots beneath the loop cwd:

- `.cursor/skills`
- `.cursor/commands` (slash commands such as `/opsx-propose`; leading `/` is stripped from the catalog name)
- `.agents/skills`
- `.claude/skills`
- `.codex/skills`

User roots:

- `~/.cursor/skills`
- `~/.cursor/commands`
- `~/.agents/skills`
- `~/.claude/skills`
- `~/.codex/skills`

### Codex

Project roots, from repository root through the task cwd:

- `.agents/skills`
- `.codex/skills` (legacy compatibility)

User and administration roots:

- `~/.agents/skills`
- `$CODEX_HOME/skills` (normally `~/.codex/skills`, legacy compatibility)
- `/etc/codex/skills`

Bundled system skills under `$CODEX_HOME/skills/.system` are included.

`~/.cursor/skills-cursor` is not an Agent CLI skill root and is not scanned.

## Catalog

Add a backend `SkillCatalog` that recursively discovers `SKILL.md` under the applicable roots. It reads the YAML frontmatter `name` and `description`, then returns:

- stable catalog id
- name and description
- agent kind
- source path and source directory
- scope (`workspace`, `user`, `admin`, or `system`)
- conflict state

The API is `GET /api/skills?taskId=<optional>`. Without `taskId`, it uses the current loop's main agent and workspace. With `taskId`, it uses that task's assignee and cwd.

Paths discovered through multiple aliases are deduplicated by real path. Two different files with the same skill name are marked as conflicts. Since Cursor and Codex do not define deterministic cross-root precedence, conflicted names cannot be invoked until the duplicate is removed or renamed.

The API returns metadata only, never the `SKILL.md` body.

## Unified invocation

The Composer uses `/` for every agent. Typing `/` opens a searchable picker for the current Chat agent. Selecting an entry inserts `/skill-name` into the textarea. Workspace/user badges and the source directory are visible in the picker.

The frontend submits the original message plus the selected catalog ids. Manually typed `/skill-name` is recognized only when it matches an unambiguous item in the catalog. Unknown slash text remains ordinary user text.

The backend validates every submitted id against a fresh catalog for the current agent and cwd. It keeps the original message for Chat history, removes recognized skill tokens from the agent-facing message, and prepends a neutral block:

```text
# Selected skill: <name>
Source directory: <absolute directory>

<skill>
<SKILL.md contents>
</skill>
```

The original user message follows the selected skill blocks. Cursor does not receive `/name`; Codex does not receive `$name`. Both agents receive the same expanded prompt.

## Limits and safety

- At most 3 skills per message.
- Each `SKILL.md` is limited to 32,000 characters.
- Combined injected skill text is limited to 64,000 characters.
- Oversized input fails with a Chinese error; skill instructions are never silently truncated.
- Clients cannot submit arbitrary filesystem paths. Only current catalog ids are accepted.
- Skill directories are included so agents can read referenced scripts or resources with their normal tools.
- Environment variables, credentials, and unrelated files are not included by the catalog API.

## Backend integration

Main Chat and task Continue both resolve skills before calling the orchestrator. The existing orchestrator and Cursor/Codex transports receive only the expanded prompt, so agent adapters remain syntax-independent.

Agent I/O logs record the expanded prompt under the existing bounded logging policy. Chat persistence records the original user-visible message.

## Frontend behavior

- Fetch the catalog when the focused main/task Chat changes.
- Open the picker when the current token starts with `/`.
- Filter by name and description.
- Show loading, empty, conflict, and API-error states.
- Insert the selected token at the caret and preserve focus.
- On send, include only ids that still correspond to tokens present in the message.
- Replace the current “backend may not be wired” hint with the selected Skill source summary.

## Testing

- Catalog tests for Cursor and Codex roots, recursive discovery, frontmatter parsing, real-path deduplication, and duplicate-name conflicts.
- Prompt expansion tests for unified syntax, original-message preservation, limits, unknown ids, and path injection rejection.
- API tests for main/task agent filtering.
- Frontend tests for slash query extraction, selection insertion, conflict handling, and submitted ids.
- Browser verification for switching between Cursor/Codex chats and invoking a workspace skill.
