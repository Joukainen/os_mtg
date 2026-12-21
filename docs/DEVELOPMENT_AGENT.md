# Operasjon Arena — Development Agent

## Purpose

The Development Agent lives in this repository. Its first stage runs in GitHub
Actions and builds an evidence-based view of repository health and PR
dependencies. Later stages may delegate bounded implementation work to an
isolated worker.

## Current capabilities

- Runs daily and on manual dispatch.
- Lists open pull requests, source/target branches and draft state.
- Reads GitHub commit statuses and Actions check runs.
- Distinguishes failure, pending, success and unknown.
- Detects direct PR dependencies from branch/base metadata.
- Produces advisory next-action suggestions in the Actions job summary.
- Uses Python's standard library and remains read-only.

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

## Roadmap

1. **Repository watch and triage (implemented):** CI inventory, direct
   dependency detection and evidence-based next-action suggestions.
2. **Project understanding:** index architecture, protocol, rules and
   contributor handoff documents; tie recommendations to exact files and
   tests rather than guessing from PR titles.
3. **Isolated implementation worker:** run one approved task in a disposable
   worktree/branch, execute focused tests and full verification, and retain
   logs/artifacts. No access to the user's active working tree.
4. **Draft PR preparation:** publish only changes with reproducible test
   evidence. No automatic merge.

## Limitations

- Only the first 100 open PRs and first 100 check runs per commit are read.
- Dependency detection is direct branch/base matching; it does not infer
  undocumented semantic dependencies.
- A green check suite does not prove correctness or rules compliance.
- A missing check is reported as unknown, never as success.
- GitHub Actions runtime validation is required after this workflow is
  available on the repository's default branch.
