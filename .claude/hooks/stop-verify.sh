#!/usr/bin/env bash
# Stop hook: before the agent ends a turn, run scripts/verify.sh if the working tree
# changed since the last green run. If it fails, block the stop and feed the error back.
# After 3 consecutive failed attempts, let the agent stop (so it can't loop forever) and
# warn the human.
set -uo pipefail
cd "$(dirname "$0")/../.."

state_dir=.claude/.verify-state
mkdir -p "$state_dir"
cat >/dev/null   # hook input on stdin is not needed

git rev-parse --git-dir >/dev/null 2>&1 || exit 0

fingerprint=$( { git rev-parse HEAD 2>/dev/null; git status --porcelain; git diff HEAD 2>/dev/null; } | sha256sum | cut -d' ' -f1 )
if [ -f "$state_dir/last-green" ] && [ "$(cat "$state_dir/last-green")" = "$fingerprint" ]; then
  exit 0
fi

log="$state_dir/last-run.log"
if scripts/verify.sh >"$log" 2>&1; then
  echo "$fingerprint" > "$state_dir/last-green"
  rm -f "$state_dir/failures"
  exit 0
fi

failures=$(( $(cat "$state_dir/failures" 2>/dev/null || echo 0) + 1 ))
echo "$failures" > "$state_dir/failures"

python3 - "$log" "$failures" <<'EOF'
import json, sys
log, failures = sys.argv[1], int(sys.argv[2])
tail = open(log, errors="replace").read()[-4000:]
if failures >= 3:
    print(json.dumps({"systemMessage":
        "scripts/verify.sh has failed 3 times in a row; letting the agent stop. "
        "See .claude/.verify-state/last-run.log and docs/blockers.md."}))
else:
    print(json.dumps({"decision": "block", "reason":
        "scripts/verify.sh failed (attempt %d of 3). Fix the cause; do not weaken tests "
        "or checks. If it can't be fixed, record it in docs/blockers.md and mark the "
        "milestone blocked.\n\nLast output:\n%s" % (failures, tail)}))
EOF
[ "$failures" -ge 3 ] && rm -f "$state_dir/failures"
exit 0
