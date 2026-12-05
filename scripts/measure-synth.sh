#!/usr/bin/env bash
# The measurements of 17.5 for ap0/synth (E-C13): five cold processes per variant, median of each number.
# Prerequisite: sbt "ap0Synth/writeClasspath" (target/native/ap0-synth.cp); for the native variant target/native/synth.exe,
# for the prepared variant target/native/synth-prepared.exe, built with the opt-in of ADR-C18 (E-C44); for node
# sbt "ap0SynthPlatformsJS/fullLinkJS", for scala-native sbt "ap0SynthPlatformsNative/nativeLink" (releaseFast; phase
# C6 M4, E-C58). SCALA_EE_SCALA_VERSION selects the Scala version of their outputs (3.9.0 by default).
# Usage: scripts/measure-synth.sh <variant>   variant = jvm | predecode | aot | native | prepared | node | scala-native
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
sv="scala-${SCALA_EE_SCALA_VERSION:-3.9.0}"
cp="$(cat "$root/target/native/ap0-synth.cp" 2> /dev/null || true)"
snexe="$root/target/out/native0.5/$sv/ap0-synth/ap0-synth"; [ -f "$snexe.exe" ] && snexe="$snexe.exe"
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
    node)      out=$(node --expose-gc "$root/target/out/sjs1/$sv/ap0-synth/ap0-synth-opt/main.js") ;;
    scala-native) out=$("$snexe") ;;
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
