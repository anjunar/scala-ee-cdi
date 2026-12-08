#!/usr/bin/env bash
# Scala EE CDI against Weld SE on the JVM (architecture document 18.8 M4, evidence E-C42), alternately in fresh
# processes, so that both sides see the same load:
#   synth: ap0/synth's Measure and wsynth.Measure, <rounds> cold processes each; median of every M line.
#   bench: ap0/bench's Bench and wbench.Bench for forms 1, 2, 4, 5 and 6, <rounds> processes each; median of the medians.
# Prerequisites: in the main build sbt "ap0Synth/writeClasspath" "ap0Bench/writeClasspath"; here sbt "writeClasspath".
# Usage: spikes/weld-compare/compare.sh synth|bench <rounds> [out-file]
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
what="${1:?synth or bench}"; n="${2:-5}"; out="${3:-$here/target/compare-$what.txt}"
ours_synth="$(cat "$root/target/native/ap0-synth.cp")"
ours_bench="$(cat "$root/target/native/ap0-bench.cp")"
weld="$(cat "$here/target/weld-cp.txt")"
: > "$out"
median() { sort -n | awk '{v[NR]=$1} END {if (NR==0) print "-"; else if (NR%2) print v[(NR+1)/2]; else printf "%.2f\n", (v[NR/2]+v[NR/2+1])/2}'; }
values() { sort -n | tr '\n' ' '; }
# The programs format numbers in the default locale; a decimal comma becomes a point.
decimal() { sed -E 's/([0-9]),([0-9])/\1.\2/g'; }
case "$what" in
  synth)
    for i in $(seq 1 "$n"); do
      echo "== cdi $i" >> "$out";  java -cp "$ours_synth" synth.Measure 2>&1 | grep '^M ' >> "$out"
      echo "== weld $i" >> "$out"; java -cp "$weld" wsynth.Measure 2>&1 | grep '^M ' >> "$out"
    done
    for key in registry-ms bootstrap-cold-ms bootstrap-cold-incl-registry-ms first-get-ms first-event-to-100-observers-ms heap-after-bootstrap-mb bootstrap-warm-median-ms; do
      for side in cdi weld; do
        vs=$(awk -v s="$side" -v k="M $key=" '/^== /{cur=$2} cur==s && index($0,k)==1 {sub(k,""); split($0, b, " "); print b[1]}' "$out")
        echo "$key $side median=$(echo "$vs" | median) runs=[$(echo "$vs" | values)]"
      done
    done
    grep -m1 '^M classes-in-registry' "$out" || true
    grep -m1 '^M classes-listed' "$out" || true ;;
  bench)
    for i in $(seq 1 "$n"); do
      for form in 1 2 4 5 6; do
        echo "== cdi $form $i" >> "$out";  java -cp "$ours_bench" bench.Bench "$form" 2>&1 | grep '^B ' | grep -v '^B sink\|^B runtime' | decimal >> "$out"
        echo "== weld $form $i" >> "$out"; java -cp "$weld" wbench.Bench "$form" 2>&1 | grep '^B ' | grep -v '^B sink\|^B runtime' | decimal >> "$out"
      done
    done
    for form in 1 2 4 5 6; do
      for side in cdi weld; do
        label=$(awk -v s="$side" -v f="$form" '/^== /{cs=$2; cf=$3; next} cs==s && cf==f {sub(/^B /,""); sub(/ +ns=.*/,""); print; exit}' "$out")
        vs=$(awk -v s="$side" -v f="$form" '/^== /{cs=$2; cf=$3; next} cs==s && cf==f {match($0, /ns=[0-9.]+/); print substr($0, RSTART+3, RLENGTH-3)}' "$out")
        echo "form $form $side median=$(echo "$vs" | median) ns runs=[$(echo "$vs" | values)] ($label)"
      done
    done ;;
  *) echo "synth or bench"; exit 2 ;;
esac
