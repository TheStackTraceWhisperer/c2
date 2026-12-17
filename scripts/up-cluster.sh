#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "${SCRIPT_DIR}/.." && pwd)"
cd "$ROOT_DIR"

# shellcheck source=scripts/_cluster-common.sh
source "${SCRIPT_DIR}/_cluster-common.sh"

echo "=== Starting MMO Cluster (k3d) ==="

ensure_docker
ensure_k8s_tools
build_platform_images
ensure_k3d_cluster
deploy_kubernetes_dashboard
ensure_jwt_secret "false"
ensure_gateway_tls_secret "false"
import_platform_images
deploy_platform_manifests

echo "[k8s] Waiting for dynamic world and zone pods..."
wait_for_pod "world-1"
wait_for_pod "world-2"
wait_for_pod "w1-inst-1-z230"
wait_for_pod "w1-inst-2-z231"
wait_for_pod "w1-inst-3-z234"
wait_for_pod "w1-inst-4-z235"
wait_for_pod "w1-inst-5-z238"
wait_for_pod "w1-inst-6-z239"
wait_for_gateway_directory

print_dashboard_banner
echo "Cluster ready! Gateways listening on localhost:${GATEWAY_PORT} & localhost:$((GATEWAY_PORT + 1)) (UDP/QUIC)"
echo "Gateway Directory available at: http://127.0.0.1:${DIRECTORY_PORT}/api/gateways"
