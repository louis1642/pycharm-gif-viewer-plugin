# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Luigi Catello
# Sourced by the build and test scripts. Resolves, from IDE_HOME (default /Applications/PyCharm.app):
#   IDE_LIB  the IDE's platform jar directory (macOS .app bundle or flat unpacked layout)
#   JAVAC / JAVA  $JAVAC/$JAVA if set, else the IDE's bundled JDK, else javac/java on PATH
# and defines plugin_field <tag> to read a top-level field from the plugin descriptor.

IDE_HOME="${IDE_HOME:-/Applications/PyCharm.app}"

if [[ -d "$IDE_HOME/Contents/lib" ]]; then
  IDE_LIB="$IDE_HOME/Contents/lib"
  _bundled_jdk="$IDE_HOME/Contents/jbr/Contents/Home/bin"
elif [[ -d "$IDE_HOME/lib" ]]; then
  IDE_LIB="$IDE_HOME/lib"
  _bundled_jdk="$IDE_HOME/jbr/bin"
else
  echo "No IDE found at IDE_HOME=$IDE_HOME (expected Contents/lib or lib)" >&2
  exit 1
fi

_pick_tool() {  # _pick_tool <name> <override>
  if [[ -n "$2" ]]; then echo "$2"
  elif [[ -x "$_bundled_jdk/$1" ]]; then echo "$_bundled_jdk/$1"
  elif command -v "$1" >/dev/null; then command -v "$1"
  else echo "No $1 found: set $(echo "$1" | tr a-z A-Z) or install a JDK" >&2; exit 1
  fi
}
JAVAC="$(_pick_tool javac "${JAVAC:-}")"
JAVA="$(_pick_tool java "${JAVA:-}")"

plugin_field() {
  sed -n "s:.*<$1>\(.*\)</$1>.*:\1:p" "$(dirname "${BASH_SOURCE[0]}")/../src/main/resources/META-INF/plugin.xml" | head -1
}
