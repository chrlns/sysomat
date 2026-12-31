#!/bin/sh
# Build and assemble the static first-slice browser demo for issue #101.
# No application server is started; any static HTTP server can serve target/demo.
set -eu

WEB_DIR=$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)
ROOT_DIR=$(CDPATH= cd -- "$WEB_DIR/.." && pwd)
DEMO_DIR="$WEB_DIR/target/demo"

mvn -q -f "$ROOT_DIR/pom.xml" -pl sysomat-web -am -DskipTests package -Pweb-js

rm -rf "$DEMO_DIR"
mkdir -p "$DEMO_DIR"
cp -R "$WEB_DIR/target/classes/web/." "$DEMO_DIR/"

cat <<EOF

Demo assembled in $DEMO_DIR

Serve it locally with any static file server, for example:

  python3 -m http.server 8080 --directory "$DEMO_DIR"

Then open http://localhost:8080/ in a browser.
EOF
