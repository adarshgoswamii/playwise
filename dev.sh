#!/bin/sh
set -eu
cd "$(dirname "$0")"
case "${1:-}" in
  test)
    mkdir -p build
    java -m jdk.compiler/com.sun.tools.javac.Main -Xlint:all -d build src/*.java tests/*.java
    java -cp build LibraryTest
    java -cp build QueueHttpTest
    ;;
  run)
    mkdir -p build
    java -m jdk.compiler/com.sun.tools.javac.Main -Xlint:all -d build src/*.java
    exec java -cp build PlayWise "${2:-3002}"
    ;;
  *)
    printf 'Usage: %s test | run [port]\n' "$0" >&2
    exit 2
    ;;
esac
