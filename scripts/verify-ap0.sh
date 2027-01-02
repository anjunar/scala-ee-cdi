#!/usr/bin/env bash
# Runs the checks of AP0 (architecture document 17.4) and compares their results with the expected files in
# ap0/expected/. The same script runs locally (Git Bash on Windows) and in CI (Linux and Windows, .github/workflows/ci.yml).
#
#   checks 1 to 11, 13  the conformance program on the JVM: its C-lines equal ap0/expected/conformance.txt
#   check 11            the broken application's bootstrap fails with the problems of ap0/expected/broken.txt
#   check 12            cdiValidate passes ap0-lib (library level) and ap0-app, and fails ap0-broken with the same problems
#                       at the positions of ap0/expected/broken-positions.txt (RR-12)
#   check 14            the forbidden-API scan (scripts/forbidden-api.sh); with --native also the agent trace
#   check 15            cdiReport twice, byte for byte; with --native the native image's lines equal the JVM's
#   phase C5 RR-5       the conformance program again with reflectionScope Annotated in ap0-lib and ap0-app: the same
#                       lines, with only the classes CDI's discovery needs described (Reflection's root rules, RR-5)
#   phase C5            with --native also the conformance program as a native image whose container is bootstrapped
#                       at image build time (ADR-C18): its lines equal the JVM's
#   phase C1 suites     scala-ee-cdi-tests (conformance by CDI section, negative suite): its lines equal
#                       scala-ee-cdi-tests/expected.txt, with --native also as a native image
#   phase C1 plugin     the scripted tests of sbt-scala-ee-cdi and the external build samples/hello, which consume the
#                       published plugin (18.4 M4); `scripted` publishes this build's own modules into the local Ivy
#                       repository first, never an artifact of Scala EE Reflection (E-C7); the scripted test platforms is
#                       an application for Scala.js and Scala Native, validated and run on Node.js and natively (18.9 M3)
#   phase C1 platforms  the link check of scala-ee-annotation and scala-ee-cdi-api: one program linked for Scala.js and
#                       Scala Native, its lines equal on the JVM, Node.js and natively (18.4 M5; needs node and clang)
#   phase C6 platforms  the AP0 conformance program with the container, linked for Scala.js and Scala Native: its
#                       lines equal on the JVM, Node.js and natively (18.9 M1); the deployment reports of its modules for
#                       Scala.js and Scala Native equal the JVM's (18.9 M3)
#   phase C6 suites     scala-ee-cdi-tests on Scala Native and on Node.js: its lines equal expected.txt natively and
#                       expected-js.txt on Node.js, where the checks of 7.5 that need a second thread have
#                       single-threaded counterparts and two lines differ (18.9 M2)
#   phase C5 API        the public API of scala-ee-annotation, scala-ee-cdi-api and scala-ee-cdi-testkit equals the
#                       listings <module>/api.txt (tools/api-listing, 18.8 M7)
#
# Usage: scripts/verify-ap0.sh [--native]
# Environment: SBT (default "sbt --server -batch"); NATIVE_IMAGE (default: native-image, else native-image.cmd).
# Logs go to target/verify-ap0/. Exit 0 when every check passes.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"
# sbt colours its log when it sees a CI environment (GitHub Actions), and the checks below grep plain "[error]" lines:
# colours are off for every sbt this script starts (the first CI run, 2026-12-08, stopped at check 12 without a message).
export SBT_OPTS="${SBT_OPTS:--Xmx4g -Xss4M} -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -Dsbt.color=false"
SBT="${SBT:-sbt --server -batch}"
out="target/verify-ap0"
mkdir -p "$out"
native=false
[ "${1:-}" = "--native" ] && native=true

# Scala Native needs clang: LLVM_BIN for a shell that does not have LLVM on its path, as Reflection's scripts set it.
# Node.js runs the Scala.js programs. Both are needed from the plugin's scripted test platforms on (18.9 M3).
if [ -z "${LLVM_BIN:-}" ] && ! command -v clang > /dev/null && [ -f "C:/Program Files/LLVM/bin/clang.exe" ]; then
  export LLVM_BIN="C:/Program Files/LLVM/bin"
