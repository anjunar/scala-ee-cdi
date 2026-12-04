# Phase C3 report: type-system depth, decorators and `InterceptionFactory`

| | |
|---|---|
| Date | 2026-12-04 |
| Phase | C3 of the roadmap (architecture document 18.1), working plan 18.6, milestones M1 to M4 |
| Commits | None yet: the owner commits (CLAUDE.md); the work is in the working tree on `master` after `19aef36`, together with phase C2 |
| Builds on | Scala EE Reflection 0.1.0-SNAPSHOT `5345ed4` (phase 4, generated proxies, ABI 4), published from a clone into a private Ivy home, as for phase C2; CI pins `fc08cd7` |
| Evidence | E-C30 to E-C34 (`docs/evidence/`), Appendix A of the architecture document |
| Result | Every deliverable of 18.1 built; the acceptance criteria of 18.2 met on Windows on the JVM and in a native image, with the exceptions of section 2 (the Linux CI run). Every budget of 17.6 is met again, the native bootstrap after one optimisation (19.8 ms against 20 ms; section 3) |

## 1. What phase C3 built

| Deliverable (18.1) | State | Where | Evidence |
|---|---|---|---|
| The check of RR-6 to RR-8 against Reflection's phase 4 | Done by reading Reflection's sources and evidence in a nested session: RR-6 and RR-7 met, RR-8 in part (signature skeletons behind a generator option), RR-31 new | Before M1 | E-C30 |
| Resolution stage 2 (5.3) | Built over Reflection's `TypeAlgebra.conforms`, `typeParameter`, `typeInfo` and `substitute`: CDI's position rules of S §5.2.4 and §9.3.1 as one three-valued class (`Positions`), bounded wildcards, generic beans, variables bound once, bounds checked with the bindings substituted, primitives through their wrappers, intersections as required types, unions and function types by equality; producer bean types with all supertypes through `typeInfo`, which the plugin makes Reflection record (`--signature-skeletons true`); observer methods with type parameters; `IllegalArgumentException` when an event's delivery is not decidable; C129, C130 new, C204 redefined as Reflection's `Unknown` | M1 | E-C31 |
| Decorators (9.4) | Built on Reflection's generated proxies: `@Decorator`, `@Delegate` (requesting the delegate's shape, RR-22) and `@Decorated`; binding by S §20.3.1 and the delegate's qualifiers; priority order after the interceptors; per-instance decorator instances whose delegates are target-less proxies; the three forms (the form a bean already has, Reflection's intercepted subclass, a delegating proxy over its traits or its delegate types); the gate that lets a delegate's call of an intercepted subclass reach the class's own method; `resolveDecorators`; C131, C206, C304 | M2 | E-C32 |
| `InterceptionFactory` (9.6) | Built: the built-in bean for producer method parameters, `configure()` over an overlay of its own, `createInterceptedInstance` through a fixed-target delegating proxy, `BeanManager.createInterceptionFactory`; C132, C207 | M3 | E-C33 |
| Budgets and verification | The budgets of 17.6 re-measured with signature skeletons; the whole verification with Scala 3.9.0 and 3.10.1 | M4 | E-C34 |
| The decision on Q-C1 (decorators) | Implemented: concrete decorators that forward with `export` (ADR-C09), no abstract decorators | M2 | E-C7, E-C32 |

The criteria of 18.2 are covered by 30 conformance checks of M1 to M3 (142 in all; 112 after phase C2), eight negative cases (61 in all; 53 after phase C2), the scripted test `cdi/signature-skeletons` (C129) and the extended `cdi/normal-scopes` (a library's decorator on an application's bean).

## 2. Acceptance criteria (18.2)

