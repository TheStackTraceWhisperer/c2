# `c2` Code Health & Architecture Visualization Playbook

This playbook reproduces the full code-quality, SOLID/DRY, complexity, coupling, and coverage visualization suite for `c2`. All generated reports live under `target/code-health/` (gitignored so the working tree stays clean).

---

## Prerequisites

| Tool | Required? | Purpose |
| --- | --- | --- |
| JDK 25 (`jdeps`) & `./mvnw` | Yes | Compiled bytecode inspection, PMD/CPD, JaCoCo, SpotBugs, ArchUnit |
| `python3` | Yes | Aggregates XML/git metrics and renders `target/code-health/index.html` |
| Graphviz (`dot`) | Recommended | Renders `jdeps` `.dot` graphs into SVGs (`sudo apt install graphviz`) |
| `node` + Archify CLI | Optional | Generates the interactive Archify Java Code Analysis Atlas |

---

## Quick Start

### 1. Fast Refresh (reuses existing compiled classes & JaCoCo coverage)
```bash
./scripts/run-code-health.sh
```

### 2. Full Fresh Audit (rebuilds, runs all unit tests/ArchUnit/SpotBugs, refreshes JaCoCo)
```bash
./scripts/run-code-health.sh --verify
```

### 3. Skip Archify Atlas (fastest ~15s PMD/CPD/jdeps/dashboard loop while refactoring)
```bash
./scripts/run-code-health.sh --skip-archify
```

### Script Options
- `--verify`: Runs `./mvnw -B verify` first so `target/site/jacoco/jacoco.xml` reflects current tests.
- `--skip-archify`: Skips `archify code-analysis prepare`.
- `--min-tokens <N>`: Overrides PMD CPD duplicate token threshold (default `60`).
- `--out <dir>`: Writes artifacts to a custom directory (default `target/code-health`).

---

## Generated Artifacts

| Artifact | Path | What It Shows |
| --- | --- | --- |
| **Unified Code-Health Dashboard** | `target/code-health/index.html` | Churn × Complexity scatter plot + searchable/filterable PMD, DRY, JaCoCo Risk, and `jdeps` tabs |
| **Archify Interactive Atlas** | `target/code-health/archify/analysis/repo.analysis.html` | Interactive dependency star map, file/function complexity distribution, import cycles, and copyable AI tasks |
| **All-Modules Package Graph** | `target/code-health/deps/all-modules-packages.svg` | Cross-module + intra-module package edges (`Ca`/`Ce`), cyclic packages in red, high fan-in hubs in amber |
| **Per-Module Package Graphs** | `target/code-health/deps/<module>-packages.svg` | Focused intra-module package DAGs for all 10 `catalyst` modules (`game-domain`, `game-protocol`, `ffxi-dat`, `world-simulation`, `mmo-data`, `client-sdk`, `server-modulith`, `mmo-operator`, `client-engine`, `client-desktop`) |
| **JaCoCo Reports** | `<module>/target/site/jacoco/index.html` | Method/branch/line coverage alongside exact JaCoCo Cyclomatic Complexity (`Cxty`) |

---

## Manual Step-by-Step Commands (Reference)

If you want to run or customize any individual stage without `scripts/run-code-health.sh`:

1. **Refresh tests, SpotBugs, ArchUnit, ErrorProne, and JaCoCo XML/HTML**:
   ```bash
   ./mvnw -B verify
   ```
2. **Run full-repo PMD strict ceiling + CPD copy-paste detector across all main Java sources**:
   ```bash
   ./mvnw -B pmd:pmd pmd:cpd -Dpmd.includeTests=false -Dpmd.minimumTokens=60
   ```
   *(Unlike `scripts/quality-ratchet.sh`, which only checks git-modified files against `.mvn/pmd-strict.xml`, `pmd:pmd` inspects every file across all 10 modules so legacy smells remain visible.)*
3. **Run Archify Java Code Analysis**:
   ```bash
   mkdir -p target/code-health/archify
   node ~/.gemini/config/skills/archify/bin/archify.mjs code-analysis prepare . \
     --out target/code-health/archify --language java --locale en
   ```
4. **Generate `jdeps` + Graphviz SVGs + Churn/Complexity HTML dashboard**:
   ```bash
   python3 scripts/code-health-report.py
   ```

---

## How to Interpret & Prioritize Findings

### 1. Churn × Complexity Hotspot Plot (Top Priority Triage)
- **X-axis**: Git commit count touching each `.java` file.
- **Y-axis**: JaCoCo Cyclomatic Complexity across the file.
- **Color**: Red = has `.mvn/pmd-strict.xml` violations; Amber = low coverage (`< 50%`) and complexity `≥ 20`; Green = under the strict PMD ceiling.
- **Rule of thumb**: Target **upper-right red/amber bubbles** first — files that change frequently *and* carry high complexity or low test coverage cause the highest bug and regression drag.

### 2. SOLID & Structural Complexity (PMD Strict Tab)
Tracked rules from `.mvn/pmd-strict.xml`:
- `GodClass` (high WMC + high ATFD + low TCC): split cohesive collaborators/helpers/records instead of accumulating unrelated state or responsibilities.
- `CognitiveComplexity` (> 15 per method): flatten deep nesting with early returns and extracted helpers.
- `NcssCount` (> 45 NCSS/method, > 350 NCSS/class): keep classes/methods small and single-purpose.
- `TooManyMethods` (> 18 non-trivial methods/class): decompose overgrown facades.

### 3. DRY / Copy-Paste Duplication (DRY Tab)
Combines two complementary checks:
- **PMD CPD (`≥ 60` tokens)**: token-level structural copy-paste within each module (ignoring formatting/comments).
- **Normalized Multi-Line Matcher (≥ 8 lines)**: catches exact normalized statement blocks both inside a module and *across* module boundaries (e.g., helper logic shared between `ffxi-dat` and `world-simulation` or `client-engine`).

### 4. Package Coupling & Dependency Cycles (`jdeps` Tab)
- **`Ca` (Afferent Coupling)**: incoming package dependencies (high `Ca` = core dependency hub; keep hubs stable and clean).
- **`Ce` (Efferent Coupling)**: outgoing package dependencies.
- **Instability `I = Ce / (Ca + Ce)`**: `0.0` = purely depended upon, `1.0` = purely dependent on others.
- **Cycles (Red Nodes/Edges)**: Tarjan Strongly Connected Components (`> 1` package). Break cycles by moving shared interfaces/value types down to an acyclic base package or applying Dependency Inversion.

### 5. Coverage × Complexity Risk (`Risk` Tab)
- **`Risk Score = Complexity × (1 - BranchCoverage)`**: highlights non-trivial logic with missing tests (especially important before refactoring a `GodClass` or breaking a package cycle).

---

## Recommended Refactoring Loop

1. Run `./scripts/run-code-health.sh --verify` to establish a baseline snapshot.
2. Pick **one** high-priority item (e.g., break one `jdeps` cycle, extract one high-churn `GodClass`, or consolidate one CPD block).
3. Refactor cleanly following `.agents/rules/java-complexity.md` (no `@SuppressWarnings("PMD...")` or `// NOPMD`).
4. Gate your changes:
   ```bash
   ./scripts/quality-ratchet.sh && ./mvnw -B verify
   ```
5. Re-run `./scripts/run-code-health.sh --skip-archify` (or full `--verify`) and confirm the violation, cycle, or duplicate disappeared from `target/code-health/index.html`.
