#!/usr/bin/env python3
"""Read-only health monitor for the OS SWE Arena repository."""
from __future__ import annotations

import os
import sys
import urllib.request
from datetime import datetime, timezone

OWNER = "Joukainen"
REPO = "os_swe_mtg"
API = "https://api.github.com"


def get_json(path: str, token: str):
    import json
    request = urllib.request.Request(
        API + path,
        headers={
            "Accept": "application/vnd.github+json",
            "Authorization": f"Bearer {token}",
            "X-GitHub-Api-Version": "2022-11-28",
            "User-Agent": "OS-SWE-Arena-Development-Agent",
        },
    )
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.load(response)


def inspect_ci(sha: str, token: str) -> dict:
    status = get_json(f"/repos/{OWNER}/{REPO}/commits/{sha}/status", token)
    checks = get_json(f"/repos/{OWNER}/{REPO}/commits/{sha}/check-runs?per_page=100", token)
    contexts = [
        {"name": item.get("context"), "state": item.get("state"), "url": item.get("target_url")}
        for item in status.get("statuses", [])
    ]
    check_runs = [
        {"name": item.get("name"), "status": item.get("status"),
         "conclusion": item.get("conclusion"), "url": item.get("html_url")}
        for item in checks.get("check_runs", [])
    ]
    failures = [c for c in check_runs if c["conclusion"] in {"failure", "timed_out", "action_required"}]
    failures += [c for c in contexts if c["state"] in {"failure", "error"}]
    pending = [c for c in check_runs if c["status"] != "completed"]
    pending += [c for c in contexts if c["state"] == "pending"]
    if failures or status.get("state") == "failure":
        state = "failure"
    elif pending or status.get("state") == "pending":
        state = "pending"
    elif check_runs or contexts:
        state = "success" if status.get("state") in {"success", "none"} else status.get("state", "unknown")
    else:
        state = "unknown"
    return {"state": state, "contexts": contexts, "check_runs": check_runs}


def suggested_actions(rows: list[dict]) -> list[tuple[str, str]]:
    """Return deterministic, advisory actions from PR metadata only."""
    head_to_pr = {pr["head"]: pr for pr in rows}
    actions = []
    for pr in rows:
        if pr["ci_state"] == "failure":
            actions.append(("HIGH", f"PR #{pr['number']}: inspect failed checks and fix the first reproducible failure."))
        elif pr["ci_state"] == "pending":
            actions.append(("WAIT", f"PR #{pr['number']}: wait for checks; do not treat this branch as verified."))
        elif pr["ci_state"] == "unknown":
            actions.append(("VERIFY", f"PR #{pr['number']}: no CI result is visible; run verification before review."))
        if pr["base"] in head_to_pr:
            parent = head_to_pr[pr["base"]]
            actions.append(("DEPENDENCY", f"PR #{pr['number']} depends directly on PR #{parent['number']} ({pr['base']}); validate the parent first."))
    return actions


def render_project_map(prs: list[dict]) -> list[str]:
    """Summarize the active architecture from PR metadata, not inferred source code."""
    by_number = {pr["number"]: pr for pr in prs}
    lines = [
        "## Project context (PR metadata evidence)",
        "",
        "The default branch is not a complete application snapshot. The active implementation",
        "is distributed across open feature branches; inspect each PR's head branch before",
        "treating a path as present in an integrated checkout.",
        "",
        "| Area | Current evidence |",
        "|---|---|",
    ]
    entries = [
        (15, "Backend/network protocol; start with docs/PROTOCOL.md and Java server model"),
        (16, "Browser client integration; docs/GUI_ARCHITECTURE.md and static frontend"),
        (18, "Player accounts and authentication"),
        (17, "Automatic passing / priority behavior"),
        (20, "End-to-end playable browser flow; depends on #18 and incorporates client work"),
        (21, "Alpha–The Dark printing inventory; depends on #15"),
    ]
    for number, description in entries:
        pr = by_number.get(number)
        evidence = f"PR #{number} ({pr['head']})" if pr else f"PR #{number} (not in current open-PR response)"
        lines.append(f"| {description} | {evidence} |")
    lines += [
        "",
        "### Authority and boundaries",
        "",
        "- Java server owns game rules, legal decisions, hidden-information projection and state.",
        "- Browser client renders server-provided views and submits commands; it must not reimplement rules.",
        "- Network protocol documentation and DTOs are the contract between client and server.",
        "- Card printing metadata is separate from engine rules text; image redistribution/cache rights remain an explicit review item.",
        "- Dependency ordering must be taken from PR base/head branches and rechecked against live PR metadata.",
        "",
        "### Verification caveats",
        "",
        "- PR descriptions report local test evidence; the agent must independently inspect GitHub check runs.",
        "- A PR description is not proof that the current head SHA passed those tests.",
        "- The project map is a navigation aid, not a substitute for reading the referenced source and handoff files.",
        "",
    ]
    return lines


