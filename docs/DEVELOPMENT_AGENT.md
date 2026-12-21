# Operasjon Arena — Development Agent

## Purpose

This repository contains the first safe milestone of the OS SWE Arena
Development Agent. It runs independently in GitHub Actions and produces a
scheduled repository-health report.

The agent is intentionally **read-only** in this milestone. It must not push
commits, create or edit issues, approve/review/merge pull requests, close PRs,
or change repository settings.

## Current capabilities

- Runs daily and on manual dispatch.
- Lists open pull requests and their head/base branches.
- Reads both commit statuses and GitHub Actions check runs, highlighting failures and pending checks.
- Publishes a Markdown report in the GitHub Actions job summary.
- Uses only Python's standard library.

## Security boundary

The workflow grants only `contents: read`, `pull-requests: read`, and `checks: read`.
The automatically provided `GITHUB_TOKEN` is not persisted or printed.
No API key or personal access token is required.

Do not expand permissions to write without a separate security review and
explicit project-owner approval. Never allow an agent to merge or force-push.
Do not modify Claude-owned backend files or the user's local working tree.

## Run

- GitHub Actions: **Arena Agent — Repository Watch**
- Manual execution: Actions → Arena Agent — Repository Watch → Run workflow.
- Local read-only run (requires a token with read access):

```powershell
$env:GITHUB_TOKEN = "YOUR_READ_ONLY_TOKEN"
python scripts/arena_agent.py
```

## Planned phases

1. **Repository watch (implemented):** scheduled read-only PR and CI report.
2. **Task triage:** identify actionable failures and propose narrowly scoped
   tasks; no automatic code changes.
3. **Isolated implementation:** use a dedicated worktree/branch and run
   project tests. Requires a separately provisioned execution environment
   and explicit credentials; never use the user's active working tree.
4. **Pull request preparation:** create draft PRs with evidence and test
   results. No automatic merge.

## Known limitation

This monitor reads GitHub commit statuses. Some modern GitHub Actions checks
may be exposed only through the Checks API rather than commit statuses. A
future milestone should add check-run retrieval before treating a commit as
fully green. A missing status is reported as unknown, never as success.
