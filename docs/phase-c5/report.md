# Phase C5 report, part one: the API complete for CDI 4.1, the comparison with Weld

| | |
|---|---|
| Date | 2026-12-04 |
| Phase | C5 of the roadmap (architecture document 18.1), working plan 18.8, part one: milestones M1 to M5 |
| Commits | None: part one is in the working tree on `master`, after `d839397`; the owner asks for the commit. Not pushed |
| Builds on | Scala EE Reflection 0.1.0-SNAPSHOT `a5ecf08` (phases 6a-X and 6a-T merged: RR-8, RR-20, RR-23, RR-32 met), published from a clone into a private Ivy home, as `5345ed4` was for phases C2 to C4; CI pins `a5ecf08`. Reflection's RR-14 (registry initialisation at image build time, its phase 6b) is not built at `a5ecf08` |
| Evidence | E-C39 to E-C43 (`docs/evidence/`), Appendix A of the architecture document |
| Result | Part one built as planned (18.8 [D]): the API is complete for CDI 4.1 (invokers, the rest of the SPI, the metadata of interceptors and decorators), measured against Weld SE and documented for a Weld user. The acceptance criteria of 18.2 met on Windows on the JVM and in a native image, with the exception of the Linux CI run (section 2). The JVM budgets and `cdiValidate`'s are met; the native bootstrap, 20.1 ms on a quiet machine, misses its 20 ms by 0.1 ms, 0.2 to 0.3 ms of part one's code in no particular phase (section 3, Q-C16). Part two (the bootstrap at image build time, Q-C11, the API freeze and 1.0) waits for Reflection's phase 6b and the owner (section 6) |

## 1. What part one built

The working plan splits phase C5 in two (18.8 **[D]**): the first part needs neither Reflection's RR-14 nor the owner's
Q-C11 and makes the API complete for CDI 4.1 before it is frozen; the second follows Reflection's phase 6b.

| Milestone (18.8) | State | Where | Evidence |
|---|---|---|---|
| M1 Reflection 6a-T | Built: Reflection `a5ecf08` consumed from a private Ivy home, CI pinned to it. RR-8 (signature skeletons by default), RR-20 (opaque-typed parameters invocable: opaque types injectable, 5.1), RR-23 (no R102 for `AutoCloseable`) and RR-32 (dispatchers for bounds that mention type parameters: a generic bean class `RankedRung[A, B <: Ranked[A]]` is a managed bean) met; RR-13 not needed. C111's negative case moved to a refinement-typed parameter | 14, 5.1 | E-C39 |
| M2 Method invokers | Built: `Invoker[T, R]` and `InvokerBuilder[I]` in `cdi.spi`, `ProcessManagedBean.createInvoker(method)`, `withInstanceLookup`, `withArgumentLookup(position)`, `AnnotatedType.constructors`, `methods` and `properties` (S §23.5). The call goes through Reflection's dispatcher on the instance, so a call on a contextual reference is a business method invocation; looked-up beans resolved at validation (C201, C202), `@Dependent` looked-up instances destroyed after the call or when a `Future` result completes; an invalid target method or bean is the new deployment problem C208 | 10.6 | E-C40 |
| M3 The rest of the SPI | Built: `BeanManager.getProducerFactory` (S §23.3.14), `createInjectionPoint` for a property and for a parameter (S §23.3.15), `AnnotatedMember.parameters` and `AnnotatedParameter.declaringCallable`, the SPI traits `Interceptor[T]` and `Decorator[T]` that `resolveInterceptors` and `resolveDecorators` return (S §23.1.1, §23.1.2), and the metadata beans `Interceptor[T]` and `Decorator[T]` with `@Default` (S §5.5.8), C128 where they may not be injected | 10.4, 9.4, 4.x | E-C41 |
| M4 Benchmarks and documentation | Built: the spike `spikes/weld-compare/` (its own sbt build, Weld SE 6.0.4.Final, CDI 4.1) bootstraps `ap0/synth`'s 1,000 beans with Jakarta's annotations and measures the forms of `ap0/bench` that Weld has, alternately with Scala EE CDI in fresh JVMs; `docs/differences-from-weld.md`, the guide for a Weld user: what stays the same, every difference with its section, ADR or decision, the measurements, the owner's open questions | `spikes/weld-compare/`, `docs/differences-from-weld.md` | E-C42 |
| M5 Close | The budgets of 17.6 re-measured on a quiet machine, alternated with phase C4's native image; the full verification with Scala 3.9.0 and 3.10.1; this report | 17.9 | E-C43 |

Tests added by part one: 28 conformance checks (147 after phase C4, 175 now) and 11 negative cases (61, now 72), among
them two for RR-20 and RR-32, 14 checks and eight negative cases of the invokers, 12 checks and three negative cases of
the SPI. M2's lines all passed on their first run; M3's first run found that a decorator whose `@Delegate` is a `val`
constructor parameter was rejected as C131 (section 4).

## 2. Acceptance criteria (18.2)

