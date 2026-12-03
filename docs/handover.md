# Handover: Scala EE CDI at the end of phase C1

Working notes for the agent that continues this project, written on 2026-12-03 by the session that built AP0 and
phase C1. The binding sources stay `CLAUDE.md` (the owner's rules) and `docs/ARCHITECTURE.md` (draft 0.12); this file
collects what they do not say: the state of the repository, how the build is worked with, and what was learned on the
way. Where it repeats a rule, the rule's own document wins.

## 1. State

| | |
|---|---|
| Branch | `master` only, no other branch, worktree or stash. 16 commits ahead of `origin/master` (`e1e9dcc`, "Initial commit"), none pushed: the owner pushes |
| Last commits | `e0cba0f` bean metadata of S §5.5.8 and draft 0.11 (the owner's decision on Reflection's proxies); `54669de` M6; `db998e8` M5; `a573cf4` M4; `f339da9` M3b; `a80cf3a` M3a; `ed496c4` M2; `86dbec0` M1 |
| Architecture document | Draft 0.12; the change log (Appendix C) says what each draft changed |
| Phase C1 | Built, milestones M1 to M6 and the bean metadata after M6; complete on Windows. Report: `docs/phase-c1/report.md` |
| Verification | `scripts/verify-ap0.sh --native` green with Scala 3.9.0 and 3.10.1 (E-C24): checks 1 to 15 of AP0, 87 conformance checks and 49 negative cases on the JVM and in a native image (137 identical lines), two scripted tests and `samples/hello` (3.9.0 only, by design), the link check on the JVM, Node.js and Scala Native (22 lines) |
| Reflection consumed | 0.1.0-SNAPSHOT from its `master` `f40e476` (with its phase 5, JDK interface proxies), published by the owner into the local Ivy repository on 2026-12-03 03:09 to 03:11, the Scala.js and Scala Native variants of api and runtime included. CI pins the same commit |

## 2. Open items

From the phase report, section 6, and the architecture document:

1. **The first CI run**, on Linux and Windows, for Scala 3.9.0 and 3.10.1 (`.github/workflows/ci.yml`). It runs when the
   owner pushes. Phase C1 counts as complete on Linux only after it. If it fails, the uploaded artifact
   `verify-ap0-<os>-scala-<version>` holds `target/verify-ap0/`.
2. **Not built, proposed for later phases:** `Interceptor[T]` metadata (S §5.5.8; needs an SPI trait `Interceptor[T]
   extends Bean[T]`), bean metadata through `Instance`, `BeanManager.getProducerFactory`, `createInjectionPoint`, the
   invokers of S ch. 10, the `IllegalStateException` for lifecycle-event methods called after their notification
   (S §23.6), `cdiProxyShapes` (12.4).
3. **This build's Scala.js and Scala Native rows** (`annotationJS`, `apiJS`, `annotationNative`, `apiNative`) are
   publishable but not published; nothing consumes them yet.
4. **Upstream (RR-25):** Reflection's build still skips the publication of its Scala.js and Scala Native rows; the owner
   lifted it by hand, CI lifts it with `set every publish / skip := false`.
5. **Phase C2** waits for the proxies Reflection generates at build time for traits and classes (the owner's decision of
   2026-12-03, ADR-C05 revised in draft 0.11; Reflection's session "Generierte Proxys für Traits und Klassen", branch
   prefix `generated-proxies`). It starts with a check of RR-1 to RR-4, RR-18, RR-21, RR-22, RR-26 and RR-27 against
   them (section 14) and needs the owner's answers to the open questions of 16.4 that concern it (Q-C1, Q-C4, Q-C9,
   Q-C14, Q-C15; Q-C11 later).
6. **The native bootstrap budget** (17.6: 20 ms for `ap0/synth`) holds with 0.4 ms of headroom (19.6 ms, E-C23).
   Anything that adds work per bean to the bootstrap must be measured (section 5 below).

## 3. Repository layout at the end of phase C1

```text
scala-ee-cdi/
├── CLAUDE.md                          the owner's rules for agents
├── build.sbt, version.sbt             sbt 2.1.2; Scala 3.9.0, or SCALA_EE_SCALA_VERSION
├── project/
│   ├── plugins.sbt                    sbt-scala-ee-reflection, sbt-scalajs, sbt-scala-native; compiles sbt-scala-ee-cdi's
│   │                                  sources into the metabuild
│   ├── LinkCheck.scala                the task linkCheck (M5)
│   └── SynthGen.scala                 generates ap0/synth (1,000 beans)
├── scala-ee-annotation/               @Priority, @PostConstruct, @PreDestroy (Q-C12); projectMatrix JVM, JS, Native
├── scala-ee-cdi-api/                  the CDI API in Scala types; projectMatrix; src/main/scala{jvm,js,native} hold the
│                                      provider lookup of CDIProvider (ProviderDiscovery)
├── scala-ee-cdi-runtime/              the container (JVM): Bootstrap, Model, Lifecycle (events, overlay,
│                                      configurators), Runtime (BeanManager, Instance, Event), Resolver, Contexts,
│                                      Interception, Annotations, Types, Symbols, Problems (the codes), Provider
├── scala-ee-cdi-validator/            the forked entry point of cdiValidate (12.5)
├── sbt-scala-ee-cdi/                  the published plugin ScalaEeCdiPlugin (M4); src/sbt-test/cdi/{basic,three-modules}
├── scala-ee-cdi-tests/                the conformance suite and the negative suite (M1), one program; expected.txt
├── platforms/link-check/              the API's link-check program (M5)
├── samples/hello/                     an external build with one addSbtPlugin line (M4)
├── ap0/{lib,app,broken,synth,expected}  the AP0 fixture, its expected lines, the measuring module
├── scripts/                           verify-ap0.sh, forbidden-api.sh, measure-synth.sh
├── .github/workflows/ci.yml           Linux and Windows, Scala 3.9.0 and 3.10.1
└── docs/                              ARCHITECTURE.md, phase-c1/report.md, evidence/E-C*.txt, this file
```

