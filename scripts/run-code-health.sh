#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(git rev-parse --show-toplevel)"
cd "$REPO_ROOT"

RUN_VERIFY=0
SKIP_ARCHIFY=0
MIN_TOKENS=60
OUT_DIR="$REPO_ROOT/target/code-health"

usage() {
  cat <<'EOF'
Usage: scripts/run-code-health.sh [options]

Generates the full c2 code-health visualization suite under target/code-health/:
  - Full-repo PMD structural smells + PMD CPD duplication reports
  - Archify Java Code Analysis interactive HTML Atlas (if available)
  - jdeps + Graphviz package dependency SVGs and Tarjan cycle detection
  - Unified Churn x Complexity HTML dashboard (target/code-health/index.html)

Options:
  --verify          Run './mvnw -B verify' first to compile classes and refresh JaCoCo XMLs
  --skip-archify    Skip Archify Code Analysis HTML generation
  --min-tokens <N>  PMD CPD minimum token threshold (default: 60)
  --out <dir>       Output directory (default: target/code-health)
  -h, --help        Show this help message
EOF
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --verify)
      RUN_VERIFY=1
      shift
      ;;
    --skip-archify)
      SKIP_ARCHIFY=1
      shift
      ;;
    --min-tokens)
      MIN_TOKENS="${2:?Missing value for --min-tokens}"
      shift 2
      ;;
    --out)
      OUT_DIR="${2:?Missing value for --out}"
      shift 2
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "Unknown option: $1" >&2
      usage >&2
      exit 1
      ;;
  esac
done

case "$OUT_DIR" in
  /*) ;;
  *) OUT_DIR="$REPO_ROOT/$OUT_DIR" ;;
esac

mkdir -p "$OUT_DIR/deps"

if [[ "$RUN_VERIFY" -eq 1 ]]; then
  echo "[1/4] Running full Maven verify (compiling classes, running tests, refreshing JaCoCo)..."
  ./mvnw -B verify
else
  missing_classes=0
  for mod in game-domain game-protocol ffxi-dat world-simulation mmo-data client-sdk server-modulith mmo-operator client-engine client-desktop; do
    if [[ ! -d "$REPO_ROOT/$mod/target/classes" ]]; then
      missing_classes=1
      break
    fi
  done
  if [[ "$missing_classes" -eq 1 ]]; then
    echo "[1/4] Compiled classes missing; running './mvnw -B test-compile'..."
    ./mvnw -B test-compile
  else
    echo "[1/4] Reusing existing compiled classes and JaCoCo XMLs (pass --verify to refresh tests/coverage)."
  fi
fi

echo "[2/4] Running full-repo PMD structural scan and CPD duplication scan (minTokens=$MIN_TOKENS)..."
./mvnw -B pmd:pmd pmd:cpd -Dpmd.includeTests=false -Dpmd.minimumTokens="$MIN_TOKENS"

if [[ "$SKIP_ARCHIFY" -eq 0 ]]; then
  ARCHIFY_BIN="${ARCHIFY_BIN:-$HOME/.gemini/config/skills/archify/bin/archify.mjs}"
  if command -v node >/dev/null 2>&1 && [[ -f "$ARCHIFY_BIN" ]]; then
    echo "[3/4] Running Archify Java Code Analysis..."
    mkdir -p "$OUT_DIR/archify"
    node "$ARCHIFY_BIN" code-analysis prepare "$REPO_ROOT" \
      --out "$OUT_DIR/archify" --language java --locale en
  else
    echo "[3/4] Skipping Archify (node or $ARCHIFY_BIN not found)."
  fi
else
  echo "[3/4] Skipping Archify (--skip-archify requested)."
fi

echo "[4/4] Building jdeps package SVGs and unified code-health HTML dashboard..."
python3 "$REPO_ROOT/scripts/code-health-report.py" \
  --repo-root "$REPO_ROOT" \
  --out-dir "$OUT_DIR"

echo ""
echo "Code-health artifacts ready:"
echo "  Dashboard: $OUT_DIR/index.html"
if [[ -f "$OUT_DIR/archify/analysis/repo.analysis.html" ]]; then
  echo "  Archify:   $OUT_DIR/archify/analysis/repo.analysis.html"
fi
echo "  Graphs:    $OUT_DIR/deps/all-modules-packages.svg"