fi

step() { echo "== $*"; }
fail() { echo "FAILED: $*"; exit 1; }
# Runs sbt with the given commands; on failure shows the end of the log. Usage: sbtrun <log> <command>...
sbtrun() {
  local log="$1"; shift
  if ! $SBT "$@" > "$log" 2>&1; then tail -40 "$log"; return 1; fi
}
lines() { grep -aE "$1" "$2" | sed 's/\r$//' || true; }

command -v node > /dev/null || fail "Node.js not found (it runs the Scala.js programs)"

step "compile every module"
sbtrun "$out/compile.log" compile Test/compile || fail "compile"

step "checks 1 to 11 and 13: the conformance program on the JVM"
sbtrun "$out/app-run.log" ap0App/run || fail "ap0App/run"
lines '^C[0-9]' "$out/app-run.log" > "$out/jvm-lines.txt"
diff ap0/expected/conformance.txt "$out/jvm-lines.txt" || fail "conformance lines differ from ap0/expected/conformance.txt"
echo "   $(wc -l < "$out/jvm-lines.txt") lines as expected"

step "check 11: the broken application's bootstrap"
sbtrun "$out/broken-run.log" ap0Broken/run || fail "ap0Broken/run"
lines '^C11 ' "$out/broken-run.log" | awk '{print $1, $2, $3, $4}' > "$out/broken-lines.txt"
diff ap0/expected/broken.txt "$out/broken-lines.txt" || fail "broken lines differ from ap0/expected/broken.txt"

step "check 12: build-time validation"
# `show` prints the task's result, also on a cache hit (ap0App/run has already validated ap0-app), when nothing is logged.
sbtrun "$out/validate.log" "show ap0Lib/cdiValidate" "show ap0App/cdiValidate" || fail "cdiValidate of ap0-lib or ap0-app"
grep -aq "summary level=library beans=5 errors=0" "$out/validate.log" || fail "ap0-lib: unexpected summary"
grep -aq "summary level=application beans=24 errors=0" "$out/validate.log" || fail "ap0-app: unexpected summary"
# C302, the one code of the catalogue that only discovery produces, so that the negative suite cannot (17.9, 12.5)
grep -aq "C302 warning com.acme.app.ImplementsScopedTrait" "$out/validate.log" || fail "ap0-app: the warning C302 is missing"
if $SBT ap0Broken/cdiValidate > "$out/validate-broken.log" 2>&1; then fail "cdiValidate passed ap0-broken"; fi
# "[error] C102 error <subject>: ..." from the forked validator, in the order of ap0/expected/broken.txt
{ grep -aE '^\[error\] C[0-9]{3} error ' "$out/validate-broken.log" || true; } | sed 's/\r$//' | awk '{print "C11", $2, $3, $4}' | awk '!seen[$0]++' > "$out/validate-broken-lines.txt"
diff ap0/expected/broken.txt "$out/validate-broken-lines.txt" || fail "cdiValidate of ap0-broken reports other problems than the bootstrap"
# Part three of phase C5, M11 (RR-12, E-C50): each problem is followed by "  at <file>:<line>:<col>", the declaration its
# subject names, from the source positions Reflection records; a constructor parameter is placed at its constructor.
sed 's/\r$//' "$out/validate-broken.log" \
  | awk '/^\[error\] C[0-9]{3} error /{code=$2; subject=$4; sub(/:$/, "", subject); next} /^\[error\]   at /{if (code != "") print code, subject, $3; code=""}' \
  | awk '!seen[$0]++' > "$out/validate-broken-positions.txt"
diff ap0/expected/broken-positions.txt "$out/validate-broken-positions.txt" || fail "cdiValidate of ap0-broken places its problems elsewhere"

step "check 14: forbidden-API scan"
sbtrun "$out/package.log" annotation/package api/package runtime/package validator/package testkit/package || fail "package"
scripts/forbidden-api.sh | tee "$out/forbidden-api.txt" | tail -1

