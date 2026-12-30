#!/bin/sh
# Assembles the browser demo for the TeaVM WasmGC spike (issue #115) into
# sysomat-teavm-bench/target/demo and prints how to serve it locally.
#
# Prerequisites (run from the repository root):
#   mvn -q install -DskipTests
#   mvn -f sysomat-teavm-bench/pom.xml -q process-classes -Pjs,wasm-gc
#
# The demo is static files only; any static file server works. A server is
# needed because browsers refuse to load Wasm modules from file:// URLs.
# This is not an application server component (AGENTS.md section 2.3).

set -eu

BENCH_DIR="$(cd "$(dirname "$0")/.." && pwd)"
DEMO_DIR="$BENCH_DIR/target/demo"

rm -rf "$DEMO_DIR"
mkdir -p "$DEMO_DIR/js" "$DEMO_DIR/wasm"

cp "$BENCH_DIR/src/main/web/index.html" "$DEMO_DIR/"
cp "$BENCH_DIR/src/main/web/app.js" "$DEMO_DIR/"
cp "$BENCH_DIR/src/main/web/style.css" "$DEMO_DIR/"
cp "$BENCH_DIR/target/teavm-js/sysomat-spike.js" "$DEMO_DIR/js/"
cp "$BENCH_DIR/target/teavm-wasm/sysomat-spike.wasm" "$DEMO_DIR/wasm/"
cp "$BENCH_DIR/target/teavm-wasm/sysomat-spike.wasm-runtime.js" "$DEMO_DIR/wasm/"

echo "Demo assembled in $DEMO_DIR"
cat <<EOF

Run it locally (example with Python's static file server):

  cd "$DEMO_DIR"
  python3 -m http.server 8080

Then open http://localhost:8080/ in a browser with WebAssembly GC support
(Chrome/Edge 119+, Firefox 120+, or Safari 18+). Select the backend
(WasmGC or JavaScript), click "Load backend", then "Assemble & load" and
"Run".
EOF
