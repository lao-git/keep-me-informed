#!/usr/bin/env bash
# Config fail-fast + relaxed-binding checks for keep-me-informed.
# Runs the packaged jar with deliberately invalid/edge configurations against in-memory H2.
#
# Usage (from the repo root, after ./mvnw -DskipTests package or ./mvnw verify):
#   scripts/qa/config-failfast.sh
# Env: JAR (default target/keep-me-informed-0.0.1-SNAPSHOT.jar), QA_HOME (default <repo>/.tmp/home).
#
# Fail cases must exit non-zero and print Spring Boot's "APPLICATION FAILED TO START /
# Description" block containing the expected validation message. Start cases must boot and
# log "Started KeepMeInformedApplication" (they are stopped by timeout's exit code 124).
set -u
JAR="${JAR:-target/keep-me-informed-0.0.1-SNAPSHOT.jar}"
QA_HOME="${QA_HOME:-$PWD/.tmp/home}"
LOGDIR=".tmp/qa/logs/config"
PORT="18098"
mkdir -p "$LOGDIR"
export HOME="$QA_HOME"
PASS=0
FAIL=0
FAILED=""
pass() { PASS=$((PASS + 1)); printf 'PASS  %s\n' "$1"; }
fail() { FAIL=$((FAIL + 1)); FAILED="${FAILED}${FAILED:+, }$1"; printf 'FAIL  %s%s\n' "$1" "${2:+  [$2]}"; }

# fail_case NAME DATABASE EXPECTED_MESSAGE [VAR=VALUE ...]
fail_case() {
  local name="$1" db="$2" expect="$3"; shift 3
  local log="$LOGDIR/$name.log" code
  timeout 40s env KMI_SERVER_PORT="$PORT" KMI_SERVER_ADDRESS=127.0.0.1 \
    SPRING_DATASOURCE_URL="jdbc:h2:mem:$db;DB_CLOSE_DELAY=-1" KMI_INGESTION_SCHEDULING_ENABLED=false \
    "$@" java -jar "$JAR" > "$log" 2>&1
  code=$?
  if [ "$code" -eq 0 ] || [ "$code" -eq 124 ]; then
    fail "$name fails fast" "exit=$code (expected startup failure)"
    return
  fi
  if ! grep -q 'APPLICATION FAILED TO START' "$log"; then
    fail "$name prints the readable startup-failure block" "exit=$code but no 'APPLICATION FAILED TO START'; see $log"
    return
  fi
  if grep -qF -- "$expect" "$log"; then
    pass "$name -> exit $code: $expect"
  else
    fail "$name message" "expected to contain: $expect; got: $(grep -E 'Reason:|Description:|Action:' "$log" | head -3 | tr '\n' ' ')"
  fi
}

# start_case NAME DATABASE [VAR=VALUE ...]
start_case() {
  local name="$1" db="$2"; shift 2
  local log="$LOGDIR/$name.log" code
  timeout 14s env KMI_SERVER_PORT="$PORT" KMI_SERVER_ADDRESS=127.0.0.1 \
    SPRING_DATASOURCE_URL="jdbc:h2:mem:$db;DB_CLOSE_DELAY=-1" KMI_INGESTION_SCHEDULING_ENABLED=false \
    "$@" java -jar "$JAR" > "$log" 2>&1
  code=$?
  if [ "$code" -eq 124 ] && grep -q 'Started KeepMeInformedApplication' "$log"; then
    pass "$name starts normally (valid configuration accepted)"
  else
    fail "$name starts normally" "exit=$code; see $log: $(grep -E 'APPLICATION FAILED|Reason:|Error starting' "$log" | head -3 | tr '\n' ' ')"
  fi
}

echo "keep-me-informed config fail-fast checks (jar: $JAR)"
echo

# ---- BUG-QA-2 fix: malformed LLM base URL + unconfigured llm mode are rejected at startup ----
fail_case "llm-mode-no-config" cfg1 "kmi.review.mode=llm requires kmi.llm.base-url and kmi.llm.model to be configured" \
  KMI_REVIEW_MODE=llm
fail_case "llm-mode-base-only" cfg2 "kmi.review.mode=llm requires kmi.llm.base-url and kmi.llm.model to be configured" \
  KMI_REVIEW_MODE=llm KMI_LLM_BASE_URL=http://127.0.0.1:18092/v1
fail_case "llm-mode-model-only" cfg3 "kmi.review.mode=llm requires kmi.llm.base-url and kmi.llm.model to be configured" \
  KMI_REVIEW_MODE=llm KMI_LLM_MODEL=fake-model
