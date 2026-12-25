#!/bin/sh
# PotatoCraft 1.1.2 launcher for Linux and macOS
cd "$(dirname "$0")"
JAR=potatocraft-1.1.2.jar
[ -f "$JAR" ] || JAR=target/potatocraft-1.1.2.jar
EXTRA=""
[ "$(uname)" = "Darwin" ] && EXTRA="-XstartOnFirstThread"
exec java $EXTRA -Xms128m -Xmx768m -jar "$JAR" "$@"
