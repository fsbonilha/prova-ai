#!/usr/bin/env bash
# Single source of truth for "is the project green?".
# Used by the agent, the Stop hook (.claude/hooks/stop-verify.sh) and CI.
# Every gate either runs or fails loudly: nothing here is skipped silently once it applies.
set -euo pipefail
cd "$(dirname "$0")/.."

fail() { echo "verify: FAIL - $*" >&2; exit 1; }

git rev-parse --git-dir >/dev/null 2>&1 || fail "not a git repository"

# 1. Secrets must never be tracked: neither secret files nor key material inside files.
tracked_secrets=$(git ls-files | grep -E '(^|/)local\.properties$|\.jks$|\.keystore$|\.env$' || true)
[ -z "$tracked_secrets" ] || fail "secret-like files are tracked: $tracked_secrets"

# Key material in tracked text (code, resources, build files, test fixtures). This script is
# excluded because it contains the patterns. Test fixtures must use short, obviously fake keys.
secret_hits=$(git grep -n -I -E \
    -e 'buildConfigField\(.*(KEY|TOKEN|SECRET)' \
    -e 'Bearer [A-Za-z0-9._~+/=-]{24,}' \
    -e 'PIXELAPI_KEY[[:space:]]*[=:][[:space:]]*["'"'"']?[A-Za-z0-9]' \
    -- . ':!scripts/verify.sh' || true)
[ -z "$secret_hits" ] || fail "possible API key in tracked files (CLAUDE.md security rules):
$secret_hits"

# 2. Gradle checks. Skipped only while no Gradle build file is tracked (before M1).
#    Once one is, a missing or non-executable wrapper is a failure, not a skip.
if [ -z "$(git ls-files '*.kts')" ]; then
  echo "verify: no Gradle project yet (M1 not done) - skipping build checks"
  echo "verify: OK"
  exit 0
fi
[ -x ./gradlew ] || fail "Gradle build files are tracked but ./gradlew is missing or not executable"

./gradlew --console=plain check

# 3. Screenshot tests. Required as soon as any Compose @Preview exists (CLAUDE.md: every
#    preview has a screenshot test). If the task is missing, Gradle fails loudly.
if git grep -q -E '@Preview\b' -- '*.kt'; then
  ./gradlew --console=plain verifyRoborazziDebug
fi

echo "verify: OK"
