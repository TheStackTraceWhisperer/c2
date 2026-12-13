# k3d End-to-End Testing Technical Specification

## 1. Repository & Module Layout
Create a dedicated Maven module `e2e-tests` (registered in the parent `pom.xml` only when the `e2e` profile is active, or always registered with `maven-failsafe-plugin` bound to `-Pe2e`).

```text
e2e-tests/
├── pom.xml
└── src/test/java/com/example/e2e/
    ├── config/
    │   └── E2eEnvironment.java          # Reads host, port, namespace, timeouts from sysprops/env
    ├── harness/
    │   ├── TestClientHandle.java        # Wraps QuicClient + packet ring-buffer + async helpers
    │   ├── K8sDiagnosticsCollector.java # Fabric8 client wrapper for pod logs & events
    │   └── E2eFailureWatcher.java       # JUnit 5 TestWatcher writing target/e2e-artifacts/
    └── scenarios/
        ├── AuthAndLobbyE2E.java         # Login, character list, create, select
        ├── WorldAndMovementE2E.java     # Join world, multi-client spawn & movement deltas
        ├── ZoneTransferE2E.java         # Accepted & rejected zone transfers
        ├── ReconnectAndErrorE2E.java    # Keep-alive, disconnect/reconnect, gateway errors
        └── ResilienceE2E.java           # Pod kill & recovery via Fabric8 K8s client
```

---

## 2. Maven Profile (`-Pe2e`) Specification
* **Plugin:** `maven-failsafe-plugin` configured to include `**/*E2E.java`.
* **Dependencies:**
  * `com.example:client-sdk`
  * `com.example:common-protocol`
  * `org.junit.jupiter:junit-jupiter`
  * `org.awaitility:awaitility`
  * `io.fabric8:kubernetes-client` (test scope)
* **System Properties Passed from `run-e2e.sh`:**
  * `-De2e.gateway.host=127.0.0.1`
  * `-De2e.gateway.port=<exposed-quic-udp-port>`
  * `-De2e.k8s.namespace=default` (or target namespace)
  * `-De2e.k8s.context=k3d-<cluster-name>`
  * `-De2e.timeout.seconds=15`

---

## 3. Infrastructure Orchestration (`run-e2e.sh`)
`run-e2e.sh` must support flags: `--keep-cluster`, `--skip-build`, and `--filter <TestClass#method>`.

**Execution Steps:**
1. **Build & Image Packaging** (unless `--skip-build`):
   * Build `platform-modulith` artifact and container image(s).
2. **Cluster Provisioning:**
   * Create `k3d` cluster with UDP port mapping for the QUIC gateway (e.g., `-p "8443:8443/udp@loadbalancer"`).
   * Import local images via `k3d image import`.
3. **Manifest Deployment:**
   * Apply `k8s/01-postgres.yaml`, `k8s/02-config.yaml`, `k8s/03-services.yaml`, `k8s/04-gateway.yaml`.
   * Wait for all deployments/statefulsets to report `Ready` (`kubectl rollout status --timeout=120s`).
4. **Test Execution:**
   * Run `./mvnw verify -Pe2e -pl e2e-tests -De2e.gateway.host=127.0.0.1 -De2e.gateway.port=8443 ...`.
   * Capture exit code.
5. **Teardown:**
   * Delete `k3d` cluster on exit via `trap` unless `--keep-cluster` is set.
   * Exit with Maven's exit code.

---

## 4. Test Harness Components

### 4.1 `TestClientHandle`
Wraps `QuicClient` and `ClientState` to provide:
* **Lifecycle Management:** Implements `AutoCloseable` to guarantee clean disconnect in `@AfterEach`.
* **Packet Trace Ring-Buffer:** Records the last $N$ (default 200) inbound and outbound `PacketMessage` / `ClientEnvelope` summaries with timestamps.
* **High-Level Fluent Helpers:**
  * `login(username, password)` $\rightarrow$ awaits `LoginResponse`
  * `createAndSelectCharacter(name, race, job, nation)` $\rightarrow$ awaits `CreateCharacterResponse` & `SelectCharacterResponse`
  * `joinWorld()` $\rightarrow$ awaits `JoinWorldResponse`
  * `sendMovement(x, y, z, yaw, flags)` $\rightarrow$ sends `PlayerMovementRequest`
  * `awaitEntityVisible(entityId, timeout)` $\rightarrow$ polls `ClientState` via Awaitility

### 4.2 `E2eFailureWatcher` (JUnit 5 `TestWatcher`)
On `testFailed(ExtensionContext context, Throwable cause)`, writes the following into `e2e-tests/target/e2e-artifacts/<ClassName>_<methodName>/`:
1. `failure-summary.txt`: Exception message, stack trace, and test duration.
2. `client-<id>-trace.log`: Chronological dump of the packet ring-buffer and final `ClientState` snapshot for every active `TestClientHandle`.
3. `k8s-pods.txt`: Pod statuses, restarts, and readiness conditions in the target namespace.
4. `k8s-events.txt`: Recent Kubernetes warning/normal events sorted by timestamp.
5. `pod-<name>.log`: Last 500 lines of container logs for `gateway`, `login`, `lobby`, `world`, `zone`, and `postgres` pods.

---

## 5. Scenario Specifications

| Suite | Test Cases | Key Assertions |
| :--- | :--- | :--- |
| **`AuthAndLobbyE2E`** | Valid login; invalid credentials; create character; list & select character | `LoginResponse` success/failure; character persisted in Postgres and returned in `CharacterListResponse`; `SelectCharacterResponse` transitions state |
| **`WorldAndMovementE2E`** | Single-client join; two-client mutual spawn; movement delta broadcast | Both clients receive `EntitySpawnRecord` for each other; Client B receives `ZoneStateDeltaMessage` matching Client A's `PlayerMovementRequest` |
| **`ZoneTransferE2E`** | Valid warp/zone transfer; rejected zone transfer | `ZoneTransferNotification` received and client successfully moves in destination zone; invalid transfer yields `ZoneTransferRejectedNotification` without dropping connection |
| **`ReconnectAndErrorE2E`** | Ping/Pong keep-alive; abrupt disconnect + `ReconnectRequest`; malformed/unauthorized request | `PongMessage` RTT within bounds; session resumes after reconnect; `GatewayErrorResponse` returned cleanly without crashing gateway |
| **`ResilienceE2E`** | Delete active zone pod mid-session via Fabric8 client | Pod restarts and becomes `Ready`; client detects disconnect or receives clean error and can reconnect once pod recovers |

---

## 6. CI Integration (`.github/workflows/e2e.yml`)
* **Trigger:** Pull requests targeting `main` (or nightly/manual `workflow_dispatch` if runner time is constrained).
* **Runner:** `ubuntu-latest` with Docker, `k3d`, and `kubectl`.
* **Artifact Upload:** Always (`if: always()`) upload `e2e-tests/target/failsafe-reports/` and `e2e-tests/target/e2e-artifacts/` as workflow artifacts.