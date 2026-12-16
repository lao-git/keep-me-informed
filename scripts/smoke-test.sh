#!/usr/bin/env bash
# Reproducible live smoke test for keep-me-informed (curl + jq, no extra dependencies).
#
# Usage:
#   scripts/smoke-test.sh [BASE_URL]
#   BASE_URL=http://127.0.0.1:18090 scripts/smoke-test.sh
#
# Default BASE_URL is http://127.0.0.1:8080 (the README quick-start address).
# The script is read-mostly: it triggers one refresh (POST /api/ingestion/run) and one
# re-review pass (POST /api/reviews/rerun); it does not add/remove feeds or change the
# interest profile. Run it against a disposable/QA instance, not a live one you care about.
# Exit code 0 = all checks passed, 1 = at least one check failed.
#
# Covered: health, security/CSP/cache headers, meta, seeded feeds/profile, AC-003 review
# shape, priority/relevance/impact/newest sorting, category/subject/search filtering,
# pagination + counts, article detail, structured 4xx/405 errors, AC-002 ingestion +
# idempotency accounting, re-review, and the cascade-safe link/URL checks.
set -u

BASE_URL="${1:-${BASE_URL:-http://127.0.0.1:8080}}"
BASE_URL="${BASE_URL%/}"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
PASS=0
FAIL=0
FAILED_NAMES=""

need() { command -v "$1" >/dev/null 2>&1 || { echo "smoke-test: missing required tool '$1'" >&2; exit 2; }; }
need curl
need jq

pass() { PASS=$((PASS + 1)); printf 'PASS  %s\n' "$1"; }
fail() { FAIL=$((FAIL + 1)); FAILED_NAMES="${FAILED_NAMES}${FAILED_NAMES:+, }$1"; printf 'FAIL  %s%s\n' "$1" "${2:+  [$2]}"; }
check() { # check NAME JQ_EXPR FILE  (jq -e expression must be true)
  local name="$1" expr="$2" file="$3"
  if jq -e "$expr" "$file" >/dev/null 2>&1; then pass "$name"; else fail "$name" "jq: $expr, body: $(head -c 160 "$file" | tr '\n' ' ')"; fi
}
getj() { # getj PATH OUT [curl args...]  -> body in OUT, prints http code
  local path="$1" out="$2"; shift 2
  curl -sS -m 20 -o "$out" -w '%{http_code}' "$@" "$BASE_URL$path"
}
run_ingestion() { # run_ingestion OUT -> retries briefly while a scheduled refresh holds the 409 lock
  local out="$1" code attempt=0
  while :; do
    code=$(getj /api/ingestion/run "$out" -X POST)
    if [ "$code" != "409" ] || [ "$attempt" -ge 20 ]; then break; fi
    attempt=$((attempt + 1)); sleep 2
  done
  echo "$code"
}

echo "keep-me-informed smoke test against $BASE_URL"
echo

# ---------------------------------------------------------------- 1. health + static
code=$(getj /actuator/health "$TMP/health.json")
[ "$code" = "200" ] && pass "GET /actuator/health -> 200" || fail "GET /actuator/health -> 200" "got $code"
check "health status UP" '.status == "UP"' "$TMP/health.json"

code=$(getj / "$TMP/root.html")
[ "$code" = "200" ] && pass "GET / -> 200" || fail "GET / -> 200" "got $code"
if grep -q 'Keep Me Informed' "$TMP/root.html" && grep -q '/app.js' "$TMP/root.html"; then pass "GET / serves the dashboard shell"; else fail "GET / serves the dashboard shell"; fi

# headers on the dashboard and on API responses
curl -sS -m 20 -D "$TMP/root.headers" -o /dev/null "$BASE_URL/"
curl -sS -m 20 -D "$TMP/api.headers" -o /dev/null "$BASE_URL/api/meta"
hdr() { grep -i "^$1:" "$2" | head -1 | sed 's/^[^:]*:[[:space:]]*//' | tr -d '\r'; }
csp="$(hdr content-security-policy "$TMP/root.headers")"
case "$csp" in
  *"default-src 'self'"*"script-src 'self'"*"style-src 'self'"*"object-src 'none'"*"frame-ancestors 'none'"*)
    if printf '%s' "$csp" | grep -q 'unsafe-inline\|unsafe-eval'; then fail "CSP is strict (no unsafe-inline/unsafe-eval)" "$csp"; else pass "CSP is strict (no unsafe-inline/unsafe-eval)"; fi ;;
  *) fail "CSP present and strict" "$csp" ;;
