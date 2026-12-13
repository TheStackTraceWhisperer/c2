# k3d End-to-End Testing Implementation Task List

## Phase 1: Module & Infrastructure Foundation
- [ ] **1.1 Create `e2e-tests` Maven module**
  - Add `e2e-tests/pom.xml` with `client-sdk`, `common-protocol`, JUnit 5, Awaitility, and Fabric8 Kubernetes Client dependencies.
  - Configure `maven-failsafe-plugin` in an `e2e` profile in the parent `pom.xml` to execute `**/*E2E.java`.
- [ ] **1.2 Implement `E2eEnvironment` configuration**
  - Read `e2e.gateway.host`, `e2e.gateway.port`, `e2e.k8s.namespace`, `e2e.k8s.context`, and `e2e.timeout.seconds` with sensible local defaults.
- [ ] **1.3 Refactor `run-e2e.sh` into a thin cluster orchestrator**
  - Keep `k3d` cluster creation, UDP port mapping, image build/import, `k8s/` manifest application, and `kubectl rollout status` waits.
  - Remove legacy bash protocol assertions and replace them with `./mvnw verify -Pe2e -pl e2e-tests ...`.
  - Add `--keep-cluster`, `--skip-build`, and `--filter` CLI flags, plus `trap`-based cleanup.

## Phase 2: Test Harness & Failure Diagnostics
- [ ] **2.1 Build `TestClientHandle`**
  - Wrap `QuicClient` and `ClientState` with `AutoCloseable` cleanup.
  - Add a thread-safe packet trace ring-buffer capturing inbound/outbound packet types and timestamps.
  - Implement fluent async helpers (`login`, `createCharacter`, `selectCharacter`, `joinWorld`, `sendMovement`).
- [ ] **2.2 Build `K8sDiagnosticsCollector`**
  - Use Fabric8 `KubernetesClient` to fetch pod status summaries, namespace events, and tail logs (last 500 lines) for all pods in the target namespace.
- [ ] **2.3 Build `E2eFailureWatcher` JUnit 5 extension**
  - Register active `TestClientHandle` instances per test.
  - On test failure, write `failure-summary.txt`, client traces, `k8s-pods.txt`, `k8s-events.txt`, and `pod-*.log` into `e2e-tests/target/e2e-artifacts/<test-name>/`.
  - Verify artifact generation by intentionally failing a dummy test and inspecting the output directory.

## Phase 3: Core E2E Scenario Suites
- [ ] **3.1 Implement `AuthAndLobbyE2E`**
  - Test login success, invalid login rejection, character creation, character listing, and character selection using unique per-test usernames.
- [ ] **3.2 Implement `WorldAndMovementE2E`**
  - Connect two `TestClientHandle` instances to the same zone.
  - Assert mutual `EntitySpawnRecord` visibility.
  - Send `PlayerMovementRequest` from Client A and assert Client B receives the updated coordinates in `ZoneStateDeltaMessage`.
- [ ] **3.3 Implement `ZoneTransferE2E`**
  - Test a valid zone transfer (`WorldWarpRequest` $\rightarrow$ `ZoneTransferNotification`) and verify movement in the new zone.
  - Test an invalid zone transfer and assert `ZoneTransferRejectedNotification`.
- [ ] **3.4 Implement `ReconnectAndErrorE2E`**
  - Verify `PingMessage` / `PongMessage` keep-alive round-trip.
  - Simulate client disconnect and verify `ReconnectRequest` / `ReconnectResponse`.
  - Send an out-of-state request and verify `GatewayErrorResponse`.

## Phase 4: Resilience & CI Integration
- [ ] **4.1 Implement `ResilienceE2E`**
  - Use Fabric8 client to delete a zone pod during an active session.
  - Wait for Kubernetes to recreate the pod and verify a client can cleanly reconnect and resume gameplay.
- [ ] **4.2 Add GitHub Actions E2E workflow (`.github/workflows/e2e.yml`)**
  - Install `k3d` and `kubectl`, run `./run-e2e.sh`.
  - Upload `e2e-tests/target/failsafe-reports/` and `e2e-tests/target/e2e-artifacts/` with `if: always()`.
- [ ] **4.3 Update `docs/TESTING.md`**
  - Document how to run unit tests, integration tests, and the `k3d` E2E suite locally (including `--keep-cluster` and `--filter` for fast iteration).