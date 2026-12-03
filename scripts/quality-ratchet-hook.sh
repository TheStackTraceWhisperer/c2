#!/usr/bin/env bash
set -uo pipefail

REPO_ROOT="$(git rev-parse --show-toplevel)"
cd "$REPO_ROOT" || exit 1

HOOK_INPUT="$(cat || true)"

SHOULD_SKIP="$(
  HOOK_INPUT="$HOOK_INPUT" python3 - <<'PY'
import json
import os
import sys

raw = os.environ.get("HOOK_INPUT", "").strip()
if not raw:
    print("false")
    sys.exit(0)
try:
    data = json.loads(raw)
except Exception:
    print("false")
    sys.exit(0)

reason = data.get("terminationReason", "")
if reason in ("USER_CANCELED", "ERROR"):
    print("true")
else:
    print("false")
PY
)"

if [[ "$SHOULD_SKIP" == "true" ]]; then
  printf '{"decision":"allow"}\n'
  exit 0
fi

RATCHET_OUTPUT=""
if RATCHET_OUTPUT="$(./scripts/quality-ratchet.sh 2>&1)"; then
  printf '{"decision":"allow"}\n'
  exit 0
fi

TAIL_OUTPUT="$(printf '%s\n' "$RATCHET_OUTPUT" | tail -n 25)"
TAIL_OUTPUT="$TAIL_OUTPUT" python3 - <<'PY'
import json
import os

tail = os.environ.get("TAIL_OUTPUT", "").rstrip("\n")
reason = "PMD structural ceiling failed. Refactor before stopping:\n" + tail
print(json.dumps({"decision": "continue", "reason": reason}))
PY
exit 0
