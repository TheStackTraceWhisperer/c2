---
trigger: always_on
---

# Java Structural Quality Ceiling

All newly added or modified `.java` files are gated by `config/pmd-strict.xml` via `scripts/quality-ratchet.sh` and the repository `Stop` hook in `.agents/hooks.json`.

## Hard Caps (Enforced by PMD)

- **Method size (`NcssCount`)**: max **45** NCSS lines per method or constructor.
- **Class size (`NcssCount`)**: max **350** NCSS lines per class.
- **Method count (`TooManyMethods`)**: max **18** non-trivial methods per class.
- **Cognitive complexity (`CognitiveComplexity`)**: max **15** per method.
- **Cohesion (`GodClass`)**: no God classes (high WMC + high ATFD + low TCC).

## How to Stay Under the Ceiling

- **Do NOT suppress PMD rules** (`@SuppressWarnings("PMD...")` or `// NOPMD`) and do NOT weaken `config/pmd-strict.xml`.
- Extract cohesive, single-responsibility collaborators (package-private helpers, pure validators, state trackers, builders/factories, or records) instead of growing existing classes or methods.
- Decompose multi-step procedures into small, named helper methods with shallow nesting and early returns.
- Preserve existing package boundaries and ArchUnit isolation rules when extracting collaborators.