| Criterion | Result |
|---|---|
| Every phase: the conformance suite green on the JVM and in a native image, on Linux and Windows, for Scala 3.9 LTS and the current Next release | **Windows: met** for Scala 3.9.0 (E-C41) and 3.10.1 (E-C43), on the JVM and in a native image: 175 conformance checks, 72 negative cases, 5 test-kit checks, 253 lines. **Linux: not run yet**; CI runs the same script on Linux and Windows when the owner pushes. With 3.10.1 the published plugin, its scripted tests and the sample are left out, as in phases C1 to C4 |
| Every phase: no new forbidden-API finding | Met: the scan finds nothing in 415 classes (398 after phase C4); the agent trace of the JVM run passes as before (E-C41) |
| Every phase: every unsupported construct the phase introduces covered by a negative test with its code | Met: the new code C208 (an invalid invoker) has six negative cases, and an invoker's argument lookup one C201 and one C202 case (E-C40); C128 gained two cases for the new metadata beans and C131 one for `@Delegate` on a method parameter (E-C41). The misuses that are exceptions, not codes, are conformance checks: `withArgumentLookup` outside the parameters, `build()` after validation, a missing instance or too few arguments, a member of a class without its declaring bean, a definition error in an injection point created at run time (`IllegalArgumentException`, `IllegalStateException`) |
| C5: the bootstrap at image build time, 1.0 | **Part two**: needs Reflection's RR-14 (its phase 6b) and the owner's decision on Q-C11 |

## 3. Measurements (17.6; E-C43, E-C42)

`ap0/synth` (1,110 beans), five cold processes per variant, medians, on a quiet machine (load 4 to 5 %); the native
image built with `--exact-reachability-metadata` and no metadata file (10,207 types reachable; 10,161 after phase C4).

| Measurement | Phase C1 (E-C23) | Phase C2 (E-C29) | Phase C3 (E-C34) | Phase C4 (E-C38) | Phase C5, part one | Budget (17.6) |
|---|---|---|---|---|---|---|
| JVM bootstrap, cold, registry included | 687.1 ms | 677.5 ms | 674.4 ms | 676.4 ms | 682.4 ms | 750 ms |
| JVM bootstrap, warm | 14.2 ms | 15.6 ms | 14.1 ms | 14.1 ms | 15.1 ms | 100 ms |
| Native bootstrap, cold, registry included | 19.6 ms | 20.4 ms | 19.8 ms | 19.7 ms | 20.1 ms | 20 ms |
| Native, alternated 15 times with phase C4's image (C5 / C4), two series | | | | | 20.1 / 19.9 ms, 20.2 / 19.9 ms | |
| Native, alternated 21 times with phase C4's code on Reflection `a5ecf08` (C5 / C4), two series | | | | | 20.0 / 19.7 ms, 19.7 / 19.5 ms | |
| Native bootstrap, warm | | 5.0 ms | 5.0 ms | 5.0 ms | 5.2 ms | |
| Heap after the bootstrap, JVM / native | | 10.6 / 5.5 MB | 10.6 / 6.0 MB | 10.6 / 6.0 MB | 10.7 / 6.0 MB | |
| `cdiValidate`, cold / on a cache hit | 775 / 16 ms | 785 / 24 ms | 792 / 35 ms | 783 / 40 ms | 791 / 30 ms | 5 s / 0.5 s |

