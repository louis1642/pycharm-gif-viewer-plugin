#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Luigi Catello
# Builds the plugin jar against an installed or unpacked IDE. No Gradle, no downloads.
#   ./build.sh                               # macOS: /Applications/PyCharm.app, with its bundled JDK
#   IDE_HOME=/path/to/ide ./build.sh         # macOS .app bundle, or an unpacked IDE (flat layout with lib/)
#   JAVAC=/path/to/javac ./build.sh          # override the compiler (JDK 21+ able to read the IDE's jars)
set -euo pipefail

cd "$(dirname "$0")"
source scripts/ide-env.sh

VERSION="$(plugin_field version)"
OUT="build/distributions/pycharm-gif-viewer-$VERSION.jar"

CLASSPATH="$(find "$IDE_LIB" -maxdepth 1 -name '*.jar' | tr '\n' ':')"
[[ -n "$CLASSPATH" ]] || { echo "No jars in $IDE_LIB" >&2; exit 1; }

rm -rf build/classes build/distributions
mkdir -p build/classes build/distributions
"$JAVAC" --release 21 -Xlint:all,-processing,-classfile,-serial -Werror -encoding UTF-8 \
  -cp "$CLASSPATH" -d build/classes $(find src/main/java -name '*.java')
cp -R src/main/resources/. build/classes/
(cd build/classes && zip -qr "../../$OUT" .)
echo "Built $OUT"
