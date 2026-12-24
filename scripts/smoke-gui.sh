#!/usr/bin/env bash
# Run the display-backed main-window smoke test, using Xvfb when necessary.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

MVN_COMMAND=(
  mvn -q
  -pl sysomat-ui -am
  -Dtest=MainWindowSmokeTest
  -Dsurefire.failIfNoSpecifiedTests=false
  -Djava.awt.headless=false
  test
)

if command -v xvfb-run >/dev/null 2>&1; then
  xvfb-run -a "${MVN_COMMAND[@]}"
elif [[ -n "${DISPLAY:-}" ]]; then
  "${MVN_COMMAND[@]}"
else
  echo "No display found. Install xvfb-run or set DISPLAY before running this smoke test." >&2
  exit 1
fi