The native bootstrap sits at the edge of its budget: 20.1 ms in the five processes of the budget series, 20.0 and
19.7 ms in two quiet alternations of 21 rounds (E-C43). Phase C4's code rebuilt against Reflection `a5ecf08`
separates the causes: Reflection costs nothing (phase C4's code 19.7 and 19.5 ms in the same alternations), part one's
code 0.2 to 0.3 ms. With the bootstrap's phase timings on, the two are equal (21.4 against 21.6 ms) and no phase
grows: part one adds no per-bean work to the bootstrap of `ap0/synth`, since invokers, producer factories and
injection points are built only when asked for, and the difference has no phase an optimisation could take it from.
Q-C16's working assumption (a) applies with the exception it accepted after phase C2 (section 5).

Against Weld SE 6.0.4.Final on the JVM (E-C42, `docs/differences-from-weld.md`), the same 1,110 beans, both sides
alternately in fresh processes:

| JVM, median | Scala EE CDI | Weld SE |
|---|---|---|
| Bootstrap, cold, registry or class listing included | 688 ms | 533 ms |
| The same with JDK 25's AOT cache | 385 ms | 391 ms |
| Bootstrap, warm | 14.6 ms | 45.4 ms |
| Client proxy of an `@ApplicationScoped` class, per call | 6.4 ns | 17.2 ns |
| Client proxy of a `@RequestScoped` class, per call | 8.8 ns | 36.7 ns |
| Intercepted `@Dependent` class, two interceptors, per call | 20.2 ns | 50.8 ns |
| Client proxy of an intercepted class, two interceptors, per call | 32.1 ns | 69.8 ns |

A cold JVM start is Weld's strength (1.29 times as fast; equal with the AOT cache); per call and warm Scala EE CDI is
2.2 to 4.1 times as fast. The native image (about 20 ms) has no Weld counterpart.

## 4. Decisions and deviations

Decisions taken in the work and recorded in the architecture document as **[D]**, each the recommendation the owner
asked to be taken without asking (his instruction of 2026-12-04):

* **Phase C5 in two parts** (18.8): what needs neither Reflection's phase 6b nor Q-C11 first, so that the API is
  complete for CDI 4.1 before it is frozen.
* **An invoker is Reflection's dispatcher with CDI's lookups around it** (10.6, E-C40 F1): nothing is generated
  (ADR-C02). A parameterless `def` is a target method, a `val` is not (C208), a `Future` result destroys the looked-up
  `@Dependent` instances when it completes (S §10 leaves asynchronous methods to the implementation; `Future` is
  Scala's asynchronous result).
* **An instance lookup of a normal-scoped final class gets its client proxy through the trait's declaration** (10.6,
  E-C40 F2): the client proxy implements the trait (7.2), so the invoker dispatches through the first declaration of
  the method whose class the instance is an instance of; none is C208 at validation, as C205 is for an injection point.
  A caller that holds such a proxy passes it as `Option[T]` by a cast (E-C40 F3), which Java's CDI does not need
  because its client proxy is a subclass.
* **`getProducerFactory` and `createInjectionPoint` define nothing twice** (10.4, E-C41 F1): the bootstrap that defines
  the deployment's beans builds them over the running container, as it builds `getInjectionTargetFactory`'s targets.
* **`createInjectionPoint` checks definitions only** (E-C41 F2): a definition error is an `IllegalArgumentException`
  (S §23.3.15); an unsatisfied or ambiguous dependency is no definition error and is reported when
  `getInjectableReference` obtains a reference, as `UnsatisfiedResolutionException` or
  `AmbiguousResolutionException`, as for `Instance` (10.4).
* **`AnnotatedParameter.declaringCallable` and `AnnotatedMember.parameters`** (E-C41 F3): Reflection's `Parameter` has
  no owner, so the SPI keeps it; no new requirement on Reflection.
* **A `val` delegate parameter is the delegate** (9.4, E-C41 F4): Reflection's view gives a `val` constructor
  parameter's annotation to its property too; the decorator check takes that property of the decorator's own class for
  the parameter. `@Delegate` on a method parameter stays C131.
* **The metadata of an interceptor or decorator is a value** (E-C41 F5): one object per enabled interceptor or
  decorator, injected as a value, not an instance per injection.
* **The comparison with Weld runs in a spike of its own**, so that Weld and its `jakarta.*` annotations stay out of the
  main build (E-C42); Weld runs in its fastest Java SE form (no class-path scanning, the classes given).

Deviations from the working plan (18.8): none in content. M3 found and fixed the `val` delegate (above); the
architecture document's stale statements found in the close were corrected (E-C43 section 4).

## 5. Open items for the owner

1. **Publish Reflection `a5ecf08` or later into the local Ivy repository.** Part one consumes it from a private Ivy
   home; a build with the owner's Ivy repository, which still holds `f40e476`, compiles neither phases C2 to C4 nor
   part one, whose test suites also need RR-20 and RR-32 (E-C39).
2. **Q-C16, the native bootstrap budget.** Missed by 0.1 ms after part one (20.1 ms; 20.0 and 19.7 ms in quiet
   alternations), the 0.2 to 0.3 ms more than phase C4 all part one's code, in no particular phase, nothing Reflection
   `a5ecf08`'s (E-C43). Working assumption (a) holds with the exception it accepted after phase C2: 20 ms stays the
   target until part two's bootstrap at image build time takes the run-time bootstrap out of the native start. The
   decision stays the owner's.
3. **Q-C11**, the build-time bootstrap's form, is part two's decision; part one did not need it.
4. **The Linux CI run**, for phases C1 to C4 and part one of phase C5: every check is green on Windows; the workflow
   (pinned to Reflection `a5ecf08`) runs on Linux and Windows when the owner pushes.
5. **The commit of part one.** It is in the working tree on `master`; nothing is committed or pushed.
6. Upstream, for Reflection (14): RR-14 (registry initialisation at image build time, its phase 6b) for part two;
   RR-24 (a member-level annotation index), which would shorten the cold bootstrap where Weld is faster (E-C42 F3);
   RR-12 (source positions, its phase 6a-P); RR-28 to RR-31 and RR-33 stay open.
7. Not built and left for later: the `IllegalStateException` of S §23.6 for a container event's methods called after
   its observer returned (phase C1 report, section 6); bean metadata through `Instance` (only as injection points); the
   runtime on Scala.js and Scala Native (after 1.0, N-C7).

## 6. Next

Part two of phase C5 (18.1, 18.8): the bootstrap at image build time (13.1), which needs Reflection's phase 6b (RR-14)
and the owner's decision on Q-C11, with Q-C16 decided against what it measures; then the API freeze, the remaining
documentation and 1.0. Source positions in diagnostics follow Reflection's RR-12 whenever it lands.
