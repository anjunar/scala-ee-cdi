# Phase C5 report, part two: the bootstrap at image build time, the API freeze, Q-C11 and the README

| | |
|---|---|
| Date | 2026-12-04 |
| Phase | C5 of the roadmap (architecture document 18.1), working plan 18.8, part two: milestones M6 to M9 |
| Commits | M6 `cbdefe4`, M7 `d3f2d1a`, M8 `29d6d6a` on `master` (2026-12-04), after part one's `870161f` and `7802140`; M9 (this report) and the two gaps after it (E-C48) after `29d6d6a`. Not pushed |
| Builds on | Scala EE Reflection 0.1.0-SNAPSHOT `a5ecf08`, published from a clone into a private Ivy home, as for part one. Its RR-14 (the registry initialised at image build time) is met at `a5ecf08` by an option line, without its phase 6b being merged (14, E-C44) |
| Evidence | E-C44 to E-C47 (`docs/evidence/`), Appendix A of the architecture document |
| Result | Part two built as planned (18.8 [D]): the bootstrap at image build time as an opt-in of the application (0.4 ms instead of 19.8 ms natively for `ap0/synth`), the API frozen in a listing per module that the verification compares, Q-C11 recorded under its working assumption (stay on CDI 4.1 for 1.0), the README as the entry for a user. Every budget of 17.6 met on a quiet machine, the native one too (section 3); the full verification green with Scala 3.9.0 and 3.10.1 on Windows, on the JVM and in native images; the Linux CI run waits for the owner's push (section 2). Open for the owner: Q-C11, Q-C16, the push, Reflection's publication and 1.0 after Reflection's 1.0 (section 5) |

## 1. What part two built

Part two was planned when Reflection's phase 6b showed that its registry is initialised at image build time by an
option line alone (18.8 **[D]**): it did not have to wait for 6b's merge. Version 1.0 is not part of it: a release of
this build must not depend on a snapshot of Reflection, so 1.0.0 follows Reflection's 1.0 and is the owner's
publication.

| Milestone (18.8) | State | Where | Evidence |
|---|---|---|---|
| M6 Bootstrap at image build time | Built as an opt-in of the application (ADR-C18): with `--initialize-at-build-time=com.anjunar.scalaee,scala,<the application's packages>` the image builder runs the definitions of the default deployment (`SeContainerInitializer().initialize()` without options) and keeps the runtime in the image heap; at run time only `AfterDeploymentValidation`, the application context and `Startup` remain. The bootstrap is split into its definitions and `AfterDeploymentValidation`; `BeanManager` keeps S §23.3's order (resolution from `AfterBeanDiscovery`, references from `AfterDeploymentValidation`), which keeps references out of the build; the executor of asynchronous events is created at the first asynchronous event. A step of `verify-ap0.sh --native` builds the AP0 conformance program with the opt-in | 13.1, 10.4, ADR-C18 | E-C44 |
| M7 The API freeze | Built: the public API of `scala-ee-annotation`, `scala-ee-cdi-api` and `scala-ee-cdi-testkit` reviewed against the owner's rules and CDI 4.1, and recorded signature by signature in `<module>/api.txt` by `tools/api-listing` (from the modules' TASTy, with a type printer of its own); a step of `verify-ap0.sh` fails on any difference. The review built `Unmanaged` (kept by 6.5, missing), gave `createInstance()` its parentheses, and settled the SE initializer's options (11.5) | 11.3, 12.1, 6.5, 10.4, 11.5 | E-C45 |
| M8 Q-C11 and the documentation | Q-C11 reviewed against CDI 5.0's major changes and recorded under its working assumption, stay on CDI 4.1 for 1.0 (16.4): only `@Reserve`, `@Eager` and `@AutoClose` would be new, and each can follow 1.0 without breaking a caller. The README rewritten as the entry for a user, every example in it run in an external build against the published artifacts, both native images included | 16.4, `README.md` | E-C46 |
| M9 Close | The budgets of 17.6 re-measured on a quiet machine, alternated with M6's images; the full verification with Scala 3.9.0 and 3.10.1; this report | 17.9 | E-C47 |

Tests added by part two: four conformance checks (175 after part one, 179 now): one for S §23.3's order (M6), three
for `Unmanaged` (M7); no new negative case (72), since part two introduced no diagnostic code; the API listings, 7, 481
and 24 lines; the AP0 conformance program as a native image bootstrapped at image build time.

## 2. Acceptance criteria (18.2)

