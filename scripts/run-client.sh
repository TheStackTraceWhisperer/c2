#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

MAIN_CLASS="catalyst.client.desktop.Launcher"
# Launches the shipped desktop game client (client-desktop).
MODULE="client-desktop"
EXTRA_ARGS=()

while [[ $# -gt 0 ]]; do
  case "$1" in
    catalyst.*)
      MAIN_CLASS="$1"
      shift
      ;;
    *)
      EXTRA_ARGS+=("$1")
      shift
      ;;
  esac
done

echo "=== Ensuring ${MODULE} and dependencies are installed ==="
./mvnw install -pl "${MODULE}" -am -DskipTests -q

if [[ "$(uname -s)" == "Linux" && -n "${DISPLAY:-}" && "${C2_GLFW_PLATFORM:-}" != "wayland" && "${C2_GLFW_PLATFORM:-}" != "auto" && "${C2_GLFW_PLATFORM:-}" != "any" ]]; then
  # Prefer X11/XWayland on Linux when DISPLAY is set to avoid GLFW 3.4 native Wayland
  # NVIDIA EGL/libdecor invisible-window and teardown crash issues on GNOME/Mutter.
  unset WAYLAND_DISPLAY
  export XDG_SESSION_TYPE=x11
fi

echo "=== Launching ${MAIN_CLASS} ${EXTRA_ARGS[*]:-} (module: ${MODULE}) ==="
./mvnw exec:exec -pl "${MODULE}" \
  -Dexec.executable=java \
  -Dexec.args="-classpath %classpath ${MAIN_CLASS} ${EXTRA_ARGS[*]:-}"
