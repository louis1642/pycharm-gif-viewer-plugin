#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Luigi Catello
# Builds the plugin jar against an installed IDE, with that IDE's bundled JDK. No Gradle, no downloads.
#   ./build.sh                       # uses /Applications/PyCharm.app
#   IDE_HOME=/path/to/IDE.app ./build.sh
set -euo pipefail

cd "$(dirname "$0")"
IDE_HOME="${IDE_HOME:-/Applications/PyCharm.app}"
CONTENTS="$IDE_HOME/Contents"
JAVAC="$CONTENTS/jbr/Contents/Home/bin/javac"
VERSION="$(sed -n 's:.*<version>\(.*\)</version>.*:\1:p' src/main/resources/META-INF/plugin.xml | head -1)"
OUT="build/distributions/pycharm-gif-viewer-$VERSION.jar"

[[ -x "$JAVAC" ]] || { echo "No bundled javac at $JAVAC (set IDE_HOME)" >&2; exit 1; }

CLASSPATH="$(find "$CONTENTS/lib" -maxdepth 1 -name '*.jar' | tr '\n' ':')"

rm -rf build/classes build/distributions
mkdir -p build/classes build/distributions
"$JAVAC" --release 21 -Xlint:all,-processing,-classfile,-serial -Werror -encoding UTF-8 \
  -cp "$CLASSPATH" -d build/classes $(find src/main/java -name '*.java')
cp -R src/main/resources/. build/classes/
(cd build/classes && zip -qr "../../$OUT" .)
echo "Built $OUT"
