#!/usr/bin/env bash
# Check 14 of the architecture document (17.4): the forbidden-API scan of Scala EE Reflection's ADR-007 over the
# bytecode of Scala EE CDI's own modules. Disassembles every class with javap and reports each invoke or field access
# of a forbidden member. Lambdas and string concatenation use invokedynamic with a Lookup in their bootstrap method;
# that is not a lookup call (ADR-007) and does not appear in javap -c's instruction comments.
#
# Usage (Git Bash, after `sbt package` of the modules): scripts/forbidden-api.sh [jar ...]
# Default jars: scala-ee-annotation, scala-ee-cdi-api, scala-ee-cdi-runtime, scala-ee-cdi-validator, scala-ee-cdi-testkit.
# Exit 0 when nothing is found, 1 otherwise.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
out="$root/target/out/jvm/scala-${SCALA_EE_SCALA_VERSION:-3.9.0}"
# The version of this build's artifacts, from version.sbt.
version="$(sed -n 's/.*version *:= *"\([^"]*\)".*/\1/p' "$root/version.sbt")"
if [ "$#" -gt 0 ]; then jars=("$@"); else
  jars=(
    "$out/scala-ee-annotation/scala-ee-annotation_3-$version.jar"
    "$out/scala-ee-cdi-api/scala-ee-cdi-api_3-$version.jar"
    "$out/scala-ee-cdi-runtime/scala-ee-cdi-runtime_3-$version.jar"
    "$out/scala-ee-cdi-validator/scala-ee-cdi-validator_3-$version.jar"
    "$out/scala-ee-cdi-testkit/scala-ee-cdi-testkit_3-$version.jar"
  )
fi

# The members ADR-007 forbids everywhere, as javap prints them in instruction comments.
forbidden='(Method|InterfaceMethod|Field) (java/lang/reflect/Method\.invoke|java/lang/reflect/Constructor\.newInstance|java/lang/reflect/Field\.(get|set)|java/lang/reflect/InvocationHandler\.invokeDefault|java/lang/Class\.forName|java/lang/ClassLoader\.loadClass|java/lang/Class\.(getMethods|getDeclared[A-Za-z]*|getFields|getConstructors|getAnnotations|getAnnotation|newInstance)|java/lang/reflect/Array\.|java/lang/invoke/MethodHandles\.(lookup|privateLookupIn|publicLookup)|java/lang/invoke/MethodHandles\$Lookup\.|sun/misc/Unsafe|jdk/internal/misc/Unsafe|java/io/ObjectOutputStream|java/io/ObjectInputStream|java/lang/reflect/Proxy\.|net/bytebuddy/|javassist/|net/sf/cglib/|org/objectweb/asm/)'

total=0
found=0
for jar in "${jars[@]}"; do
  [ -f "$jar" ] || { echo "missing $jar (run sbt package first)"; exit 2; }
  classes=$(unzip -Z1 "$jar" | grep '\.class$' | sed 's/\.class$//' | tr '/' '.')
  count=$(printf '%s\n' "$classes" | grep -c . || true)
  total=$((total + count))
  hits=$(printf '%s\n' "$classes" | xargs -n 200 javap -c -p -cp "$jar" 2>/dev/null | grep -E "^(Compiled from|[a-z].*class |  [a-z].*\(|.*// $forbidden)" | grep -B2 -E "// $forbidden" | grep -v '^--$' || true)
  n=$(printf '%s\n' "$hits" | grep -cE "// $forbidden" || true)
  echo "scanned $(basename "$jar"): $count classes, $n forbidden references"
  if [ "$n" -gt 0 ]; then printf '%s\n' "$hits"; found=$((found + n)); fi
done
echo "summary classes=$total forbidden=$found"
[ "$found" -eq 0 ]
