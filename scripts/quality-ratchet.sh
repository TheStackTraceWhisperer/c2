#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(git rev-parse --show-toplevel)"
cd "$REPO_ROOT"

RULESET="$REPO_ROOT/.mvn/pmd-strict.xml"
MODULES=(
  game-domain
  game-protocol
  ffxi-dat
  ffxi-patch
  world-simulation
  mmo-data
  client-sdk
  server-modulith
  mmo-operator
  client-engine
  client-desktop
)

mapfile -t CHANGED_JAVA_FILES < <(
  {
    git diff --name-only --diff-filter=ACM HEAD -- '*.java'
    git ls-files --others --exclude-standard -- '*.java'
  } | sort -u | while IFS= read -r path; do
    if [[ -n "$path" && -f "$path" ]]; then
      printf '%s\n' "$path"
    fi
  done
)

if [[ ${#CHANGED_JAVA_FILES[@]} -eq 0 ]]; then
  exit 0
fi

declare -A MAIN_FILES_BY_MODULE=()
declare -A TEST_FILES_BY_MODULE=()

for file in "${CHANGED_JAVA_FILES[@]}"; do
  for module in "${MODULES[@]}"; do
    main_prefix="${module}/src/main/java/"
    test_prefix="${module}/src/test/java/"
    if [[ "$file" == "${main_prefix}"* ]]; then
      rel="${file#"$main_prefix"}"
      MAIN_FILES_BY_MODULE["$module"]+="${MAIN_FILES_BY_MODULE[$module]:+,}${rel}"
      break
    elif [[ "$file" == "${test_prefix}"* ]]; then
      rel="${file#"$test_prefix"}"
      TEST_FILES_BY_MODULE["$module"]+="${TEST_FILES_BY_MODULE[$module]:+,}${rel}"
      break
    fi
  done
done

print_pmd_violations() {
  local report_file="$1"
  if [[ ! -f "$report_file" ]]; then
    return 0
  fi
  python3 - "$report_file" "$REPO_ROOT" <<'PY'
import os
import sys
import xml.etree.ElementTree as ET

report_path, repo_root = sys.argv[1], sys.argv[2]
try:
    root = ET.parse(report_path).getroot()
except Exception:
    sys.exit(0)

ns = {"pmd": "http://pmd.sourceforge.net/report/2.0.0"}
for file_el in root.findall("pmd:file", ns):
    fname = file_el.attrib.get("name", "")
    if fname.startswith(repo_root + os.sep):
        fname = fname[len(repo_root) + 1:]
    for v in file_el.findall("pmd:violation", ns):
        line = v.attrib.get("beginline", "?")
        rule = v.attrib.get("rule", "?")
        msg = " ".join((v.text or "").split())
        print(f"PMD Violation: {fname}:{line} [{rule}] {msg}")
PY
}

status=0

for module in "${MODULES[@]}"; do
  main_includes="${MAIN_FILES_BY_MODULE[$module]:-}"
  test_includes="${TEST_FILES_BY_MODULE[$module]:-}"

  if [[ -n "$main_includes" ]]; then
    if ! ./mvnw -B -q -pl "$module" pmd:check \
      -Dpmd.rulesets="$RULESET" \
      -Dpmd.includeTests=false \
      -Dpmd.includes="$main_includes"; then
      print_pmd_violations "$REPO_ROOT/$module/target/pmd.xml" >&2
      status=1
    fi
  fi

  if [[ -n "$test_includes" ]]; then
    if ! ./mvnw -B -q -pl "$module" pmd:check \
      -Dpmd.rulesets="$RULESET" \
      -Dpmd.includeTests=true \
      -Dpmd.excludeRoot="$REPO_ROOT/$module/src/main/java" \
      -Dpmd.includes="$test_includes"; then
      print_pmd_violations "$REPO_ROOT/$module/target/pmd.xml" >&2
      status=1
    fi
  fi
done

exit "$status"