| Criterion | Result |
|---|---|
| Every phase: the conformance suite green on the JVM and in a native image, on Linux and Windows, for Scala 3.9 LTS and the current Next release | **Windows: met** for Scala 3.9.0 and 3.10.1, on the JVM and in a native image (E-C34). **Linux: not run yet**; CI runs the same script on Linux and Windows when the owner pushes. With 3.10.1 the published plugin, its scripted tests and the sample are left out, as in phases C1 and C2 |
| Every phase: no new forbidden-API finding | Met: the scan finds nothing in 381 classes (358 after phase C2); the agent trace of the JVM run passes as before (E-C34) |
| Every phase: every unsupported construct the phase introduces covered by a negative test with its code | Met: an injection point of a type variable (C130); a producer result class without type information (C129, scripted); undecidable assignability (C204, a refined type argument); a malformed decorator (C131, two cases); a final decorated method on an intercepted subclass (C206); a decorator matching an object (warning C304); a misplaced `InterceptionFactory` or one without a class type argument (C132, two cases); an `InterceptionFactory` of a type without a registered proxy (C207) |
| C3: the assignability table of 5.1 covered for every row, against CDI 4.1, with `Unknown` reported as a deployment problem | Met (E-C31): one conformance check per row (bounded wildcards against actual arguments and variables, unbounded wildcards, actual arguments against variables within their bounds, two variables, a bound that mentions another variable, a variable bound once, intersections, unions, primitives through their wrappers), C204 for Reflection's `Unknown` |
| C3: a producer of `ArrayBuffer[String]` satisfies `scala.collection.Seq[String]` and `Iterable[String]`, not `Seq[String]` | Met (E-C31): "S §3.2.1, RR-8 (18.2) ok ... (true,true,true)", through the type information Reflection records with signature skeletons |
| C3: decorators: order, interaction with interceptors, `export`-based forwarding, decorator instances per contextual instance | Met (E-C32): two decorators by priority, a delegate calling the next decorator that implements the member; interceptors first, then the decorator, whose delegate reaches the class's own method; a member one decorator forwards with `export` reaching the next; decorator instances per decorated instance, destroyed with it, also behind a client proxy; self-invocation intercepted and decorated on Reflection's subclass (Q-C15) |

## 3. Measurements (17.6; E-C34)

`ap0/synth` (1,110 beans), five cold processes per variant, medians; the native image built with `--exact-reachability-metadata` and no metadata file (10,132 types reachable, 23.76 MiB).

| Measurement | Phase C1 (E-C23) | Phase C2 (E-C29) | Phase C3 before M4 | Phase C3 final | Budget (17.6) |
|---|---|---|---|---|---|
| JVM bootstrap, cold, registry included | 687.1 ms | 677.5 ms | 693.3 ms | 674.4 ms | 750 ms |
| JVM bootstrap, warm | 14.2 ms | 15.6 ms | 16.2 ms | 14.1 ms | 100 ms |
| Native bootstrap, cold, registry included | 19.6 ms | 20.4 ms | 20.8 ms | 19.8 ms | 20 ms |
| Native, alternated nine times with phase C1's image (C3 / C1) | | 20.4 / 20.0 ms | 21.4 / 20.3 ms | 20.1 / 20.2 ms | |
| Native bootstrap, warm | | 5.0 ms | 5.6 ms | 5.0 ms | |
| Heap after the bootstrap, JVM / native | | 10.6 / 5.5 MB | 10.6 / 5.5 MB | 10.6 / 6.0 MB | |
| `cdiValidate`, cold / on a cache hit | 775 / 16 ms | 785 / 24 ms | | 792 / 35 ms | 5 s / 0.5 s |

The profile of the cold native bootstrap (phase timings) showed the growth in the resolver index (1.4 ms against 1.1 to 1.3 before phase C3: two passes over every bean type since M1) and in producer methods, which computed their result type's supertypes twice. One pass over the bean types with small buffers and one supertypes computation per producer, without a change of behaviour, bring the index to 0.6 ms and the native bootstrap to 19.8 ms. Signature skeletons cost `ap0/synth` nothing measurable: its type documents are under 1 KB and its producers return described classes, so its bootstrap decodes none (E-C30 F11 applies to applications whose producers return undescribed library classes, once). The native heap counts whole chunks of 0.5 MB; the step from 5.5 to 6.0 MB is one chunk, the JVM's exact number is unchanged.

## 4. Decisions and deviations

