# Phase C1 report: the core container without proxies

| | |
|---|---|
| Date | 2026-12-03 |
| Phase | C1 of the roadmap (architecture document 18.1), working plan 18.4, milestones M1 to M6, and the bean metadata of S §5.5.8 after M6 |
| Commits | M1 `86dbec0`, M2 `ed496c4`, M3a `a80cf3a`, M3b `f339da9`, M4 `a573cf4`, M5 `70ad210` (blocked) and `db998e8`, M6 `54669de`, the bean metadata the commit after it |
| Builds on | Scala EE Reflection 0.1.0-SNAPSHOT: `cf90778` up to M4, `f40e476` (with its phase 5) from M5 on, as the owner published it into the local Ivy repository |
| Evidence | E-C16 to E-C24 (`docs/evidence/`), Appendix A of the architecture document |
| Result | Every deliverable of 18.1 built (the bean metadata of S §5.5.8 after M6, at the owner's request); every acceptance criterion of 18.2 met on Windows, the Linux CI run still to come (section 6) |

## 1. What phase C1 built

| Deliverable (18.1) | State | Where | Evidence |
|---|---|---|---|
| The bean model of section 4 for pseudo-scopes | Built; the metadata beans `Bean[T]` and `@Intercepted Bean[?]` of S §5.5.8 after M6; `Interceptor[T]`, the metadata of an interceptor itself, not (6) | AP0, M1, after M6 | E-C10, E-C16, E-C23, E-C24 |
| Resolution stage 1 (5.3) | Built: invariant, sound before complete; stage 2 waits for Reflection's phase 4 (C204) | AP0 | E-C10 |
| Injection, lifecycle, producers, disposers, `Instance`, `InjectionPoint` | Built | AP0, M1 | E-C10, E-C16 |
| Events | Built: synchronous, asynchronous, qualifiers, priorities, conditional observers, `EventMetadata` | AP0, M1 | E-C10, E-C16 |
| Portable extensions and the `BeanManager` operations of section 10 that need no proxy | Built: the lifecycle events of 10.1 with their configurators, in the order of S §24.4.4; the annotation overlay; synthetic beans, observers and contexts; `getInjectionTargetFactory`, `getContexts`, `resolveObserverMethods`, `resolveInterceptors`, `createAnnotatedType`. Not built: `getProducerFactory`, `createInjectionPoint`, the invokers of S ch. 10 | M3a, M3b | E-C18, E-C19 |
| Lifecycle interceptors and `@AroundConstruct` (9.3) | Built, with `@AroundInvoke` around the producers, disposers and observers the container calls itself, without any proxy | M2 | E-C17 |
| `SeContainer` | Built | AP0 | E-C10 |
| `scala-ee-cdi-api` cross-built with a link check | Built: `scala-ee-annotation` and `scala-ee-cdi-api` for the JVM, Scala.js and Scala Native, a link check with identical lines | M5 | E-C21, E-C22 |
| The published `sbt-scala-ee-cdi` with `cdiValidate` and `cdiReport` | Built and published locally (this build's own modules, owner's decision), two scripted tests, the external `samples/hello` | M4 | E-C20 |
| Diagnostic catalogue | Final for phase C1: 39 codes (C128 since the bean metadata), a table with rule and tests (12.5) | M6 | E-C23, E-C24 |
| The decisions on Q-C2, Q-C3, Q-C5, Q-C7, Q-C8, Q-C10, Q-C12 implemented | Implemented; Q-C2, Q-C8 and Q-C10 got their conformance or negative tests in M6, Q-C3 is tested by check 12 and `cdi/three-modules`, Q-C5 by the conformance suite (S §2.3.1) | AP0 to M6 | E-C7, E-C23 |

## 2. Acceptance criteria (18.2)

| Criterion | Result |
|---|---|
| Every phase: the conformance suite green on the JVM and in a native image, on Linux and Windows, for Scala 3.9 LTS and the current Next release | **Windows: met** for Scala 3.9.0 and 3.10.1, on the JVM and in a native image (E-C23). **Linux: not run yet.** CI (`.github/workflows/ci.yml`) runs the same script on Linux and Windows; it runs when the owner pushes. With Scala 3.10.1 the published plugin and the scripted tests are left out on purpose: the published artifacts are built with 3.9 LTS, whose compiler cannot read 3.10 TASTy |
| Every phase: no new forbidden-API finding | Met: 0 findings in 319 classes after the bean metadata, with Scala 3.9.0 and 3.10.1 (E-C23, E-C24) |
| Every phase: every unsupported construct the phase introduces covered by a negative test with its code | Met: normal scopes and their contexts (C190), bindings on methods the container does not call (C125), class-level `@AroundInvoke` (warning C303), the extension SPI's malformed changes (C192, C199) |
| C1: every rule of sections 4 and 6 for pseudo-scoped beans has a conformance test that names its CDI 4.1 section | **Met.** The metadata beans, built after M6, have three conformance checks (E-C24). An audit in M6 found eight rules without a test (Q-C2, Q-C8, Q-C10, alternative producers, producers of an alternative bean, inherited observers against non-inherited producers, concrete members of traits, abstract classes) and added them; every one passed on its first run (E-C23). Section 3 lists the coverage |
| C1: every definition error and deployment problem of the catalogue has a negative test, at bootstrap and in `cdiValidate` | Met: 49 negative cases over every code but C302, each at run time and through the validation entry point that `cdiValidate` runs; C302 is checked in `cdiValidate` of `ap0/app`, because only discovery produces it (12.5) |
| C1: an external sample consumes the published plugin with one `addSbtPlugin` line and `cdiApplication := true` | Met: `samples/hello` (E-C20) |
| C1: `cdiValidate` of a three-module build fails on a deployment problem only the application's class path shows and passes each library alone | Met: scripted test `cdi/three-modules`, C202 (E-C20) |
| C1: bootstrap and validation budgets of 17.6 hold for the synthetic module, re-measured | **Met** on a quiet machine after one optimisation (section 4) |
| C1: `scala-ee-cdi-api` links for Scala.js and Scala Native | Met: 22 lines identical on the JVM, Node.js and natively (E-C22) |

## 3. Coverage of sections 4 and 6

| Rule (architecture document) | Tests |
|---|---|
| 4.1 managed bean, bean constructor (primary, `@Inject` secondary), object beans, traits and abstract classes no beans, synthetic and built-in beans | AP0 checks 1, 4, 7; S §3.1.1, §4.1, §11.5.3, §5.6 lines of the conformance suite; S §5.5.8 (three lines, bean metadata); C101, C108, C115, C116, C128 |
| 4.2 bean types, markers removed, primitives and boxes, `@Typed`, generic beans, producers' types | AP0 check 2; S §2.2.1, §2.2.2; C102, C104, C117, C124 |
| 4.3 qualifiers, `@Default`, `@Qualifiers.Any`, `@Named`, members and `@Nonbinding`, instances | AP0 check 3; S §2.3.1, §3.9, §5.2.6; C121 |
| 4.4 scopes, `@Singleton` bean-defining, custom pseudo-scopes | AP0 checks 1, 8; S §4.1 (`@Pooled`), §11.5.3 (`addScope`, `addContext`); C107, C190 |
| 4.5 stereotypes | S §2.8.1 (three lines), §11.5.1 (`addStereotype`) |
| 4.6 alternatives and priorities, also of producers and through the declaring bean | AP0 check 10; S §5.1.2, §5.2.2, §5.1.1 (two lines since M6) |
| 4.7 named beans | S §3.9 |
| 4.8 inheritance: type level from superclasses only, not from traits; member level; concrete members of traits | S §4.1 (two lines), §5.5.2, §4.2 (two lines since M6); C301, C302 |
| 6.1 constructor injection, `using` clauses, defaults (Q-C10), by-name | AP0 check 4; S §3.1.1; C110, C201 (default value, since M6) |
| 6.2, 6.3 fields, private fields, initializers | AP0 check 4; S §5.5.2; C103, C123 |
| 6.4 creation order | AP0 check 4; S §5.5.2; Interceptors 2.2 §2.4, §2.6 |
| 6.5 programmatic lookup | AP0 check 6; S §5.6, §5.6.1 (five lines); C120 |
| 6.6 `InjectionPoint`, with and without an injection point | AP0 check 7; S §5.5.7 (two lines); C109 |
| 6.7 producers and disposers, givens (Q-C8), receivers | AP0 check 5; S §3.4, §6.4.2, §3.2 (Q-C8, since M6), §23.6.11; C105, C106, C118, C122 |
| 6.8 lifecycle callbacks and destruction, dependents, `@TransientReference` | AP0 checks 7, 8; S §6.4.2 (four lines), §9.6.2; C112 |
| 6.9 cycles | C203 |
| 5.1 invariance (Q-C2) | S §5.2.4 (since M6) |

Not tested because not built: `Interceptor[T]`, the metadata of an interceptor itself (S §5.5.8), which needs the SPI's `Interceptor` trait.

## 4. Measurements (17.5, 17.6; E-C23)

Measured on 2026-12-03 with the processor at 1 to 13 % load (E-C18 had measured at 32 to 52 %), `ap0/synth` (1,110 beans, no extension), medians of five processes, `scripts/measure-synth.sh`.

| Budget (17.6) | E-C14 (AP0) | M6, before | M6, after the optimisation | Budget |
|---|---|---|---|---|
| Cold JVM, registry included | 653.0 ms | 698.6 ms | 687.1 ms | 750 ms |
| Warm JVM | 15.6 ms | 16.1 ms | 14.2 ms | 100 ms |
| Native image, registry included | 19.3 ms | 20.3 ms | **19.6 ms** | 20 ms |
| `cdiValidate`, cold | 1.0 s | 775 ms (the forked JVM) | | 5 s |
| `cdiValidate`, action-cache hit | 16 ms | 16 ms | | 0.5 s |

The native budget was missed by 0.3 ms on the quiet machine. The phase timings showed the definitions phase at 10.0 ms against 8.7 ms in E-C14: what M2 and M3 added per bean. The optimisation: without an enabled interceptor `intercept` builds no empty chains for every bean, producer, disposer and observer and keeps only the check C125. Definitions 9.2 ms, bootstrap 19.6 ms; nine alternating runs of the images before and after: medians 20.9 and 20.4 ms. The headroom is 0.4 ms.

## 5. Decisions and deviations

Decisions of the owner in phase C1 (E-C7): Q-C13 (750 ms on a cold JVM), publishing this build's own modules into the local Ivy repository, Reflection to publish before M5.

Decisions taken in the work and recorded in the architecture document as **[D]**:

* `ProcessProducerMethod[T, X]` and `ProcessProducerField[T, X]` are `ProcessBean[T]`, not Jakarta's `ProcessBean<X>` (10.1).
* `InjectionTargetFactory` reports problems in `createInjectionTarget`, not in `getInjectionTargetFactory`, because `configure()` can still change the injection points (10.4).
* A type whose type-level annotations an extension replaced stays a bean as discovered (10.2).
* The provider lookup of `CDIProvider` is a platform seam: `ServiceLoader` on the JVM, Reflection's discovery on Scala.js and Scala Native (13.3).

Deviations from the working plan: M3 split into M3a and M3b; M5 blocked by RR-25 until the owner published Reflection's Scala.js and Scala Native variants; `cdiProxyShapes` (12.4) not offered: the Reflection published at M4 had no `reflectionProxyShapes`, and the proxy requests are settled again with Reflection's generated proxies; it comes with phase C2.

## 6. Open items for the owner

1. **The Linux CI run.** Every check is green on Windows; the CI workflow runs on Linux and Windows when the owner pushes. Phase C1 is complete on Linux only after that run.
2. **The metadata beans of S §5.5.8** were open after M6; at the owner's request they are built (E-C24): `Bean[T]` of the injecting bean and `@Intercepted Bean[?]` in interceptors, as built-in injection targets, with the definition error C128. Open: `Interceptor[T]`, which needs the SPI's `Interceptor` trait, and the lookup of metadata through `Instance`.
3. Not built and proposed for later phases: `getProducerFactory`, `createInjectionPoint`, the invokers of S ch. 10, the `IllegalStateException` for event methods called after their notification (S §23.6).
4. Upstream, for Reflection: its build still skips the publication of its Scala.js and Scala Native rows (RR-25); this build's CI lifts the setting. RR-1 to RR-4, RR-18, RR-21, RR-22, RR-26 and RR-27 are checked at the start of phase C2 against Reflection's generated proxies (14).
5. The open questions Q-C1, Q-C4, Q-C9, Q-C11, Q-C14 and Q-C15 stay open (16.4, draft 0.11); Q-C6 was answered with the owner's decision on Reflection's proxies (E-C7).

## 7. Next

Phase C2, normal scopes and interception, waits for the proxies Reflection generates at build time for traits and classes (the owner's decision of 2026-12-03, E-C7, ADR-C05 revised in draft 0.11) and starts with a check of RR-1 to RR-4, RR-18, RR-21, RR-22, RR-26 and RR-27 against them (14).
