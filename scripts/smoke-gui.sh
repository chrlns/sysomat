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

# Verify that the smoke test actually ran (issue #176): a missing or
# renamed test class must not silently pass with 0 tests executed.
REPORT_DIR="sysomat-ui/target/surefire-reports"
if ! ls "$REPORT_DIR"/*MainWindowSmokeTest*.txt >/dev/null 2>&1; then
  echo "ERROR: MainWindowSmokeTest report not found in $REPORT_DIR" >&2
  echo "The test class may have been renamed or removed." >&2
  exit 1
fi
if ! grep -q "Tests run: [1-9]" "$REPORT_DIR"/*MainWindowSmokeTest*.txt; then
  echo "ERROR: MainWindowSmokeTest ran 0 tests (all skipped?)" >&2
  exit 1
fi