step "check 15: the deployment report, twice"
report="target/out/jvm/scala-${SCALA_EE_SCALA_VERSION:-3.9.0}/ap0-app/cdi-report.txt"
sbtrun "$out/report-1.log" ap0App/cdiReport || fail "cdiReport"
cp "$report" "$out/cdi-report-1.txt"
sbtrun "$out/report-2.log" ap0App/cdiReport || fail "cdiReport"
cp "$report" "$out/cdi-report-2.txt"
cmp "$out/cdi-report-1.txt" "$out/cdi-report-2.txt" || fail "the deployment report differs between two runs"
echo "   byte-identical, $(wc -l < "$out/cdi-report-1.txt") lines"

step "phase C5 RR-5: the conformance program with reflectionScope Annotated (18.8 M12)"
sbtrun "$out/app-annotated-run.log" "set ap0Lib / reflectionScope := ReflectionScope.Annotated" \
  "set ap0App / reflectionScope := ReflectionScope.Annotated" ap0App/run || fail "ap0App/run with reflectionScope Annotated"
lines '^C[0-9]' "$out/app-annotated-run.log" > "$out/annotated-lines.txt"
diff ap0/expected/conformance.txt "$out/annotated-lines.txt" || fail "conformance lines with reflectionScope Annotated differ"
echo "   $(wc -l < "$out/annotated-lines.txt") lines as expected, only annotated classes described"

step "phase C1 test suites: conformance by CDI section and the negative suite (18.4 M1)"
sbtrun "$out/tests-run.log" tests/run || fail "tests/run (a check failed: see $out/tests-run.log)"
lines '^(S|N|K|T) ' "$out/tests-run.log" > "$out/tests-lines.txt"
diff scala-ee-cdi-tests/expected.txt "$out/tests-lines.txt" || fail "test lines differ from scala-ee-cdi-tests/expected.txt"
echo "   $(tail -1 "$out/tests-lines.txt")"

step "phase C1 plugin: the scripted tests of sbt-scala-ee-cdi and the external sample (18.4 M4)"
# The published artifacts are built with Scala 3.9 LTS only: with another SCALA_EE_SCALA_VERSION, `scripted` would publish
# TASTy that 3.9 cannot read over them, so the step is left out.
if [ -n "${SCALA_EE_SCALA_VERSION:-}" ] && [ "$SCALA_EE_SCALA_VERSION" != "3.9.0" ]; then
  echo "   left out: the plugin and the published artifacts are built with Scala 3.9.0, not $SCALA_EE_SCALA_VERSION"
else
  sbtrun "$out/scripted.log" sbtScalaEeCdi/scripted || fail "sbtScalaEeCdi/scripted (see $out/scripted.log)"
  echo "   $(grep -cF '[info] + cdi/' "$out/scripted.log") scripted tests passed"
  ( cd samples/hello && $SBT run ) > "$out/sample.log" 2>&1 || { tail -40 "$out/sample.log"; fail "samples/hello: run"; }
  grep -q "^Hello, Scala EE CDI!" "$out/sample.log" || fail "samples/hello printed something else (see $out/sample.log)"
  echo "   samples/hello: Hello, Scala EE CDI!"
fi

step "phase C1 platforms: the API's link check on the JVM, Node.js and Scala Native (18.4 M5)"
sbtrun "$out/link-check.log" linkCheck || fail "linkCheck (see $out/link-check.log)"
grep -q "lines identical on the JVM, Node.js and natively" "$out/link-check.log" || fail "the link check found differences"
echo "   $(grep -o '[0-9]* lines identical on the JVM, Node.js and natively' "$out/link-check.log" | head -1)"

