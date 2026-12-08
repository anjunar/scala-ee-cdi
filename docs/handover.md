# Handover: Scala EE CDI after phase C6

Working notes for the agent that continues this project. Written on 2026-12-03 by the session that built AP0 and phase
C1, brought up to date on 2026-12-04 by the sessions that built phases C2 to C4, part one of phase C5, its M6 to
M9 and the two gaps after it, and the owner's decisions on Q-C11 and Q-C16, and on 2026-12-05 by the session that
built part three of phase C5 (Reflection 1.0, M10 to M14) and phase C6 (the container on Scala.js and Scala Native, M1
to M4), and on 2026-12-08, after the release of 1.0.0, in its state and open items 0 to 2 (A-C6 of the Anjunar stack
plan). The binding sources stay `CLAUDE.md` (the owner's rules) and `docs/ARCHITECTURE.md` (draft 0.44); this file
collects what they do not say: the state of the repository, how the build is worked with, and what was learned on the
way. Where it repeats a rule, the rule's own document wins.

## 1. State

| | |
|---|---|
| Branch | `master` (1.1) and, since the owner's release of 2026-12-08, `1.0.x` (the 1.0 line); no worktree or stash. Phases C2 to C4 are committed together in `d839397` (2026-12-04), after `19aef36`; part one of phase C5 (M1 to M5) in `870161f` (2026-12-04), after `d839397`; part two's M6 is committed after `7802140` (2026-12-04); M7 is committed after `cbdefe4` (2026-12-04); M8 is committed after `d3f2d1a` (2026-12-04); M9 and the two gaps after it (E-C48) are committed together after `29d6d6a` (2026-12-04); the owner's decisions on Q-C11 and Q-C16 in `3dbea7c`. Part three of phase C5 (M10 to M14, E-C49 to E-C53) is committed in `44e69f4` (2026-12-05), after `3dbea7c`. Phase C6 (M1 to M4, E-C54 to E-C58) is committed in `8209343` (2026-12-05), after `7fcde63`. The owner pushed `master`, the branch `1.0.x` (the 1.0 line) and the tag `v1.0.0` with the release of 2026-12-08; since then `master` is 1.1.0-SNAPSHOT (A-C2 of the Anjunar stack plan, `0c35f14` and `30e8af8`; A-C6, E-C64; A-C3, draft 0.43, E-C65; A-C4, draft 0.44, E-C66) and `1.0.x` 1.0.1-SNAPSHOT (A-C1 and A-C7, `d4f0bf1`), committed locally, not pushed |
| Architecture document | Draft 0.44; the change log (Appendix C) says what each draft changed |
| Phase C1 | Built, milestones M1 to M6 and the bean metadata after M6. Report: `docs/phase-c1/report.md` |
| Phase C2 | Built, milestones M1 to M4 (18.5, E-C26 to E-C29). Report: `docs/phase-c2/report.md` |
| Phase C3 | Built, milestones M1 to M4 (18.6, E-C30 to E-C34): resolution stage 2, decorators, `InterceptionFactory`, the budgets re-measured and met. Report: `docs/phase-c3/report.md` |
| Phase C4 | Built, milestones M1 to M4 (18.7, E-C35 to E-C38): `@SessionScoped` through a web SPI (7.6), `scala-ee-cdi-testkit` (12.1), `cdiValidate` in IDEs and BSP (12.4), the budgets re-measured and met. Source positions of members wait for Reflection's RR-12. Report: `docs/phase-c4/report.md` |
| Verification | `scripts/verify-ap0.sh --native` green with Scala 3.9.0 and 3.10.1 (E-C58, the close of phase C6; E-C53 the close of part three of phase C5): checks 1 to 15 of AP0 (check 12 with source positions), the AP0 program also under `reflectionScope Annotated` and as a native image bootstrapped at image build time (ADR-C18), 191 conformance checks, 73 negative cases and 5 test-kit checks on the JVM and in a native image (270 lines), six scripted tests and `samples/hello` (3.9.0 only, by design), the link check on the JVM, Node.js and Scala Native (33 lines), the AP0 program on the JVM, Node.js and Scala Native (82 lines) with the platform modules' deployment reports equal to the JVM's, the suites on Scala Native (`expected.txt`) and Node.js (`expected-js.txt`), the public API against the listings `api.txt` (M7). `scripts/verify-compatibility.sh --baseline-dir .` green (MiMa and TASTy-MiMa, eleven checks since phase C6 M4) |
| Phase C6 | Built, milestones M1 to M4 (18.9, E-C54 to E-C58), before 1.0.0 is released and without a change of the public API: the runtime, the test kit and the suites as project matrices for the JVM, Scala.js and Scala Native (`Platform` per platform in the runtime; `TestPlatform` and `ThreadChecks` in the suites); normal scopes, interceptors and decorators through Reflection's generated proxies on both platforms (A-C11); `cdiValidate` and `cdiReport` for application modules on both, the validator in a forked JVM over the module's class files and the JVM variants of its libraries (`CdiPlatforms` in the plugin, 12.5); the bootstrap of `ap0/synth` on Node.js and natively as a baseline (152.5 and 32.5 ms, registry included); the platform rows of the runtime and the test kit in `publishedProjects`. Report: `docs/phase-c6/report.md` |
| Reflection consumed | Since 2026-12-08 Reflection 1.0.1 from Maven Central (`reflectionRelease` in `build.sbt`, the family's move to 1.0.1); no private Ivy home is needed any more. Until 1.0.0: 1.0.0-SNAPSHOT from its `master` `ac44447` (its 1.0 freeze: phases 6a-P, 6b and 6c on top of the generated proxies, ABI 4, phase 4, 6a-X and 6a-T; since phase C5 M10, E-C49), **published from a clone into a private Ivy home** in the scratchpad (`-Dsbt.ivy.home=<scratchpad>/ivy-10`; part one and two used `a5ecf08` in `<scratchpad>/ivy-a5`, phases C2 to C4 `5345ed4` in `<scratchpad>/ivy`), because this project must not publish into `~/.ivy2/local`. The owner's `~/.ivy2/local` then held `f40e476`, against which phases C2 to C5 did not compile, and CI pinned `ac44447` and built it on the runner (E-C49) |
| Phase C5 | Part one built, milestones M1 to M5 (18.8, E-C39 to E-C43): Reflection `a5ecf08` (opaque types injectable), the method invokers of S ch. 10 (10.6), the rest of the SPI (`getProducerFactory`, `createInjectionPoint`, `Interceptor[T]` and `Decorator[T]`, 10.4), the comparison with Weld SE (`spikes/weld-compare/`, E-C42) and `docs/differences-from-weld.md`, the budgets re-measured. Report: `docs/phase-c5/report.md`. Part two built (18.8, working plan M6 to M9): M6 built, the bootstrap at image build time as an opt-in of the application (ADR-C18, E-C44: `--initialize-at-build-time=com.anjunar.scalaee,scala,<app packages>`, `ap0/synth` natively 0.4 ms), S §23.3's order of `BeanManager` operations enforced. M7 built, the API freeze (E-C45): the public API of the annotation, API and test-kit modules recorded in `<module>/api.txt` and compared by `verify-ap0.sh`; `Unmanaged` built, `createInstance()` with parentheses. M8 built (E-C46): Q-C11 reviewed against CDI 5.0 and recorded under its working assumption (16.4: stay on CDI 4.1 for 1.0; decided so by the owner on 2026-12-04, E-C7), the README rewritten as the entry for a user, its examples run against the published artifacts. M9 built (E-C47), the close: every budget of 17.6 met on a quiet machine (cold JVM 667.1 ms, warm 14.9 ms, native 19.8 ms, with the opt-in 0.4 ms; `cdiValidate` 775 and 30 ms), the full verification green with Scala 3.9.0 and 3.10.1. Report of part two: `docs/phase-c5/report-part-two.md`. Part two is built. After M9, at the owner's request, the two gaps left for later are built (E-C48): a container lifecycle event's methods throw `IllegalStateException` outside the notification of its observers (S §23.6, 10.1), and bean metadata is found through `Instance` (6.5). Part three built (18.8, working plan M10 to M14, E-C49 to E-C53): M10 Reflection 1.0 (`ac44447`) consumed; M11 source positions in `cdiValidate`'s diagnostics, in the log and through BSP (RR-12, 12.4); M12 RR-28 (S4 through an `@Inject` secondary constructor), RR-30 (a normal scope asks for the delegating forms only; a decorated class no interceptor binds has no S4, 9.4), RR-29 (a test), RR-5 (`Annotated` describes what CDI discovers; `@reflect` on `trait Extension`); M13 the release preparation (version `1.0.0-SNAPSHOT`, POM, licence Q-C17 as a working assumption, signing and staging, MiMa and TASTy-MiMa with `scripts/verify-compatibility.sh` and a CI job, `docs/release.md`, `docs/compatibility.md`, `CHANGELOG.md`); M14 the close. Report: `docs/phase-c5/report-part-three.md`. What remains is the owner's (section 2) |

## 2. Open items

From the phase reports and the architecture document:

0. **Done on 2026-12-08:** the licence, Q-C17 (16.4), decided on 2026-12-05: MIT (E-C7); then 1.0.0 by
   `docs/release.md`, with the family: Reflection 1.0.0 and 1.0.1 on Maven Central, the release commit `b4db0ab` and the
   tag `v1.0.0`, signed, published and uploaded by the owner (no session publishes, signs, uploads or tags).
   `scripts/verify-compatibility.sh` compares with 1.0.0 (`project/compatibility-baselines.txt`), and every later
   release stays compatible with it (`docs/compatibility.md`).
1. **Done:** this build consumes Reflection 1.0.1 from Maven Central (`docs/release.md` section 3); the owner's Ivy
   repository no longer matters, and no private Ivy home is needed.
2. **The first CI run**, on Linux and Windows, for Scala 3.9.0 and 3.10.1 (`.github/workflows/ci.yml`). It ran after
   the owner's push of 2026-12-08, for `master`, `1.0.x` and `v1.0.0`, and every job failed (E-C64):
   on Linux before the first check, since the scripts lacked the executable bit (exit 126, "Permission denied"); on
   Windows at check 12, since sbt coloured its log under
   CI, so that check 12 found no plain `[error]` line and the script ended without a message. Both are fixed in
   `scripts/` (A-C6 of the Anjunar stack plan): the mode `100755` in git, `-Dsbt.color=false` for every sbt the scripts
   start, and check 12 reports a missing line through its diff. Phases C1 to C6 count as complete on Linux only after
   the next push's run (the steps of phase C6 need Node.js and clang, which the runner images carry, as for the link
   check). If it fails, the uploaded artifact `verify-ap0-<os>-scala-<version>` holds `target/verify-ap0/`.
3. **Q-C16, the native bootstrap budget.** Met after phases C3 and C4 (19.8 and 19.7 ms, E-C34, E-C38); after part
   one of phase C5 20.1 ms on a quiet machine, 0.1 ms over, and 0.2 to 0.3 ms more than phase C4's image in
   alternation (E-C43): Reflection `a5ecf08` costs nothing, part one's code the 0.2 to 0.3 ms, in no particular phase
   of the bootstrap. Working assumption (a) holds with the exception it accepted after phase C2: 20 ms stays the
   target until part two's build-time bootstrap takes the run-time bootstrap out of the native start.
   After part two (E-C47) met: 19.8 ms, 0.4 ms with the opt-in of ADR-C18. **Decided by the owner on 2026-12-04 as
   recommended (E-C7):** 20 ms stays the budget of the run-time bootstrap, as a guard against growth, and the opt-in
   has a budget of its own, 1 ms (17.6). Measure budgets
   on a quiet machine and alternate with the previous state's image (section 4): other sessions' builds move a
   series by more than the effect.
4. **Upstream, for Reflection (section 14):** met by Reflection 1.0 and used since part three: RR-5, RR-12, RR-25,
   RR-28 (public constructors), RR-29, RR-30 (without the withdrawal of a request, so interceptor classes keep their
   unused class forms); met and not used: RR-24 (decoding is per class). Open: RR-31 (type information of the
   primitive wrappers), RR-33 (the proxy shape of a type argument, for `InterceptionFactory[T]`), RR-34 (the per-class
   metadata classes initialisable at build time without the application's packages, ADR-C18), RR-35 (new: a JAR of a
   described module that MiMa can read; until then `keepGeneratedTasty` in `build.sbt`), and from Reflection's own list
   protected primary constructors for S4 and positions of parameters. For sbt, not a requirement:
   its BSP run and JVM environment take `Compile / fullClasspath`, which the plugin corrects for its modules (E-C37 F4).
5. **Not built, for later phases:** CDI 5.0's `@Reserve`, `@Eager` and `@AutoClose` after 1.0 (Q-C11). The runtime on
   Scala.js and Scala Native, once after 1.0 (N-C7, withdrawn), is phase C6's, built before the release. The two gaps the phase reports had left are built after M9 (E-C48): bean metadata
   through `Instance` (6.5) and the `IllegalStateException` of S §23.6 for a container event's methods called
   outside the notification of its observer (10.1).
6. **This build's Scala.js and Scala Native rows** of the annotations and the API are among `publishedProjects` since
   phase C5 M13 (`publishAllLocal`, `publishAllSigned`), those of the runtime and the test kit since phase C6 M4: 14
   artifacts. The scripted test `platforms` consumes them through `scriptedDependencies`, which publishes them into the
   (private) local Ivy repository.
7. **Q-C11, decided by the owner on 2026-12-04 as recommended (E-C7): 1.0 stays on CDI 4.1.** Reviewed in M8 (E-C46):
   of CDI 5.0 only `@Reserve`, `@Eager` and `@AutoClose` would be new. Each may follow after 1.0, when a Scala EE module
   needs one or the owner asks for it, as an addition (an annotation class, a member of `BeanAttributes` with the
   default `false`, one rule), recorded in `scala-ee-cdi-api/api.txt`.

## 3. Repository layout after phase C6

```text
scala-ee-cdi/
├── CLAUDE.md                          the owner's rules for agents
├── README.md                          the entry for a user (C5 M8; its examples are checked as E-C46 section 2 says)
├── CHANGELOG.md, LICENSE             the release notes of 1.0.0 (unreleased) and MIT (Q-C17, decided 2026-12-05), C5 M13
├── build.sbt, version.sbt             sbt 2.1.2; Scala 3.9.0, or SCALA_EE_SCALA_VERSION; version 1.0.0-SNAPSHOT, the POM
│                                      metadata, publishedProjects, the compatibility settings (C5 M13)
├── project/
│   ├── plugins.sbt                    sbt-scala-ee-reflection, sbt-scalajs, sbt-scala-native, sbt-mima-plugin,
│   │                                  tasty-mima-interface, sbt-pgp; compiles sbt-scala-ee-cdi's sources into the metabuild
│   ├── LinkCheck.scala                the task linkCheck (C1 M5)
│   ├── SynthGen.scala                 generates ap0/synth (1,000 beans)
│   ├── TastyMima.scala                Reflection's port of sbt-tasty-mima's task to sbt 2 (C5 M13)
│   └── compatibility-baselines.txt    the releases later releases stay compatible with (1.0.0)
├── scala-ee-annotation/               @Priority, @PostConstruct, @PreDestroy (Q-C12); projectMatrix JVM, JS, Native
│                                      (each library module keeps its frozen public API in api.txt, M7)
├── scala-ee-cdi-api/                  the CDI API in Scala types; projectMatrix; src/main/scala{jvm,js,native} hold the
│                                      provider lookup of CDIProvider (ProviderDiscovery)
├── scala-ee-cdi-runtime/              the container, projectMatrix JVM, JS, Native (since C6): Bootstrap, Model,
│                                      Lifecycle (events, overlay, configurators), Runtime (BeanManager, Instance,
│                                      Event), Resolver, Contexts
│                                      (application, request, session, propagation), Proxies (client proxies), Interception
│                                      (chains, business interception), Decoration (decorators), Products
│                                      (InterceptionFactory), Annotations, Types (stage 2), Symbols, Problems, Provider;
│                                      src/main/scala{jvm,js,native}: Platform (concurrent map, executor), C6 M1
├── scala-ee-cdi-validator/            the forked entry point of cdiValidate (12.5)
├── scala-ee-cdi-testkit/              CdiTestKit, TestContainer, TestKitExtension: a container per test (12.1, C4 M2);
│                                      projectMatrix JVM, JS, Native since C6 M2
├── sbt-scala-ee-cdi/                  the published plugin ScalaEeCdiPlugin, CdiBuildServer (BSP diagnostics, C4 M3);
│                                      src/sbt-test/cdi/{basic,three-modules,normal-scopes,signature-skeletons,positions,platforms};
│                                      CdiPlatforms: the validation class path on Scala.js and Scala Native (C6 M3)
├── scala-ee-cdi-tests/                the conformance suite, the negative suite and the test kit's checks, one program;
│                                      expected.txt (JVM, native image, Scala Native), expected-js.txt (Node.js);
│                                      src/main/scalathreads (JVM, Native) and scalajs: TestPlatform, ThreadChecks (C6 M2)
├── platforms/link-check/              the API's link-check program (C1 M5)
├── tools/api-listing/                 lists the public API from TASTy and compares it with the api.txt files (C5 M7)
├── samples/hello/                     an external build with one addSbtPlugin line (C1 M4)
├── ap0/{lib,app,broken,synth,bench,expected}  the AP0 fixture, its expected lines, the bootstrap and per-call
│                                      measuring modules; app and synth with src/main/scala{jvm,js,native} (C6);
│                                      their platform rows ap0PlatformLib, ap0Platforms, ap0SynthPlatforms (build.sbt)
├── scripts/                           verify-ap0.sh, forbidden-api.sh, measure-synth.sh, measure-bench.sh,
│                                      verify-compatibility.sh (MiMa and TASTy-MiMa against the baselines, C5 M13)
├── spikes/                            experiments: registry-probe (E-C1), lang-facts, select-overload, bsp-probe (E-C37),
│                                      weld-compare (Weld SE beside Scala EE CDI, its own build, compare.sh, E-C42)
├── .github/workflows/ci.yml           Linux and Windows, Scala 3.9.0 and 3.10.1, Reflection pinned to ac44447; the job
│                                      compatibility (Linux)
└── docs/                              ARCHITECTURE.md, differences-from-weld.md, compatibility.md, release.md,
                                       phase-c{1,2,3,4,5,6}/report.md, phase-c5/report-part-{two,three}.md,
                                       evidence/E-C*.txt, this file
```

## 4. Working with the build (Windows 11, Git Bash)

* **sbt** from Git Bash: `sbt --server -batch "<command>" ...`, always with a private action cache
  (`export SBT_LOCAL_CACHE=<a fresh directory in the scratchpad>`): sbt 2 replays cached results, failures included,
  and a fresh cache is what makes a verification trustworthy.
* **Reflection from Maven Central** since 2026-12-08 (1.0.1, the release 1.0.0): no private Ivy home is needed. `1.0.x`
  consumes Reflection 1.0.2-SNAPSHOT for C134's R117 (E-C63), `master` (1.1) Reflection 1.1.0-SNAPSHOT since the same day
  (F-C4-2), both from `~/.ivy2/local` until they are released; `1.0.x` is merged into `master` (E-C68). Until then Reflection came
  **from a private Ivy home**: every sbt call got
  `export SBT_OPTS="-Xmx4g -Xss4M -Dsbt.ivy.home=<scratchpad>/ivy-10"`; `build.sbt` passes `sbt.ivy.home` on to the scripted
  builds. To recreate it: clone Reflection with `git clone --no-hardlinks` into the scratchpad, check out `ac44447` and run
  its `publishLocal` there with the same `-Dsbt.ivy.home`, eleven artifacts, as E-C49 section 2 lists them (api,
  runtime and test kit for the JVM, Scala.js and Scala Native, the compiler, the plugin); never against `~/.ivy2`.
* **Compatibility** (since M13): `scripts/verify-compatibility.sh` builds the baseline 1.0.0 (from the tag `v1.0.0`;
  before it exists from `HEAD`, or with `--baseline-dir <dir>` from a directory: `.` for an uncommitted working tree),
  publishes it into a scratch Ivy home under `COMPAT_DIR` (default `target/compatibility`) and runs MiMa and TASTy-MiMa;
  about 3 to 4 minutes. It copies Reflection's artifacts from the Ivy home of `SBT_OPTS` (or `REFLECTION_IVY_HOME`). A
  negative run is a copy of the tree with one public definition more, given as `--baseline-dir` (E-C52 section 6).
* **Full verification**: `scripts/verify-ap0.sh --native`, 10 to 13 minutes since phase C6 (the platform links); logs
  in `target/verify-ap0/`. Environment: `SBT`, `NATIVE_IMAGE`, `SCALA_EE_SCALA_VERSION` (3.10.1 for the Next release;
  then the plugin step is left out, because `scripted` would publish 3.10 TASTy over the 3.9 artifacts), `LLVM_BIN`
  (set by the script from `C:/Program Files/LLVM/bin` when clang is not on the path). Node.js v26 and LLVM are installed
  on this machine; the script stops before its first step without Node.js.
* **Quick loop**: `sbt --server -batch "tests/run"`, then compare `^(S|N|K|T) ` lines with
  `scala-ee-cdi-tests/expected.txt`; a new or changed case means updating that file with the program's lines, which the
  native image, Scala Native and Node.js must then reproduce (the script checks all of them; Node.js against
  `expected-js.txt`, which differs in two lines of 7.5 and must get the same new lines).
* **Scala.js and Scala Native** (since phase C6): the matrices' rows are `<id>JS` and `<id>Native` (`runtimeJS`,
  `testsNative`, `ap0PlatformsJS`, ...). `testsJS/fastLinkJS` writes
  `target/out/sjs1/scala-3.9.0/scala-ee-cdi-tests/scala-ee-cdi-tests-fastopt/main.js`, run with `node`;
  `testsNative/nativeLink` writes `target/out/native0.5/scala-3.9.0/scala-ee-cdi-tests/scala-ee-cdi-tests.exe`. A row's
  `baseDirectory` is `.sbt/matrix/<id>`: add source directories through `(Compile / sourceDirectory).value`. The
  measurements of `ap0/synth` there: `sbt "ap0SynthPlatformsJS/fullLinkJS" "ap0SynthPlatformsNative/nativeLink"`, then
  `scripts/measure-synth.sh node` and `scripts/measure-synth.sh scala-native` (E-C58).
