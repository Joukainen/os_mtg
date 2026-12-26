"""Compares the program that the live site says it runs with a program built from the open code, and looks for known holes in its libraries.

check_program.py fingerprint <jar>   the fingerprint of a program, counted as in ProgramFingerprint.java
check_program.py compare <jar>       compares it with what the site says
check_program.py libraries <jar>     asks osv.dev about every library in it

The site can only be asked, not looked into. Somebody who controls the server can let it say anything.
"""
import glob
import hashlib
import json
import os
import sys
import urllib.error
import urllib.request
import zipfile

SITE = os.environ.get("SITE", "https://oldschooltable.com")
PRIVATE = "BOOT-INF/classes/private/playmat/"
LIBRARIES = "BOOT-INF/classpath.idx"


def say(text):
    print(text)
    if "GITHUB_STEP_SUMMARY" in os.environ:
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
            summary.write(text + "\n")


def fingerprint(jar):
    with zipfile.ZipFile(jar) as program:
        total = hashlib.sha256()
        paths = sorted(entry.filename for entry in program.infolist() if not entry.is_dir() and not entry.filename.startswith(PRIVATE))
        for path in paths:
            content = program.read(path)
            if path == LIBRARIES:
                content = "\n".join(sorted(content.decode().splitlines())).encode()
            total.update(f"{hashlib.sha256(content).hexdigest()}  {path}\n".encode())
    return total.hexdigest(), len(paths)


def compare(jar):
    built, files = fingerprint(jar)
    try:
        with urllib.request.urlopen(urllib.request.Request(f"{SITE}/api/program", headers={"User-Agent": "site-watch"}), timeout=20) as answer:
            told = json.load(answer)
    except urllib.error.HTTPError as error:
        if error.code not in (401, 404):
            raise
        say("## The program was not compared\n\nThe version on the site is from before it could tell its fingerprint.")
        return 0
    if told["fingerprint"] != built:
        say(f"## The program does not match the code\n\nThe site says `{told['fingerprint']}`, and the open code gives `{built}`.")
        return 1
    say(f"## The program matches the code\n\nThe site says it runs `{built}`, and the open code gives the same: {files} files."
        f" It also has {told['privateFiles']} private files, pictures of the owner, which are not compared.\n\n"
        "This is what the server says about itself. Somebody who controls the server could let it say this anyway.")
    return 0


def ask(libraries):
    body = {"queries": [{"package": {"ecosystem": "Maven", "name": name}, "version": version} for name, version in libraries]}
    request = urllib.request.Request("https://api.osv.dev/v1/querybatch", json.dumps(body).encode(), {"Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=60) as answer:
        return [[hole["id"] for hole in result.get("vulns", [])] for result in json.load(answer)["results"]]


def libraries(jar):
    """The name of a library is only complete in the folder where Maven keeps it."""
    kept = os.path.join(os.path.expanduser("~"), ".m2", "repository")
    places = {os.path.basename(path): os.path.relpath(path, kept).replace(os.sep, "/").split("/") for path in glob.glob(kept + "/**/*.jar", recursive=True)}
    with zipfile.ZipFile(jar) as program:
        names = [os.path.basename(path) for path in program.namelist() if path.startswith("BOOT-INF/lib/") and path.endswith(".jar")]
    # A part of Spring Boot that its plugin adds.
    unknown = [name for name in names if name not in places and not name.startswith("spring-boot-jarmode-tools-")]
    found = [(".".join(places[name][:-3]) + ":" + places[name][-3], places[name][-2]) for name in names if name in places]
    if unknown or not found:
        say(f"## The libraries could not be checked\n\nNot recognised: {unknown}")
        return 1
    if not ask([("org.apache.logging.log4j:log4j-core", "2.14.1")])[0]:
        say("## The libraries could not be checked\n\nThe list of known holes did not know the most famous one.")
        return 1
    holes = [(name, version, ids) for (name, version), ids in zip(found, ask(found), strict=True) if ids]
    if holes:
        say("## Libraries with known holes\n\n" + "\n".join(f"- {name} {version}: " + ", ".join(f"https://osv.dev/{hole}" for hole in ids) for name, version, ids in holes))
        return 1
    say(f"## No known holes in the libraries\n\nAll {len(found)} libraries were looked up at osv.dev.")
    return 0


if __name__ == "__main__":
    if len(sys.argv) != 3 or sys.argv[1] not in ("fingerprint", "compare", "libraries"):
        sys.exit(__doc__)
    if sys.argv[1] == "fingerprint":
        print(fingerprint(sys.argv[2])[0])
    else:
        sys.exit({"compare": compare, "libraries": libraries}[sys.argv[1]](sys.argv[2]))