esac
[ "$(hdr x-content-type-options "$TMP/root.headers")" = "nosniff" ] && pass "X-Content-Type-Options: nosniff" || fail "X-Content-Type-Options: nosniff"
[ "$(hdr x-frame-options "$TMP/root.headers")" = "DENY" ] && pass "X-Frame-Options: DENY" || fail "X-Frame-Options: DENY"
[ "$(hdr referrer-policy "$TMP/root.headers")" = "no-referrer" ] && pass "Referrer-Policy: no-referrer" || fail "Referrer-Policy: no-referrer"
[ -n "$(hdr permissions-policy "$TMP/root.headers")" ] && pass "Permissions-Policy present" || fail "Permissions-Policy present"
[ "$(hdr cross-origin-opener-policy "$TMP/root.headers")" = "same-origin" ] && pass "Cross-Origin-Opener-Policy: same-origin" || fail "Cross-Origin-Opener-Policy: same-origin"
[ "$(hdr cache-control "$TMP/api.headers")" = "no-store" ] && pass "API Cache-Control: no-store" || fail "API Cache-Control: no-store" "$(hdr cache-control "$TMP/api.headers")"

# ---------------------------------------------------------------- 2. meta + profile + feeds
code=$(getj /api/meta "$TMP/meta.json")
[ "$code" = "200" ] && pass "GET /api/meta -> 200" || fail "GET /api/meta -> 200" "got $code"
check "meta has 10 category values in contract order" '[.categories[].value] == ["WORLD","POLITICS","BUSINESS","TECHNOLOGY","SCIENCE","HEALTH","CLIMATE","CULTURE","SPORTS","OTHER"]' "$TMP/meta.json"
check "meta review object + limits" '(.review.mode | IN("auto","heuristic","llm")) and (.review.effectiveEngine | IN("heuristic","llm")) and (.review.llmConfigured | type == "boolean") and .limits.interestsMax == 20 and .limits.interestMaxLength == 60 and .limits.pageSizeMax == 100 and .limits.pageSizeDefault == 30' "$TMP/meta.json"
ENGINE="$(jq -r '.review.effectiveEngine' "$TMP/meta.json")"

code=$(getj /api/profile "$TMP/profile.json")
[ "$code" = "200" ] && pass "GET /api/profile -> 200" || fail "GET /api/profile -> 200" "got $code"
check "profile has 1-20 non-blank interests" '(.interests | length) >= 1 and (.interests | length) <= 20 and ([.interests[] | select((type != "string") or (test("^\\s*$")))] | length) == 0' "$TMP/profile.json"

code=$(getj /api/feeds "$TMP/feeds.json")
[ "$code" = "200" ] && pass "GET /api/feeds -> 200" || fail "GET /api/feeds -> 200" "got $code"
check "seeded default feeds present (BBC/NPR/Ars/Hacker News/Al Jazeera)" '([.feeds[].name] | index("BBC News") != null) and ([.feeds[].name] | index("NPR News") != null) and ([.feeds[].name] | index("Ars Technica") != null) and ([.feeds[].name] | index("Hacker News") != null) and ([.feeds[].name] | index("Al Jazeera") != null)' "$TMP/feeds.json"
check "every feed URL is http(s) and status is ok/error/null" '([.feeds[] | select((.url | test("^https?://") | not))] | length) == 0 and ([.feeds[] | select(.lastFetchStatus != null and (.lastFetchStatus | IN("ok","error") | not))] | length) == 0' "$TMP/feeds.json"

# ---------------------------------------------------------------- 3. reviewed articles: list + shape
code=$(getj '/api/articles?limit=100' "$TMP/all.json")
[ "$code" = "200" ] && pass "GET /api/articles?limit=100 -> 200" || fail "GET /api/articles?limit=100 -> 200" "got $code"
TOTAL="$(jq -r '.total' "$TMP/all.json")"
check "reviewed articles exist and page is filled (total > 0)" '.total > 0 and (.items | length) == ([.total, 100] | min)' "$TMP/all.json"
check "list response shape: items/total/page/limit/hasMore" '(.items | type == "array") and (.total | type == "number") and .page == 0 and .limit == 100 and (.hasMore | type == "boolean")' "$TMP/all.json"
check "AC-003: every article has valid category, 1-5 non-blank subjects, scores 0-100, priority formula" '
  [.items[] | select(
    (.category | IN("WORLD","POLITICS","BUSINESS","TECHNOLOGY","SCIENCE","HEALTH","CLIMATE","CULTURE","SPORTS","OTHER") | not)
    or ((.subjects | length) < 1) or ((.subjects | length) > 5) or ([.subjects[] | select((type != "string") or test("^\\s*$"))] | length) > 0
    or (.relevance | type != "number") or (.relevance < 0) or (.relevance > 100)
    or (.impact | type != "number") or (.impact < 0) or (.impact > 100)
    or (.priority != ((.relevance + .impact + 1) / 2 | floor))
  )] | length == 0' "$TMP/all.json"