* **Changing the public API** (since M7): `sbt --server -batch "apiListing/run check"` names every difference between
  the build and `scala-ee-annotation/api.txt`, `scala-ee-cdi-api/api.txt` and `scala-ee-cdi-testkit/api.txt`;
  `apiListing/run write` records a deliberate change, whose diff belongs in the same commit and in the report of the
  milestone. Only public definitions are listed: a `private[runtime]` helper or a new runtime class is no API change.
* **The README's examples** (since M8) are not run by `verify-ap0.sh`: the program is `samples/hello`'s, which it runs;
  the rest (validation failing with C201, the test kit under munit, both native images) was run once in an external
  build as E-C46 section 2 records. Run them again that way when the plugin, the test kit, the published module list or
  the native-image options change.
* **Adding a conformance check**: a fixture in `scala-ee-cdi-tests/.../conformance/Fixtures.scala`, a
  `deploy(classes*)(extensions*) { c => check("§x", "rule", observed, expected) }` in `ConformanceSuite.scala`, the
  section label naming S §x. **Adding a negative case**: a fixture in `negative/Fixtures.scala` and
  `Case(code, title, classes, extensions)` in `NegativeSuite.scala`; it runs at bootstrap and through
  `Validation.runSelected`, and both must report the code. **Adding a diagnostic code**: `Codes` in `Problems.scala`, a
  row in the table of 12.5, a negative case. C119 is not assigned; codes are never renumbered.
