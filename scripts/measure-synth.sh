#!/usr/bin/env bash
# The measurements of 17.5 for ap0/synth (E-C13): five cold processes per variant, median of each number.
# Prerequisite: sbt "ap0Synth/writeClasspath" (target/native/ap0-synth.cp); for the native variant target/native/synth.exe,
# for the prepared variant target/native/synth-prepared.exe, built with the opt-in of ADR-C18 (E-C44).
# Usage: scripts/measure-synth.sh <variant>   variant = jvm | predecode | aot | native | prepared
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
cp="$(cat "$root/target/native/ap0-synth.cp")"
variant="${1:-jvm}"
aot="$root/target/synth.aot"
runs=()
for i in 1 2 3 4 5; do
  case "$variant" in
    jvm)       out=$(java -cp "$cp" synth.Measure) ;;
    predecode) out=$(java -cp "$cp" synth.Measure --predecode) ;;
    aot)
      [ -f "$aot" ] || java -XX:AOTCacheOutput="$aot" -cp "$cp" synth.Measure > /dev/null 2>&1
      out=$(java -XX:AOTCache="$aot" -cp "$cp" synth.Measure) ;;
    native)    out=$("$root/target/native/synth.exe") ;;
    prepared)  out=$("$root/target/native/synth-prepared.exe") ;;
    *) echo "unknown variant $variant"; exit 2 ;;
  esac
  runs+=("$out")
done
printf '%s\n' "${runs[@]}" > "$root/target/measure-$variant.txt"
# median of each numeric M line over the five runs
for key in registry-ms predecode-ms bootstrap-cold-ms bootstrap-cold-incl-registry-ms first-get-ms first-event-to-100-observers-ms heap-after-bootstrap-mb bootstrap-warm-median-ms; do
  values=$( (grep -o "M $key=[0-9.]*" "$root/target/measure-$variant.txt" || true) | sed "s/M $key=//" | sort -n | tr '\n' ' ')
  [ -n "$values" ] || continue
  median=$(echo "$values" | awk '{print $3}')
  echo "$variant $key median=$median runs=[$values]"
done
