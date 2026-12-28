"""Compares the public files of the live site with this repository.

Every file that a visitor can read without logging in has to be the same, byte for byte, as in one and the same commit here.
The site is only read. The program on the server cannot be seen from the outside; check_program.py compares what the server says about it.
"""
import difflib
import hashlib
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request

SITE = os.environ.get("SITE", "https://oldschooltable.com")
FOLDER = "src/main/resources/static/"
VERSION = "js/whats-new.js"
# What the server gives to everybody. See SecurityConfiguration.java.
PUBLIC = re.compile(r"^(css/|js/|avatars/|img/battlefields/|(login|security|tv)\.html$|img/os-(logo|badge)\.png$)")
TRIES, WAIT = 5, 60
SERVED = {}


def git(*arguments):
    return subprocess.run(["git", *arguments], check=True, capture_output=True, text=True, encoding="utf-8").stdout


def fetch(path):
    """The file as the site serves it, or None if there is none. A server that is being updated gets some minutes."""
    for attempt in range(1, TRIES + 1):
        try:
            request = urllib.request.Request(f"{SITE}/{path}", headers={"User-Agent": "site-watch", "Cache-Control": "no-cache"})
            with urllib.request.urlopen(request, timeout=20) as answer:
                return answer.read() if answer.geturl() == f"{SITE}/{path}" else None
        except urllib.error.HTTPError as error:
            if error.code < 500:
                return None
            problem = error
        except OSError as error:
            problem = error
        if attempt < TRIES:
            time.sleep(WAIT)
    say(f"## The site could not be reached\n\n`{path}`: {problem}")
    sys.exit(1)


def blob(content):
    """The name git gives to this content."""
    return hashlib.sha1(b"blob %d\0" % len(content) + content).hexdigest()


def files(commit):
    """Every public file of a commit, with the name of its content."""
    found = {}
    for line in git("ls-tree", "-r", commit, "--", FOLDER).splitlines():
        about, path = line.split("\t", 1)
        path = path[len(FOLDER):]
        if PUBLIC.match(path):
            found[path] = about.split()[2]
    return found


def say(text):
    print(text)
    if "GITHUB_STEP_SUMMARY" in os.environ:
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
            summary.write(text + "\n")


def added(path, commit):
    """What the site has in a page that the code does not have, so that everybody can see what it is."""
    if served_as_text(path):
        code = git("show", f"{commit}:{FOLDER}{path}")
        site = SERVED[path].decode("utf-8", "replace")
        moves = difflib.SequenceMatcher(None, code, site, autojunk=False).get_opcodes()
        parts = [(code[a:b], site[c:d]) for kind, a, b, c, d in moves if kind != "equal"]
        return "".join(f"\n  - the code has `{old[:200]!r}`, the site has `{new[:600]!r}`" for old, new in parts[:5])
    return ""


def served_as_text(path):
    return SERVED.get(path) is not None and path.endswith((".html", ".css", ".js"))


def main():
    served = SERVED
    served[VERSION] = fetch(VERSION)
    if served[VERSION] is None:
        say(f"## `{VERSION}` is missing on the site")
        return 1
    version = re.search(rb'version: "([^"]+)"', served[VERSION])
    name = version.group(1).decode() if version else "without a name"
    commits = [commit for commit in git("rev-list", "--branches", "--remotes", "--", FOLDER).split() if files(commit).get(VERSION) == blob(served[VERSION])]
    if not commits:
        say(f"## The site does not match the code\n\nIt says version {name}, and no commit here has that `{VERSION}`.")
        return 1

    nearest = None
    for commit in commits:
        expected = files(commit)
        for path in expected:
            if path not in served:
                served[path] = fetch(path)
        different = sorted(path for path, content in expected.items() if served[path] is None or blob(served[path]) != content)
        if nearest is None or len(different) < len(nearest[1]):
            nearest = commit, different, len(expected)
        if not different:
            break

    commit, different, count = nearest
    if different:
        say(f"## The site does not match the code\n\nVersion {name} is nearest to commit {commit}, but these files are different:\n\n" + "\n".join(f"- `{path}`{added(path, commit)}" for path in different))
        return 1
    say(f"## The site matches the code\n\nVersion {name}: all {count} public files are the same as in commit {commit}.")
    if "GITHUB_OUTPUT" in os.environ:
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
            output.write(f"commit={commit}\n")
    return 0


if __name__ == "__main__":
    sys.exit(main())
