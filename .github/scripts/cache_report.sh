#!/usr/bin/env bash
# The last step of every CI job: lists, by path (never content), what this job's cache steps would
# save, and fails the job when a cache it saves would hold the private test kit.
#
#   KIT=true|false GRADLE_SAVES=true|false .github/scripts/cache_report.sh
#   .github/scripts/cache_report.sh --self-test
#
# KIT: whether the job has the test kit (the repo.pcx.sh token). GRADLE_SAVES: whether setup-gradle
# saves ~/.gradle at the end of the job (it does on the default branch unless cache-read-only).
# With the token the kit arrives from repo.pcx.sh/private in ~/.gradle/caches/modules-2 (the
# plugwright plugin, io.github.drownek*, and the MockBukkit fork, org.mockbukkit.mockbukkit at the
# -pcx version) and, for the e2e runner, in xhomes-backend/src/test/e2e/.kit and node_modules and
# in the npm cache (~/.npm); no cache step saves any of those (check_caches.py). The only
# actions/cache step, in mockbukkit-from-source (runs without the token only), saves
# ~/.m2/repository/org/mockbukkit, MockBukkit built from the public fork.
set -euo pipefail

report() {
  local kit_version mockbukkit_version kit_paths
  # The kit's version; an older plugwright in ~/.gradle (3.1.0-pcx.1) is the public pcxgg/plugwright.
  kit_version="$(sed -n 's/^plugwright *= *"\(.*\)"/\1/p' "${VERSIONS_TOML:-gradle/libs.versions.toml}")"
  mockbukkit_version="$(sed -n 's/^mockbukkit *= *"\(.*\)"/\1/p' "${VERSIONS_TOML:-gradle/libs.versions.toml}")"
  if [ -z "$kit_version" ] || [ -z "$mockbukkit_version" ]; then
    echo "::error::no plugwright or mockbukkit version in gradle/libs.versions.toml"; return 1
  fi
  echo "test kit in this job: ${KIT:-unknown}; setup-gradle saves ~/.gradle: ${GRADLE_SAVES:-unknown}"
  echo "MockBukkit cache (path ~/.m2/repository/org/mockbukkit):"
  find "$HOME/.m2/repository/org/mockbukkit" -maxdepth 3 2>/dev/null | sed "s|$HOME|~|" || true
  if find "$HOME/.m2/repository/org/mockbukkit" \( -ipath '*drownek*' -o -ipath '*plugwright*' \) 2>/dev/null | grep -q .; then
    echo "::error::the MockBukkit cache would hold the test kit"; return 1
  fi
  if [ "${GRADLE_SAVES:-}" = true ]; then
    echo "setup-gradle saves from ~/.gradle:"
    find "$HOME/.gradle" -mindepth 2 -maxdepth 2 2>/dev/null | sed "s|$HOME|~|" | sort || true
  fi
  kit_paths="$(find "$HOME/.gradle" "$HOME/.m2" \( -ipath '*drownek*' -o -iname '*plugwright*' \) -prune 2>/dev/null | sed "s|$HOME|~|" || true)"
  echo "plugwright paths in ~/.gradle and ~/.m2 (the private kit is $kit_version):"
  echo "${kit_paths:-none}"
  echo "MockBukkit $mockbukkit_version from a repository in ~/.gradle (the kit's copy, from repo.pcx.sh):"
  find "$HOME/.gradle/caches/modules-2/files-2.1/org.mockbukkit.mockbukkit" -mindepth 2 -maxdepth 2 -name "$mockbukkit_version" 2>/dev/null | sed "s|$HOME|~|" | grep . || echo none
  echo "the e2e runner in the npm cache (~/.npm) and the workspace (no cache step saves either):"
  { grep -rlsF '@plugwright/runner' "$HOME/.npm/_cacache/index-v5" 2>/dev/null | head -1 | sed "s|$HOME|~|;s|\$| (npm cache index)|"
    find . -path '*/node_modules/@plugwright/runner' -prune -o -path '*/.kit/plugwright-*.tgz' -print 2>/dev/null
    find . -path '*/node_modules/@plugwright/runner' -print -prune 2>/dev/null; } | grep . || echo none
  if [ "${GRADLE_SAVES:-}" = true ]; then
    if [ "${KIT:-}" = true ]; then
      echo "::error::setup-gradle would save ~/.gradle in a job that has the test kit"; return 1
    fi
    # Without -prune: the kit's version is often only in a file below a matching directory.
    if find "$HOME/.gradle" \( -ipath '*drownek*' -o -iname '*plugwright*' \) 2>/dev/null | grep -qF "$kit_version"; then
      echo "::error::setup-gradle would save ~/.gradle with the test kit ($kit_version) in it"; return 1
    fi
    if find "$HOME/.gradle" -ipath '*org.mockbukkit.mockbukkit*' 2>/dev/null | grep -qF "$mockbukkit_version"; then
      echo "::error::setup-gradle would save ~/.gradle with the kit's MockBukkit ($mockbukkit_version) in it"; return 1
    fi
  fi
  return 0
}