step "phase C6 platforms: the AP0 program with the container on the JVM, Node.js and Scala Native (18.9 M1)"
sbtrun "$out/ap0-platforms.log" ap0Platforms || fail "ap0Platforms (see $out/ap0-platforms.log)"
grep -q "lines identical on the JVM, Node.js and natively" "$out/ap0-platforms.log" || fail "the AP0 program differs between the platforms"
echo "   $(grep -o '[0-9]* lines identical on the JVM, Node.js and natively' "$out/ap0-platforms.log" | head -1)"
# Phase C6 M3: the plugin validates the platform rows over their class files and the JVM variants of their libraries;
# their deployment reports equal the JVM's (check 15's report).
sbtrun "$out/platform-reports.log" ap0PlatformsJS/cdiReport ap0PlatformsNative/cdiReport || fail "cdiReport on Scala.js and Scala Native"
for p in sjs1 native0.5; do
  diff "$report" "target/out/$p/scala-${SCALA_EE_SCALA_VERSION:-3.9.0}/ap0-app/cdi-report.txt" || fail "the deployment report on $p differs from the JVM's"
done
echo "   the deployment reports on Scala.js and Scala Native equal the JVM's, $(wc -l < "$report") lines"

step "phase C6 suites: the test suites on Scala Native and on Node.js (18.9 M2)"
sbtrun "$out/tests-platforms.log" testsNative/nativeLink testsJS/fastLinkJS || fail "linking the test suites (see $out/tests-platforms.log)"
sv="scala-${SCALA_EE_SCALA_VERSION:-3.9.0}"
snexe="target/out/native0.5/$sv/scala-ee-cdi-tests/scala-ee-cdi-tests"; [ -f "$snexe.exe" ] && snexe="$snexe.exe"
"$snexe" > "$out/tests-sn-run.log" 2> "$out/tests-sn-run.err" || fail "the test suites failed on Scala Native"
lines '^(S|N|K|T) ' "$out/tests-sn-run.log" > "$out/tests-sn-lines.txt"
diff scala-ee-cdi-tests/expected.txt "$out/tests-sn-lines.txt" || fail "the test lines on Scala Native differ from scala-ee-cdi-tests/expected.txt"
node "target/out/sjs1/$sv/scala-ee-cdi-tests/scala-ee-cdi-tests-fastopt/main.js" > "$out/tests-js-run.log" 2> "$out/tests-js-run.err" \
  || fail "the test suites failed on Node.js"
lines '^(S|N|K|T) ' "$out/tests-js-run.log" > "$out/tests-js-lines.txt"
diff scala-ee-cdi-tests/expected-js.txt "$out/tests-js-lines.txt" || fail "the test lines on Node.js differ from scala-ee-cdi-tests/expected-js.txt"
echo "   Scala Native: $(wc -l < "$out/tests-sn-lines.txt") lines as expected; Node.js: $(wc -l < "$out/tests-js-lines.txt") lines as expected (expected-js.txt)"

step "phase C5 API freeze: the public API equals the recorded listings (18.8 M7)"
sbtrun "$out/api-check.log" "apiListing/run check" || fail "the public API differs from <module>/api.txt (see $out/api-check.log)"
lines ': [0-9]+ lines as recorded' "$out/api-check.log" | sed 's/^/   /'

