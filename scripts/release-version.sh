#!/usr/bin/env bash
# Resolve the release version, versionCode and tag for Android Release CI.
# Follows the CineraTV release versioning rules (YYMMDD-HHMM in UTC).
#
# Inputs (environment):
#   EVENT_NAME     "push" (tag push) or "workflow_dispatch". When unset it is
#                  inferred from REF_NAME / INPUT_VERSION.
#   REF_NAME       Tag name for a tag push, for example v261228-0805.
#   INPUT_VERSION  Optional custom version for workflow_dispatch; a leading "v"
#                  is accepted.
#   GITHUB_OUTPUT  When set, version/version_code/tag are appended as key=value
#                  lines (the GitHub Actions step-output protocol).
#   NOW_EPOCH      Test hook: override the current UTC epoch in seconds.
#                  Defaults to `date -u +%s`.
#
# Outputs: version, version_code and tag are printed to stdout as key=value
# lines and, when GITHUB_OUTPUT is set, appended to that file. Errors go to
# stderr as GitHub Actions ::error:: annotations and exit non-zero.
#
# Versions are YYMMDD-HHMM in UTC. versionCode is (YY-20)MMDDHHMM, so
# 261228-0805 becomes 612280805. Two-digit years below 20 are rejected.

set -euo pipefail

fail() {
  echo "::error::$*" >&2
  exit 1
}

EVENT_NAME="${EVENT_NAME:-}"
REF_NAME="${REF_NAME:-}"
INPUT_VERSION="${INPUT_VERSION:-}"
if [ -z "$EVENT_NAME" ]; then
  if [ -n "$REF_NAME" ]; then
    EVENT_NAME="push"
  elif [ -n "$INPUT_VERSION" ]; then
    EVENT_NAME="workflow_dispatch"
  else
    EVENT_NAME="push"
  fi
fi

case "$EVENT_NAME" in
  push | workflow_dispatch) ;;
  *) fail "Unsupported EVENT_NAME '$EVENT_NAME' (expected 'push' or 'workflow_dispatch')" ;;
esac

VERSION_RE='^[0-9]{6}-[0-9]{4}$'

if [ "$EVENT_NAME" = "workflow_dispatch" ]; then
  VERSION="${INPUT_VERSION#v}"
  if [ -z "$VERSION" ]; then
    # Start from the current UTC minute, then bump past the newest YYMMDD-HHMM
    # tag so back-to-back manual runs stay monotonic.
    if ! git rev-parse --git-dir >/dev/null 2>&1; then
      fail "Cannot pick an automatic version outside a git repository (needed to inspect existing release tags)"
    fi
    EPOCH="${NOW_EPOCH:-$(date -u +%s)}"
    if ! [[ "$EPOCH" =~ ^[0-9]+$ ]]; then
      fail "NOW_EPOCH must be a Unix timestamp in seconds, got '$EPOCH'"
    fi
    # Tags are fixed-width YYMMDD-HHMM, so lexicographic order is chronological.
    LATEST="$(git tag -l 'v[0-9][0-9][0-9][0-9][0-9][0-9]-[0-9][0-9][0-9][0-9]' |
      sed '/^$/d' | sort | tail -n 1)"
    if [ -n "$LATEST" ]; then
      LATEST_EPOCH="$(date -u -d "20${LATEST:1:6} ${LATEST:8:2}:${LATEST:10:2}" +%s)" ||
        fail "Could not parse existing release tag '$LATEST'"
      if [ "$EPOCH" -le "$LATEST_EPOCH" ]; then
        EPOCH=$((LATEST_EPOCH + 60))
      fi
    fi
    VERSION="$(date -u -d "@$EPOCH" +%y%m%d-%H%M)"
    # Also step past any older tag that happens to match the computed minute
    # (for example tags pushed out of order), so a manual run never reuses one.
    while git rev-parse -q --verify "refs/tags/v${VERSION}" >/dev/null; do
      EPOCH=$((EPOCH + 60))
      VERSION="$(date -u -d "@$EPOCH" +%y%m%d-%H%M)"
    done
  fi
else
  VERSION="${REF_NAME#v}"
fi

if ! [[ "$VERSION" =~ $VERSION_RE ]]; then
  fail "Version '$VERSION' must be YYMMDD-HHMM (for example 261228-0805)"
fi

YY="${VERSION:0:2}"
MMDD="${VERSION:2:4}"
HHMM="${VERSION:7:4}"
if [ "$((10#$YY))" -lt 20 ]; then
  fail "Version '$VERSION' must use a two-digit year of 20 or later"
fi
VERSION_CODE="$(( (10#$YY - 20) * 100000000 + 10#$MMDD * 10000 + 10#$HHMM ))"
# Android versionCode is a 32-bit signed int; YY=41 is the last year that fits.
if [ "$VERSION_CODE" -gt 2147483647 ]; then
  fail "Version '$VERSION' produces versionCode $VERSION_CODE, which exceeds Android's 32-bit limit (2147483647)"
fi

TAG="v${VERSION}"
if [ "$EVENT_NAME" = "workflow_dispatch" ] &&
  git rev-parse -q --verify "refs/tags/$TAG" >/dev/null; then
  fail "Tag $TAG already exists; use another custom_version"
fi

OUTPUT="$(printf 'version=%s\nversion_code=%s\ntag=%s' "$VERSION" "$VERSION_CODE" "$TAG")"
printf '%s\n' "$OUTPUT"
if [ -n "${GITHUB_OUTPUT:-}" ]; then
  printf '%s\n' "$OUTPUT" >> "$GITHUB_OUTPUT"
fi
