#!/usr/bin/env python3
"""Checks that no cache a fork's pull request can restore ever holds the private test kit, and
that the repo.pcx.sh token cannot reach the log.

Any workflow run, a fork's pull request included, can restore a cache entry written on the
default branch (and on the branch a pull request targets), and a fork's pull request runs the
fork's own workflow file, so it can ask for any key. A key namespace protects nothing: what must
hold is that no job that has the kit writes a cache that could contain it. The kit comes from
repo.pcx.sh/private with the PCX_REPO_TOKEN secret: the Gradle plugin and MockBukkit into the
Gradle user home (~/.gradle/caches/modules-2, io.github.drownek and org.mockbukkit.mockbukkit),
the e2e runner's tarball into xhomes-backend/src/test/e2e/.kit, node_modules and the npm cache
(~/.npm). So, in every workflow here and in the actions under .github/actions:

- an actions/cache step never caches any of those: the Gradle user home, node_modules, the npm
  cache, the .kit directory, the kit's groups, or the whole of ~/.m2 (the MockBukkit fork built
  from public source, ~/.m2/repository/org/mockbukkit, is allowed);
- setup-node never caches npm or yarn (cache: ...) in a job that has the token;
- a job that names the PCX_REPO_TOKEN secret anywhere decides whether it has the kit before
  setup-gradle runs (a step with id `kit` whose output `kit` is 'true' or 'false'), and its
  setup-gradle step is read-only whenever that output is 'true' (cache-read-only names
  steps.kit.outputs.kit == 'true'), so ~/.gradle, which then holds the kit, is never saved;
- in such a job no step runs `set -x`, Gradle with --info/--debug (-i/-d), or passes the token on
  a command line (it goes to Gradle as the environment variable PCX_REPO_TOKEN only);
- the old PLUGWRIGHT_KIT_KEY deploy key is not named anywhere.

Run it from the repository root: python3 .github/scripts/check_caches.py. --self-test checks
that it refuses the patterns it exists to refuse.
"""
import pathlib
import re
import sys

import yaml

# The repository root: this script is .github/scripts/check_caches.py (run as a script; the
# template has no double-underscore names, which its generator would read as tokens).
ROOT = pathlib.Path(sys.argv[0]).resolve().parents[2]
FORBIDDEN_CACHE_PATHS = ("drownek", "plugwright", "pcx-forks", ".gradle", "runner_temp", "node_modules",
                         ".npm", "npm-cache", "_cacache", ".kit", "e2e", "mockbukkit.mockbukkit")
TOKEN = "PCX_REPO_TOKEN"
OLD_KEY = "PLUGWRIGHT_KIT_KEY"
# A step that would print the token, or everything Gradle does with it.
LEAKY_RUN = re.compile(r"set\s+-[a-wyz]*x|set\s+-o\s+xtrace|bash\s+-[a-z]*x|gradlew\b[^\n]*\s(--info|--debug|-i|-d)\b"
                       r"|secrets\.PCX_REPO_TOKEN|(echo|printf)\b[^\n]*\$\{?PCX_REPO_TOKEN|-PpcxPassword")
KIT_READ_ONLY = "steps.kit.outputs.kit == 'true'"


def uses(step, action):
    return str(step.get("uses", "")).split("@")[0] == action


def cache_problems(where, steps):
    problems = []
    for step in steps:
        if not (uses(step, "actions/cache") or uses(step, "actions/cache/save")):
            continue
        paths = [p.strip() for p in str((step.get("with") or {}).get("path", "")).splitlines() if p.strip()]
        for path in paths:
            low = path.lower()
            bad = [word for word in FORBIDDEN_CACHE_PATHS if word in low]
            if bad or low.rstrip("/") in ("~/.m2", "~/.m2/repository"):
                problems.append(f"{where}: step '{step.get('name')}' caches {path}, which can hold the private test kit")
    return problems


def setup_node_problems(where, steps):
    problems = []
    for step in steps:
        if uses(step, "actions/setup-node") and str((step.get("with") or {}).get("cache", "")).strip():
            problems.append(f"{where}: setup-node caches the package manager's cache, which can hold the e2e runner")
    return problems


def leak_problems(where, steps):
    problems = []
    for step in steps:
        run = str(step.get("run", ""))
        match = LEAKY_RUN.search(run)
        if match:
            problems.append(f"{where}: step '{step.get('name')}' could print the token ({match.group(0).strip()}); "
                            f"pass it as env {TOKEN} only, without set -x or Gradle's --info/--debug")
    return problems


def job_problems(where, job):
    steps = job.get("steps") or []
    problems = cache_problems(where, steps)
    # Anywhere in the job, its env included: a job that can read the token can fetch the kit.
    if TOKEN not in str(job):
        return problems
    problems += setup_node_problems(where, steps) + leak_problems(where, steps)
    kit = [i for i, s in enumerate(steps) if s.get("id") == "kit"]
    gradle = [i for i, s in enumerate(steps) if uses(s, "gradle/actions/setup-gradle")]
    if not kit:
        problems.append(f"{where}: no step with id 'kit' decides whether the job has the test kit")
    for i in gradle:
        options = steps[i].get("with") or {}
        if str(options.get("cache-disabled", "")).lower() == "true":
            continue
        if KIT_READ_ONLY not in str(options.get("cache-read-only", "")):
            problems.append(f"{where}: setup-gradle may save ~/.gradle with the test kit in it "
                            f"(cache-read-only must name {KIT_READ_ONLY})")
        if str(options.get("cache-write-only", "")).lower() not in ("", "false"):
            problems.append(f"{where}: setup-gradle is write-only")
        if kit and i < kit[0]:
            problems.append(f"{where}: setup-gradle runs before the step that decides whether the job has the kit")
    return problems


