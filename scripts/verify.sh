#!/usr/bin/env bash
# Single source of truth for "is the project green?".
# Used by the agent, the Stop hook (.claude/hooks/stop-verify.sh) and CI.
set -euo pipefail
cd "$(dirname "$0")/.."

fail() { echo "verify: FAIL - $*" >&2; exit 1; }

# 1. Secrets must never be tracked.
if git rev-parse --git-dir >/dev/null 2>&1; then
  tracked_secrets=$(git ls-files | grep -E '(^|/)local\.properties$|\.jks$|\.keystore$|\.env$' || true)
  [ -z "$tracked_secrets" ] || fail "secret-like files are tracked: $tracked_secrets"
fi

# 2. Gradle checks (skipped until M1 creates the project).
if [ ! -x ./gradlew ]; then
  echo "verify: no Gradle project yet (M1 not done) - skipping build checks"
  exit 0
fi

./gradlew --console=plain check

# 3. Screenshot tests, once M8 adds Roborazzi.
if ./gradlew --console=plain -q tasks --all 2>/dev/null | grep -q '^verifyRoborazziDebug'; then
  ./gradlew --console=plain verifyRoborazziDebug
fi

echo "verify: OK"