check "AC-003: every article has non-blank summary, rationales, engine, reviewedAt, http(s) URL" '
  [.items[] | select(
    ((.summary // "") | test("^\\s*$")) or ((.relevanceRationale // "") | test("^\\s*$")) or ((.impactRationale // "") | test("^\\s*$"))
    or ((.engine // "") == "") or (.reviewedAt == null) or ((.url // "") | test("^https?://") | not) or ((.title // "") | test("^\\s*$")) or ((.source // "") | test("^\\s*$"))
  )] | length == 0' "$TMP/all.json"
check "default order is priority descending" '([.items[].priority]) as $p | ([range(1; ($p|length)) | select($p[.] > $p[. - 1])] | length) == 0' "$TMP/all.json"
check "priority tie-break: publishedAt desc, then id desc" '
  . as $root | [range(1; (.items|length)) | select($root.items[.].priority == $root.items[. - 1].priority) |
    select((($root.items[. - 1].publishedAt // "~") < ($root.items[.].publishedAt // "~")) or
      ((($root.items[. - 1].publishedAt // "~") == ($root.items[.].publishedAt // "~")) and ($root.items[. - 1].id < $root.items[.].id)))] | length == 0' "$TMP/all.json"

jq -c '.items[0] | {id,title,source,category,subjects,relevance,impact,priority,engine,model,publishedAt,reviewedAt}' "$TMP/all.json" > "$TMP/sample.json"

# ---------------------------------------------------------------- 4. sorting
for s in relevance impact; do
  code=$(getj "/api/articles?limit=100&sort=$s" "$TMP/sort-$s.json")
  if [ "$code" = "200" ] && jq -e --arg k "$s" '([.items[][$k]]) as $v | ([range(1; ($v|length)) | select($v[.] > $v[. - 1])] | length) == 0' "$TMP/sort-$s.json" >/dev/null 2>&1; then
    pass "sort=$s is descending"
  else
    fail "sort=$s is descending" "http=$code"
  fi
done
code=$(getj '/api/articles?limit=100&sort=newest' "$TMP/sort-newest.json")
if [ "$code" = "200" ] && jq -e '([.items[] | (.publishedAt // "9999")]) as $d | ([range(1; ($d|length)) | select($d[.] > $d[. - 1])] | length) == 0' "$TMP/sort-newest.json" >/dev/null 2>&1; then
  pass "sort=newest is publishedAt descending (nulls last)"
else
  fail "sort=newest is publishedAt descending (nulls last)" "http=$code"
fi
code=$(getj '/api/articles?sort=bogus' "$TMP/bad-sort.json")
[ "$code" = "400" ] && pass "invalid sort -> 400" || fail "invalid sort -> 400" "got $code"

# ---------------------------------------------------------------- 5. filters + search
code=$(getj '/api/articles?limit=100&category=TECHNOLOGY' "$TMP/cat.json")
if [ "$code" = "200" ] && jq -e '[.items[] | select(.category != "TECHNOLOGY")] | length == 0' "$TMP/cat.json" >/dev/null 2>&1; then
  CAT_TOTAL="$(jq -r '.total' "$TMP/cat.json")"
  FULL_CAT="$(jq -r '[.items[] | select(.category == "TECHNOLOGY")] | length' "$TMP/all.json")"
  if [ "$CAT_TOTAL" = "$FULL_CAT" ]; then pass "category=TECHNOLOGY filter counts match ($CAT_TOTAL)"; else fail "category=TECHNOLOGY filter counts match" "filtered=$CAT_TOTAL expected=$FULL_CAT"; fi
else
  fail "category=TECHNOLOGY filter" "http=$code"
fi
code=$(getj '/api/articles?category=NOT_A_CATEGORY' "$TMP/bad-cat.json")
[ "$code" = "400" ] && jq -e '.code == "invalid_category" and (.message | test("TECHNOLOGY"))' "$TMP/bad-cat.json" >/dev/null 2>&1 && pass "unknown category -> 400 invalid_category" || fail "unknown category -> 400 invalid_category" "http=$code"

SUBJ="$(jq -r '.items[0].subjects[0]' "$TMP/all.json")"
code=$(getj "/api/articles?limit=100&subject=$(jq -rn --arg s "$SUBJ" '$s|@uri')" "$TMP/subj.json")
if [ "$code" = "200" ] && jq -e --arg s "$SUBJ" '[.items[] | select(([.subjects[] | ascii_downcase] | index($s | ascii_downcase)) == null)] | length == 0' "$TMP/subj.json" >/dev/null 2>&1; then
  SUBJ_TOTAL="$(jq -r '.total' "$TMP/subj.json")"
  FULL_SUBJ="$(jq -r --arg s "$SUBJ" '[.items[] | select(([.subjects[] | ascii_downcase] | index($s | ascii_downcase)) != null)] | length' "$TMP/all.json")"
  if [ "$SUBJ_TOTAL" = "$FULL_SUBJ" ]; then pass "subject filter exact/case-insensitive ($SUBJ, total=$SUBJ_TOTAL)"; else fail "subject filter total matches" "filtered=$SUBJ_TOTAL expected=$FULL_SUBJ"; fi
else
  fail "subject filter exact/case-insensitive ($SUBJ)" "http=$code"
fi
TOP_ID="$(jq -r '.items[0].id' "$TMP/all.json")"
TOP_SOURCE="$(jq -r '.items[0].source' "$TMP/all.json")"
QT="$(printf '%s' "$TOP_SOURCE" | awk '{print (length($1) >= 4 ? $1 : $0)}')"
code=$(getj "/api/articles?limit=100&q=$(jq -rn --arg s "$QT" '$s|@uri')" "$TMP/search.json")
if [ "$code" = "200" ] && jq -e --argjson id "$TOP_ID" '[.items[].id] | index($id) != null' "$TMP/search.json" >/dev/null 2>&1; then
  pass "search q=\"$QT\" finds the top story (total=$(jq -r '.total' "$TMP/search.json"))"
else
  fail "search q=\"$QT\" finds the top story" "http=$code"
fi
code=$(getj '/api/articles?q=zzzznotfound' "$TMP/search-none.json")
[ "$code" = "200" ] && jq -e '.total == 0 and (.items | length) == 0 and .hasMore == false' "$TMP/search-none.json" >/dev/null 2>&1 && pass "no-match search -> 200 with 0 items" || fail "no-match search -> 200 with 0 items" "http=$code"

# ---------------------------------------------------------------- 6. pagination
code=$(getj '/api/articles?limit=5&page=0' "$TMP/p0.json")
code1=$(getj '/api/articles?limit=5&page=1' "$TMP/p1.json")
if [ "$code" = "200" ] && [ "$code1" = "200" ] && jq -e --slurpfile p1 "$TMP/p1.json" '(.items | length) == 5 and .total == $p1[0].total and .hasMore == true and ([.items[].id] - [$p1[0].items[].id] | length) == 5' "$TMP/p0.json" >/dev/null 2>&1; then
  pass "pagination: pages 0/1 each 5 items, disjoint, same total ($TOTAL)"
else
  fail "pagination: pages 0/1 each 5 items, disjoint, same total" "http=$code/$code1"
fi
code=$(getj '/api/articles?limit=5&page=9999' "$TMP/pfar.json")
[ "$code" = "200" ] && jq -e '.items == [] and .hasMore == false and .total > 0' "$TMP/pfar.json" >/dev/null 2>&1 && pass "page past end -> empty items, hasMore=false, total intact" || fail "page past end -> empty items, hasMore=false, total intact" "http=$code"
for q in 'limit=0' 'limit=101' 'limit=abc' 'page=-1' 'page=abc'; do
  code=$(getj "/api/articles?$q" "$TMP/bad.json")
  [ "$code" = "400" ] && jq -e '(.code | IN("invalid_pagination","invalid_parameter")) and (.message | length > 0)' "$TMP/bad.json" >/dev/null 2>&1 && pass "invalid pagination '$q' -> 400" || fail "invalid pagination '$q' -> 400" "got $code: $(head -c 100 "$TMP/bad.json")"
done

# ---------------------------------------------------------------- 7. detail + structured errors
code=$(getj "/api/articles/$TOP_ID" "$TMP/detail.json")
if [ "$code" = "200" ] && jq -e --slurpfile a "$TMP/all.json" '.id == $a[0].items[0].id and .title == $a[0].items[0].title' "$TMP/detail.json" >/dev/null 2>&1; then pass "GET /api/articles/{id} matches list record"; else fail "GET /api/articles/{id} matches list record" "http=$code"; fi
code=$(getj '/api/articles/999999999' "$TMP/missing.json")
[ "$code" = "404" ] && jq -e '.code == "article_not_found"' "$TMP/missing.json" >/dev/null 2>&1 && pass "missing article -> 404 article_not_found" || fail "missing article -> 404 article_not_found" "http=$code"

expect_err() { # expect_err NAME PATH EXPECTED_STATUS EXPECTED_CODE [curl args...]
  local name="$1" path="$2" want="$3" wantcode="$4"; shift 4
  local code out="$TMP/err.json"
  code=$(curl -sS -m 20 -o "$out" -w '%{http_code}' "$@" "$BASE_URL$path")
  if [ "$code" = "$want" ] && jq -e --arg c "$wantcode" '.code == $c and (.message | type == "string" and length > 0) and (keys | sort) == ["code","message"]' "$out" >/dev/null 2>&1; then
    pass "$name -> $want $wantcode"
  else
    fail "$name -> $want $wantcode" "got $code: $(head -c 120 "$out" | tr '\n' ' ')"
  fi
}
expect_err "POST /api/feeds malformed JSON" /api/feeds 400 malformed_request -X POST -H 'Content-Type: application/json' --data '{"name":'
expect_err "POST /api/feeds non-http URL" /api/feeds 400 invalid_feed -X POST -H 'Content-Type: application/json' --data '{"name":"FTP","url":"ftp://example.com/feed"}'
expect_err "POST /api/feeds javascript URL" /api/feeds 400 invalid_feed -X POST -H 'Content-Type: application/json' --data '{"name":"JS","url":"javascript:alert(1)"}'
expect_err "POST /api/feeds blank name" /api/feeds 400 invalid_feed -X POST -H 'Content-Type: application/json' --data '{"name":"  ","url":"https://example.com/feed.xml"}'
expect_err "POST /api/feeds duplicate URL" /api/feeds 409 feed_already_exists -X POST -H 'Content-Type: application/json' --data '{"name":"Duplicate BBC","url":"https://feeds.bbci.co.uk/news/rss.xml"}'
expect_err "DELETE missing feed" /api/feeds/999999999 404 feed_not_found -X DELETE
expect_err "DELETE /api/articles (wrong method)" /api/articles 405 method_not_allowed -X DELETE
expect_err "PUT /api/profile empty interests" /api/profile 400 invalid_interests -X PUT -H 'Content-Type: application/json' --data '{"interests":[]}'
expect_err "PUT /api/profile 61-char interest" /api/profile 400 invalid_interests -X PUT -H 'Content-Type: application/json' --data "{\"interests\":[\"$(printf 'x%.0s' $(seq 1 61))\"]}"
expect_err "GET /api/does-not-exist" /api/does-not-exist 404 not_found
code=$(getj /api/feeds "$TMP/feeds-after.json")
jq -e --slurpfile before "$TMP/feeds.json" '.feeds | length == ($before[0].feeds | length)' "$TMP/feeds-after.json" >/dev/null 2>&1 && pass "rejected feed creates left no partial rows" || fail "rejected feed creates left no partial rows"
code=$(getj /api/profile "$TMP/profile-after.json")
jq -e --slurpfile before "$TMP/profile.json" '.interests == $before[0].interests and .updatedAt == $before[0].updatedAt' "$TMP/profile-after.json" >/dev/null 2>&1 && pass "rejected profile updates left the profile untouched" || fail "rejected profile updates left the profile untouched"

# ---------------------------------------------------------------- 8. ingestion + idempotency accounting + re-review
BEFORE="$TOTAL"
code=$(run_ingestion "$TMP/run.json")
if [ "$code" = "200" ]; then pass "POST /api/ingestion/run -> 200"; else fail "POST /api/ingestion/run -> 200" "got $code: $(head -c 160 "$TMP/run.json")"; fi
check "run report shape (ingestion + review counters + failures)" '
  (.ingestion.feedsAttempted | type == "number") and (.ingestion.feedsSucceeded | type == "number") and (.ingestion.feedsFailed | type == "number")
  and (.ingestion.itemsFetched | type == "number") and (.ingestion.newArticles | type == "number") and (.ingestion.failures | type == "array")
  and (.review.attempted | type == "number") and (.review.reviewed | type == "number") and (.review.failed | type == "number") and (.review.fallbackUsed | type == "number")
  and (.ingestion.feedsAttempted == (.ingestion.feedsSucceeded + .ingestion.feedsFailed))' "$TMP/run.json"
check "per-feed failure isolation: failure entries are well formed and counted" '(.ingestion.failures | length) == .ingestion.feedsFailed and ([.ingestion.failures[] | select((.feed | type != "string") or (.message | type != "string") or (.url | test("^https?://") | not))] | length) == 0' "$TMP/run.json"
code=$(getj '/api/articles?limit=1' "$TMP/after-run.json")
AFTER="$(jq -r '.total' "$TMP/after-run.json")"
NEW="$(jq -r '.ingestion.newArticles' "$TMP/run.json")"
if [ "$AFTER" -eq $((BEFORE + NEW)) ] 2>/dev/null; then
  pass "ingestion accounting: total grew by exactly newArticles ($BEFORE + $NEW = $AFTER; no duplicates)"
else
  fail "ingestion accounting: total grew by exactly newArticles" "before=$BEFORE new=$NEW after=$AFTER"
fi
if [ "$ENGINE" = "heuristic" ]; then
  if jq -e '.review.failed == 0 and .review.fallbackUsed == 0 and .review.reviewed >= .ingestion.newArticles' "$TMP/run.json" >/dev/null 2>&1; then
    pass "review pass: no failures or fallbacks in heuristic mode"
  else
    fail "review pass: no failures or fallbacks in heuristic mode" "$(jq -c '.review' "$TMP/run.json")"
  fi
fi

# second refresh right away must be idempotent (no new articles for the same feeds)
code=$(run_ingestion "$TMP/run2.json")
code2=$(getj '/api/articles?limit=1' "$TMP/after-run2.json")
AFTER2="$(jq -r '.total' "$TMP/after-run2.json")"
NEW2="$(jq -r '.ingestion.newArticles' "$TMP/run2.json")"
if [ "$code" = "200" ] && [ "$AFTER2" -eq $((AFTER + NEW2)) ] 2>/dev/null; then
  pass "second refresh is idempotent for existing items (newArticles=$NEW2, total $AFTER + $NEW2 = $AFTER2)"
else
  fail "second refresh is idempotent for existing items" "http=$code after=$AFTER new=$NEW2 after2=$AFTER2"
fi

# re-review every stored article
code=$(getj /api/reviews/rerun "$TMP/rerun.json" -X POST)
if [ "$code" = "200" ]; then
  pass "POST /api/reviews/rerun -> 200"
  if [ "$ENGINE" = "heuristic" ]; then
    if jq -e --argjson total "$AFTER2" '.attempted == $total and .reviewed == $total and .failed == 0 and .fallbackUsed == 0' "$TMP/rerun.json" >/dev/null 2>&1; then
      pass "re-review covered all $AFTER2 stored stories with no failures"
    else
      fail "re-review covered all stored stories" "total=$AFTER2 review=$(jq -c . "$TMP/rerun.json")"
    fi
  else
    jq -e '.attempted >= 0 and .reviewed >= 0 and .failed >= 0' "$TMP/rerun.json" >/dev/null 2>&1 && pass "re-review returned a review report (non-heuristic engine)" || fail "re-review returned a review report"
  fi
else
  fail "POST /api/reviews/rerun -> 200" "got $code: $(head -c 160 "$TMP/rerun.json")"
fi

# list is still healthy after the passes
code=$(getj '/api/articles?limit=30' "$TMP/final.json")
if [ "$code" = "200" ] && jq -e --argjson total "$AFTER2" '.total == $total and (.items | length) == ([$total, 30] | min)' "$TMP/final.json" >/dev/null 2>&1; then
  pass "article list healthy after refresh + re-review (total=$AFTER2)"
else
  fail "article list healthy after refresh + re-review" "http=$code body=$(head -c 120 "$TMP/final.json")"
fi

echo
echo "sample top story: $(cat "$TMP/sample.json")"
echo
echo "==== smoke result: $PASS passed, $FAIL failed ===="
if [ "$FAIL" -ne 0 ]; then
  echo "FAILED: $FAILED_NAMES"
  exit 1
fi
exit 0
