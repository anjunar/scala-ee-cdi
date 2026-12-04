#!/usr/bin/env bash
# The per-call measurement of phase C2 M4 (architecture document 18.2, 18.5; E-C29): each form of ap0/bench in a process
# of its own, on the JVM or as a native image, so that no form's profile pollutes another's.
# Prerequisite: sbt "ap0Bench/writeClasspath" (target/native/ap0-bench.cp); for the native variant target/native/bench.exe,
# built with: native-image.cmd -cp "$(cat target/native/ap0-bench.cp)" --exact-reachability-metadata -o target/native/bench bench.Bench
# Usage: scripts/measure-bench.sh <variant>   variant = jvm | native
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
variant="${1:-jvm}"
out="$root/target/bench-$variant.txt"
: > "$out"
for form in 1 2 3 4 5 6 7 8; do
  case "$variant" in
    jvm)    java -cp "$(cat "$root/target/native/ap0-bench.cp")" bench.Bench "$form" ;;
    native) "$root/target/native/bench.exe" "$form" ;;
    *) echo "unknown variant $variant"; exit 2 ;;
  esac | grep -E '^B ' | grep -v '^B sink' | { if [ "$form" = 1 ]; then cat; else grep -v '^B runtime' || true; fi; } >> "$out"
done
cat "$out"