self_test() {
  local dir failed=0
  dir="$(mktemp -d)"
  printf 'plugwright = "3.2.0-pcx.1"\nmockbukkit = "4.118.0-pcx.1"\n' > "$dir/versions.toml"
  expect() { # name, wanted status (0 passes, 1 fails), KIT, GRADLE_SAVES, files under the fake home...
    local name="$1" want="$2" kit="$3" saves="$4" got=0 home
    shift 4
    home="$(mktemp -d "$dir/home.XXXX")"
    for f in "$@"; do mkdir -p "$home/$(dirname "$f")"; touch "$home/$f"; done
    (HOME="$home" KIT="$kit" GRADLE_SAVES="$saves" VERSIONS_TOML="$dir/versions.toml" report) > /dev/null 2>&1 || got=1
    if [ "$got" -ne "$want" ]; then
      echo "self-test: $name: status $got, wanted $want"; failed=1
    fi
  }
  local kitjar=.gradle/caches/modules-2/files-2.1/io.github.drownek.plugwright/plugwright/3.2.0-pcx.1/x/plugwright-3.2.0-pcx.1.jar
  local publicjar=.gradle/caches/modules-2/files-2.1/io.github.drownek.plugwright/plugwright/3.1.0-pcx.1/x/plugwright-3.1.0-pcx.1.jar
  local m2kit=.m2/repository/io/github/drownek/plugwright/3.2.0-pcx.1/plugwright-3.2.0-pcx.1.jar
  expect "a saving job with the kit in ~/.gradle" 1 false true "$kitjar"
  expect "a saving job that has the kit" 1 true true .gradle/caches/x
  expect "the kit in the MockBukkit cache" 1 false false .m2/repository/org/mockbukkit/drownek/x.jar
  expect "a read-only job with the kit" 0 true false "$kitjar" "$m2kit"
  expect "a saving job with only the public plugwright" 0 false true "$publicjar"
  expect "a saving job with the kit in ~/.m2 only (not saved)" 0 false true "$m2kit"
  local kitmock=.gradle/caches/modules-2/files-2.1/org.mockbukkit.mockbukkit/mockbukkit-v26.3/4.118.0-pcx.1/x/mockbukkit-v26.3-4.118.0-pcx.1.jar
  expect "a saving job with the kit's MockBukkit in ~/.gradle" 1 false true "$kitmock"
  expect "a read-only job with the kit's MockBukkit" 0 true false "$kitmock"
  expect "a saving job with MockBukkit built in ~/.m2" 0 false true .m2/repository/org/mockbukkit/mockbukkit/mockbukkit-v26.3/4.118.0-pcx.1/x.jar
  rm -rf "$dir"
  return "$failed"
}

if [ "${1:-}" = "--self-test" ]; then
  if self_test; then
    echo "self-test: cache_report.sh fails every saving job that would hold the test kit"
    exit 0
  fi
  exit 1
fi
report