def check(files):
    problems = []
    for path in files:
        text = path.read_text()
        doc = yaml.safe_load(text)
        rel = path.relative_to(ROOT) if path.is_relative_to(ROOT) else path
        if OLD_KEY in text:
            problems.append(f"{rel}: names {OLD_KEY}; the kit comes from repo.pcx.sh with {TOKEN} now")
        if "runs" in doc:
            problems += cache_problems(str(rel), doc["runs"].get("steps") or [])
        for name, job in (doc.get("jobs") or {}).items():
            problems += job_problems(f"{rel} job {name}", job)
    return problems


def self_test():
    import tempfile
    leaky = {
        "cached kit": """
runs:
  using: composite
  steps:
    - uses: actions/cache@x
      with:
        path: ~/.m2/repository/io/github/drownek
        key: k
""",
        "cached node_modules": """
jobs:
  build:
    steps:
      - uses: actions/cache@x
        with:
          path: |
            xhomes-backend/src/test/e2e/node_modules
          key: k
""",
        "cached npm cache": """
jobs:
  build:
    steps:
      - uses: actions/cache/save@x
        with:
          path: ~/.npm
          key: k
""",
        "cached gradle caches": """
jobs:
  build:
    steps:
      - uses: actions/cache@x
        with:
          path: ~/.gradle/caches/modules-2
          key: k
""",
        "setup-node npm cache with the token": """
jobs:
  build:
    steps:
      - id: kit
        run: echo
      - uses: actions/setup-node@x
        with:
          cache: npm
      - run: ./gradlew build
        env:
          PCX_REPO_TOKEN: ${{ secrets.PCX_REPO_TOKEN }}
""",
        "writable gradle home": """
jobs:
  build:
    steps:
      - id: kit
        run: echo
      - uses: gradle/actions/setup-gradle@x
      - run: ./gradlew build
        env:
          PCX_REPO_TOKEN: ${{ secrets.PCX_REPO_TOKEN }}
""",
        "token outside a build step": """
jobs:
  build:
    env:
      PCX_REPO_TOKEN: ${{ secrets.PCX_REPO_TOKEN }}
    steps:
      - id: kit
        run: echo
      - uses: gradle/actions/setup-gradle@x
      - run: ./fetch-kit.sh
""",
        "kit decided too late": """
jobs:
  build:
    steps:
      - uses: gradle/actions/setup-gradle@x
        with:
          cache-read-only: ${{ steps.kit.outputs.kit == 'true' }}
      - id: kit
        run: echo
      - run: ./gradlew build
        env:
          PCX_REPO_TOKEN: ${{ secrets.PCX_REPO_TOKEN }}
""",
        "gradle --info with the token": """
jobs:
  build:
    steps:
      - id: kit
        run: echo
      - run: ./gradlew build --info
        env:
          PCX_REPO_TOKEN: ${{ secrets.PCX_REPO_TOKEN }}
""",
        "set -x with the token": """
jobs:
  build:
    steps:
      - id: kit
        run: echo
      - run: |
          set -euxo pipefail
          ./gradlew build
        env:
          PCX_REPO_TOKEN: ${{ secrets.PCX_REPO_TOKEN }}
""",
        "token on the command line": """
jobs:
  build:
    steps:
      - id: kit
        run: echo
      - run: ./gradlew build -PpcxPassword=${{ secrets.PCX_REPO_TOKEN }}
""",
        "echoed token": """
jobs:
  build:
    steps:
      - id: kit
        run: echo "$PCX_REPO_TOKEN"
        env:
          PCX_REPO_TOKEN: ${{ secrets.PCX_REPO_TOKEN }}
""",
        "the old deploy key": """
jobs:
  build:
    steps:
      - uses: ./.github/actions/bootstrap-forks
        with:
          plugwright-kit-key: ${{ secrets.PLUGWRIGHT_KIT_KEY }}
""",
    }
    failed = False
    with tempfile.TemporaryDirectory() as tmp:
        for name, text in leaky.items():
            path = pathlib.Path(tmp, "w.yml")
            path.write_text(text)
            if not check([path]):
                print(f"self-test: '{name}' was not refused")
                failed = True
    return failed


def main():
    if "--self-test" in sys.argv:
        if self_test():
            sys.exit(1)
        print("self-test: every leaky pattern refused")
    files = sorted((ROOT / ".github/workflows").glob("*.y*ml")) + sorted((ROOT / ".github/actions").glob("*/action.y*ml"))
    problems = check(files)
    for problem in problems:
        print(f"::error::{problem}")
    if problems:
        sys.exit(1)
    print(f"caches: no cache of {len(files)} workflow and action files can hold the test kit")


main()
