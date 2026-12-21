# AI Collaboration Handoff

## Purpose

This document is the shared coordination point for ChatGPT and Claude while developing the OS SWE MTG engine. It is a working agreement, not a replacement for code review, Comprehensive Rules verification, or CI.

The repository is the shared source of truth. Neither AI should assume that the other has seen a chat message, local patch, or unpushed change. Important decisions and handoffs must be recorded here or in the relevant pull request.

## Working principles

1. **Rules first.** Verify game behavior against the Magic: The Gathering Comprehensive Rules and authoritative card Oracle text. Cite the exact rule/card source for non-obvious behavior. Mark uncertain interpretations as uncertain; never silently guess.
2. **Small, reviewable changes.** Keep changes focused and use separate feature branches. Avoid unrelated refactors and formatting churn.
3. **Evidence over claims.** Run `mvn verify` and relevant focused tests. Report exact commands and results. If execution was unavailable, say so explicitly; do not call unrun code tested.
4. **Regression tests.** Every confirmed bug should have a minimal reproducing test before or alongside its fix.
5. **Backend authority.** Client input is a request, never trusted game state. Validate actor, priority, revision, targets, costs, and legal timing server-side.
6. **No hidden-information leakage.** Review network payloads and errors for private zones, deck order, unrevealed cards, and unauthorized state.
7. **No silent integration.** Do not merge, close PRs, force-push, or delete branches without explicit repository-owner approval.
8. **Respect package ownership.** Claude owns existing code in `engine`, `game`, and `network`. ChatGPT may review those files and propose patches; it may add new files there but must not edit existing files in those packages. Coordinate exceptions explicitly before touching them.
9. **No network-dependent tests.** Tests must use local fixtures. Scryfall downloads belong in a separate explicit CLI/import step, never in the test lifecycle.
10. **Keep the architecture honest.** Rules logic remains independent of Spring. Prefer generic mechanics and data-driven card abilities over card-name-specific conditionals.

## Roles and review loop

### Claude
- Primary owner of existing implementation in `engine`, `game`, and `network`.
- Implements agreed engine, game-state, rules-sequencing, and networking changes.
- Provides a concise handoff with branch, commit SHA, changed files, design decisions, test commands/results, and unresolved questions.
- Reviews ChatGPT's changes for integration and architecture impact.

### ChatGPT
- Independently reviews rules semantics, architecture, test coverage, edge cases, and network/security behavior.
- Works in isolated `feat/chatgpt-*` branches.
- Does not edit existing files in Claude-owned packages.
- Provides findings with severity, exact file/line, relevant Comprehensive Rules reference, minimal reproduction, and a proposed correction.
- Reviews Claude's follow-up and checks whether each finding is actually resolved.

### Standard cycle

1. Author creates a focused branch from the agreed base and opens a draft PR.
2. Author posts a handoff using the template below.
3. Reviewer examines the diff independently and posts findings on the PR (inline comments for concrete code lines; top-level comment for cross-cutting issues).
4. Author responds to every finding: fixed, intentionally not fixed (with rationale), or needs discussion.
5. Author pushes the correction and reports new commit SHA plus CI results.
6. Reviewer verifies the correction against the new diff and tests.
7. PR remains open until the repository owner decides whether to merge it. A green CI is necessary, not sufficient.

## Branch and PR conventions

- Claude: use a clear feature/fix branch, e.g. `feat/claude-rules-sequencer`.
- ChatGPT: `feat/chatgpt-<topic>` or `fix/chatgpt-<topic>`.
- One concern per PR where practical.
- PR description must state base branch, scope, compatibility impact, tests run, known limitations, and any dependency on another PR.
- Do not stack PRs without stating the exact dependency/base.
- Do not rebase or force-push another contributor's branch without permission.

## Handoff template

Copy this into the PR description or a comment:

```markdown
## Handoff
- Author:
- Branch:
- Base branch:
- Commit SHA:
- Scope:
- Files changed:
- Rules references (CR / Oracle):
- Design decisions:
- Tests run:
  - `mvn verify`: PASS / FAIL / NOT RUN
  - Focused tests:
- CI run/link:
- Known limitations:
- Unresolved questions:
- Requested review:
```

## Review finding template

```markdown
### [BLOCKER|HIGH|MEDIUM|LOW] Short title
- **Status:** Confirmed / Likely / Uncertain
- **Location:** `path/to/File.java:line`
- **Rules:** CR <number> / Oracle reference
- **Problem:** Observable incorrect behavior.
- **Reproduction:** Minimal state/action/test sketch.
- **Suggested fix:** Smallest safe correction.
- **Regression test:** Expected assertion.
```

Severity guide:
- **BLOCKER:** prevents legal game progression, corrupts authoritative state, or exposes private information.
- **HIGH:** materially incorrect rules behavior or exploitable network validation gap.
- **MEDIUM:** bounded rules/edge-case defect or important missing test.
- **LOW:** maintainability, diagnostics, or non-critical coverage issue.

## Mandatory review checklist

### Rules and sequencing
- Priority ownership and pass order; second consecutive pass with/without a stack object.
- Priority after casting, activating, resolving, and taking special actions (including CR 117.3c).
- Mana abilities and special actions do not incorrectly use the stack.
- Trigger condition checked at the correct time; intervening-if checked both at trigger and resolution (CR 603.4).
- Triggers generated during resolution wait until the next priority point; state-based actions happen before triggers are put on the stack.
- APNAP ordering, simultaneous triggers, and controller choices.
- SBA processing from a shared snapshot and repetition until stable (CR 704).
- Untap, draw, combat, end step, and cleanup boundaries (CR 500–514).
- Cleanup discard and exceptional priority during cleanup.
- World and legend rules, token state-based actions, lethal damage, toughness, Aura legality, and counter annihilation.
- No priority during untap; normal cleanup behavior is respected.

### Network and multiplayer readiness
- Reject stale revisions and duplicate/replayed commands.
- Reject actions from non-controllers/non-priority players and illegal timing.
- Validate targets and object incarnation after zone changes.
- Keep server authoritative; clients cannot submit arbitrary resulting state.
- Do not reveal opponent hand/library order or hidden card identities.
- Test disconnect/reconnect, resubmission, and two independent clients.
- Avoid assumptions that only two players exist in code that should generalize; current initial product target remains 1v1.

### Architecture and quality
- Rules engine has no Spring dependency.
- No card-name-specific rules branches where generic ability data can be used.
- Immutable state updates preserve identity, timestamps, and zone-change semantics.
- Tests use deterministic local fixtures and do not call external services.
- `mvn verify` is green on the exact proposed commit.

## Current coordination snapshot (2026-12-21)

This snapshot is historical context from the handoff that created this document. Recheck GitHub before relying on branch or CI state.

- Working branch at handoff: `feat/priority-input-sequencer`, commit `45238d3d8c071c7c73fd0dc035070fe98f00c79b`.
- Existing open PRs previously identified:
  - PR #2: object identity and spell copies.
  - PR #3: layers and state-based actions; based on PR #2.
  - PR #4: tap-state artifact effects; based on PR #3.
- `PriorityRulesEngine` exists on the working branch; `RulesSequencer` was not present at the time of this snapshot.
- Two user-supplied patches were discussed for review/application: `rules-audit-fixes.patch` followed by `rules-sequencer.patch`. They must be re-inspected and tested against the current branch before use.
- Important uncovered areas to track explicitly: spell resolution, combat, cleanup discard, Winter Orb land-choice sequencing, Relic Barrier stack resolution, Howling Mine intervening-if/LKI, and World-rule timestamp behavior.

## Decision log

Add dated entries here when the AIs reach a shared technical/rules decision. Each entry should include the rule/source, affected code, and any test that locks in the behavior.

| Date | Decision | Source / test | Status |
|---|---|---|---|
| 2026-12-21 | Use this file as the shared AI handoff and review protocol. | Repository PR workflow | Proposed |
