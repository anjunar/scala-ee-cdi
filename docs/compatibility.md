# Compatibility of Scala EE CDI releases

What a release promises its users, and how the build checks it (architecture document 12.1, 18.8, part three, M13).

## 1. The rule

From 1.0.0 on, versions follow semantic versioning (`versionScheme := "early-semver"`):

* a **patch** release (1.0.1) fixes defects and changes no API;
* a **minor** release (1.1.0) may add API, for example CDI 5.0's `@Reserve`, `@Eager` or `@AutoClose` (Q-C11, E-C46),
  and stays binary and TASTy compatible with every earlier 1.x release;
* a **major** release (2.0.0) may break compatibility.

Scala EE CDI 1.x is built on Scala EE Reflection 1.x. A release of CDI names the Reflection release it was built and
tested with; a later Reflection 1.x is compatible by Reflection's own rule (its `docs/guide/compatibility.md`).

## 2. What is API

| Artifact | API | Checked by |
|---|---|---|
| `scala-ee-annotation` (JVM, Scala.js, Scala Native) | yes | the listing `api.txt`; MiMa and TASTy-MiMa (JVM), TASTy-MiMa (Scala.js) |
| `scala-ee-cdi-api` (JVM, Scala.js, Scala Native) | yes, `spi` included: extensions compile against it | the same |
| `scala-ee-cdi-testkit` (JVM, Scala.js, Scala Native) | yes | the listing; MiMa and TASTy-MiMa (JVM), TASTy-MiMa (Scala.js) |
| `sbt-scala-ee-cdi` | yes: its keys and tasks are a build's API | MiMa and TASTy-MiMa |
| `scala-ee-cdi-runtime` (JVM, Scala.js, Scala Native) | no: an application reaches the container through `SeContainerInitializer` and the API's provider lookup | the suites |
| `scala-ee-cdi-validator` | no: the plugin runs the validator of its own release | the scripted tests |

The Scala Native rows are compiled from the same sources as the JVM and Scala.js rows and are not checked separately,
as in Reflection's build.

Behaviour that users rely on is part of the promise too: the diagnostic codes (C1xx definition errors, C2xx deployment
problems, C3xx warnings) keep their meaning, and a deployment that validates under 1.0 validates under every 1.x, unless
it relied on a defect.

## 3. The checks

* **The API listing** (since phase C5 M7, E-C45): `tools/api-listing` writes the public definitions of annotation, API
  and test kit to `<module>/api.txt`; a step of `scripts/verify-ap0.sh` compares them. Every change of the API is a
  change of that file, recorded with `sbt "apiListing/run write"` and reviewed as such.
* **MiMa and TASTy-MiMa** against every version of `project/compatibility-baselines.txt` (since M13):
  `scripts/verify-compatibility.sh`. TASTy-MiMa runs through Scala EE Reflection's port of sbt-tasty-mima's task to
  sbt 2 (`project/TastyMima.scala`). Both compare the JAR, what is published (E-C52).
* **Traits only the container implements.** Configurators and the container's other handles of `spi`
  (`ObserverMethodConfigurator` and its kind) are obtained from the container and called; no extension or application
  implements them. A minor release may add an abstract method to such a trait, as CDI's own minor versions do: no
  caller breaks, while MiMa reports a `ReversedMissingMethodProblem` and TASTy-MiMa a new abstract member. Each such
  method is filtered by name, with the release that added it, in `containerImplemented` (`build.sbt`), and nothing
  else of the API is filtered. 1.1.0: `ObserverMethodConfigurator.transactionPhase` (8.4, A-C2, E-C62).
* **Not checked: Reflection's generated code**, its metadata classes `C$$Reflection` and the package
  `com.anjunar.scalaee.reflection.generated`. No caller refers to them, and Reflection's ABI version governs their
  compatibility. MiMa reads the TASTy file that a class file names, so the JARs of annotation, API and test kit keep the
  generated TASTy files that Reflection's plugin leaves out elsewhere (`keepGeneratedTasty` in `build.sbt`, 5, 68 and
  2 KB compressed), until Reflection offers a way (RR-35).

Until 1.0.0 is published there is no released baseline. The script then builds the baseline from the last commit (or,
with `--baseline-dir`, from a directory) and publishes it into a scratch Ivy home as version 1.0.0: that proves the
wiring, not the compatibility of a release. Once the tag `v1.0.0` exists, the baseline is built from it; once 1.0.0 is
on Maven Central, `--use-published` resolves it from there.

## 4. After a release

A published 1.x release adds its version to `project/compatibility-baselines.txt`, so that later releases stay
compatible with what it added (docs/release.md). A major release replaces the list with its own first release.
