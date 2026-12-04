# Phase C2 report: normal scopes and interception

| | |
|---|---|
| Date | 2026-12-04 |
| Phase | C2 of the roadmap (architecture document 18.1), working plan 18.5, milestones M1 to M4 |
| Commits | None yet: the owner commits (CLAUDE.md); the work is in the working tree on `master` after `19aef36` |
| Builds on | Scala EE Reflection 0.1.0-SNAPSHOT: `f40e476` for M1, then `5345ed4` (generated proxies, ABI 4, phase 4), published from a clone into a private Ivy home; CI pins `fc08cd7` (E-C26) |
| Evidence | E-C25 to E-C29 (`docs/evidence/`), Appendix A of the architecture document |
| Result | Every deliverable of 18.1 built; the acceptance criteria of 18.2 met on Windows on the JVM and in a native image, with the exceptions of section 2 (Scala.js and Scala Native, which N-C7 puts after 1.0; the Linux CI run). The native bootstrap budget of 17.6 is missed by 0.4 ms (section 3, Q-C16) |

## 1. What phase C2 built

| Deliverable (18.1) | State | Where | Evidence |
|---|---|---|---|
| `@ApplicationScoped`, `@RequestScoped`, custom normal scopes | Built: managed, producer and synthetic beans of a normal scope; `AfterBeanDiscovery.addContext` for a normal scope's context; C190 retired | M2 | E-C27 |
| Context lifecycle events | Built: `@Initialized`, `@BeforeDestroyed`, `@Destroyed` around `Startup`/`Shutdown` and each request activation, fired only when an observer can receive them | M1 | E-C26 |
| Client proxies (7.2) | Built through Reflection's `ProxyFactory` only: the class's own delegating proxy (S5) where Reflection proves its construction inert, else a proxy over its traits; `cdiProxyShapes`; C205 at the injection point; the proxy in the deployment report | M2 | E-C27 |
| `RequestContextController`, `@ActivateRequestContext` | Built: nested activation, a built-in stateless interceptor at `PlatformBefore + 100`, on container calls (M1) and application calls (M3) | M1, M3 | E-C26, E-C28 |
| Context propagation (7.5) | Built: `Contexts.snapshot`, `Contexts.propagating(ExecutionContext)`, `CDI.captureContexts` | M1 | E-C26 |
| `@AroundInvoke` interceptors (9.1, 9.2) | Built: business methods intercepted by Reflection's intercepted subclass (S4) or a fixed-target delegating proxy over the class's traits; C125 narrowed, C303 for objects only | M3 | E-C28 |
| Cycles through normal scopes | Built: an injection point of a normal-scoped bean's type is no cycle edge (C203 narrowed) | M2 | E-C27 |
| The decisions on Q-C1, Q-C4, Q-C9, Q-C14, Q-C15 | Q-C4 (`ThreadLocal` seam), Q-C9 (C301 for bindings on traits), Q-C14 (S5 or traits, C205), Q-C15 (self-invocation intercepted on S4) implemented; Q-C1 (decorators) belongs to phase C3 | M1 to M3 | E-C7 |

The criteria of 18.2 are covered by 25 conformance checks of M1 to M3 (112 in all; 87 before), six negative cases (53 in all; the two C190 cases retired) and the scripted test `cdi/normal-scopes`, which consumes the published plugin with a library's normal-scoped trait, interceptor binding and interceptor on an application's classes.

## 2. Acceptance criteria (18.2)

