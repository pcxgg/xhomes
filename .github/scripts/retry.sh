#!/usr/bin/env bash
# Runs a command and, when it fails on the network, runs it again after a pause, a bounded number
# of times. Maven Central (and services.gradle.org, github.com) sometimes answers a fresh runner
# with 429 Too Many Requests or a 5xx, which used to fail the whole CI run.
#
#   .github/scripts/retry.sh ./gradlew build
#   .github/scripts/retry.sh --self-test
#
# Only a failure whose output names a network error is tried again (see TRANSIENT): a failing test
# or a compile error fails at once, with the command's own exit status. RETRY_ATTEMPTS (default 4)
# is the most runs in all; RETRY_DELAY (default 30) is the pause in seconds before the second run,
# doubled before each one after it (30, 60, 120: three and a half minutes at most). The command's
# output goes to the log as it runs; nothing else is printed but one warning per retry.
set -uo pipefail

# Gradle: "Received status code 429 from server: Too Many Requests", "Connect to host:443 [...]
# failed: Connection timed out", "Read timed out"; the wrapper's download: "Server returned HTTP
# response code: 503"; git over HTTPS: "The requested URL returned error: 429", "RPC failed";
# git over SSH: "kex_exchange_identification: Connection closed by remote host".
TRANSIENT='status code (429|5[0-9][0-9])|response code: (429|5[0-9][0-9])|returned error: (429|5[0-9][0-9])|Too Many Requests|Service Unavailable|Gateway Time-?out|Bad Gateway|Read timed out|Connect(ion)? timed out|Connect to [^ ]+ .*failed|Connection reset|Remote host terminated the handshake|Could not resolve host|UnknownHostException|Network is unreachable|RPC failed|early EOF|kex_exchange_identification|Connection closed by remote host'

retry() {
  local attempts="${RETRY_ATTEMPTS:-4}" delay="${RETRY_DELAY:-30}" attempt=1 status log
  log="$(mktemp)"
  while true; do
    "$@" 2>&1 | tee "$log"
    status=${PIPESTATUS[0]}
    if [ "$status" -eq 0 ]; then
      rm -f "$log"
      return 0
    fi
    if [ "$attempt" -ge "$attempts" ] || ! grep -Eq -- "$TRANSIENT" "$log"; then
      rm -f "$log"
      return "$status"
    fi
    echo "::warning title=network error, retrying::$(basename -- "$1") failed on the network (run $attempt of $attempts); running it again in ${delay}s"
    sleep "$delay"
    attempt=$((attempt + 1))
    delay=$((delay * 2))
  done
}

self_test() {
  local dir failed=0 status runs
  dir="$(mktemp -d)"
  # A fake command: fails with the given message the first $2 runs, then succeeds; counts runs.
  cat > "$dir/fake" <<'FAKE'
#!/usr/bin/env bash
count="$(cat "$FAKE_DIR/runs" 2>/dev/null || echo 0)"
echo $((count + 1)) > "$FAKE_DIR/runs"
if [ "$count" -lt "$FAIL_RUNS" ]; then echo "$FAIL_MESSAGE"; exit "$FAIL_STATUS"; fi
echo "BUILD SUCCESSFUL"
FAKE
  chmod +x "$dir/fake"
  expect() { # name, fail runs, message, wanted status, wanted runs
    rm -f "$dir/runs"
    FAKE_DIR="$dir" FAIL_RUNS="$2" FAIL_MESSAGE="$3" FAIL_STATUS=7 RETRY_ATTEMPTS=4 RETRY_DELAY=0 \
      retry "$dir/fake" > /dev/null 2>&1
    status=$?
    runs="$(cat "$dir/runs")"
    if [ "$status" -ne "$4" ] || [ "$runs" -ne "$5" ]; then
      echo "self-test: $1: status $status after $runs runs, wanted $4 after $5"
      failed=1
    fi
  }
  expect "succeeds at once" 0 "" 0 1
  expect "429 twice, then succeeds" 2 "Could not GET 'https://repo.maven.apache.org/maven2/x.pom'. Received status code 429 from server: Too Many Requests" 0 3
  expect "wrapper download 503, then succeeds" 1 "java.io.IOException: Server returned HTTP response code: 503 for URL: https://services.gradle.org/distributions/gradle-9.2-bin.zip" 0 2
  expect "connect timeout, then succeeds" 1 "> Connect to repo.maven.apache.org:443 [repo.maven.apache.org/1.2.3.4] failed: Connect timed out" 0 2
  expect "git 429, then succeeds" 1 "fatal: unable to access 'https://github.com/pcxgg/MockBukkit/': The requested URL returned error: 429" 0 2
  expect "ssh closed, then succeeds" 1 "kex_exchange_identification: Connection closed by remote host" 0 2
  expect "a failing test is not retried" 3 "There were failing tests. See the report at: file:///build/reports/tests/test/index.html" 7 1
  expect "a missing artifact is not retried" 3 "> Could not find org.example:missing:1.0." 7 1
  expect "always 429: gives up after RETRY_ATTEMPTS" 9 "Received status code 429 from server: Too Many Requests" 7 4
  rm -rf "$dir"
  return "$failed"
}

if [ "${1:-}" = "--self-test" ]; then
  if self_test; then
    echo "self-test: retry.sh retries network errors only, at most RETRY_ATTEMPTS runs"
    exit 0
  fi
  exit 1
fi
if [ "$#" -eq 0 ]; then
  echo "usage: $0 <command> [arguments...] | --self-test" >&2
  exit 2
fi
retry "$@"