* **Evidence**: every experiment gets `docs/evidence/E-Cn-<topic>.txt` (setup, command, output, findings), usually a
  `E-Cn-verify-local.txt` with the verification log, a row in Appendix A, a row in the change log, a draft number.
  E-C58 is the last; evidence files are records of their day and are not edited afterwards.
* **Measuring** (17.5, 17.6): `sbt ap0Synth/writeClasspath`; `scripts/measure-synth.sh jvm`; for native
  `native-image.cmd -cp "$(cat target/native/ap0-synth.cp)" -J-Xmx8g --exact-reachability-metadata -o target/native/synth
  synth.Measure` and `scripts/measure-synth.sh native`; phase timings with `-Dcom.anjunar.scalaee.cdi.timings=true`;
  `cdiValidate` with `-Dsbt.task.timings=true`. Check the processor load first (PowerShell:
  `(Get-CimInstance Win32_Processor).LoadPercentage`): with a browser and Creative Cloud busy (30 to 50 %) the native
  numbers moved by about ±3 ms. To compare two versions, keep both executables or JARs and run them alternately (E-C18,
  E-C19, E-C23); medians of absolute runs on different days are not comparable. For the per-call cost:
  `sbt ap0Bench/writeClasspath`, `scripts/measure-bench.sh jvm`, the native image
  `native-image.cmd -cp "$(cat target/native/ap0-bench.cp)" --exact-reachability-metadata -o target/native/bench
  bench.Bench`, `scripts/measure-bench.sh native`; each form runs in
  a process of its own, because one JVM's profile of the earlier forms slowed the later ones threefold (E-C29). To
  separate this build's share of a budget from Reflection's, export a commit with `git archive <commit> | tar -x -C
  <scratchpad dir>` (no branch, no worktree), build it against either Reflection and run the images alternately (E-C29,
  E-C43). Other sessions on this machine build native images and run benchmarks: let a script wait until the load
  stays below 10 % for three probes and no `native-image` process runs, then measure; such windows came within
  minutes, while under load a series of 15 rounds moved from 20 to 50 ms (E-C43 F3).
  The image bootstrapped at image build time (ADR-C18): `native-image.cmd -cp "$(cat target/native/ap0-synth.cp)"
  -J-Xmx8g --exact-reachability-metadata --initialize-at-build-time=com.anjunar.scalaee,scala,synth -o
  target/native/synth-prepared synth.Measure`, then `scripts/measure-synth.sh prepared`. A package missing from the
  option line fails the image build with "An object of type '...$$Reflection' was found in the image heap": add the
  package, never single classes (E-C44 section 3). `first-event-to-100-observers-ms` contains the `System.gc()` of the
  heap figure, so it is not the event's cost (E-C44 F5).
