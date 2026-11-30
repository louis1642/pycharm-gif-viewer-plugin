#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Luigi Catello
# End-to-end check in a throwaway, headless IDE instance with fresh config/system/plugin dirs
# (your real IDE settings and plugins are never touched).
#   test/run_selftest.sh <animated.gif> <different-animated.gif> [out-dir]
set -euo pipefail

cd "$(dirname "$0")/.."
IDE_HOME="${IDE_HOME:-/Applications/PyCharm.app}"
CONTENTS="$IDE_HOME/Contents"
JAVAC="$CONTENTS/jbr/Contents/Home/bin/javac"
GIF_A="$(cd "$(dirname "$1")" && pwd)/$(basename "$1")"
GIF_B="$(cd "$(dirname "$2")" && pwd)/$(basename "$2")"
OUT="${3:-build/selftest}"
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"

./build.sh >/dev/null
SANDBOX="$(mktemp -d "${TMPDIR:-/tmp}/gifviewer-sandbox.XXXXXX")"
trap 'rm -rf "$SANDBOX"' EXIT
mkdir -p "$SANDBOX"/{config,system,plugins,log,classes}

CLASSPATH="$(find "$CONTENTS/lib" -maxdepth 1 -name '*.jar' | tr '\n' ':')build/classes"
"$JAVAC" --release 21 -encoding UTF-8 -cp "$CLASSPATH" -d "$SANDBOX/classes" \
  $(find test/selftest/src -name '*.java')
cp -R test/selftest/resources/. "$SANDBOX/classes/"
(cd "$SANDBOX/classes" && zip -qr "$SANDBOX/plugins/gifviewer-selftest.jar" .)
cp build/distributions/pycharm-gif-viewer-*.jar "$SANDBOX/plugins/"

cat > "$SANDBOX/idea.properties" <<EOF
idea.config.path=$SANDBOX/config
idea.system.path=$SANDBOX/system
idea.plugins.path=$SANDBOX/plugins
idea.log.path=$SANDBOX/log
EOF

set +e
PYCHARM_PROPERTIES="$SANDBOX/idea.properties" "$CONTENTS/MacOS/pycharm" gifviewer-selftest "$GIF_A" "$GIF_B" "$OUT" 2>&1 \
  | tee "$OUT/raw.log" | grep -E '^(PASS|FAIL|SELFTEST|starter|providers|frame after|after overwrite|final status|snapshot|status was|THREAD|[a-zA-Z.]+(Exception|Error))'
status=${PIPESTATUS[0]}
set -e
cp "$SANDBOX/log/idea.log" "$OUT/idea.log"; grep -E " (ERROR|SEVERE) " "$OUT/idea.log" | grep -i -E "gifviewer|dev\.local" || true
exit "$status"
