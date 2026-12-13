# k3d End-to-End Testing Strategy

## 1. Purpose & Objectives
The goal of this strategy is to replace brittle shell-based assertions in `run-e2e.sh` with a maintainable, high-signal End-to-End (E2E) test suite that exercises the **entire deployed system** inside a real `k3d` Kubernetes cluster.

By separating **cluster lifecycle orchestration** (Bash/k3d) from **test execution, assertions, and diagnostics** (Java/JUnit 5 + `client-sdk`), we achieve:
* **Full-Stack Realism:** Real PostgreSQL, real Kubernetes networking, real QUIC gateway routing, and multi-pod service communication (`k8s/01-postgres.yaml` through `k8s/04-gateway.yaml`).
* **Rich Protocol Coverage:** Direct use of `client-sdk` (`QuicClient`, `ClientState`) to verify binary framing, Fory serialization, state machines, and multi-client synchronization.
* **Actionable Failure Diagnostics:** Automated capture of pod logs, Kubernetes events, and client-side packet/state traces on any test failure.
* **Fast Feedback & CI Readiness:** Deterministic test isolation, structured JUnit XML reports, and clean teardown.

---

## 2. Testing Pyramid & Scope Boundaries

| Layer | Scope | Execution Trigger | Tooling |
| :--- | :--- | :--- | :--- |
| **Unit Tests (`*Test.java`)** | Pure logic, math, codecs, state transitions, ArchUnit | Every build (`./mvnw test`) | JUnit 5, Surefire, jqwik |
| **Integration Tests (`*IT.java`)** | Single-module or in-process component integration | Standard verification (`./mvnw verify`) | Failsafe, Testcontainers |
| **Cluster E2E Tests (`*E2E.java`)** | Full deployed `platform-modulith` + Postgres in `k3d` | Dedicated profile (`./mvnw verify -Pe2e`) | Failsafe, `client-sdk`, Fabric8 K8s Client |

**What belongs in E2E:**
* Cross-service user journeys (Login $\rightarrow$ Lobby $\rightarrow$ World $\rightarrow$ Zone).
* Multi-client visibility and movement delta synchronization.
* Zone transfers (accepted and rejected) and cross-pod routing.
* Reconnects, keep-alive/heartbeat timeouts, and error handling (`GatewayErrorResponse`).
* Infrastructure resilience (e.g., pod restarts/kills, readiness probes).

**What stays out of E2E:**
* Exhaustive edge-case fuzzing of `common-protocol` codecs (handled in unit/property tests).
* OpenGL/GLFW/ImGui rendering in `client-desktop` (tested via unit/headless tests and manual/RenderDoc verification).

---

## 3. Architectural Principles
1. **Thin Infrastructure Wrapper:** `run-e2e.sh` only provisions `k3d`, builds/imports container images, applies `k8s/` manifests, waits for pod readiness, invokes `./mvnw verify -Pe2e`, and tears down the cluster (unless `--keep-cluster` is passed).
2. **Real Client SDK as the Driver:** Tests interact with the cluster exclusively through `client-sdk`'s `QuicClient` over the exposed `k3d` UDP/QUIC gateway port—no internal backdoors for assertions.
3. **Test Isolation:** Every test method uses unique account/character identifiers (e.g., UUID-suffixed names) so tests do not collide on shared PostgreSQL state and can be re-run against a warm cluster.
4. **Zero Silent Failures:** Every failure automatically triggers a JUnit 5 `TestWatcher` that collects both client-side and cluster-side forensic artifacts into `target/e2e-artifacts/<test-name>/`.
5. **Deterministic Async Assertions:** No `Thread.sleep()`. All asynchronous network state assertions use bounded polling (e.g., Awaitility) or `CompletableFuture` timeouts.

---

## 4. Rollout Phases
* **Phase 1: Harness & Smoke Parity** — Create the Maven `-Pe2e` profile, `e2e-tests` module (or dedicated test source set), thin `run-e2e.sh`, and migrate existing smoke checks.
* **Phase 2: Core Gameplay Journeys** — Implement multi-client login, character creation/selection, world join, movement sync, and zone transfer suites.
* **Phase 3: Diagnostics & Reporting** — Add the `TestWatcher` artifact collector (pod logs, K8s events, packet ring-buffer) and CI artifact upload.
* **Phase 4: Resilience & Chaos** — Introduce Fabric8 Kubernetes Client tests for zone pod termination, gateway reconnects, and malformed ingress handling.