| Criterion | Result |
|---|---|
| Every phase: the conformance suite green on the JVM and in a native image, on Linux and Windows, for Scala 3.9 LTS and the current Next release | **Windows: met** for Scala 3.9.0 (401 s) and 3.10.1 (195 s), on the JVM and in native images (E-C47): 179 conformance checks, 72 negative cases, 5 test-kit checks, 257 lines in the native image of the test suites, the AP0 program also bootstrapped at image build time, the API listings as recorded. **Linux: not run yet**; CI runs the same script on Linux and Windows when the owner pushes. With 3.10.1 the published plugin, its scripted tests and the sample are left out, as in phases C1 to C5 part one |
| Every phase: no new forbidden-API finding | Met: the scan finds nothing in 420 classes (415 after part one); the agent trace of the JVM run passes as before (E-C47) |
| Every phase: every unsupported construct the phase introduces covered by a negative test with its code | Met: part two introduced no diagnostic code. Its misuses are exceptions, each a conformance check: a `BeanManager` operation before its phase (`IllegalStateException`, S §23.3), `Unmanaged` of a class with an unsatisfied dependency (`IllegalArgumentException`), `UnmanagedInstance` operations out of order (`IllegalStateException`) |
| C5 (18.1): the bootstrap at image build time, measured against the run-time bootstrap | Met (M6, M9; section 3) |
| C5 (18.1): benchmarks | Met in part one (M4, E-C42) |
| C5 (18.1): the API freeze | Met (M7, E-C45): `<module>/api.txt`, compared by the verification. Binary compatibility against published artifacts follows with the release |
| C5 (18.1): the decision on Q-C11 | Met: the working assumption recorded in M8 (E-C46), stay on CDI 4.1 for 1.0, decided so by the owner on 2026-12-04 (E-C7, section 5) |
| C5 (18.1): documentation, "differences from Weld" among it | Met: `docs/differences-from-weld.md` (part one, M4; brought up to date in M7 and M8) and the README (M8) |
| C5 (18.1): 1.0 | Not part of part two (18.8 [D]): 1.0.0 follows Reflection's 1.0 and is the owner's publication |

## 3. Measurements (17.6; E-C47, E-C44)

`ap0/synth` (1,110 beans), five cold processes per variant, medians, on a quiet machine (load 11 % before the series,
8 % after it, 3 % at the end); both native images built with `--exact-reachability-metadata` and no metadata file
(10,136 types reachable without the opt-in, as after M6), the second with the opt-in of ADR-C18,
`--initialize-at-build-time=com.anjunar.scalaee,scala,synth`.

| Measurement | Phase C4 (E-C38) | Part one (E-C43) | M6 (E-C44) | Part two (E-C47) | Budget (17.6) |
|---|---|---|---|---|---|
| JVM bootstrap, cold, registry included | 676.4 ms | 682.4 ms | | 667.1 ms | 750 ms |
| JVM bootstrap, warm | 14.1 ms | 15.1 ms | | 14.9 ms | 100 ms |
| Native bootstrap, cold, registry included, run-time bootstrap | 19.7 ms | 20.1 ms | 20.6 ms | 19.8 ms | 20 ms |
| The same, alternated 21 times with M6's image (part two / M6), two series | | | | 20.3 / 20.2 ms, 19.7 / 19.6 ms | |
| Native bootstrap with the opt-in of ADR-C18 | | | 0.4 ms | 0.4 ms | 1 ms (Q-C16, decided 2026-12-04) |
| The same, alternated 21 times with M6's image | | | | 0.4 / 0.4 ms | |
| Native bootstrap, warm (without / with the opt-in) | 5.0 ms | 5.2 ms | 5.3 / 5.1 ms | 4.9 / 4.8 ms | |
| Heap after the bootstrap, JVM / native / native with the opt-in | 10.6 / 6.0 MB | 10.7 / 6.0 MB | – / 6.0 / 0.0 MB | 10.7 / 6.0 / 0.0 MB | |
| Executable without / with the opt-in | 23.8 MiB | 23.8 MiB | 23.7 / 30.0 MiB | 23.7 / 30.0 MiB | |
| `cdiValidate`, cold / on a cache hit | 783 / 40 ms | 791 / 30 ms | | 775 / 30 ms | 5 s / 0.5 s |

Every budget is met, the native one too: 19.8 ms in the budget series. The alternations with M6's images, run in the
same minutes, show that M7 and M8 cost nothing: they added an API class (`Unmanaged`) and documentation, nothing the
bootstrap of `ap0/synth` runs. The native run-time bootstrap has sat within noise of 20 ms since phase C2 (19.3 to
20.6 ms in series and alternations of the same image, E-C44, E-C47): a series of five on a quiet machine lands on
either side. With the opt-in, the start of the same deployment takes 0.4 ms, the registry included; what remains at
run time is `AfterDeploymentValidation`, the application context and `Startup` (E-C44 F1).

## 4. Decisions and deviations

Decisions taken in the work and recorded in the architecture document as **[D]**, each the recommendation the owner
asked to be taken without asking (his instruction of 2026-12-04):

* **Part two does not wait for Reflection's phase 6b** (18.8): its registry is initialised at image build time by an
  option line at `a5ecf08` already, so RR-14 is met (14).
* **The bootstrap at image build time is an opt-in of the application, by an option line only** (ADR-C18, E-C44): no
  annotation, configuration file or GraalVM API. It covers the default deployment; an `initialize()` with options or a
  second container bootstraps at run time. The application's packages must be named, because Reflection keeps each
  class's generated metadata object in the class's package (RR-34, new). A deployment with errors is not kept, so the
  run-time bootstrap reports them as before.
