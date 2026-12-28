#!/usr/bin/env bash
# Smoke tests for scripts/release-version.sh (CineraTV YYMMDD-HHMM rules).
set -uo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SCRIPT="$SCRIPT_DIR/release-version.sh"

TMP_ROOT="$(mktemp -d)"
trap 'rm -rf "$TMP_ROOT"' EXIT

PASSED=0
FAILED=0
check() {
  local desc="$1" expected="$2" actual="$3"
  if [ "$expected" = "$actual" ]; then
    PASSED=$((PASSED + 1))
    printf '  ok   %s\n' "$desc"
  else
    FAILED=$((FAILED + 1))
    printf '  FAIL %s (expected [%s], got [%s])\n' "$desc" "$expected" "$actual"
  fi
}

repo="$TMP_ROOT/repo"
mkdir -p "$repo"
git -C "$repo" init -q -b main
git -C "$repo" config user.name "FlowSync CI Test"
git -C "$repo" config user.email "ci-test@example.com"
git -C "$repo" commit -q --allow-empty -m "init"

# Legacy semver tags are ignored when auto-bumping timestamp tags.
git -C "$repo" tag v1.9.2
git -C "$repo" tag v1.8.2

out="$(cd "$repo" && EVENT_NAME=workflow_dispatch NOW_EPOCH=1798445100 bash "$SCRIPT")"
check "auto timestamp ignores semver tags" "$(printf 'version=261228-0805\nversion_code=612280805\ntag=v261228-0805')" "$out"

git -C "$repo" tag v261228-0805
out="$(cd "$repo" && EVENT_NAME=workflow_dispatch NOW_EPOCH=1798445100 bash "$SCRIPT")"
check "auto bump increments same-minute tag" "$(printf 'version=261228-0806\nversion_code=612280806\ntag=v261228-0806')" "$out"

out="$(cd "$repo" && EVENT_NAME=push REF_NAME=v261228-0930 bash "$SCRIPT")"
check "tag push resolves versionCode" "$(printf 'version=261228-0930\nversion_code=612280930\ntag=v261228-0930')" "$out"

if (cd "$repo" && EVENT_NAME=push REF_NAME=v1.9.3 bash "$SCRIPT") >/dev/null 2>&1; then
  check "rejects semver tag on push" "nonzero" "0"
else
  check "rejects semver tag on push" "nonzero" "nonzero"
fi

if (cd "$repo" && EVENT_NAME=push REF_NAME=v421231-2359 bash "$SCRIPT") >/dev/null 2>&1; then
  check "rejects 32-bit versionCode overflow" "nonzero" "0"
else
  check "rejects 32-bit versionCode overflow" "nonzero" "nonzero"
fi

printf 'Passed: %d, Failed: %d\n' "$PASSED" "$FAILED"
[ "$FAILED" -eq 0 ]