* **Reflection is read-only** (CLAUDE.md). To look at its build without touching it: `git log`, `git show <commit>:<path>`,
  or a throw-away `git clone --no-hardlinks` into the scratchpad where only read-only sbt commands run (`projects`,
  `show`), never `publishLocal`, and which is deleted afterwards (E-C22).
* **Publishing**: `publishLocal` of this build's own modules only (owner's decision, E-C7); `sbtScalaEeCdi/scripted`
  does it for annotation, api, runtime, validator and the plugin, and since phase C6 M3 for the Scala.js and Scala
  Native rows of annotation, api and runtime (for the scripted test `platforms`). Never with another Scala version than
  3.9.0.

## 5. Lessons

* sbt 2: hook `Compile / Keys.\`package\``, never `packageBin` (a dependency through `taskDyn` made a cycle with
  Reflection's second pass that hung, E-C11); cached tasks over `HashedVirtualFileRef` need
  `import sbt.util.CacheImplicits.given`; `test` and `run` are input tasks (`.evaluated`); a bare setting in
  `build.sbt` applies to every subproject; side effects need `Def.uncached` or a `@transient` key.
* `projectMatrix` keeps the JVM rows' ids when declared with `.withId`; platform sources go to `src/main/scalajvm`,
  `scalajs`, `scalanative`; sbt 2's `%%` resolves the platform's artifact.
* Do not change sources while a verification runs: its later steps compile them (a run with new test fixtures and old
  expected lines fails). Scripts replaced with `sed -i` do not disturb a running bash, which keeps the old file open.
* Stopping a background verification can leave `native-image.exe` and its builder running; find them with
  `Get-CimInstance Win32_Process` and stop only those whose command line names this project.
* Perl replacements with `\L` or `\U` in the replacement text change case (a Windows path in ci.yml was mangled once);
  edit such lines with the editor tool. When a heredoc's quoting fails in Git Bash, write the text to a scratch file and
  splice it in.
* Read S §x in the specification before building an SPI part (the browser and a small script that extracts a section by
  its heading worked well); the order of S §24.4.4 and the rules of S §5.5.8 were taken from there, not from memory.
* Every new case in M2 to M6 and after passed on its first run; the defects the suites found were in M1 (E-C16). The
  audit of M6 found missing tests, not defects.

Added in phase C2:

* The built-in `@ActivateRequestContext` interceptor is always registered, so a test like "is an interceptor enabled"
  is always true at bootstrap: per-bean work behind it runs for every deployment (E-C29). Gate per-bean work on what the
  bean carries, and ask Reflection's index (kinds, annotated classes) before touching members: `d.methods` and
  `d.properties` with inherited members decode every ancestor, traits included.
* The phase timings (`-Dcom.anjunar.scalaee.cdi.timings=true`) have a sub-line for the interception wiring; a temporary
  sub-timer of the same kind found the 0.18 ms that a walk over the base classes cost natively.
* Reflection's proxies ask for a member's interceptors once per member and instance; bind CDI's chain then, not per
  call. A delegating interception proxy wraps the instance after `@PostConstruct`, and everything the container does
  with the instance itself (destruction, producers, disposers, observers) unwraps it.
* `measure-bench.sh` must keep its `grep -E '^B '` filter and `|| true`: under `pipefail` a filter that matches nothing
  ends the script.
* Every new case of M1 to M3 passed on its first run; the suites found no defect in phase C2.

Added in phase C3:

* Never reuse the action cache of a stopped run: a verification stopped in the middle left its `SBT_LOCAL_CACHE`
  unusable and the next run with it failed for no reason in the code (E-C32 F4). A stopped run gets a fresh cache.
* Reflection registers no proxy at all for a type with a public `final` member (R136 for traits, R138 for the class
  proxy), and nothing requests the proxy shape of a type argument (RR-33): a fixture that needs a proxy must not have
  final members, and its shape must come from a request (a normal-scoped producer, `@Delegate`, `cdiProxyShapes`).
  Read Reflection's build warnings (R1xx) when a deployment unexpectedly reports C205 or C207 (E-C33 F1).
* The decorators' delegate shape comes from `@Delegate`'s `@proxiedParameter`; `@Decorator` requests nothing, because a
  request would give every decorator class proxy forms it never uses (E-C32 F1).
* Reflection's `unify` is not CDI's assignability; stage 2 is CDI's position rules over `TypeAlgebra.conforms` (E-C30
  F3). Producer bean types need signature skeletons (`--signature-skeletons true`, passed by the plugin); without them
  C129.