| Criterion | Result |
|---|---|
| Every phase: the conformance suite green on the JVM and in a native image, on Linux and Windows, for Scala 3.9 LTS and the current Next release | **Windows: met** for Scala 3.9.0 and 3.10.1, on the JVM and in a native image (E-C29). **Linux: not run yet**; CI runs the same script on Linux and Windows when the owner pushes. With 3.10.1 the published plugin, its scripted tests and the sample are left out, as in phase C1 |
| Every phase: no new forbidden-API finding | Met: 0 findings in 358 classes, with Scala 3.9.0 and 3.10.1 (E-C29) |
| Every phase: every unsupported construct the phase introduces covered by a negative test with its code | Met: an unproxyable injection point of a normal-scoped bean (C205, two cases) and of a pseudo-scoped bean behind a delegating interception proxy (C205); a binding on a trait method (warning C301, Q-C9); an intercepted class with no proxy, a binding on a final method, a binding on a member no trait of a delegating proxy declares (C125, three cases); `@AroundInvoke` bound to an object (warning C303) |
| C2: a normal-scoped final class and a case class, each behind a trait, and a class Reflection can proxy, through its class type, injected through client proxies without hand-written metadata; C2xx for an injection point the proxy does not implement | **Met on the JVM and in a native image** (E-C27): `FinalGreeter` (`@RequestScoped final class` behind `Greeter`), a case class behind `Clock`, `Counter` through its class proxy (S5); C205 at bootstrap and in `cdiValidate`. **Scala.js and Scala Native: not run**: the container runtime is not cross-built before 1.0 (N-C7, 13.3); the proxies Reflection generates are the same sources there (A-C11) |
| C2: self-invocation of an S4-intercepted bean intercepted; calls from its constructor and self-invocation behind a delegating proxy not | Met (E-C28): `Calculator` (S4) intercepts `twice` → `add`, its constructor's `add` is not intercepted; `FinalPricing` (delegating) does not intercept its inner call |
| C2: request context by `RequestContextController` and `@ActivateRequestContext`, `ContextNotActiveException` when inactive, propagation into a `Future` | Met (E-C26, E-C27, E-C28): nested activation, the built-in interceptor on container calls and on application calls, a `@RequestScoped` client proxy in a `Future` with `Contexts.propagating` and without |
| C2: interceptors: ordering by priority, bindings with members and `@Nonbinding`, stereotype-declared bindings, `proceed` zero, one and several times, an interceptor instance per contextual instance; the diagnostics of 9.5 | Met (E-C17, E-C28): priorities, a binding member that selects the interceptor, `@Nonbinding`, a stereotype's binding on application calls, `proceed` not at all, twice and with other arguments through a client proxy, interceptor instances per intercepted instance; C125, C205, C303 |
| C2: a cycle through a normal-scoped bean resolves; a pseudo-scoped cycle still fails | Met (E-C27): `Tick` and `Tock` hold each other's client proxy; C203 for pseudo-scoped cycles unchanged |
| C2: per-call overhead of a client proxy with and without two interceptors, against Reflection's measurements plus the context lookup | Measured (section 3, E-C29) |

## 3. Measurements (18.2, 17.6; E-C29)

**Per-call overhead** (`ap0/bench`, one process per form, medians of 15 rounds of 2,000,000 calls, ns per call; Oracle GraalVM 25 with its Graal JIT, and the native image):

| Form | JVM | Native image | Reflection's own (E-C25) |
|---|---|---|---|
| `@ApplicationScoped` client proxy, class (S5) | 6.19 | 13.69 | S5, fixed target: 4.26 / 9.79 |
| `@ApplicationScoped` client proxy, trait | 7.10 | 14.79 | trait proxy, contextual: 4.44 / 7.98 |
| `@RequestScoped` client proxy, class | 8.71 | 21.69 | |
| S4 instance, two interceptors | 20.03 | 29.72 | S4, one and three interceptors: 2.75, 3.70 / 8.97, 11.78 |
| Client proxy (S5) to an S4 instance, two interceptors | 31.31 | 45.66 | |
| Delegating interception proxy, two interceptors | 20.79 | 34.49 | |
| Client proxy to a delegating proxy, two interceptors | 33.23 | 50.42 | |

The context lookup adds 2 to 3 ns on the JVM and 4 to 7 ns natively to Reflection's proxy, the request store another 2.5 and 8 ns. A CDI interceptor costs about 8.5 ns on the JVM and 10 ns natively, because its `@AroundInvoke` method is called through Reflection's dispatcher (the rule that application code is called only through dispatchers) and gets an `InvocationContext` of its own. Two hops cost the sum of both (A-C8). One optimisation of the chain in M4 saved 4 to 7 ns per call with two interceptors (contexts that know their position; no tuple on a business call). 18.2 sets no budget here.

**Bootstrap budgets of 17.6** (`ap0/synth`, 1,110 beans, medians of five processes):

| Budget (17.6) | M6 (E-C23) | Phase C2 (E-C29) | Budget |
|---|---|---|---|
| Cold JVM, registry included | 687.1 ms | 677.5 ms | 750 ms |
| Warm JVM | 14.2 ms | 15.6 ms | 100 ms |
| Native image, registry included | 19.6 ms | **20.4 ms** | 20 ms |
| `cdiValidate`, cold | 775 ms (the forked JVM) | 785 ms | 5 s |
| `cdiValidate`, action-cache hit | 16 ms | 24 ms | 0.5 s |

The native budget is **missed by 0.4 ms**. Three images run alternately on one day settle where it comes from: the state of M6 measures 20.0 ms with Reflection `f40e476` and with `5345ed4`, the state of phase C2 20.4 ms. Reflection's phase 4 and generated proxies cost nothing measurable, and phase C2 adds about 0.4 ms of cold work spread over every phase, none of it above 0.3 ms. The warm native bootstrap is unchanged at 5.0 to 5.2 ms. Two optimisations of the interception wiring (0.3 to 0.1 ms) are kept. The budget stays 20 ms as a working assumption (Q-C16, option (a)): phase C5's bootstrap at image build time removes the run-time bootstrap from the native start.