* **S §23.3's order of `BeanManager` operations is enforced** (10.4, E-C44 F6): before, `getBeans` in
  `BeforeBeanDiscovery` answered from an empty index and `getReference` in `AfterBeanDiscovery` created an instance;
  now both throw `IllegalStateException`. The rule is what keeps references out of the image build.
* **The API freeze is a listing, not binary compatibility** (11.3, E-C45 F3): every change of a public signature, parent,
  annotation or default argument is a visible change of `api.txt`; MiMa and TASTy-MiMa need a published baseline and
  follow with the release. The tool prints types itself, so the listing is the same for Scala 3.9.0 and 3.10.1.
* **`Unmanaged.UnmanagedInstance.get` throws before `produce()`** (6.5, E-C45 R1), where CDI's returns null.
* **`BeanContainer.createInstance()` takes parentheses** (10.4, E-C45 R2), as every creating method of the API.
* **The SE initializer offers no per-container enabling** (11.5, E-C45 R3): `enableInterceptors`,
  `enableDecorators`, `selectAlternatives`, `selectAlternativeStereotypes` and `setClassLoader` are not offered;
  `@Priority` enables for the whole deployment, and the test kit selects alternatives per container.
* **Q-C11's working assumption: stay on CDI 4.1 for 1.0** (16.4, E-C46), decided so by the owner on 2026-12-04
  (E-C7). The global application scope and the injection point of an `Instance` that is not injected already behave
  as CDI 5.0 defines them.
* **The README recommends `ReflectTest / reflectionScope := ReflectionScope.Annotated` for tests** (E-C46 F3): a test
  suite that extends a test framework's class otherwise draws Reflection's warnings about the framework's members. The
  plugin does not set it, because under `Annotated` a class whose only annotation is a stereotype is not described yet
  (RR-5).

Deviations from the working plan (18.8): M7 also froze `scala-ee-cdi-testkit`, which the plan did not name, because it
is a published library with a public API; M7's review found and fixed three gaps (above). Otherwise none.

## 5. Open items for the owner

1. **Q-C11, CDI 5.0. Decided by the owner on 2026-12-04 as recommended (E-C7):** stay on CDI 4.1 for 1.0 (E-C46).
   If `@Reserve`, `@Eager` or `@AutoClose` is wanted after 1.0, each is an addition: an annotation class, a member of
   `BeanAttributes` with the default `false`, a rule, recorded in `scala-ee-cdi-api/api.txt`.
2. **Q-C16, the native bootstrap budget.** Met after part two: 19.8 ms for the run-time bootstrap, 0.4 ms with the
   opt-in of ADR-C18 (E-C47). The run-time bootstrap has sat within noise of 20 ms since phase C2. **Decided by the
   owner on 2026-12-04 as recommended (E-C7):** 20 ms stays the budget of the run-time bootstrap, as a guard against
   growth, and the opt-in has a budget of its own, 1 ms (17.6).
3. **Publish Reflection `a5ecf08` or later into the local Ivy repository.** Part two, like part one, consumes it from a
   private Ivy home; the owner's Ivy repository still holds `f40e476`.
4. **The Linux CI run**, for phases C1 to C5: every check is green on Windows; the workflow (pinned to Reflection
   `a5ecf08`) runs on Linux and Windows when the owner pushes.
5. **The push.** Part two is committed in `cbdefe4`, `d3f2d1a` and `29d6d6a` on `master`, M9 with the two gaps
   (E-C48) after `29d6d6a`; nothing is pushed: the owner pushes.
6. **1.0.** It follows Reflection's 1.0 (18.8): then the version, the publication, and binary-compatibility checks
   against the published 1.0 artifacts (MiMa, TASTy-MiMa), which need that baseline.
7. Upstream, for Reflection (14): RR-34 (its generated per-class metadata initialisable at build time without the
   application's packages, ADR-C18), RR-12 (source positions, its phase 6a-P), RR-24 (a member-level annotation index,
   which would shorten the cold bootstrap), RR-5 (stereotyped classes as roots under `Annotated`); RR-28 to RR-31 and
   RR-33 stay open.
8. Not built and left for later: the runtime on Scala.js and Scala Native (after 1.0, 18.1). The two gaps left by the
   earlier phases, the `IllegalStateException` of S §23.6 for a container event's methods called after its observer
   returned (phase C1 report, section 6) and bean metadata through `Instance` (only as injection points until then),
   are built after M9 at the owner's request (E-C48, 18.8).

## 6. Next

Phase C5 is built as far as it can be before Reflection's 1.0. The owner decided Q-C11 and Q-C16 on 2026-12-04 as
recommended (E-C7). What remains is his: the push with the first CI run on Linux, the publication of Reflection, and
1.0 once Reflection's 1.0 exists.
After 1.0 the roadmap (18.1) takes the core to Scala.js and Scala Native, with normal scopes and interception through
Reflection's generated proxies there. Source positions in diagnostics follow Reflection's RR-12 whenever it lands.