* A bootstrap change that adds a pass over every bean or bean type shows in the native budget: the resolver index's
  second pass cost 0.8 ms of the 20 (E-C34). Measure with the phase timings and alternate against the previous image.
* Every case of M1 to M3 passed on its first run but two fixtures that hit Reflection's limits above.

Added in phase C4:

* **BSP experiments run from PowerShell.** `sbt bsp` is the thin client, which fails from Git Bash on this machine
  (E-C37 F1); `.bsp/sbt.json` names `sbt`, which Windows starts only as `sbt.bat`. `spikes/bsp-probe/BspProbe.java`
  records every message; start it with `Start-Process ... -PassThru` and `$p.WaitForExit()`, not `-Wait`, which also
  waits for the sbt server the client leaves running. Stop those servers afterwards (`Get-CimInstance Win32_Process`,
  command lines that name the probe's cache), only your own.
* sbt's BSP code is readable from the Coursier cache (`main_3-2.1.2-sources.jar`: `BuildServerProtocol.scala`,
  `BuildServerReporter.scala`, `Defaults.scala`); `inspect` on a key shows which scope a definition really reads. sbt's
  own definitions can be evaluated in another configuration (`inConfig(Runtime)(BuildServerProtocol.configSettings
  .filter(...))`): unscoped keys then resolve there and delegate the rest to the extended configuration (E-C37 D4).
