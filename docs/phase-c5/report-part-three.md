# Phase C5 report, part three: Reflection 1.0, source positions, the release preparation

| | |
|---|---|
| Date | 2026-12-05 |
| Phase | C5 of the roadmap (architecture document 18.1), working plan 18.8, part three: milestones M10 to M14 |
| Commits | `44e69f4` on `master` (2026-12-05), after `3dbea7c` (the owner's decisions on Q-C11 and Q-C16); the commit reference recorded after it. Not pushed |
| Builds on | Scala EE Reflection 1.0.0-SNAPSHOT `ac44447`, its 1.0 freeze (phases 6a-P, 6b and 6c), published from a clone into a private Ivy home, as for parts one and two. The owner's `~/.ivy2/local` was left unchanged |
| Evidence | E-C49 to E-C53 (`docs/evidence/`), Appendix A of the architecture document |
| Result | Part three built as planned (18.8 [D]): Reflection 1.0 consumed with one migrated call; `cdiValidate`'s problems at their source positions, in the log and in IDEs; RR-28, RR-30, RR-29 and RR-5 put to use, RR-24 not, with its reason; the release prepared up to the owner's steps (version `1.0.0-SNAPSHOT`, POM, signing, staging, MiMa and TASTy-MiMa with a script and a CI job, the release documents). Every budget of 17.6 met on a quiet machine (section 3); the full verification green with Scala 3.9.0 and 3.10.1 on Windows, on the JVM and in native images; the Linux CI run waits for the owner's push. Open for the owner: Q-C17 (the licence), the commit and the push, Reflection's publication, the release of 1.0.0 (section 5) |

## 1. What part three built

Part three was planned when Reflection reached its 1.0 freeze at `ac44447` (18.8 **[D]**): consume it, put to use what
it met of section 14, and prepare this build's 1.0, so that the release follows Reflection's 1.0.0 on Maven Central
with nothing left but the owner's steps. The release itself is not part of it: a release of this build must not depend
on a snapshot of Reflection.

| Milestone (18.8) | State | Where | Evidence |
|---|---|---|---|
| M10 Reflection 1.0 | Built: `ac44447` consumed, CI pinned to it, its publication step no longer lifts `publish / skip` (RR-25). The migration was one call, `TypeAlgebra.builtIn(s)`, a lookup by `SymbolId` since 1.0. `tools/api-listing` leaves out the default arguments the compiler fills in for Reflection's request annotations, which gained parameters at the freeze; the listings stay as recorded in M7 | 14, 12.3 | E-C49 |
| M11 Source positions | Built (RR-12): the validator places each problem at its class or member from Reflection's `SourcePositions`, as a line of its own after the diagnostic; the plugin publishes it through sbt's build server. A parameter's problem is placed at its constructor or method, because Reflection 1.0 records no positions of parameters. Check 12 compares the broken application's six problems with their positions; the scripted test `cdi/positions` is new, `cdi/three-modules` checks the column | 12.4, 12.5 | E-C50 |
| M12 The other requirements | Built: RR-28, `@Inject` carries `@proxiedConstructor`, and an intercepted class with an `@Inject` secondary constructor is its own S4 subclass (9.1). RR-30, `@NormalScope` asks for the delegating forms only; a decorated normal-scoped class that no interceptor binds has no S4 (9.4, C205's new negative case). RR-29, a test in `cdi/normal-scopes` with a base class in the library. RR-5, `@reflect` on `trait Extension`, and a step of `verify-ap0.sh` runs the AP0 program under `reflectionScope Annotated`. RR-24 is not used: decoding is per class. The API listing changes in three meta-annotations, no signature | 9.1, 9.4, 12.3, 14 | E-C51 |
| M13 Release preparation | Built: version `1.0.0-SNAPSHOT`, the POM (description, home page, SCM, developer, licence, version scheme), `sbt-pgp`, staging for the Central Portal, `publishAllLocal` and `publishAllSigned`; the licence MIT as the working assumption of Q-C17; MiMa and TASTy-MiMa for annotation, API, test kit and plugin against `project/compatibility-baselines.txt`, through `scripts/verify-compatibility.sh` and a CI job; `docs/release.md`, `docs/compatibility.md`, `CHANGELOG.md`, the README | 12.1, 16.4 | E-C52 |
| M14 Close | The budgets of 17.6 measured alternately against M9's images and, on the JVM, against M9's code; `cdiValidate` cold and on a cache hit, alternately with M9's code; the full verification with Scala 3.9.0 and 3.10.1; this report | 17.9 | E-C53 |

Tests added by part three: one conformance check (190 after the gaps of E-C48, 191 now: S4 through an `@Inject`
secondary constructor, M12); one negative case (72, now 73: C205 for a decorated normal-scoped class injected through
its class, M12); one scripted test (4, now 5: `cdi/positions`, M11) and a bean class with a base class in the library
in `cdi/normal-scopes` (M12); check 12 with positions (M11); the AP0 program under `reflectionScope Annotated` (M12);
the native image of the suites 270 lines (268 after M11). The compatibility checks are a script of their own
(`scripts/verify-compatibility.sh`, ten checks, M13).

## 2. Acceptance criteria (18.2)

| Criterion | Result |
|---|---|
| Every phase: the conformance suite green on the JVM and in a native image, on Linux and Windows, for Scala 3.9 LTS and the current Next release | **Windows: met** for Scala 3.9.0 (644 s, E-C52) and 3.10.1 (405 s, E-C53), on the JVM and in native images: 191 conformance checks, 73 negative cases, 5 test-kit checks, 270 lines in the native image of the test suites, the AP0 program natively, bootstrapped at image build time and under `Annotated`, the API listings as recorded (7, 481 and 24 lines). **Linux: not run yet**; CI runs the same script, and now the compatibility script, on Linux and Windows when the owner pushes. With 3.10.1 the published plugin, its scripted tests and the sample are left out, as in every earlier phase |
| Every phase: no new forbidden-API finding | Met: the scan finds nothing in 426 classes (423 after the gaps of E-C48, 425 after M11 with the validator's `Positions`); the agent trace of the JVM run passes |
| Every phase: every unsupported construct the phase introduces covered by a negative test with its code | Met: the one construct part three made unsupported, a decorated normal-scoped class that no interceptor binds, injected through its class, is C205's new negative case (M12). M11 added positions, no code; M13 no runtime behaviour |
| C5 (18.1): 1.0 | **Prepared, not released** (18.8 [D]): everything Maven Central requires is in the build (E-C52 F1), and the compatibility checks run against a baseline built from the working tree. The release is the owner's, by `docs/release.md`, after Reflection's 1.0.0 is on Maven Central and Q-C17 is decided |
| Part three (18.8): Reflection 1.0 consumed | Met (M10, E-C49) |
| Part three (18.8): RR-12, RR-28, RR-30, RR-29, RR-5 put to use, RR-24 used or the reason why not | Met (M11, M12; E-C50, E-C51). RR-24 is not used: Reflection decodes a class as a whole on first member access, and the bootstrap reads the bean constructor of every discovered class, so the index would save no decoding (E-C51 section 5) |
| Part three (18.8): MiMa and TASTy-MiMa against 1.0.0 | Met as far as possible before a release (E-C52): all ten checks pass against a baseline built from the working tree, and fail, MiMa and TASTy-MiMa, on the JVM and on Scala.js, against a baseline with a public object more. Against a released 1.0.0 they run once it exists |

## 3. Measurements (17.6; E-C53)

`ap0/synth` (1,110 beans), five cold processes per variant, medians, on a quiet machine (load 8 % before the series,
4 % after it); both native images built with `--exact-reachability-metadata` and no metadata file (10,167 types
reachable without the opt-in, 10,161 after the gaps of E-C48), the second with the opt-in of ADR-C18,
`--initialize-at-build-time=com.anjunar.scalaee,scala,synth`.

| Measurement | Part one (E-C43) | Part two (E-C47) | Part three (E-C53) | Budget (17.6) |
|---|---|---|---|---|
| JVM bootstrap, cold, registry included | 682.4 ms | 667.1 ms | 662.2 ms | 750 ms |
| The same, alternated 15 times with M9's code (part three / M9), two orders | | | 676.0 / 696.8 ms, 702.6 / 704.0 ms | |
| JVM bootstrap, warm | 15.1 ms | 14.9 ms | 15.3 ms | 100 ms |
| Native bootstrap, cold, registry included, run-time bootstrap | 20.1 ms | 19.8 ms | 19.4 ms | 20 ms |
| The same, alternated 21 times with M9's image (part three / M9), two orders | | | 19.1 / 19.6 ms, 19.3 / 19.6 ms | |
| Native bootstrap with the opt-in of ADR-C18 | | 0.4 ms | 0.4 ms | 1 ms |
| The same, alternated 21 times with M9's image | | 0.4 / 0.4 ms (against M6) | 0.4 / 0.4 ms | |
| Native bootstrap, warm (without / with the opt-in) | 5.2 ms | 4.9 / 4.8 ms | 5.1 / 4.7 ms | |
| Heap after the bootstrap, JVM / native / native with the opt-in | 10.7 / 6.0 MB | 10.7 / 6.0 / 0.0 MB | 10.6 / 6.0 / 0.0 MB | |
| Executable without / with the opt-in | 23.8 MiB | 23.7 / 30.0 MiB | 23.7 / 30.1 MiB | |
| `cdiValidate`, cold / the task on a cache hit | 791 / 30 ms | 775 / 30 ms | 767 / 30 to 35 ms | 5 s / 0.5 s |

Every budget is met. The alternations, run in the same minutes as the images and the class path of M9, show that part
three costs nothing: natively the container's cold bootstrap is 0.4 to 0.6 ms shorter than M9's in both orders, the
registry unchanged at 2.6 to 2.7 ms; on the cold JVM the difference is within the spread. Part three changed which
proxies a class requests (RR-30) and Reflection 1.0 decodes a descriptor per class on first member access; which of
the two gives the native half millisecond was not separated, since both are kept (E-C53 F2).

The whole sbt command of a `cdiValidate` cache hit took 6.1 to 7.0 s, 2.2 to 2.5 times E-C47's 2.8 s, in sbt's and
Reflection's tasks of the module, not in the validation. Cache hits alternately with M9's code took as long or longer
(6.8 to 7.7 s): the difference was the day's, not the code's (E-C53 F4). A single measurement of a whole sbt command is
no measurement of a change; the alternation is.

## 4. Decisions and deviations

Decisions taken in the work and recorded in the architecture document as **[D]**, each the recommendation the owner
asked to be taken without asking:

* **A source position is a line of its own after the diagnostic** (12.4, E-C50 F2), not a change of the diagnostic
  line: checks, the Weld comparison and a user's grep of `C2xx error` keep working, and a terminal shows
  `file:line:col` as a link. A parameter's problem is placed at its constructor or method until Reflection records
  positions of parameters; a subject that names no member (an extension's `addBean`) at the extension class.
* **The plugin publishes diagnostics only for the module's own sources** (E-C50 F3): a deployment problem of a
  library's bean appears in the application's log with its position, not as an IDE diagnostic of the library.
* **RR-30: a decorated normal-scoped class that no interceptor binds has no S4** (9.4, E-C51 F2): the rule is now one
  for every scope, a subclass only where an interceptor binds the class. Injecting such a class through its class is
  C205, whose hint says to inject a trait the class implements. It saves about 7 KB of native image per
  normal-scoped class.
* **RR-24 is not used** (14, E-C51 section 5): a member-level annotation index saves nothing while decoding is per class and
  the bootstrap reads the bean constructor of every discovered class, so every class is decoded anyway.
* **The plugin keeps Reflection's default `reflectionScope All`** (12.3): `Annotated` describes what CDI discovers
  since RR-5, and the README recommends it for small native images; a class selected with `addBeanClasses` that carries
  no annotation must then be named in `reflectionInclude`.
* **What is API in the sense of compatibility** (12.1, `docs/compatibility.md`): the annotation, API and test-kit
  modules and the plugin; the runtime and the validator are not, since an application reaches the container through
  the API and the plugin runs the validator of its own release.
* **The compatibility checks compare the JAR, and leave out Reflection's generated code** (E-C52 F3, F5): MiMa's
  default, the class directory, does not hold Reflection's generated classes; their compatibility is governed by
  Reflection's ABI version, and no caller refers to them.
* **The three checked libraries keep Reflection's generated TASTy files** (`keepGeneratedTasty`, E-C52 F2), 5, 68 and
  2 KB compressed, of which nothing reaches a native image, until Reflection offers a way (RR-35, new).
* **The plugin's version is a `String` in a package-private object** (E-C52 F4): as a constant, its literal type would
  have made every release TASTy-incompatible with the one before.
* **Q-C17's working assumption: MIT** (16.4, E-C52), as Scala EE Reflection's: `LICENSE`, `ThisBuild / licenses`, the
  README's last line. The owner decides it before the release commit.
* **Until 1.0.0 is published, the baseline is built from the last commit or a directory** and published into a scratch
  Ivy home as 1.0.0 (`docs/compatibility.md` section 3): that proves the wiring, not a release's compatibility.

Deviations from the working plan (18.8): none in content. M11 found that the scripted test `cdi/three-modules` called
the build server's lookup without the build root M11 added (E-C50 section 7); M13's first runs found the three things
above (RR-35, MiMa's class directory, the plugin's version constant), each fixed in M13.

## 5. Open items for the owner

1. **Q-C17, the licence.** Open, on the working assumption MIT, as Reflection's (`LICENSE`, `ThisBuild / licenses`,
   the README's last line, E-C52). Needed before the release commit; another licence changes those three places.
2. **Committed, not pushed.** Part three (M10 to M14) is committed in `44e69f4` on `master`, after `3dbea7c`; the owner pushes (item 4).
3. **Publish Reflection `ac44447` or later into the local Ivy repository**, or move this build to Reflection 1.0.0 from
   Maven Central (`docs/release.md` section 3). The owner's Ivy repository still holds `f40e476`; since part three the
   plugin and the validator also need Reflection 1.0's `SourcePositions` and the API its `@proxiedConstructor`.
4. **The push and the first CI run**, on Linux and Windows, for Scala 3.9.0 and 3.10.1, both jobs: the verification
   (pinned to Reflection `ac44447`) and the compatibility check. Phases C1 to C5 count as complete on Linux only after
   it.
5. **The release of 1.0.0**, by `docs/release.md`, after Reflection's 1.0.0 is on Maven Central: the namespace
   `com.anjunar` on the Central Portal, the credentials and the signing key, the release commit and the tag `v1.0.0`,
   `publishAllSigned` and the upload. No session publishes, signs, uploads or tags. Once 1.0.0 is published, the
   compatibility script compares with the tag (or with `--use-published`).
6. Upstream, for Reflection (14): RR-31 (type information of the primitive wrappers), RR-33 (the proxy shape of a type
   argument, for `InterceptionFactory[T]`), RR-34 (the per-class metadata initialisable at image build time without
   the application's packages, ADR-C18), RR-35 (new: a JAR of a described module that MiMa can read); from Reflection's
   own list, protected primary constructors for S4 and positions of parameters.
7. Not built and left for later: the runtime on Scala.js and Scala Native (after 1.0, 18.1); CDI 5.0's `@Reserve`,
   `@Eager` and `@AutoClose` as additions after 1.0 (Q-C11, decided 2026-12-04).

## 6. Next

Phase C5 is built: everything that can be done before Reflection's 1.0.0 is on Maven Central is done and verified on
Windows. What remains is the owner's: Q-C17, the commit and the push with the first CI run on Linux, the publication of
Reflection, and the release of 1.0.0 by `docs/release.md`. After 1.0 the roadmap (18.1) takes the core to Scala.js and
Scala Native, with normal scopes and interception through Reflection's generated proxies there; parameter positions in
diagnostics follow whenever Reflection records them.