def summarize_branch_tree(pr: dict, tree_payload: dict) -> dict:
    """Extract deterministic source inventory from a PR head tree."""
    paths = [item["path"] for item in tree_payload.get("tree", []) if item.get("type") == "blob"]
    docs = [p for p in paths if p.startswith("docs/") and p.lower().endswith((".md", ".txt"))]
    java = [p for p in paths if p.startswith("src/main/java/") and p.endswith(".java")]
    tests = [p for p in paths if p.startswith("src/test/") or p.startswith("tests/")]
    static = [p for p in paths if p.startswith("src/main/resources/static/")]
    markers = ["docs/ARCHITECTURE.md", "docs/PROTOCOL.md", "docs/RULES_ENGINE_DESIGN.md", "docs/GUI_ARCHITECTURE.md", "pom.xml"]
    return {"number": pr["number"], "branch": pr["head"], "sha": pr["head_sha"], "path_count": len(paths), "docs": docs, "java_count": len(java), "test_count": len(tests), "static_count": len(static), "markers": [p for p in markers if p in paths]}

def render_branch_inventory(inventories: list[dict]) -> list[str]:
    """Render source-tree evidence gathered from active PR head branches."""
    lines = ["## Source tree inventory (live PR head branches)", "", "| PR | Branch | Files | Java | Tests | Browser assets | Key documents |", "|---:|---|---:|---:|---:|---:|---|"]
    for item in sorted(inventories, key=lambda row: row["number"]):
        docs = ", ".join(item["markers"]) if item["markers"] else "none of the standard markers"
        lines.append("| #{} | {} | {} | {} | {} | {} | {} |".format(item["number"], item["branch"], item["path_count"], item["java_count"], item["test_count"], item["static_count"], docs))
    lines += ["", "Counts are path inventories, not test results or quality scores. Feature branches may contain inherited files from their base branch.", ""]
    return lines

def main() -> int:
    token = os.environ.get("GITHUB_TOKEN")
    if not token:
        print("GITHUB_TOKEN is required", file=sys.stderr)
        return 2
    pulls = get_json(f"/repos/{OWNER}/{REPO}/pulls?state=open&per_page=100", token)
    rows = []
    for pr in pulls:
        ci = inspect_ci(pr["head"]["sha"], token)
        rows.append({
            "number": pr["number"], "title": pr["title"], "url": pr["html_url"],
            "draft": pr["draft"], "head": pr["head"]["ref"], "head_sha": pr["head"]["sha"], "base": pr["base"]["ref"],
            "ci_state": ci["state"], "contexts": ci["contexts"], "check_runs": ci["check_runs"],
        })
    rows.sort(key=lambda item: item["number"])
    inventories = []
    for pr in rows:
        try:
            tree_path = "/repos/{}/{}/git/trees/{}?recursive=1".format(OWNER, REPO, pr["head"])
            inventories.append(summarize_branch_tree(pr, get_json(tree_path, token)))
        except Exception as error:
            inventories.append({"number": pr["number"], "branch": pr["head"], "sha": pr["head_sha"], "path_count": 0, "docs": [], "java_count": 0, "test_count": 0, "static_count": 0, "markers": [], "error": type(error).__name__})
    counts = {state: sum(p["ci_state"] == state for p in rows)
              for state in ("failure", "pending", "success", "unknown")}
    lines = [
        "# OS SWE Arena — automated repository health check", "",
        f"Checked: {datetime.now(timezone.utc).isoformat()}", "",
        f"- Open pull requests: **{len(rows)}**",
        f"- CI failures: **{counts['failure']}**",
        f"- CI pending: **{counts['pending']}**",
        f"- CI success: **{counts['success']}****",
        f"- CI unknown (no reported checks): **{counts['unknown']}**", "",
        "| PR | CI | Draft | Branch → base | Title |",
        "|---:|---|:---:|---|---|",
    ]
    # Correct the count line independently of the table renderer.
    lines[7] = f"- CI success: **{counts['success']}**"
    for pr in rows:
        title = pr["title"].replace("|", "\\|")
        lines.append(
            f"| [#{pr['number']}]({pr['url']}) | {pr['ci_state']} | "
            f"{'yes' if pr['draft'] else 'no'} | "
            f"`{pr['head']}` → `{pr['base']}` | {title} |"
        )
    for pr in rows:
        failed = [c for c in pr["check_runs"] if c["conclusion"] in {"failure", "timed_out", "action_required"}]
        failed += [c for c in pr["contexts"] if c["state"] in {"failure", "error"}]
        if failed:
            lines += ["", f"## CI failures — PR #{pr['number']}"]
            for item in failed:
                lines.append(f"- {item.get('name')}: {item.get('url') or 'no details URL'}")
    actions = suggested_actions(rows)
    lines += ["", "## Suggested next actions", ""]
    lines += [f"- **{priority}** — {action}" for priority, action in actions]
    if not actions:
        lines.append("- No action inferred from current PR and CI metadata.")
    lines += [""] + render_project_map(rows)
    lines += [""] + render_branch_inventory(inventories)
    lines.append("> Advisory and read-only: no repository files, branches, issues or PRs are modified.")
    summary = "\n".join(lines) + "\n"
    print(summary)
    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as handle:
            handle.write(summary)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