* The compile reporter is `BuildServerReporterImpl` whenever `bspEnabled` (the default), also under `--server -batch`
  without a client; diagnostics anyone publishes into a source are cleared by that module's next compile (E-C37 F5, F6).
* A check task in a scripted build that returns `Unit` needs `Def.uncached` (sbt 2 asks for a `HashWriter` of its
  inputs otherwise), as does a task with side effects in the plugin.
* Twice an anonymous class's method shadowed by a local of the same name recursed (`def problems() = problems`); name
  such locals differently.
* A bean whose only qualifier besides `@Any` is `@Named` keeps `@Default` (S §2.3.1): a test that expected otherwise was
  wrong, the container right (E-C36 F1). Under Reflection's default scope the testkit warned R102 about the `@throws`
  of `AutoCloseable.close`; `reflectionScope := Annotated` with `@reflect` on the one class that needs a descriptor
  avoids it (E-C36 F2).
* Every case of M1 and M2 passed on its first run but the `@Named` expectation above; the suites found no defect in
  phase C4.

Added after phase C5 M9 (E-C48):

* **A new container lifecycle event** extends `Notified("<event>")` (`Lifecycle.scala`) and calls `check()` first in
  every public method, a configurator method included where the event is its own configurator; `fire` in the bootstrap
  opens it around each notification (S §23.6). An event fired elsewhere (as `BeforeShutdown` in `Runtime.scala`) must
  be opened by hand if it ever gets methods.
