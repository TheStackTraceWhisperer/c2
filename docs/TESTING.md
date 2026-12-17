# Testing

## Rules

* Test behaviors, not implementation details.
* No test-only implementations or prod APIs added just for tests.
* Test prod code, not mocks testing mocks.
* No silent skips (`assumeTrue`, `@Disabled`, `disabledWithoutDocker`). Fail loud.
* No `Thread.sleep`; use Awaitility or bounded `CompletableFuture` timeouts.
* External dependency? Name it `*IT`, tag it `@Tag("requires-*")`, run via `-Prequires-*`.

## Tiers

| Suffix | Tag | Profile | Scope |
| --- | --- | --- | --- |
| `*Test` | *(none)* | default | Unit, codec, state, ArchUnit (`surefire`) |
| `*IT` | `requires-docker` | `-Prequires-docker` | Testcontainers / Postgres integration (`failsafe`) |
| `*IT` | `requires-cluster` | `-Prequires-cluster` | Live 2-gateway k3d E2E (`failsafe`) |
| `*IT` | `requires-retail-assets` | `-Prequires-retail-assets` | Retail FFXI DAT checks (`failsafe`) |

## Commands

```bash
# Unit + ArchUnit + Error Prone/NullAway + JaCoCo + SpotBugs + PMD/CPD
./mvnw verify

# Strict PMD ratchet on modified Java files
./scripts/quality-ratchet.sh

# Docker integration tests (Testcontainers)
./mvnw verify -Prequires-docker

# Live 2-gateway k3d E2E (gateway-0 :8888, gateway-1 :8889, directory :8081)
./scripts/run-e2e.sh

# Single cluster IT against a warm k3d cluster
./mvnw test-compile failsafe:integration-test failsafe:verify -pl server-modulith -am \
  -Prequires-cluster -Dit.test=GatewayFailoverIT -Dfailsafe.failIfNoSpecifiedTests=false \
  -Dclient.gateway.trust-cert-path=target/certs/gateway-ca.crt
```