Decisions taken in the work and recorded in the architecture document as **[D]**, each the recommendation the owner asked to be taken without asking (his instruction of 2026-12-04):

* **Stage 2 is CDI's own rules over Reflection's conformance**, not Reflection's `unify`, which is a matcher with other semantics (E-C30 F3). A variable is bound once; bounds are checked after all positions are bound (5.3).
* **The plugin requests signature skeletons** (`--signature-skeletons true`) for every module it builds, until Reflection makes them its default (its 6a-T); without them a producer's supertypes are unknown and C129 says so (5.3, 12.3).
* **An event whose delivery is not decidable throws `IllegalArgumentException`** when it is fired, instead of skipping the observer silently (ADR-C07, 8.1); a container lifecycle observer of that kind is C204.
* **`@Decorator` requests no proxy** (`@proxied`): a request would give every decorator class proxy forms it never uses (RR-30); the delegate's `@proxiedParameter` registers the shape the delegating form needs (E-C32 F1, 12.3).
* **A plain decorated bean** (not normal-scoped, no binding) is decorated through a delegating proxy over its traits or its delegate types, because Reflection generates an intercepted subclass only for classes that request proxies; such a bean cannot be injected through its class (C205), as for interception (9.4).
* **Self-invocation is decorated on an intercepted subclass**, consistent with the owner's Q-C15 for interceptors; a delegate's call of such an instance passes a gate (a thread-local mark set only for members the instance intercepts) so that it reaches the class's own method (E-C32 F2).
* **A final decorated method on an intercepted subclass is a deployment problem** (C206), as S §20.3 prescribes.
* **`InterceptionFactory` with a wildcard or type variable** is a definition error (C132), where S §23.8 leaves a type that is not a class non-portable.
* **`ignoreFinalMethods` changes nothing**: Reflection registers no proxy for a type with a public `final` member (R136, R138), so such a type is C207 and there is nothing to loosen (E-C33 F1).

Deviations from the working plan (18.6): none in content. The check of RR-6 to RR-8 ran in a nested session on Sonnet as a read-only task, not on Fable; the verification of M2 was run twice, because a stopped run had left its sbt cache unusable (E-C32 F4).

## 5. Open items for the owner

1. **Publish Reflection `5345ed4` or later into the local Ivy repository.** Phases C2 and C3 consume it from a private Ivy home; a build with the owner's Ivy repository, which still holds `f40e476`, does not compile them.
2. **Q-C16, the native bootstrap budget.** Still the owner's question, but no longer pressing: after phase C3's optimisation the native bootstrap meets 20 ms again (19.8 ms; 20.1 against phase C1's 20.2 ms in alternation), so the working assumption (keep 20 ms until phase C5's build-time bootstrap) holds without the 0.4 ms it accepted after phase C2. The headroom is 0.2 ms; phase C4's additions will need the same care.
3. **The Linux CI run**, for phases C1 to C3: every check is green on Windows; the workflow runs on Linux and Windows when the owner pushes.
4. **Nothing is committed.** Phases C2 and C3 are in the working tree on `master` after `19aef36`; the owner commits.
5. Upstream, for Reflection (14): RR-31 (type information of the primitive wrappers, P3), RR-32 (dispatchers for constructors and methods whose type parameters have bounds that mention type parameters, P2) and RR-33 (the proxy shape of a type argument, for `InterceptionFactory[T]`, P2); RR-28 to RR-30 from phase C2 stay open.
6. Not built and left for later phases: `Interceptor[T]` metadata (S §5.5.8), `getProducerFactory`, `createInjectionPoint` and the invokers of S ch. 10; `@SessionScoped` (phase C4); the build-time bootstrap (phase C5); the runtime on Scala.js and Scala Native (after 1.0, N-C7).

## 6. Next

Phase C4, web-facing scopes and tooling (18.1): `@SessionScoped` through a web SPI (7.6), `scala-ee-cdi-testkit`, the behaviour of `cdiValidate` in IDEs and BSP, and source positions in diagnostics, which need Reflection's RR-12. Phase C5's bootstrap at image build time needs Reflection's phase 6 (RR-14) and the owner's decision on Q-C11.