* **The restrictions of S §5.5.8 live in one place**, `MetadataRule` (`Metadata.scala`), for injection points (a
  definition error, C128) and lookups through `Instance` (unsatisfied, with the reason). An `Instance`'s injection point
  records the bean that declares it (`metadataOwner`, `None` for disposer and observer parameters).
* Fixture names in `conformance/Fixtures.scala` share one package: `Kept` and `Inspected` existed already, the compiler
  says so (E161).

Added in part three of phase C5 (E-C49 to E-C53):

* **MiMa and Reflection's generated code** (E-C52): MiMa reads the TASTy file a class file names, and Reflection's
  plugin leaves the `$$Reflection.tasty` files out of the JAR (its Q-18), so MiMa crashes with `NoSuchFileException`
  on any described module until `keepGeneratedTasty` puts them back; MiMa's default current side is
  `Compile / classDirectory`, which lacks Reflection's generated classes (`mimaCurrentClassfiles` is the JAR); the
  generated code (`*$$Reflection*`, `com.anjunar.scalaee.reflection.generated.*`) is filtered from both checks.
* **A generated `final val` is a constant**, its type the literal: the plugin's version in `PluginInfo` made every
  release TASTy-incompatible with the one before until it became `val version: String` (E-C52). Type generated
  constants that change between releases.
