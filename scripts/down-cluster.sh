#!/usr/bin/env bash
set -euo pipefail

CLUSTER_NAME="mmo-cluster"
export PATH="${HOME}/.local/bin:${PATH}"

echo "=== Tearing Down MMO Cluster ==="
pkill -f "kubectl port-forward.*kubernetes-dashboard" || true

if command -v k3d &>/dev/null && k3d cluster list | grep -q "${CLUSTER_NAME}"; then
  k3d cluster delete "${CLUSTER_NAME}"
fi

docker image rm -f server-modulith:latest mmo-operator:latest platform-modulith:latest mmo-platform:latest mmo-tests:latest 2>/dev/null || true
echo "Cleanup complete."