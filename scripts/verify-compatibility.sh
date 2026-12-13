#!/usr/bin/env bash
# Phase C5, part three, M13 (architecture document 18.8; docs/compatibility.md): binary (MiMa) and TASTy (TASTy-MiMa)
# compatibility of this build with its published releases, the baselines of project/compatibility-baselines.txt.
#
# Checked: scala-ee-annotation and scala-ee-cdi-api (JVM rows: MiMa and TASTy-MiMa; Scala.js rows: TASTy-MiMa),
# scala-ee-cdi-testkit (JVM row: MiMa and TASTy-MiMa; Scala.js row: TASTy-MiMa, since phase C6 M4) and the plugin
# sbt-scala-ee-cdi (MiMa and TASTy-MiMa). The container and the validator are no API (build.sbt, "Compatibility").
#
# 1. Each baseline is built from the tag v<version>. Without the tag:
#    - while this checkout's version (version.sbt) is not above the baseline (1.0.0-SNAPSHOT, or 1.0.0 on the release
#      commit before the tag is set), from the commit HEAD, and the summary says "no released baseline yet": that proves
#      the wiring, not the compatibility of a release;
#    - once the version is above the baseline, the missing tag fails the check: it never compares with itself then.
#    --baseline <commit or tag> builds the newest baseline from another commit; --baseline-dir <dir> from the files of a
#    directory as they are, its target directories left out (before a commit, or for a deliberate negative run).
# 2. The baseline's sources are exported with `git archive` into a scratch directory (no worktree, no branch), its
#    version.sbt set to the baseline's version, and every published artifact of it (`publishAllLocal`) published into
#    the local repository of a scratch Ivy home, never into ~/.ivy2/local. Scala EE Reflection's artifacts, which the
#    baseline and this checkout resolve, are copied into that repository first from REFLECTION_IVY_HOME (read only;
#    default: the Ivy home of SBT_OPTS' -Dsbt.ivy.home, else ~/.ivy2); what is not there is resolved from Maven Central.
# 3. This checkout's sbt, with the same Ivy home, runs mimaReportBinaryIssues and tastyMiMaReportIssues, which resolve the
#    baselines from that repository (the real ones from Maven Central once they are published: then --use-published
#    skips steps 1 and 2).
#
# The check runs with Scala 3.9.0, the version releases are published with (SCALA_EE_SCALA_VERSION is cleared).
#
# Usage (Git Bash or Linux, project root):
#   scripts/verify-compatibility.sh [--baseline <ref> | --baseline-dir <dir>] [--use-published]
# Environment: SBT (default "sbt --server -batch"), COMPAT_DIR (default target/compatibility: logs, the summary and the
# scratch directories), REFLECTION_IVY_HOME. Exit 0 when every check passes.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"
SBT="${SBT:-sbt --server -batch}"
baseline_ref=""
baseline_dir=""
use_published=false
while [ "$#" -gt 0 ]; do
  case "$1" in
    --baseline) baseline_ref="$2"; shift 2 ;;
    --baseline-dir) baseline_dir="$(cd "$2" && pwd)"; shift 2 ;;
    --use-published) use_published=true; shift ;;
    *) echo "unknown argument: $1"; exit 2 ;;
  esac
done

dir="${COMPAT_DIR:-$root/target/compatibility}"
stamp="$(date +%Y%m%d%H%M%S)"
mkdir -p "$dir"
dir="$(cd "$dir" && pwd)"
summary="$dir/compatibility-summary.txt"
: > "$summary"
say() { echo "$*" | tee -a "$summary"; }
failures=0
result() { if [ "$1" = ok ]; then say "PASS $2"; else say "FAIL $2"; failures=$((failures + 1)); fi; }

# major.minor.patch of a version as one comparable number; the qualifier (-SNAPSHOT) is left out.
core() { echo "$1" | sed -n 's/^\([0-9]*\)\.\([0-9]*\)\.\([0-9]*\).*/\1 \2 \3/p' | awk '{ printf "%06d%06d%06d", $1, $2, $3 }'; }
above() { [ "$(core "$1")" \> "$(core "$2")" ]; }

baselines=()
while IFS= read -r line; do
  line="$(echo "$line" | tr -d '\r' | sed 's/^ *//; s/ *$//')"
  case "$line" in ''|'#'*) ;; *) baselines+=("$line") ;; esac