## 4. Working with the build (Windows 11, Git Bash)

* **sbt** from Git Bash: `sbt --server -batch "<command>" ...`, always with a private action cache
  (`export SBT_LOCAL_CACHE=<a fresh directory in the scratchpad>`): sbt 2 replays cached results, failures included,
  and a fresh cache is what makes a verification trustworthy.
* **Full verification**: `scripts/verify-ap0.sh --native`, 10 to 15 minutes; logs in `target/verify-ap0/`. Environment:
  `SBT`, `NATIVE_IMAGE`, `SCALA_EE_SCALA_VERSION` (3.10.1 for the Next release; then the plugin step is left out, because
  `scripted` would publish 3.10 TASTy over the 3.9 artifacts), `LLVM_BIN` (set by the script from
  `C:/Program Files/LLVM/bin` when clang is not on the path). Node.js v26 and LLVM are installed on this machine.
* **Quick loop**: `sbt --server -batch "tests/run"`, then compare `^(S|N|T) ` lines with
  `scala-ee-cdi-tests/expected.txt`; a new or changed case means updating that file with the program's lines, which the
  native image must then reproduce (the script checks both).
* **Adding a conformance check**: a fixture in `scala-ee-cdi-tests/.../conformance/Fixtures.scala`, a
  `deploy(classes*)(extensions*) { c => check("§x", "rule", observed, expected) }` in `ConformanceSuite.scala`, the
  section label naming S §x. **Adding a negative case**: a fixture in `negative/Fixtures.scala` and
  `Case(code, title, classes, extensions)` in `NegativeSuite.scala`; it runs at bootstrap and through
  `Validation.runSelected`, and both must report the code. **Adding a diagnostic code**: `Codes` in `Problems.scala`, a
  row in the table of 12.5, a negative case. C119 is not assigned; codes are never renumbered.
* **Evidence**: every experiment gets `docs/evidence/E-Cn-<topic>.txt` (setup, command, output, findings), usually a
  `E-Cn-verify-local.txt` with the verification log, a row in Appendix A, a row in the change log, a draft number.
  E-C24 is the last; evidence files are records of their day and are not edited afterwards.
* **Measuring** (17.5, 17.6): `sbt ap0Synth/writeClasspath`; `scripts/measure-synth.sh jvm`; for native
  `native-image.cmd -cp "$(cat target/native/ap0-synth.cp)" -J-Xmx8g --exact-reachability-metadata -o target/native/synth
  synth.Measure` and `scripts/measure-synth.sh native`; phase timings with `-Dcom.anjunar.scalaee.cdi.timings=true`;
  `cdiValidate` with `-Dsbt.task.timings=true`. Check the processor load first (PowerShell:
  `(Get-CimInstance Win32_Processor).LoadPercentage`): with a browser and Creative Cloud busy (30 to 50 %) the native
  numbers moved by about ±3 ms. To compare two versions, keep both executables or JARs and run them alternately (E-C18,
  E-C19, E-C23); medians of absolute runs on different days are not comparable.
* **Reflection is read-only** (CLAUDE.md). To look at its build without touching it: `git log`, `git show <commit>:<path>`,
  or a throw-away `git clone --no-hardlinks` into the scratchpad where only read-only sbt commands run (`projects`,
  `show`), never `publishLocal`, and which is deleted afterwards (E-C22).
* **Publishing**: `publishLocal` of this build's own modules only (owner's decision, E-C7); `sbtScalaEeCdi/scripted`
  does it for annotation, api, runtime, validator and the plugin. Never with another Scala version than 3.9.0.

## 5. Lessons of this session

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

## 6. Working with the owner

* Answer in German; documents and code in English.
* Decisions that are the owner's (the open questions of 16.4, anything that touches his rules) are asked with options
  and a recommendation (in this session with the question tool); his answers go into `docs/evidence/E-C7-owner-decisions.md`.
* Commit only when he asks, directly on `master`, never a branch; never push. He usually asks with "Committe die
  Änderungen im Working Tree mit einer sinnvollen Nachricht".
* Further agents are nested sessions, never hidden subagents; Claude Fable with effort `xhigh` for reviews and hard
  design questions, and he is told when and why (CLAUDE.md).