* **sbt 2's `packageBin / mappings` hold virtual files**: go through `fileConverter.value` (`toPath`, `toVirtualFile`)
  to add a file from disk; `new File(vf.getPath)` does not compile.
* `export SCALA_EE_SCALA_VERSION=""` is not "unset": the build took the empty string for the Scala version ("Revision
  cannot be empty"); `build.sbt` ignores an empty value now, and scripts `unset` it.
* Under `reflectionScope Annotated` a class with no annotation is not described: the test suites select such classes
  with `addBeanClasses` and therefore run under `All`; a user names them in `reflectionInclude` (E-C51).
* The positions Reflection records name files relative to the build root; resolve them against
  `ThisBuild / baseDirectory`, not the module's (E-C50).

Added in phase C6 (E-C54 to E-C58):

* **The platform variants of the container and of Reflection do not run in a JVM**: Reflection finds its provider
  there through the linked program's module list ("No ReflectionProvider found"). The class files the Scala.js and
  Scala Native compilers write besides their IR do run; `CdiPlatforms` builds the validator's class path from them and
  the JVM variants of the libraries (E-C57).
* **The module's own classes come from `fullClasspath` minus `externalDependencyClasspath`**: `exportedProducts` and
  `internalDependencyClasspath` together held the module's JAR twice (E-C57). Resolving a library's JVM variant brings
  the container's and the platforms' modules with it; filter them out of the result.
* **Scala.js has no `TrieMap`, `Await`, threads or `Runtime` memory methods**, and `String.valueOf(())` is `undefined`
  there (the suites' `attempt` renders `()` as on the JVM). Scala Native has `TrieMap`, `Await` and threads, but no
  `Runtime.totalMemory`, and `GC.collect` is private: `System.gc()` and `GC.getUsedHeapSize()` (E-C56, E-C58).
* **On Scala.js a group of checks that completes in a future keeps its place** only if the suite writes into segments;
  a check that waits for an asynchronous observer in the same task never sees it (E-C54 F4, E-C56).
* **sbt 2's `platform` key** takes `"jvm"`, `"sjs1"` and `"native0.5"` (`Platform.jvm`); an attributed class-path entry
  carries its module in `Keys.moduleIDStr`, read with `Classpaths.moduleIdJsonKeyFormat.read`.
* A Scala Native link of 1,000 beans in `releaseFast` takes about 18 s, `fullLinkJS` about 25 s (E-C58 F4); the
  verification links the suites and the AP0 program for both platforms, which is most of its added time.

## 6. Working with the owner

* Answer in German; documents and code in English.
* Decisions that are the owner's (the open questions of 16.4, anything that touches his rules) are asked with options
  and a recommendation, unless he has told the session to decide by its own recommendation, as for phases C2 to C4
  ("nimm bei jeder Entscheidung deine eigene Empfehlung"): then the document records a working assumption (Q-C11 and
  Q-C16 until 2026-12-04) and the report names it. His answers go into `docs/evidence/E-C7-owner-decisions.md`.
* Commit only when he asks, directly on `master`, never a branch; never push. He usually asks with "Committe die
  Änderungen im Working Tree mit einer sinnvollen Nachricht".
* Further agents are nested sessions, never hidden subagents, and at most one or two at a time (the five-hour usage
  limit). Claude Fable with effort `xhigh` only for delicate questions, and he is told when and why (CLAUDE.md).
