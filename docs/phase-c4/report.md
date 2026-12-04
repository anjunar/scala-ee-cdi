# Phase C4 report: the session scope, the test kit and `cdiValidate` in IDEs

| | |
|---|---|
| Date | 2026-12-04 |
| Phase | C4 of the roadmap (architecture document 18.1), working plan 18.7, milestones M1 to M4 |
| Commits | None yet: the owner commits (CLAUDE.md); the work is in the working tree on `master` after `19aef36`, together with phases C2 and C3 |
| Builds on | Scala EE Reflection 0.1.0-SNAPSHOT `5345ed4` (phase 4, generated proxies, ABI 4), published from a clone into a private Ivy home, as for phases C2 and C3; CI pins `fc08cd7`. Reflection's RR-12 (source positions) is planned for its phase 6a-P and not built at `fc08cd7` |
| Evidence | E-C35 to E-C38 (`docs/evidence/`), Appendix A of the architecture document |
| Result | Every deliverable of 18.1 built but source positions of members, which wait for Reflection's RR-12 (section 1); the acceptance criteria of 18.2 met on Windows on the JVM and in a native image, with the exception of section 2 (the Linux CI run). Every budget of 17.6 is met; phase C4 costs the native bootstrap nothing measurable (section 3) |

## 1. What phase C4 built

| Deliverable (18.1) | State | Where | Evidence |
|---|---|---|---|
| `@SessionScoped` through a web SPI (7.6) | Built: `@SessionScoped`, `SessionState` and `SessionContextController` in `cdi.context`; a context state per session that the platform holds, activated per request with `run(state)(body)`, invalidation deferred to the end of the session's last running request, `@Initialized`, `@BeforeDestroyed` and `@Destroyed` with the state as payload, the sessions still alive destroyed at shutdown, propagation through `Contexts.snapshot`; the controller a built-in `@Dependent` bean | M1 | E-C35 |
| `scala-ee-cdi-testkit` | Built: `CdiTestKit.of(classes*)` or `performDefaultDiscovery()` with bean classes, alternatives selected for one container, mocks as synthetic alternatives that win resolution, extensions and properties; `run(test)` and `start()`; `TestContainer.inRequest` and `inSession`; on the API only, through one portable extension; independent of any test framework | M2 | E-C36 |
| IDE and BSP behaviour of `cdiValidate` | Recorded with a minimal BSP client and built: the problems as diagnostics of sbt's build server in the source of the class they name, on the line declaring it; an IDE's compile validated where `cdiValidateOn` names `bspCompile`; the BSP run and the JVM environment of an IDE's run on the Runtime class path, the run validated first | M3 | E-C37 |
| Source positions in diagnostics (RR-12) | **Not built**: Reflection's RR-12 is planned for its phase 6a-P. Until then a diagnostic is placed on the line that declares the class it names, found textually (12.4); members get their own positions with RR-12 | | E-C37 |
| Budgets and verification | The budgets of 17.6 re-measured; the whole verification with Scala 3.9.0 and 3.10.1 | M4 | E-C38 |

The criterion of 18.2 for phase C4, the session scope tested through the web module's SPI, is covered by five conformance checks through a stand-in web module (147 in all; 142 after phase C3), among them two requests of one session on two threads; the test kit by five checks in a third part of the test program (lines `K`); the IDE behaviour by three checks in the scripted test `cdi/three-modules` and by the BSP records of E-C37.

## 2. Acceptance criteria (18.2)

