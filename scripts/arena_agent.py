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
        import json
        return json.load(response)


def inspect_ci(sha: str, token: str) -> dict:
    status = get_json(f"/repos/{OWNER}/{REPO}/commits/{sha}/status", token)
    checks = get_json(f"/repos/{OWNER}/{REPO}/commits/{sha}/check-runs?per_page=100", token)
    contexts = [
        {"name": item.get("context"), "state": item.get("state"),
         "url": item.get("target_url")}
        for item in status.get("statuses", [])
    ]
    check_runs = [
        {"name": item.get("name"), "status": item.get("status"),
         "conclusion": item.get("conclusion"), "url": item.get("html_url")}
        for item in checks.get("check_runs", [])
    ]

    failures = [c for c in check_runs if c["conclusion"] in {"failure", "timed_out", "action_required"}]
    failures += [c for c in contexts if c["state"] == "failure"]
    pending = [c for c in check_runs if c["status"] != "completed"]
    pending += [c for c in contexts if c["state"] == "pending"]

    if failures or status.get("state") == "failure":
        state = "failure"
    elif pending or status.get("state") == "pending":
        state = "pending"
    elif check_runs or contexts:
        state = "success" if status.get("state") in {"success", "none"} and not failures else status.get("state", "unknown")
    else:
        state = "unknown"

    return {"state": state, "contexts": contexts, "check_runs": check_runs}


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
            "draft": pr["draft"], "head": pr["head"]["ref"], "base": pr["base"]["ref"],
            "ci_state": ci["state"], "contexts": ci["contexts"], "check_runs": ci["check_runs"],
        })

    rows.sort(key=lambda item: item["number"])
    counts = {state: sum(p["ci_state"] == state for p in rows)
              for state in ("failure", "pending", "success", "unknown")}
    lines = [
        "# OS SWE Arena — automated repository health check", "",
        f"Checked: {datetime.now(timezone.utc).isoformat()}", "",
        f"- Open pull requests: **{len(rows)}**",
        f"- CI failures: **{counts['failure']}**",
        f"- CI pending: **{counts['pending']}**",
        f"- CI success: **{counts['success']}**",
        f"- CI unknown (no reported checks): **{counts['unknown']}**", "",
        "| PR | CI | Draft | Branch → base | Title |",
        "|---:|---|:---:|---|---|",
    ]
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

    # Direct dependency detection: a PR whose base equals another open PR's head.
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
    lines += ["", "## Suggested next actions", ""]
    lines += [f"- **{priority}** — {action}" for priority, action in actions]
    if not actions:
        lines.append("- No action inferred from current PR and CI metadata.")
    lines.append("")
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