fail_case "llm-mode-empty-base" cfg4 "kmi.review.mode=llm requires kmi.llm.base-url and kmi.llm.model to be configured" \
  KMI_REVIEW_MODE=llm KMI_LLM_BASE_URL= KMI_LLM_MODEL=fake-model
fail_case "malformed-base-auto" cfg5 "kmi.llm.base-url must be blank or an absolute http(s) URL with a host" \
  KMI_REVIEW_MODE=auto KMI_LLM_BASE_URL=not-a-url KMI_LLM_MODEL=fake-model
fail_case "malformed-base-llm" cfg6 "kmi.llm.base-url must be blank or an absolute http(s) URL with a host" \
  KMI_REVIEW_MODE=llm KMI_LLM_BASE_URL=not-a-url KMI_LLM_MODEL=fake-model
fail_case "ftp-base-url" cfg7 "kmi.llm.base-url must be blank or an absolute http(s) URL with a host" \
  KMI_LLM_BASE_URL=ftp://example.com/v1 KMI_LLM_MODEL=fake-model
fail_case "hostless-base-url" cfg8 "kmi.llm.base-url must be blank or an absolute http(s) URL with a host" \
  KMI_LLM_BASE_URL=http:// KMI_LLM_MODEL=fake-model
fail_case "malformed-base-in-heuristic-mode" cfg9 "kmi.llm.base-url must be blank or an absolute http(s) URL with a host" \
  KMI_REVIEW_MODE=heuristic KMI_LLM_BASE_URL=not-a-url KMI_LLM_MODEL=fake-model

# ---- existing validation (env relaxed binding + SPRING_APPLICATION_JSON) ----
fail_case "unknown-review-mode" cfg10 "Failed to bind properties under 'kmi.review.mode'" \
  KMI_REVIEW_MODE=bogus
fail_case "empty-interests" cfg11 "kmi.profile.interests must contain between 1 and 20 interests" \
  KMI_INGESTION_SCHEDULING_ENABLED=false SPRING_APPLICATION_JSON='{"kmi":{"profile":{"interests":[]}}}'
fail_case "overlong-interest" cfg12 "each interest must be at most 60 characters" \
  SPRING_APPLICATION_JSON='{"kmi":{"profile":{"interests":["aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"]}}}'
fail_case "non-http-feed-url" cfg13 "feed URL must start with http:// or https://" \
  SPRING_APPLICATION_JSON='{"kmi":{"ingestion":{"feeds":[{"name":"Bad","url":"ftp://example.com/feed"}]}}}'
fail_case "zero-poll-interval-env" cfg14 "kmi.ingestion durations must be positive (initial-delay may be zero)" \
  KMI_INGESTION_POLL_INTERVAL=0s
fail_case "negative-connect-timeout-env" cfg15 "kmi.ingestion durations must be positive (initial-delay may be zero)" \
  KMI_INGESTION_CONNECT_TIMEOUT=-1s
fail_case "max-items-zero-env" cfg16 "kmi.ingestion.max-items-per-feed must be at least 1" \
  KMI_INGESTION_MAX_ITEMS_PER_FEED=0
fail_case "max-items-101-env" cfg17 "kmi.ingestion.max-items-per-feed must be at most 100" \
  KMI_INGESTION_MAX_ITEMS_PER_FEED=101
fail_case "zero-llm-timeout" cfg18 "kmi.llm.timeout must be positive" \
  SPRING_APPLICATION_JSON='{"kmi":{"llm":{"timeout":"0s"}}}'
fail_case "zero-llm-timeout-env" cfg19 "kmi.llm.timeout must be positive" \
  KMI_LLM_TIMEOUT=0s

# ---- valid configurations must still start ----
start_case "valid-llm-local" cfg20 KMI_REVIEW_MODE=llm KMI_LLM_BASE_URL=http://127.0.0.1:18092/v1 KMI_LLM_MODEL=fake-model
start_case "valid-llm-localhost-hostname" cfg21 KMI_REVIEW_MODE=llm KMI_LLM_BASE_URL=http://localhost:11434/v1 KMI_LLM_MODEL=llama3.1
start_case "auto-base-only" cfg22 KMI_REVIEW_MODE=auto KMI_LLM_BASE_URL=http://127.0.0.1:18092/v1
start_case "heuristic-with-llm-configured" cfg23 KMI_REVIEW_MODE=heuristic KMI_LLM_BASE_URL=http://127.0.0.1:18092/v1 KMI_LLM_MODEL=fake-model
start_case "auto-blank-llm" cfg24 KMI_REVIEW_MODE=auto KMI_LLM_BASE_URL= KMI_LLM_MODEL=

echo
echo "==== config checks: $PASS passed, $FAIL failed ===="
if [ "$FAIL" -ne 0 ]; then echo "FAILED: $FAILED"; exit 1; fi
exit 0
