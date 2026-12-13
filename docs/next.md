Configure Maven build guardrails in this multi-module repository (parent pom.xml and module POMs as needed). Do NOT add Spotless or any code formatter, and do NOT modify existing application logic unless fixing a genuine compile-time bug caught by these tools (document any such fix).

Implement the following in order:

1. Maven Enforcer (maven-enforcer-plugin, bound to validate):
   - Enforce `requirePluginVersions`, `requireUpperBoundDeps`, and `banDuplicateClasses` (via `org.codehaus.mojo:extra-enforcer-rules`).
   - Resolve any dependency conflicts in `<dependencyManagement>` in the parent pom.xml rather than disabling the rules.

2. Error Prone + NullAway + JSpecify:
   - Add `org.jspecify:jspecify` to parent `<dependencyManagement>` and make it available to modules.
   - Configure `maven-compiler-plugin` with `<fork>true</fork>`, the required `--add-exports` / `--add-opens` compilerArgs for Error Prone on this repo's JDK version, and `<annotationProcessorPaths>` containing:
     a) Existing Lombok processor (preserve current version and lombok.config behavior)
     b) `com.google.errorprone:error_prone_core`
     c) `com.uber.nullaway:nullaway`
   - Configure Error Prone compiler args:
     - `-XDcompilePolicy=simple`
     - `-Xplugin:ErrorProne -Xep:NullAway:ERROR -XepOpt:NullAway:JSpecifyMode=true -XepOpt:NullAway:OnlyNullMarked=true`
   - Keep `OnlyNullMarked=true` so nullability is enforced strictly on any package annotated with `@org.jspecify.annotations.NullMarked` without breaking unannotated legacy packages.

3. SpotBugs (spotbugs-maven-plugin, bound to verify via `check` goal):
   - Set `<effort>Max</effort>` and `<threshold>Medium</threshold>`.
   - Add `.mvn/spotbugs-exclude.xml` only if needed to suppress clear false positives (e.g., Lombok-generated code or intentional mutable exposure in renderer/engine classes). Keep exclusions minimal and commented.

4. JaCoCo Coverage Ratchets (jacoco-maven-plugin):
   - Configure `prepare-agent` and `report` in the parent pom.xml.
   - Run `./mvnw clean test jacoco:report` and inspect the generated `target/site/jacoco/jacoco.xml` for each module (`common-protocol`, `game-asset-pipeline`, `client-sdk`, `platform-modulith`, `client-desktop`).
   - Add a `jacoco:check` execution bound to `verify` in each module's pom.xml enforcing a `BUNDLE` `LINE` `COVEREDRATIO` minimum set to that module's current baseline minus 0.02 (floored at 0.00).

Verification:
- Run `./mvnw clean verify` across the entire reactor and ensure it passes cleanly.
- Output a brief summary listing: pinned plugin versions, any Error Prone/SpotBugs exclusions added, and the JaCoCo LINE ratchet threshold set for each module.