done < project/compatibility-baselines.txt
[ "${#baselines[@]}" -gt 0 ] || { echo "project/compatibility-baselines.txt names no baseline"; exit 2; }
newest="$(for b in "${baselines[@]}"; do echo "$(core "$b") $b"; done | sort | tail -1 | cut -d' ' -f2)"
current="$(sed -n 's/.*version *:= *"\([^"]*\)".*/\1/p' version.sbt)"

original_opts="${SBT_OPTS:-}"
ivy="$dir/ivy-$stamp"
mkdir -p "$ivy/local/com.anjunar"
unset SCALA_EE_SCALA_VERSION
base_opts="$(echo "${SBT_OPTS:--Xmx4g -Xss4M}" | sed 's/-Dsbt\.ivy\.home=[^ ]*//g')"
export SBT_OPTS="$base_opts -Dsbt.ivy.home=$ivy -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 -Dsbt.color=false"

say "# verify-compatibility.sh, $(date +%Y-%m-%dT%H:%M:%S): this checkout $(git rev-parse --short HEAD), version $current, Scala 3.9.0"
say "# baselines (project/compatibility-baselines.txt): ${baselines[*]}"
say "# scratch Ivy home: $ivy"

if ! $use_published; then
  reflection_ivy="${REFLECTION_IVY_HOME:-$(echo "$original_opts" | sed -n 's/.*-Dsbt\.ivy\.home=\([^ ]*\).*/\1/p')}"
  [ -n "$reflection_ivy" ] || reflection_ivy="$HOME/.ivy2"
  n=0
  for m in "$reflection_ivy"/local/com.anjunar/*reflection*; do
    [ -d "$m" ] || continue
    cp -r "$m" "$ivy/local/com.anjunar/"
    n=$((n + 1))
  done
  # None there (CI, since Reflection is on Maven Central): the builds resolve it from Central.
  say "# Scala EE Reflection's artifacts copied from $reflection_ivy: $n modules$(if [ "$n" -eq 0 ]; then echo ", so they are resolved from Maven Central"; fi)"
fi

for b in "${baselines[@]}"; do
  tag="v$b"
  note=""
  if $use_published; then
    if git rev-parse -q --verify "refs/tags/$tag" > /dev/null; then commit="$tag = $(git rev-parse --short "$tag^{commit}")"; else commit="commit unknown: no tag $tag"; fi
    say "# baseline $b: the published artifacts (Maven Central); $commit"
    continue
  fi
  if [ -n "$baseline_dir" ] && [ "$b" = "$newest" ]; then source="dir"; note=" (--baseline-dir)"
  elif [ -n "$baseline_ref" ] && [ "$b" = "$newest" ]; then source="$baseline_ref"; note=" (--baseline)"
  elif git rev-parse -q --verify "refs/tags/$tag" > /dev/null; then source="$tag"
  elif ! above "$current" "$b"; then
    source="HEAD"
    note=" - no released baseline yet: no tag $tag, and version $current is not above $b, so the baseline is this checkout's last commit; that proves the wiring, not the compatibility of a release"
  else
    result fail "baseline $b: no tag $tag in this checkout, and version $current is above it; fetch the tags (git fetch --tags) or run with --use-published"
    continue
  fi
  work="$dir/baseline-$b-$stamp"
  mkdir -p "$work"
  if [ "$source" = dir ]; then
    say "# baseline $b built from the directory $baseline_dir$note"
    tar -C "$baseline_dir" --exclude=./target --exclude='*/target' --exclude=./.git --exclude=./.idea --exclude=./.bsp -cf - . | tar -x -C "$work"
  else
    commit="$(git rev-parse --short "$source^{commit}")"
    say "# baseline $b built from $source = $commit ($(git log -1 --format=%s "$commit"))$note"
    git archive --format=tar "$commit" | tar -x -C "$work"
  fi
  printf 'ThisBuild / version := "%s"\n' "$b" > "$work/version.sbt"
  if ( cd "$work" && SBT_LOCAL_CACHE="$dir/cache-baseline-$b-$stamp" $SBT publishAllLocal ) > "$dir/baseline-$b-publish.log" 2>&1; then
    jars="$(find "$ivy/local/com.anjunar" -path "*/$b/jars/*.jar" ! -name '*-sources.jar' ! -name '*-javadoc.jar' | wc -l | tr -d ' ')"
    say "# published baseline $b: $jars JARs"
    if [ "$jars" -ge 14 ]; then result ok "the baseline $b is in the scratch repository ($jars JARs)"; else result fail "the baseline $b has $jars JARs, not 14 (see $dir/baseline-$b-publish.log)"; fi
  else
    tail -30 "$dir/baseline-$b-publish.log"
    result fail "publishing the baseline $b (see $dir/baseline-$b-publish.log)"
  fi
done

checks=(
  "annotation/mimaReportBinaryIssues" "api/mimaReportBinaryIssues" "testkit/mimaReportBinaryIssues" "sbtScalaEeCdi/mimaReportBinaryIssues"
  "annotation/tastyMiMaReportIssues" "api/tastyMiMaReportIssues" "testkit/tastyMiMaReportIssues" "sbtScalaEeCdi/tastyMiMaReportIssues"
  "annotationJS/tastyMiMaReportIssues" "apiJS/tastyMiMaReportIssues" "testkitJS/tastyMiMaReportIssues"
)
# One sbt process for all of them; sbt stops at the first check that fails, and its errors name the problems.
if [ "$failures" -eq 0 ]; then
  log="$dir/checks.log"
  if SBT_LOCAL_CACHE="$dir/cache-checks-$stamp" $SBT "${checks[@]}" > "$log" 2>&1; then
    for c in "${checks[@]}"; do result ok "$c"; done
  else
    grep -aE "\[error\]" "$log" | grep -avE "^\[error\][[:space:]]+at " | head -30 | tee -a "$summary"
    result fail "the compatibility checks (see $log)"
  fi
fi

say "# $(if [ "$failures" -eq 0 ]; then echo "every check passed"; else echo "$failures failed"; fi)"
[ "$failures" -eq 0 ]
