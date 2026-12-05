# Phase C6 report: the container on Scala.js and Scala Native

| | |
|---|---|
| Date | 2026-12-05 |
| Phase | C6 of the roadmap (architecture document 18.1), working plan 18.9: milestones M1 to M4 |
| Commits | `8209343` on `master` (2026-12-05), after `7fcde63` (the record of phase C5's commit); the commit reference recorded after it. Not pushed |
| Builds on | Scala EE Reflection 1.0.0-SNAPSHOT `ac44447`, its 1.0 freeze, with its api and runtime for `_sjs1_3` and `_native0.5_3`, published from a clone into a private Ivy home, as for phase C5. The owner's `~/.ivy2/local` was left unchanged |
| Evidence | E-C54 to E-C58 (`docs/evidence/`), Appendix A of the architecture document |
| Result | Phase C6 built as planned (18.9 [D]), before 1.0.0 is released and without a change of the public API. The container runs on Node.js (Scala.js) and natively (Scala Native) with the JVM's results. That covers the AP0 program, the conformance, negative and test-kit suites, and normal scopes, interceptors and decorators through Reflection's generated proxies. `cdiValidate` and `cdiReport` work for application modules on both platforms. The platform rows of the runtime and the test kit are published with the rest. The bootstrap of `ap0/synth` is measured on both platforms as a baseline. The full verification passes with Scala 3.9.0 and 3.10.1 on Windows; the Linux CI run waits for the owner's push. Open for the owner: the push and the items of phase C5's report, section 5 (section 5 here) |

## 1. What phase C6 built

The roadmap placed the core on Scala.js and Scala Native after 1.0 (18.1). Phase C6 was built before the release
(18.9 **[D]**, 2026-12-05) for two reasons. First, the release waits only for the owner's steps. Second, the phase
touches nothing 1.0 promises: no line of `<module>/api.txt` changed, and the JVM runtime changed only behind a platform
seam whose JVM side keeps its behaviour, which the full verification checked at every milestone. The platform rows of
the runtime and the test kit joined `publishedProjects` only at the close (M4), so a 1.0.0 released from any commit of
the phase would have published nothing unfinished. Since the phase closed before the release, 1.0.0 carries it
(N-C7 withdrawn).

| Milestone (18.9) | State | Where | Evidence |
|---|---|---|---|
| M1 The runtime on both platforms | Built. The probe linked the container with the AP0 program on both platforms after three changes, which are now one object per platform, `Platform`: a concurrent map (`TrieMap` on the JVM and Scala Native, a hash map behind `concurrent.Map`'s operations on Scala.js), the executor of asynchronous observers (virtual threads on the JVM, daemon threads on Scala Native, the event loop on Scala.js) and `Boolean.parseBoolean` for `Boolean.getBoolean`. The platform rows describe the provider for Reflection's discovery. The AP0 program is portable: `java.util.UUID` for `java.time.Clock`, and check 9 continues in the future of `fireAsync`. `ap0Platforms` gives the same 82 lines on the JVM, Node.js and natively | 13.3, 17.3, 17.4 | E-C54, E-C55 |
| M2 The suites on both platforms | Built. `scala-ee-cdi-testkit` and `scala-ee-cdi-tests` are project matrices. On Scala Native the suites ran unchanged, 270 lines. On Scala.js the suites have a seam of their own (segments for groups that complete in a future, `TestPlatform`, `ThreadChecks` with single-threaded counterparts of the four checks of 7.5 and 7.6 that need a second thread). Every line is the JVM's except two of 7.5, which `expected-js.txt` records. A-C11 is verified: every check with a client proxy, an interceptor or a decorator gives the JVM's line on both platforms | 13.3, 12.1 | E-C56 |
| M3 Build integration | Built. The validator runs in a forked JVM on every platform (ADR-C03 unchanged). It runs over the module's class files, which the Scala.js and Scala Native compilers write besides their IR, and the JVM variants of its libraries, which `CdiPlatforms` in the plugin derives. The AP0 modules give the JVM's report byte for byte. The scripted test `platforms` covers an external build for both platforms: it validates, runs, and fails with C201 | 12.5, 12.1 | E-C57 |
| M4 Close | The bootstrap of `ap0/synth` measured on Node.js and natively (section 3); the platform rows of the runtime and the test kit in `publishedProjects`, `testkitJS` under TASTy-MiMa; the README, the CHANGELOG, `docs/differences-from-weld.md`, `docs/release.md`, `docs/compatibility.md`; the full verification with Scala 3.9.0 and 3.10.1; this report | 13.3, 18.9 | E-C58 |

Tests added by phase C6:

* Two steps of `scripts/verify-ap0.sh`:
  * "phase C6 platforms": the AP0 program on the JVM, Node.js and Scala Native (M1), and since M3 the deployment
    reports of the platform modules compared with the JVM's.
  * "phase C6 suites": the suites linked and run on Scala Native and Node.js, against `expected.txt` and
    `expected-js.txt` (M2).
* One scripted test, 6 now, up from 5: `cdi/platforms`.
* Two variants of `scripts/measure-synth.sh`: `node` and `scala-native`.
* `scripts/verify-compatibility.sh` checks `testkitJS` with TASTy-MiMa: eleven checks, up from ten.

The suites' counts are unchanged (191 conformance checks, 73 negative cases, 5 test-kit checks). They now run on four
targets: the JVM, a native image, Scala Native and Node.js.

## 2. Acceptance criteria (18.2)

| Criterion | Result |
|---|---|
| Every phase: the conformance suite green on the JVM and in a native image, on Linux and Windows, for Scala 3.9 LTS and the current Next release | **Windows: met** for Scala 3.9.0 (586 s, E-C58) and 3.10.1 (340 s, E-C58), on the JVM and in native images, and since this phase on Scala Native and Node.js: 191 conformance checks, 73 negative cases, 5 test-kit checks; the AP0 program with 82 lines on the JVM, Node.js, natively and in native images; the API listings as recorded (7, 481 and 24 lines). **Linux: not run yet**; CI runs the same script when the owner pushes. With 3.10.1 the published plugin, its scripted tests and the sample are left out, as in every earlier phase |
| Every phase: no new forbidden-API finding | Met: the scan of the JVM's classes finds nothing in 428 classes (426 after phase C5); the agent trace of the JVM run passes |
| Every phase: every unsupported construct the phase introduces covered by a negative test with its code | Met: the phase made no construct unsupported. What differs on Scala.js, one thread with asynchronous observers in a later task, is a property of the platform (13.3). It is shown by the suites' lines and documented in the README, not a construct with a diagnostic |
| C2 (18.2), its platform part: client proxies of a final class and a case class behind a trait, and of a class Reflection can proxy, on Scala.js and Scala Native | Met (M2, E-C56): every conformance check with a client proxy, an S4 subclass, an S5 class proxy or a trait proxy gives the JVM's line on both platforms |
| C6 (18.1): the core on both, with normal scopes and interception through Reflection's generated proxies | Met (M1, M2; E-C55, E-C56). A-C5 and A-C11 are verified |
| C6 (18.9): `cdiValidate` and `cdiReport` for an application module on Scala.js or Scala Native; an external sample linked for both | Met (M3, E-C57): the scripted test `platforms` |
| C6 (18.9): the bootstrap of `ap0/synth` measured on Node.js and natively | Met (M4, E-C58), as a baseline: 17.6 sets no budget for these platforms (Q-C16) |

## 3. Measurements (E-C58)

`ap0/synth` (1,110 beans) on each platform used its optimised output: `fullLinkJS` for Node.js, `releaseFast` for
Scala Native. Each figure is the median of five cold processes. The JVM and native-image figures are M14's, from the
same machine (E-C53).

| Measurement | JVM (cold) | Native image | Node.js | Scala Native |
|---|---|---|---|---|
| Bootstrap, registry included | 662.2 ms | 19.4 ms | 152.5 ms | 32.5 ms |
| Registry | 124.7 ms | 2.7 ms | 17.9 ms | 2.8 ms |
| Bootstrap, warm | 15.3 ms | 5.1 ms | 24.9 ms | 10.4 ms |
| First event to 100 observers | | 18.1 ms | 11.6 ms | 6.6 ms |
| Heap after the bootstrap | 10.6 MB | 6.0 MB | 16.5 MB | not comparable (immix's blocks) |
| Output | | 23.7 MiB | 6.2 MB (`main.js`) | 8.7 MB |

Natively, Scala Native's cold bootstrap is 1.7 times the native image's; Node.js's is 7.9 times. Both are far below a
cold JVM. Warm, the native image leads. The container's code is the same on all four, so the difference lies in the
platforms' compilers and collections, not in a platform path of the container (E-C58 F1, F2). The numbers are the
baseline for later changes, measured with the same two variants of `scripts/measure-synth.sh`. 17.6's budgets stay
the JVM's and the native image's.

## 4. Decisions and deviations

Decisions taken in the work and recorded in the architecture document as **[D]**. Each is the recommendation the owner
asked to be taken without asking:

* **Phase C6 before the release of 1.0.0, its platform rows published only at its close** (18.9). The release waited
  for the owner's steps only, and the phase changes no public API.
* **The runtime's platform dependence is one object per platform** (`Platform`, 13.3, E-C55 F2). It holds a concurrent
  map and the executor of asynchronous observers. Everything else is shared source.
* **The default executor of asynchronous observers** (13.3): virtual threads on the JVM as before, a pool of daemon
  threads on Scala Native, which has no virtual threads, and the event loop on Scala.js.
* **On Scala.js the thread-bound contexts are bound on the one thread** (13.3, E-C56 F3). A task that runs while a
  request is active sees it, which the JVM's per-thread binding would not show. `Contexts.propagating` and
  `Contexts.snapshot` keep their meaning for a task that runs after the context was unbound. Two lines of 7.5 differ
  and are recorded in `expected-js.txt`, not hidden.
* **The suites' platform seam lives in their sources only** (`TestPlatform`, `ThreadChecks`, E-C56 F5). The runtime
  and the API got none for the tests.
* **The validator runs in a forked JVM on every platform** (12.5, E-C57). Its class path is the module's class files
  and the JVM variants of its libraries. The other option, the JVM row of a cross-built module, would have required
  every application to be cross-built for the JVM. A library the beans use needs a JVM artifact, which a cross-built
  library has; where none resolves, the plugin falls back to the platform JAR with a warning.
* **No budget for Node.js and Scala Native** (17.6, Q-C16, E-C58 F5). The measurements are a baseline.
* **`testkitJS` is checked by TASTy-MiMa** like the other Scala.js rows. Its baseline is built from the working tree
  until 1.0.0 is published (`docs/compatibility.md`).

Deviations from the working plan (18.9): none in content. M2 found that `()` prints as `undefined` on Scala.js; the
suites' `attempt` renders it as on the JVM. M3's probe found that the platform variants of the container cannot run in
a JVM, which decided between the plan's two options. M4 found that Scala Native's `java.lang.Runtime` lacks the memory
methods and that `GC.collect` is private. `ap0/synth` measures its heap per platform. M4 also found that the
compatibility script did not yet list `testkitJS` and counted ten published JARs; it lists it now and expects 14.

## 5. Open items for the owner

1. **Committed, not pushed.** Phase C6 is committed in `8209343` on `master`, after `7fcde63`; the owner pushes
   (item 2).
2. Unchanged from phase C5 (`docs/phase-c5/report-part-three.md`, section 5):
   * Q-C17, the licence, on the working assumption MIT.
   * The publication of Reflection `ac44447` or later into the local Ivy repository. Its platform rows (`_sjs1_3`,
     `_native0.5_3`) are now needed too.
   * The push and the first CI run on Linux and Windows (item 3).
   * The release of 1.0.0 by `docs/release.md`. It now carries the platform rows of the runtime and the test kit, 14
     artifacts instead of 10.
   * Reflection's requirements RR-31, RR-33, RR-34 and RR-35.
3. **The first CI run covers the platforms too.** `scripts/verify-ap0.sh` needs Node.js and clang for its steps on
   Scala.js and Scala Native, as for the link check of the API since phase C1. It checks for Node.js before its first
   step and finds LLVM through `LLVM_BIN`, the path, or `C:/Program Files/LLVM` on Windows. `.github/workflows/ci.yml`
   relies on the runner images carrying both, as before. Phase C6 counts as complete on Linux only after that run.

## 6. Next

Phase C6 is built: the container, its suites and its build integration run on the JVM, in native images, on Node.js
and natively with Scala Native, verified on Windows. The roadmap (18.1) has no phase after C6. What remains is the
owner's: Q-C17, the push with the first CI run on Linux, the publication of Reflection, and the release of
1.0.0 by `docs/release.md`, which now carries the platforms. After 1.0, CDI 5.0's `@Reserve`, `@Eager` and
`@AutoClose` may follow as additions (Q-C11), and parameter positions in diagnostics whenever Reflection records them.
