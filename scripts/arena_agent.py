#!/usr/bin/env python3
"""Read-only health monitor for the OS SWE Arena repository.

The first agent milestone deliberately has no write permissions: it reports
repository state and CI signals without modifying branches, issues, or PRs.
"""
from __future__ import annotations

import json
import os
import sys
import urllib.error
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
        return json.load(response)


def main() -> int:
    token = os.environ.get("GITHUB_TOKEN")
    if not token:
        print("GITHUB_TOKEN is required", file=sys.stderr)
        return 2

    pulls = get_json(f"/repos/{OWNER}/{REPO}/pulls?state=open&per_page=100", token)
    rows = []
    for pr in pulls:
        sha = pr["head"]["sha"]
        status = get_json(f"/repos/{OWNER}/{REPO}/commits/{sha}/status", token)
        rows.append({
            "number": pr["number"],
            "title": pr["title"],
            "url": pr["html_url"],
            "draft": pr["draft"],
            "head": pr["head"]["ref"],
            "base": pr["base"]["ref"],
            "updated_at": pr["updated_at"],
            "ci_state": status.get("state", "unknown"),
            "ci_contexts": [
                {"name": c.get("context"), "state": c.get("state"), "url": c.get("target_url")}
                for c in status.get("statuses", [])
            ],
        })

    rows.sort(key=lambda item: item["number"])
    failed = [p for p in rows if p["ci_state"] == "failure"]
    pending = [p for p in rows if p["ci_state"] == "pending"]
    unknown = [p for p in rows if p["ci_state"] == "unknown"]
    lines = [
        "# OS SWE Arena — automated repository health check",
        "",
        f"Checked: {datetime.now(timezone.utc).isoformat()}",
        "",
        f"- Open pull requests: **{len(rows)}**",
        f"- CI failures: **{len(failed)}**",
        f"- CI pending: **{len(pending)}**",
        f"- No reported commit status: **{len(unknown)}**",
        "",
        "| PR | State | Draft | Branch → base | Title |",
        "|---:|---|:---:|---|---|",
    ]
    for pr in rows:
        title = pr["title"].replace("|", "\\|")
        lines.append(
            f"| [#{pr['number']}]({pr['url']}) | {pr['ci_state']} | "
            f"{'yes' if pr['draft'] else 'no'} | "
            f"`{pr['head']}` → `{pr['base']}` | {title} |"
        )

    if failed:
        lines += ["", "## CI failures"]
        for pr in failed:
            lines.append(f"- PR [#{pr['number']}]({pr['url']}) — {pr['title']}")
            for context in pr["ci_contexts"]:
                if context["state"] == "failure":
                    lines.append(f"  - {context['name']}: {context['url'] or 'no details URL'}")

    summary = "\n".join(lines) + "\n"
    print(summary)
    summary_path = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary_path:
        with open(summary_path, "a", encoding="utf-8") as handle:
            handle.write(summary)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
