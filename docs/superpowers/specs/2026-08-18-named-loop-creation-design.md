# Named Loop Creation Design

## Goal

New loops use an immutable, meaningful kebab-case name as their ID and require an explicit workspace and main agent.

## Contract

- `name` is required, globally unique, and matches `[a-z][a-z0-9]*(?:-[a-z0-9]+)*`.
- Names that are only hexadecimal characters are rejected.
- Existing random-ID loops remain readable.
- `goal`, `workspace`, and `main` are required for a new loop.
- The chosen workspace must be an existing directory.
- Artifacts live at `<workspace>/loopspec/loops/<name>/`.

## Creation Flow

The New Loop dialog shows name, goal, a server-backed directory browser, and the discovered main-agent selector. `POST /api/plan` carries `name`, `goal`, `workspace`, `main`, and `new: true`.

The daemon validates the fields before launching the main turn. The workspace is stored on the loop and inherited by every generated task as its `cwd`.

## Directory Browser

`GET /api/directories?path=` lists directories only. It starts at the user home directory, supports parent navigation, and rejects non-directories. The daemon remains bound to localhost.

## Compatibility

Legacy loops retain their existing IDs and inferred workspace roots. All newly created loops use the named contract.
