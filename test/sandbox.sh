# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Luigi Catello
# Sourced by the in-IDE test scripts (macOS). Builds the plugin and the test-only companion plugin, and prepares
# a throwaway IDE instance with fresh config/system/plugin/log directories, so your real IDE settings and
# plugins are never touched. Afterwards:
#   SANDBOX            the temporary directory (removed on exit)
#   run_sandbox_ide    runs the IDE headless with the given arguments (an appStarter id first)

source scripts/ide-env.sh
LAUNCHER="$IDE_HOME/Contents/MacOS/pycharm"
[[ -x "$LAUNCHER" ]] || { echo "No IDE launcher at $LAUNCHER (the in-IDE tests are macOS-only)" >&2; exit 1; }

./build.sh >/dev/null
SANDBOX="$(mktemp -d "${TMPDIR:-/tmp}/gifviewer-sandbox.XXXXXX")"
trap 'rm -rf "$SANDBOX"' EXIT
mkdir -p "$SANDBOX"/{config,system,plugins,log,classes}

_classpath="$(find "$IDE_LIB" -maxdepth 1 -name '*.jar' | tr '\n' ':')build/classes"
"$JAVAC" --release 21 -encoding UTF-8 -cp "$_classpath" -d "$SANDBOX/classes" \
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

run_sandbox_ide() {
  PYCHARM_PROPERTIES="$SANDBOX/idea.properties" "$LAUNCHER" "$@" 2>&1
}