| Criterion | Result |
|---|---|
| Every phase: the conformance suite green on the JVM and in a native image, on Linux and Windows, for Scala 3.9 LTS and the current Next release | **Windows: met** for Scala 3.9.0 and 3.10.1, on the JVM and in a native image (E-C38). **Linux: not run yet**; CI runs the same script on Linux and Windows when the owner pushes. With 3.10.1 the published plugin, its scripted tests and the sample are left out, as in phases C1 to C3 |
| Every phase: no new forbidden-API finding | Met: the scan finds nothing in 398 classes (381 after phase C3; the testkit's jar is scanned too); the agent trace of the JVM run passes as before (E-C38) |
| Every phase: every unsupported construct the phase introduces covered by a negative test with its code | Met; the phase introduces no diagnostic code. The misuses it introduces are checked: a `SessionState` the container did not create and a session resumed after its invalidation (`IllegalStateException`, E-C35), a selected class that is not an alternative (`IllegalArgumentException`, E-C36) |
| C4: the session scope tested through the web module's SPI | Met (E-C35): a stand-in web module drives `SessionContextController`; instances shared by the requests of one session and apart from other sessions, the lifecycle events with the state as payload, an invalidation during a request, two concurrent requests of one session, propagation into a `Future`, the sessions destroyed at shutdown |

## 3. Measurements (17.6; E-C38)

`ap0/synth` (1,110 beans), five cold processes per variant, medians; the native image built with `--exact-reachability-metadata` and no metadata file (10,161 types reachable; 10,132 after phase C3).

| Measurement | Phase C1 (E-C23) | Phase C2 (E-C29) | Phase C3 (E-C34) | Phase C4 | Budget (17.6) |
|---|---|---|---|---|---|
| JVM bootstrap, cold, registry included | 687.1 ms | 677.5 ms | 674.4 ms | 676.4 ms | 750 ms |
| JVM bootstrap, warm | 14.2 ms | 15.6 ms | 14.1 ms | 14.1 ms | 100 ms |
| Native bootstrap, cold, registry included | 19.6 ms | 20.4 ms | 19.8 ms | 19.7 ms | 20 ms |
| Native, alternated nine times with phase C3's image (C4 / C3), two series | | | | 19.9 / 20.1 ms, 20.5 / 20.5 ms | |
| Native bootstrap, warm | | 5.0 ms | 5.0 ms | 5.0 ms | |
| Heap after the bootstrap, JVM / native | | 10.6 / 5.5 MB | 10.6 / 6.0 MB | 10.6 / 6.0 MB | |
| `cdiValidate`, cold / on a cache hit | 775 / 16 ms | 785 / 24 ms | 792 / 35 ms | 783 / 40 ms | 5 s / 0.5 s |

The session context is built at bootstrap like the request context and holds nothing until the platform begins a session, so `ap0/synth`, which has no session-scoped bean, pays for one object; alternated with phase C3's image, the two are not distinguishable. The test kit and the plugin's BSP integration are not in the program.

## 4. Decisions and deviations

Decisions taken in the work and recorded in the architecture document as **[D]**, each the recommendation the owner asked to be taken without asking (his instruction of 2026-12-04):

* **The web module calls the session SPI, it does not implement it** (7.6, E-C35 D1): the container keeps a store per session, the platform holds the `SessionState` with its HTTP session. Without passivation (11.4) nothing needs the instances in the session's attributes.
* **Structured activation** (`run(state)(body)`), as `Contexts.Snapshot.run`, instead of an `activate`/`deactivate` pair: no thread is left with a session bound (D2).
* **An invalidation while requests of the session run destroys it at the end of the last of them** (D3); the platform's rule ("at the end of the request in which it was invalidated") is the same with one request, and with several no instance is destroyed while another request uses it.
* **The payload of the session's lifecycle events is the `SessionState`**, the platform's object in the role of the `HttpSession` (D4).
* **The test kit has no framework adapter**: `run` and `start` serve any framework's fixtures; MUnit or ScalaTest adapters can follow without changing it (E-C36).
* **`SeContainerInitializer` gains no `selectAlternatives`**: the test kit selects alternatives by priority through an extension, which needs no change of the SE API and keeps `beans.xml`'s selection out (11.4).
* **`cdiValidate`'s problems become build-server diagnostics** in the source of the class they name, on the line declaring it, until Reflection's RR-12 gives positions; they are published through sbt's compile reporter, so that the next compile clears them (12.4, E-C37 D1, D2).
* **An IDE's compile does not validate by default** (`bspCompile` is opt-in): for an IDE that compiles on every save, that compile is the edit-compile cycle of the owner's Q-C3 (E-C37 D3).
* **The BSP run and the JVM environment use the Runtime class path**, by evaluating sbt's own definitions in Runtime rather than reimplementing them; the BSP run validates first, as `run` does (E-C37 D4).
* **`cdiValidate` reports on every run, also on a cache hit**: the cached part is the validator's run, the task that logs, publishes and fails is not cached (E-C37 D5).

Deviations from the working plan (18.7): source positions of members are not built, because Reflection's RR-12 is not; everything else as planned. M3 found and fixed more than the plan named: sbt's BSP run and JVM environment start a program without the container (E-C37 F4), which is sbt's behaviour for any Runtime-scoped dependency.

## 5. Open items for the owner

1. **Publish Reflection `5345ed4` or later into the local Ivy repository.** Phases C2 to C4 consume it from a private Ivy home; a build with the owner's Ivy repository, which still holds `f40e476`, does not compile them.
2. **Q-C16, the native bootstrap budget.** Met (19.7 ms); phase C4 added nothing measurable. The working assumption (keep 20 ms until phase C5's build-time bootstrap) holds.
3. **The Linux CI run**, for phases C1 to C4: every check is green on Windows; the workflow runs on Linux and Windows when the owner pushes.
4. **Nothing is committed.** Phases C2 to C4 are in the working tree on `master` after `19aef36`; the owner commits.
5. Upstream, for Reflection (14): RR-12 (source positions for build-time tools, its phase 6a-P) for the positions of members in diagnostics; RR-28 to RR-33 stay open. For sbt (not a requirement of this project): its BSP run and JVM environment take `Compile / fullClasspath` instead of the Runtime class path `run` uses (E-C37 F4); the plugin corrects it for its modules.
6. Not built and left for later phases: `Interceptor[T]` metadata (S §5.5.8), `getProducerFactory`, `createInjectionPoint` and the invokers of S ch. 10; the build-time bootstrap (phase C5); the runtime on Scala.js and Scala Native (after 1.0, N-C7).

## 6. Next

Phase C5, performance, native optimisation and 1.0 (18.1): the bootstrap at image build time (13.1) needs Reflection's phase 6 (RR-14) and the owner's decision on Q-C11; benchmarks, the API freeze and the documentation ("differences from Weld") follow. Source positions in diagnostics follow Reflection's RR-12 whenever it lands.