if $native; then
  step "native image of the conformance program (no metadata file)"
  sbtrun "$out/classpath.log" ap0App/writeClasspath || fail "writeClasspath"
  cp="$(cat target/native/ap0-app.cp)"
  tool="${NATIVE_IMAGE:-$(command -v native-image || command -v native-image.cmd || true)}"
  [ -n "$tool" ] || fail "native-image not found (set NATIVE_IMAGE)"
  "$tool" -cp "$cp" -J-Xmx6g --exact-reachability-metadata -H:+ReportExceptionStackTraces -o target/native/ap0 \
    com.acme.app.Conformance > "$out/native-build.log" 2>&1 || { tail -40 "$out/native-build.log"; fail "native-image"; }
  exe="target/native/ap0"; [ -f "$exe.exe" ] && exe="$exe.exe"
  "$exe" > "$out/native-run.log" 2> "$out/native-run.err" || fail "the native image failed"
  lines '^C[0-9]' "$out/native-run.log" > "$out/native-lines.txt"
  diff "$out/jvm-lines.txt" "$out/native-lines.txt" || fail "native lines differ from the JVM's"
  echo "   $(wc -l < "$out/native-lines.txt") lines identical to the JVM's"

  step "native image of the conformance program, its container bootstrapped at image build time (ADR-C18)"
  # The opt-in of ADR-C18: Scala EE (Reflection, the annotations, the container), the Scala library and the
  # application initialised at build time.
  "$tool" -cp "$cp" -J-Xmx6g --exact-reachability-metadata -H:+ReportExceptionStackTraces \
    --initialize-at-build-time=com.anjunar.scalaee,scala,com.acme \
    -o target/native/ap0-prepared com.acme.app.Conformance > "$out/native-prepared-build.log" 2>&1 \
    || { tail -40 "$out/native-prepared-build.log"; fail "native-image (bootstrapped at build time)"; }
  exe="target/native/ap0-prepared"; [ -f "$exe.exe" ] && exe="$exe.exe"
  "$exe" > "$out/native-prepared-run.log" 2> "$out/native-prepared-run.err" || fail "the native image (bootstrapped at build time) failed"
  lines '^C[0-9]' "$out/native-prepared-run.log" > "$out/native-prepared-lines.txt"
  diff "$out/jvm-lines.txt" "$out/native-prepared-lines.txt" || fail "native lines (bootstrapped at build time) differ from the JVM's"
  echo "   $(wc -l < "$out/native-prepared-lines.txt") lines identical to the JVM's (bootstrapped at image build time)"

  step "check 14: agent trace of the JVM run"
  rm -rf target/agent
  # Without the start-up log (11.7): once it writes a line, java.util.logging reads resources of the JDK (its level names, the
  # time zones), which are not the container's. The native images above run with the log and without metadata.
  printf '%s\n' handlers=java.util.logging.ConsoleHandler com.anjunar.scalaee.level=WARNING > "$out/agent-logging.properties"
  java -agentlib:native-image-agent=config-output-dir=target/agent -Djava.util.logging.config.file="$out/agent-logging.properties" \
    -cp "$cp" com.acme.app.Conformance > "$out/agent-run.log" 2>&1 \
    || fail "the JVM run under the agent"
  grep -o '"glob": *"[^"]*"' target/agent/reachability-metadata.json | sed 's/"glob": *//; s/"//g' | sort > "$out/agent-resources.txt"
  printf '%s\n' META-INF/services/com.anjunar.scalaee.cdi.spi.CDIProvider \
    META-INF/services/com.anjunar.scalaee.reflection.spi.MetadataModule \
    META-INF/services/com.anjunar.scalaee.reflection.spi.ReflectionProvider | sort > "$out/agent-expected.txt"
  diff "$out/agent-expected.txt" "$out/agent-resources.txt" || fail "the agent recorded other resources"

  step "native image of the test suites"
  sbtrun "$out/tests-classpath.log" tests/writeClasspath || fail "tests/writeClasspath"
  "$tool" -cp "$(cat target/native/scala-ee-cdi-tests.cp)" -J-Xmx6g --exact-reachability-metadata -H:+ReportExceptionStackTraces \
    -o target/native/tests com.anjunar.scalaee.cdi.tests.Suite > "$out/tests-native-build.log" 2>&1 \
    || { tail -40 "$out/tests-native-build.log"; fail "native-image of the test suites"; }
  texe="target/native/tests"; [ -f "$texe.exe" ] && texe="$texe.exe"
  "$texe" -Dstdout.encoding=UTF-8 > "$out/tests-native-run.log" 2> "$out/tests-native-run.err" || fail "the native test program failed"
  lines '^(S|N|K|T) ' "$out/tests-native-run.log" > "$out/tests-native-lines.txt"
  diff scala-ee-cdi-tests/expected.txt "$out/tests-native-lines.txt" || fail "native test lines differ from the expected ones"
  echo "   $(wc -l < "$out/tests-native-lines.txt") lines as expected"
fi

echo "verify-ap0: every check passed$($native && echo ' (with the native image)')"