## 4. Decisions and deviations

Decisions of the owner for phase C2 (E-C7, 2026-12-03): Reflection's generated proxies for traits and classes; Q-C1 (decorators, phase C3), Q-C4 (`ThreadLocal` seam for the request context), Q-C9 (warning C301 for bindings on traits and trait members), Q-C14 (S5 where Reflection proves construction inert, else traits; C205) and Q-C15 (self-invocation intercepted on S4, against the recommendation).

Decisions taken in the work and recorded in the architecture document as **[D]**:

* The lifecycle events of a context are fired only when an observer can receive them (8.4), as phase C1 does for the container's events; the bootstrap budget depends on it.
* A client proxy is decided per bean on first use and made once per bean (7.2); its target source reads the active store on every call. A cache of the application-scoped instance in the proxy, which Weld has, was measured to be worth 2 to 3 ns per call on the JVM and not built (E-C29).
* A business method is a public, concrete, not `final` method or parameterless `def` that is no lifecycle callback, initializer, `toString`, `equals` or `hashCode` (9.1). Weld also intercepts protected and package-private methods; Reflection's proxies override public members only, and a binding on another member is C125 (9.5, E-C28 F6).
* S4 only through the primary constructor; a bean with an `@Inject` secondary constructor is intercepted through its traits, or is C125 without one (RR-28).
* The delegating interception proxy wraps the instance after its `@PostConstruct`; the context stores the proxy, and destruction, producers, disposers and observers unwrap it (9.1).
* On an S4 instance the container leaves its own chain around producer, disposer and observer methods empty: the dispatcher call reaches the generated override, which runs the chain, so it runs once (9.3, E-C28 F1).
* C303 is kept for Scala `object`s, whose application calls no proxy can intercept; 18.5 had planned to retire it (4.1, 9.3).
* The interceptor chain gives each interceptor a context that knows its position; a business call allocates one context per interceptor and returns its result without a tuple (9.2, E-C29).

Deviations from the working plan (18.5): M2 to M4 ran against Reflection `5345ed4` published from a clone into a private Ivy home, not against the owner's local Ivy repository, which still holds `f40e476` (section 5); the interception of producer results moves with `InterceptionFactory` to phase C3 (9.6), as CDI intercepts a producer's result only through it; C303 stays for objects; the native image of the benchmark and the per-call measurement are a module of their own, `ap0/bench`, next to `ap0/synth`.

## 5. Open items for the owner

1. **Publish Reflection `5345ed4` or later into the local Ivy repository.** This work consumed Reflection from a private Ivy home (`-Dsbt.ivy.home`), because the rules forbid this project to publish into `~/.ivy2/local`. A build with the owner's Ivy repository, which still holds `f40e476`, fails to compile phase C2 (no `ProxyFactory.classShape`, `interceptable` or `newIntercepted`, E-C25). CI pins `fc08cd7` and builds it on the runner (E-C26).
2. **Q-C16, the native bootstrap budget.** Phase C2 misses the 20 ms of 17.6 by 0.4 ms (section 3). The work proceeds on option (a): keep 20 ms and let phase C5's build-time bootstrap recover it; options (b) 22 ms now and (c) more optimisation now are in 16.4.
3. **The Linux CI run**, for phases C1 and C2: every check is green on Windows; the workflow runs on Linux and Windows when the owner pushes.
4. **Nothing is committed.** The work of phase C2 is in the working tree on `master` after `19aef36`; the owner commits.
5. Upstream, for Reflection (14): RR-28 (S4 through an `@Inject` secondary constructor), RR-29 (class proxies for classes with a described ancestor of another module) and RR-30 (a class can decline proxies it requests through a meta-annotation; interceptor classes request both forms and use neither, E-C28 F4).
6. Not built and left for later phases: `InterceptionFactory` and decorators (phase C3); `@SessionScoped` (phase C4); the runtime on Scala.js and Scala Native (after 1.0, N-C7).

## 6. Next

Phase C3, type-system depth and decorators (18.1): resolution stage 2 over Reflection's phase 4, which is merged with `5345ed4` (`TypeAlgebra.conforms`, `ClassRegistry.unify`, `typeInfo`; RR-6 to RR-8 to be checked first, as RR-1 to RR-4 were for phase C2), decorators (9.4, Q-C1 decided) and `InterceptionFactory` (9.6).
