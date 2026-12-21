# Operasjon Arena — Development Agent

## Purpose

The Development Agent lives in this repository. Its first stage runs in GitHub
Actions and builds an evidence-based view of repository health, PR dependencies
and the distributed project structure. Later stages may delegate bounded
implementation work to an isolated worker.

## Current capabilities

- Runs daily and on manual dispatch.
- Lists open pull requests, source/target branches and draft state.
- Reads GitHub commit statuses and Actions check runs.
- Distinguishes failure, pending, success and unknown.
- Detects direct PR dependencies from branch/base metadata.
- Produces advisory next-action suggestions in the Actions job summary.
- Adds a project-context map based on live PR metadata and explicit project
  ownership boundaries.
- Inventories source trees on each active PR head branch, recording file, Java,
  test and browser-asset counts plus key architecture-document presence.
- Runs Python syntax compilation and unit tests before the scheduled report.
- Includes unit tests for deterministic triage, project-map and source-inventory behavior.
- Uses Python's standard library and remains read-only.

## Project understanding model

The repository's default branch may not contain the complete application.
Feature work is distributed across dependent PR branches. The agent therefore
must not infer that a missing file is absent from the project merely because
it is absent from the default branch.

The current project map identifies these areas:

- Backend and network protocol: PR #15; begin with `docs/PROTOCOL.md`.
- Browser client: PR #16; begin with `docs/GUI_ARCHITECTURE.md`.
- Automatic passing: PR #17.
- Authentication/accounts: PR #18.
- End-to-end browser play flow: PR #20.
- Alpha–The Dark printing inventory: PR #21.

These are navigation pointers from PR metadata, not semantic verification of
the code. Before implementation, inspect the exact branch head, source files,
tests and handoff documents. Recompute dependency ordering from current
head/base branch metadata rather than relying on this static list.

## Safety boundary

The workflow grants only `contents: read`, `pull-requests: read`, and
`checks: read`. The automatically provided `GITHUB_TOKEN` is not printed
or persisted. The agent does not write files, issues, branches or PRs.

Do not expand permissions to write without a separate security review and
explicit project-owner approval. Never allow an agent to merge or force-push.
Do not modify Claude-owned backend files or the user's local working tree.
Any future code worker must use a separately provisioned isolated checkout
and a dedicated branch/worktree.

## Run

- GitHub Actions: **Arena Agent — Repository Watch**
- Manual execution: Actions → Arena Agent — Repository Watch → Run workflow.
- Local read-only run (requires a token with repository read access):

```powershell
$env:GITHUB_TOKEN = "YOUR_READ_ONLY_TOKEN"
python scripts/arena_agent.py
```

Run the deterministic unit tests with:

```powershell
python -m unittest discover -s tests -v
```

## Roadmap

1. **Repository watch and triage (implemented):** CI inventory, direct
   dependency detection and evidence-based next-action suggestions.
2. **Project understanding (first slice implemented):** PR-derived navigation
   map, authority boundaries and tests for deterministic context/triage.
3. **Deep source indexing (first slice implemented):** enumerate source trees
   on active PR head branches. Next, inspect architecture, protocol, rules,
   handoffs and build files; attach exact file/line evidence and identify stale
   or conflicting documentation.
4. **Isolated implementation worker:** run one approved task in a disposable
   worktree/branch, execute focused tests and full verification, and retain
   logs/artifacts. No access to the user's active working tree.
5. **Draft PR preparation:** publish only changes with reproducible test
   evidence. No automatic merge.

## Limitations

- Only the first 100 open PRs and first 100 check runs per commit are read.
- Dependency detection is direct branch/base matching; it does not infer
  undocumented semantic dependencies.
- Source-tree inventory is structural only: it does not yet read or interpret
  source-file contents, and counts include inherited files on feature branches.
- Project context still requires human review of exact source and documentation
  before making semantic or rules-correctness claims.
- PR-reported local test results are not proof that the current head SHA passed.
- A green check suite does not prove correctness or rules compliance.
- A missing check is reported as unknown, never as success.
- GitHub Actions runtime validation is required after this workflow is
  available on the repository's default branch.
