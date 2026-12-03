# Scala EE CDI — Architecture Document

| | |
|---|---|
| Status | Draft 0.12: the first architecture of Scala EE CDI, with AP0 built and measured (17.9, E-C10 to E-C15) and phase C1 built, milestones M1 to M6 (18.4, E-C16 to E-C23, the phase report `docs/phase-c1/report.md`), complete on Windows with the Linux CI run open (the metadata beans of S §5.5.8 built after M6, E-C24), with the owner's decisions of 2026-12-02 applied (CDI 4.1 of Jakarta EE 11 with its full concept set, Weld as the template, the CDI API in Scala types, legacy removed; and the answers to Q-C2, Q-C3, Q-C5, Q-C7, Q-C8, Q-C10 and Q-C12, which AP0 and phase C1 need: E-C7). Revised for the owner's decision of 2026-12-03 that Scala EE Reflection generates its proxies at build time as Scala source, for traits and classes, the same mechanism on every platform, instead of JDK interface proxies (E-C7, ADR-C05 revised); what depends on Reflection's design of them, not settled yet, is marked as an assumption or open question (Q-C14, Q-C15, RR-26, RR-27). Decisions the owner has not taken are open questions with a recommendation (16.4) |
| Project | Scala EE CDI, the second member of the Scala EE family; directory and build name `scala-ee-cdi`, root package `com.anjunar.scalaee.cdi`, organisation `com.anjunar`, artifacts `scala-ee-cdi-*` |
| Date | 2026-12-02 |
| Builds on | Scala EE Reflection, `docs/ARCHITECTURE.md` of the repository `scala-ee-reflection`, draft 0.9, and its code at `master` `72d36b5` (phases 1, 1b, 2 and 3 done; 4 and 5 not built), re-checked for AP0 at `master` `cf90778` (the phase-3 follow-up: Q-17, Q-18 and the run-time duplicate rules of Refl. 9.6, which close RR-11), and since 2026-12-03 consumed at `master` `f40e476` (with its phase 5, published by the owner, E-C22). For phase C2 it builds on the generated proxies Reflection designs since the owner's decision of 2026-12-03 (session "Generierte Proxys für Traits und Klassen", branch `claude/generated-proxies-4e08e0`, nothing merged on 2026-12-03; Reflection's `master` `607d1e6` still documents JDK proxies). Cited as "Refl." with its section or evidence id |
| Scope | Architecture of a dependency-injection container for Scala 3 with CDI 4.1 semantics; its requirements on Reflection; AP0; roadmap with acceptance criteria |
| Not in scope | Persistence, transactions, REST, security, validation, the web layer; they are sibling modules that will use CDI's SPIs |

## How to read this document

Every non-trivial statement carries one of these markers, as in Reflection's document. Sections 16.2 to 16.6 collect them in registers.

| Marker | Meaning |
|---|---|
| **[V]** | Verified. Evidence is listed in Appendix A: `E-Cn (exp)` is an experiment run for this document on 2026-12-02, `E-Cn (doc)` primary documentation or specification, `E-Cn (src)` primary source code, `E-Cn (rec)` a recorded decision of the project owner. `Refl. E-n` is evidence of Reflection's document. Experiments ran on Windows 11. |
| **[D]** | Architectural decision; the important ones are ADRs in section 15. |
| **[A]** | Assumption: plausible and designed for, not yet verified; each names where it is verified (16.3). |
| **[Q-Cn]** | Open question for the owner, with a recommendation (16.4). |
| **[E]** | Experimental: may ship behind a setting, may be removed. |
| **[U]** | Explicitly unsupported; the build or the API reports it. |

Citations of the CDI 4.1 specification read "S §5.2.4"; "S5" is CDI 5.0, "P" the Jakarta EE 11 Platform specification, "Interceptors 2.2" the Jakarta Interceptors specification (all E-C4). Reflection requirements are numbered RR-n (section 14), decisions ADR-Cn, risks R-Cn, assumptions A-Cn.

## Contents

1. [Executive summary](#1-executive-summary)
2. [Goals, non-goals, and the assumptions of CDI challenged](#2-goals-non-goals-and-the-assumptions-of-cdi-challenged)
3. [Technology evaluation: where the container does its work](#3-technology-evaluation-where-the-container-does-its-work)
4. [Bean model](#4-bean-model)
5. [Typesafe resolution](#5-typesafe-resolution)
6. [Injection, lifecycle and programmatic lookup](#6-injection-lifecycle-and-programmatic-lookup)
7. [Contexts and scopes](#7-contexts-and-scopes)
8. [Events and observers](#8-events-and-observers)
9. [Interceptors and decorators](#9-interceptors-and-decorators)
10. [Portable extensions and the `BeanManager`](#10-portable-extensions-and-the-beanmanager)
11. [Public API: the CDI 4.1 API in Scala types](#11-public-api-the-cdi-41-api-in-scala-types)
12. [Module architecture and build integration](#12-module-architecture-and-build-integration)
13. [Native image, Scala.js and Scala Native](#13-native-image-scalajs-and-scala-native)
14. [Requirements on Scala EE Reflection](#14-requirements-on-scala-ee-reflection)
15. [Architectural decision records](#15-architectural-decision-records)
16. [Risks, assumptions and open questions](#16-risks-assumptions-and-open-questions)
17. [AP0 for CDI: proof-of-concept specification](#17-ap0-for-cdi-proof-of-concept-specification)
18. [Roadmap and acceptance criteria](#18-roadmap-and-acceptance-criteria)

Appendices: [A — Evidence](#appendix-a--evidence), [B — Sources](#appendix-b--sources), [C — Change log](#appendix-c--change-log)

---

## 1. Executive summary

Scala EE CDI is a dependency-injection container for Scala 3 with the concepts, names and semantics of CDI 4.1, the CDI of Jakarta EE 11 (E-C4: P §6.28), built the way Weld, CDI's reference implementation, is built: a container that bootstraps at run time, fires the container lifecycle events to portable extensions, validates the deployment and then serves contextual instances (E-C5). It differs from Weld in what the Scala EE platform rules require: no class-path scanning, no `java.lang.reflect` invocation, no bytecode generation. Everything Weld gets from reflection and bytecode generation it gets from Scala EE Reflection: discovery from build-time indexes, the annotation model, full Scala types and generated dispatchers; client proxies and interception through proxies that Reflection generates at build time as Scala source, for traits and classes, on every platform (the owner's decision of 2026-12-03, E-C7; they replace the JDK interface proxies of Reflection's phase 5).

**Architecture.**

1. **A run-time container over Reflection's registry, no CDI code generation [D] ADR-C02.** Discovery is a registry query (`metaAnnotatedWith` on the bean-defining annotations), bean types are `baseTypes`, injection points are constructor, property and method parameters with their full Scala types, and every call into application code goes through a generated dispatcher. A miniature container written on the public Reflection API, about 100 lines, resolved, constructed, injected and delivered an event identically on the JVM and in a native image built with `--exact-reachability-metadata` and no metadata file **[V]** (E-C1, E-C3).
2. **The same bootstrap validates the deployment at build time [D] ADR-C03.** An sbt task runs it in a forked JVM over the application module's run-time class path and fails the build on CDI's definition errors and deployment problems; library modules get definition checks only, because an application may satisfy their dependencies, as in Dagger, ArC and distage (E-C6).
3. **CDI 4.1 Full concepts, legacy removed [D] ADR-C01, ADR-C13.** Managed beans, producers, disposers, qualifiers, scopes, stereotypes, alternatives, `Instance`, events (synchronous and asynchronous), interceptors, decorators, portable extensions, `BeanManager`, `InjectionPoint`, the SE bootstrap. Dropped: `beans.xml`, discovery mode `all`, bean-archive visibility, `@New`, `@Specializes`, passivation, Expression Language, `@Interceptors`, EJB timers, annotation literals, abstract decorators (11.4).
4. **The CDI API in Scala types [D] ADR-C01.** Same names in the same roles; `Type` and `TypeToken` instead of `java.lang.reflect.Type` and `TypeLiteral`, Scala annotation instances instead of `AnnotationLiteral`, `Future` and `ExecutionContext` instead of `CompletionStage` and `Executor`, `Option` instead of `null`, Reflection's `Member` instead of `java.lang.reflect.Member`. The API module compiles for Scala.js and Scala Native (11, 13.3).
5. **Pseudo-scopes without proxies, normal scopes with Reflection's generated proxies [D] ADR-C05, revised 2026-12-03.** `@Dependent` and `@Singleton` beans are direct references and need nothing beyond Reflection as built. `@ApplicationScoped`, `@RequestScoped` and intercepted or decorated beans get a proxy that Reflection generates at build time for their traits and, since the owner's decision of 2026-12-03, for their classes, the same mechanism on the JVM, in a native image, on Scala.js and on Scala Native (7.2). The trait requirement of draft 0.1 goes for every class Reflection can proxy; which classes those are (final classes, classes whose primary constructor takes dependencies) is Reflection's design, not settled yet (Q-C14, RR-26). Self-invocation stays not intercepted, which is Weld's behaviour (E-C5, Q-C15). Producers, disposers, observers and lifecycle callbacks, which the container calls itself, are intercepted without any proxy (9.3).
6. **Scala in the bean model.** The primary constructor is the bean constructor; `using` clauses are injection points **[V]** (E-C1); objects annotated `@Singleton` are singleton beans; `@Produces given` is a producer **[V]** (E-C1); opaque types can replace many qualifiers once Reflection invokes members with opaque types in their signature (E-C8, RR-20); decorators forward with `export` instead of being abstract **[V]** (E-C2).
7. **Resolution is sound before it is complete [D] ADR-C07.** CDI's assignability rules on Reflection's `Type`; what needs conformance (bounded wildcards, generic beans) waits for Reflection's phase 4 and is reported as a build-time problem until then, never guessed.

**The bets**

| Bet | Outcome |
|---|---|
| Reflection's registry gives a CDI container everything it needs for discovery, bean types, injection points, producers, observers and lifecycle callbacks | **[V]** for pseudo-scoped beans (E-C1); the gaps are listed as requirements (section 14) |
| A container on Reflection runs unchanged in a native image without hand-written metadata | **[V]** for the miniature container (E-C3) and for the AP0 container with its fixture and extension: 82 lines identical to the JVM's (E-C12) |
| Run-time bootstrap is fast enough on the JVM and in a native image | Measured by AP0 with 1,110 beans (E-C13, E-C14): 653 ms on a cold JVM against the budget of 750 ms the owner set (Q-C13), 15.6 ms warm, 19.3 ms in a native image against 20 ms |
| Build-time validation by running the bootstrap in a forked JVM is cheap enough and sees what the application sees | **[V]** (E-C11, E-C13): 1.0 s for 1,110 beans, 16 ms on a cache hit, the same six problems as the run-time bootstrap |
| Reflection's proxies carry CDI's client proxies and interceptors | JDK interface proxies: **[V]** (Refl. E-22; Reflection's phase 5 built them and met RR-1 to RR-4, Refl. 11.9, E-45). Replaced by the owner's decision of 2026-12-03 with proxies generated as Scala source for traits and classes, which keep the runtime contracts: not built yet **[A]** A-C1 |

**Largest risks:** whether Reflection's generated proxies can handle classes whose primary constructor takes dependencies (R-C12; the trait requirement of R-C1 goes with the decision of 2026-12-03 wherever they can); the dependency on Reflection's phase 4 and its generated proxies for normal scopes, interception and full assignability (R-C4, R-C13); run-time bootstrap cost (R-C3); context propagation in asynchronous Scala code (R-C10).

**Requirements on Reflection** (section 14, for its roadmap): the phase-5 proxy runtime and API (RR-1, P0 for phase C2); shape requests through meta-annotations, transitively (RR-2, P0) and from producer result types (RR-3); proxyability facts with reasons (RR-4); a root-driven scope that follows CDI's discovery (RR-5); phase 4's conformance, matching with bindings and skeleton types for signature-only classes (RR-6 to RR-8); a mixed `ObjectMethods` policy (RR-18); invocable signatures with opaque types (RR-20); no shape and no diagnostic for a class without traits that requests one (RR-21); shapes for the delegates of decorators (RR-22). With the owner's decision of 2026-12-03 the proxy requirements keep their meaning for Reflection's generated proxies, and two are new: proxies for classes whose primary constructor takes dependencies (RR-26) and both proxy forms with defined semantics, a delegating client proxy and an interception proxy (RR-27). Not required: a generator extension point (Reflection's Q-6, RR-9).

**Next step:** AP0 (17) is built and measured (17.9): checks 1 to 15 pass on Windows, on the JVM and as a native image without metadata; every budget of 17.6 is met (cold JVM 653 ms of 750 since Q-C13, warm 15.6 ms, native 19.3 ms, `cdiValidate` 1.0 s cold and 16 ms on a cache hit). Open for AP0: the first CI run on Linux, prepared in `.github/workflows/ci.yml` (E-C15), which runs when the owner pushes. Phase C1 is under way (18.4): the test suites (M1), interception without proxies (M2), the extension SPI that needs no proxy (M3a, M3b), the published plugin with its scripted tests and an external sample (M4), the API on Scala.js and Scala Native with its link check (M5) and the close (M6: budgets re-measured on a quiet machine, the catalogue final, an audit of sections 4 and 6 against the tests, Scala 3.10.1) are built, 84 conformance checks and 46 negative cases on the JVM and as a native image, with Scala 3.9.0 and 3.10.1 (E-C16 to E-C23), against Reflection `f40e476`. The phase report `docs/phase-c1/report.md` lists what is open: the Linux CI run, which runs when the owner pushes. The metadata beans `Bean[T]` and `@Intercepted Bean[?]` (S §5.5.8), open after M6, are built (E-C24). Then phase C2, which waits for Reflection's generated proxies (the owner's decision of 2026-12-03, E-C7) and starts with a check of RR-1 to RR-4, RR-18, RR-21, RR-22, RR-26 and RR-27 against them (14). The open questions of phase C2 and later remain open (16.4).

---

## 2. Goals, non-goals, and the assumptions of CDI challenged

### 2.1 Goals

| Id | Goal |
|---|---|
| G-C1 | **CDI 4.1 concepts and names**, so that an experienced Java EE developer finds his way (E-C7). |
| G-C2 | **Scala-first API**: the CDI API in Scala types, no `null`, no JVM-only types in the API (E-C7). |
| G-C3 | **Native image first**: no class-path scanning, no reflective invocation, no hand-written reachability metadata, no run-time class generation: proxies are generated by Reflection at build time (since the owner's decision of 2026-12-03). |
| G-C4 | **Closed world**: every bean class was described by Reflection at build time. |
| G-C5 | **Errors at build time**: every definition error and deployment problem that CDI detects at deployment is reported by the build of the application module. |
| G-C6 | **One implementation of CDI's rules**, run at build time for validation and at run time for the deployment. |
| G-C7 | **Use the platform, build only what is missing** (platform rule): Reflection's proxies, `ServiceLoader` through Reflection, Scala's own constructs (`using`, `given`, `export`, opaque types). |
| G-C8 | **Identical behaviour on the JVM and in a native image**, shown by one conformance suite. |
| G-C9 | **Zero configuration beyond enabling the plugin** in every module that declares beans, and one setting (`cdiApplication`) in the module that assembles the application (12.4). |
| G-C10 | **No dependencies** beyond the Scala standard library, Scala EE Reflection and the family's annotation artifact `scala-ee-annotation` (Q-C12, decided). |

### 2.2 Non-goals

| Id | Non-goal |
|---|---|
| N-C1 | Jakarta API compatibility: `jakarta.*` annotations and interfaces are not recognised or implemented (platform rule; ADR-C11). |
| N-C2 | Passing the CDI TCK (Java code against `jakarta.*`); conformance is shown by a suite organised by specification section (18.3). |
| N-C3 | Bytecode generation, Byte Buddy, CGLIB, Javassist, GraalVM run-time class loading, and proxies of CDI's own (platform rule). Every proxy comes from Reflection, which since the owner's decision of 2026-12-03 generates them at build time as Scala source, for traits and classes (E-C7); the rule of 2026-12-01 that allowed JDK interface proxies only is revised by that decision. |
| N-C4 | An explicit `Context[T]` wrapper instead of client proxies: considered for Reflection and withdrawn by the owner (Refl. ADR-021); not proposed again. |
| N-C5 | Expression Language, JSF integration, passivation, EJB features (11.4). |
| N-C6 | Transaction semantics in the container; transactional observers come from Scala EE Transaction through an SPI (8.4). |
| N-C7 | Scala.js and Scala Native for the container core in 1.0 (after 1.0, as for Reflection's core); the API module compiles there from the start (13.3). |
| N-C8 | Replacing compile-time wiring of `given`s: CDI does not resolve givens and does not make every given a bean (6.7). |
| N-C9 | Application-server deployment models: EARs, bean-archive visibility, hot redeployment. |

### 2.3 The assumptions of CDI, challenged

What CDI and its implementations take for granted, measured against Scala 3, a closed world and the platform rules.

| Assumption | Assessment | Consequence |
|---|---|---|
| Beans are found by scanning archives (Weld SE scans the class path, with Jandex or by reflection, E-C5) | Unnecessary: Reflection's indexes already know every described class and its meta-annotations | Discovery is a registry query (4.4, E-C1) |
| Members are invoked reflectively (Weld: `Constructor.newInstance`, `Field.set`, `Method.invoke`, E-C5) | Forbidden by the platform rule | Generated dispatchers (E-C1, E-C3) |
| Client proxies and interceptors are generated subclasses, so any non-final class can be normal-scoped or intercepted (Weld, ArC, Micronaut, Avaje all subclass, E-C5, E-C6) | Adopted since the owner's decision of 2026-12-03, with one change: the subclasses are generated by Reflection at build time as Scala source, not as bytecode at run time, and they exist on every platform (E-C7). Draft 0.1 used JDK interface proxies over traits instead, as the platform rule of 2026-12-01 required. Scala's final classes and classes whose primary constructor takes dependencies remain hard to subclass | Normal-scoped and intercepted classes as in CDI, within what generated Scala source can subclass: not final classes, and classes whose primary constructor takes dependencies only as Reflection's design allows (7.2, Q-C14, RR-26) |
| Self-invocation of an intercepted bean is intercepted | Not in Weld: its subclass suppresses interception of self-invocation (E-C5); ArC intercepts as a "non-standard feature" (E-C6); the specification does not settle it (E-C4) | Weld's behaviour, whichever form Reflection's generated proxies take (9.5, Q-C15, RR-27) |
| The deployment is validated at start-up | Late for a closed world in which the build knows the whole deployment | Validation at build time with the same code (ADR-C03) |
| CDI Lite and build compatible extensions are the subset for build-time processing (the brief) | The owner chose CDI 4.1 Full with Weld as the template (E-C7); the run-time bootstrap can also run at build time, so Lite's restrictions buy nothing here | Portable extensions only; BCE not supported (Q-C7, decided) |
| Annotations are Java annotations with `@Inherited`, `@Target`, `@Retention` | Scala annotations are classes, read from TASTy; `@Inherited` cannot be applied to them | CDI's own `@Inherited` (4.8); no `@Target`/`@Retention` (11.1) |
| Annotations on interfaces are not inherited (S ch. 4), while Reflection's effective view inherits from traits (Refl. ADR-025) | Two valid rules for different purposes | CDI's rule for CDI metadata (ADR-C06), measured difference E-C1 |
| Types are `java.lang.reflect.Type`: raw types, erased generics, no variance | Scala has no raw types, has declaration-site variance, unions, intersections and opaque types | Reflection's `Type`; CDI's invariant rule (Q-C2, decided); opaque types as qualifier-free bean types (5.1) |
| Deployment is configured in `beans.xml` per archive | A Java EE 6 mechanism; CDI 4.0 already made annotated discovery the default (E-C4) | No `beans.xml` (11.4) |
| Contexts are bound to threads and propagation is the integrator's business (Weld: `ThreadLocal` state, a propagation API since Weld 3.1, E-C5) | Scala code is asynchronous by habit (`Future`) | Explicit propagation in the core (7.5) |
| Passivation serializes beans and proxies | Java serialization is forbidden in framework code (Refl. ADR-007) | Dropped (7.6) |
| Abstract decorators are completed by the container | Needs generated subclasses | Scala's `export` does it in source (9.4, E-C2) |
| A dependency is identified by type plus qualifiers | Still true; Scala adds `using` clauses, `given`s, objects and opaque types | 4.1, 6.1, 6.7, 5.1 |

---

## 3. Technology evaluation: where the container does its work

### 3.1 Baseline

| Component | Version | Role | Marker |
|---|---|---|---|
| CDI | 4.1, final 2024-03-07, Jakarta EE 11 (E-C4) | Conceptual baseline (ADR-C01) | **[D]** |
| CDI 5.0 | Final 2026-08-20; its platform, Jakarta EE 12, not final (E-C4) | Tracked, adopted by decision only (Q-C11) | **[Q-C11]** |
| Weld | 6.0 implements CDI 4.1 (6.0.0.Final 2024-12-16, latest 6.0.4.Final 2026-01-14); 7.0.0.Final (2026-09-25) implements CDI 5.0 (E-C5) | Architectural template | **[D]** |
| Scala EE Reflection | 0.1.0-SNAPSHOT, `master` `72d36b5`, ABI 3; AP0 to M4 consumed the artifacts published from the phase-3 follow-up (`master` `cf90778`, same ABI), since 2026-12-03 those of `master` `f40e476`, with phase 5 and the Scala.js and Scala Native variants of api and runtime (E-C22) | Registry, descriptors, dispatchers; proxies from its phase 5 | **[V]** (E-C1) |
| Scala | 3.9.0 LTS, 3.10.1 Next | As Reflection (Refl. ADR-015) | **[D]** |
| JDK, GraalVM | 25 LTS; Oracle GraalVM 25.3.4.1 | As Reflection | **[D]** |
| sbt | 2.1.2 | Build integration, as Reflection's plugin | **[D]** |

### 3.2 Three ways to place the container's work

| Criterion | A. Run time over the registry (Weld's model) | B. A build-time generator of CDI's own (Dagger's and ArC's model) | C. A, plus the same bootstrap run at build time for validation |
|---|---|---|---|
| CDI 4.1 semantics, portable extensions | Natural: extensions observe the lifecycle at bootstrap, as in Weld | Extensions would run in the generator; portable extensions are impossible there (ArC supports none, E-C6) | As A |
| What Reflection must add | Nothing for pseudo-scopes; phase 5 for proxies | A build-time model of the application: either reading Reflection's encoded specifications and manifests outside the runtime, or a generator extension point (Refl. Q-6), plus a third compilation pass for the wiring code | As A |
| Platform rules (no subclasses, dispatchers) | Met: every call through dispatchers, proxies from Reflection | Met if the generated wiring calls constructors directly; adds generated code to Reflection's | As A |
| Errors at build time (G-C5) | No: problems surface at start-up | Yes | Yes |
| Multi-module, application-level checks | At start-up, over the real class path | Needs the application module's whole class path at generation time (Dagger's root component, Avaje's `@MainClass`, E-C6) | In the application module's validation run |
| Build cost | None beyond Reflection's | A generator run and a compilation pass per module | One forked JVM per application build, cached by class-path hash **[A]** A-C3 |
| Start-up cost | Bootstrap: decode bean specifications, resolve injection points **[A]** A-C2 | Low: the wiring is precomputed | As A; image-build-time bootstrap in phase C5 |
| Native image | **[V]** for the probe (E-C3) | Plain code | As A |
| Scala.js, Scala Native | The registry runs there (Refl. 13.7) | Generated code runs there | As A |
| Staleness | None: nothing is generated | Generated wiring can disagree with the run-time class path (another version of a library) | None at run time; the validation result can only be stale if the run-time class path differs from the build's, and the run time validates again |
| Complexity | One implementation | Two: the generator and a run-time part for contexts, `Instance` and events | One implementation, two entry points |

**Decision [D] ADR-C02, ADR-C03: option C.** Option A alone misses G-C5; option B duplicates what Reflection already does, needs an extension point of the generator or a second reader of its formats, and cannot host portable extensions, which the owner's choice of CDI 4.1 Full and Weld requires. Option C keeps one implementation of the rules, moves every deployment problem to the build, and adds no generated artifact that could go stale. Its open cost is start-up time, which AP0 measures (17.5) and phase C5 can remove by bootstrapping during the image build.

### 3.3 Bean discovery and validation at build time

* **Discovery** needs no build-time step of its own: Reflection's generator already indexed every class's annotations and meta-annotations (Refl. 8.5, 9.4), and a registry query over the module indexes finds every bean class without decoding a class specification **[V]** (E-C1, P2).
* **Validation** needs the whole deployment, which in a multi-module build only the module that assembles the application sees. CDI's checks fall into two groups:
  * *definition errors* (S ch. 2 to 9: two `@Inject` constructors, a producer with a wildcard, an interceptor with a producer, a binding on a member no trait declares, …) are properties of one bean class and can be checked in the module that compiles it;
  * *deployment problems* (S §5.2: unsatisfied and ambiguous dependencies, unproxyable injection points, pseudo-scoped cycles, inconsistent decorators) depend on the set of beans and are checked only in the application module.
* **Prior art** confirms the split: Dagger validates the root component and offers per-module checks that do not report missing bindings; Avaje lets modules declare `requires` and `provides` and makes the application strict; ArC validates the application build only; distage's `PlanCheck` checks the whole application (E-C6).

### 3.4 The validation run

Decided in ADR-C03 and specified in 12.5: a forked JVM over `Runtime / fullClasspath` of the application module runs the bootstrap in validation mode (discovery, extension events, bean definitions, validation, `AfterDeploymentValidation`; no instance created, no context activated, no `Startup` event). Why not inside sbt's JVM: the registry is assembled from the class path the application runs with (Refl. 9.3), and sbt's class loaders would mix the metabuild's Scala in, as Reflection's generator avoids with its own loader (Refl. 12.1). Why not a separate model: one implementation (G-C6).

### 3.5 A build-time extension model

CDI Lite's build compatible extensions were designed to run before the application starts, against a language model instead of `java.lang.reflect` (E-C4: S §12, §13). They are not needed here: Scala EE CDI's bootstrap does not use `java.lang.reflect` either (it uses Reflection's descriptors) and runs at build time anyway, in the validation run, with portable extensions included. Weld runs build compatible extensions at run time by translating them to portable extensions (E-C4, E-C5). Supporting both models was open; the owner decided for portable extensions only (Q-C7, E-C7) **[D]**.

### 3.6 Weld as the template

| Weld (E-C5) | What it does | Scala EE CDI |
|---|---|---|
| `WeldStartup`: `startContainer`, `startInitialization`, `deployBeans`, `validateBeans`, `endInitialization` | Bootstrap phases and the container lifecycle events | The same phases (10.1, S §24.2); `Validate` mode stops after `validateBeans` (12.5) |
| `BeanDeploymentArchive` graph, `BeanManagerImpl` per archive, visibility | Archive-level visibility of an application server | One flat deployment, as Weld SE with archive isolation off (11.4) |
| SE discovery (`DiscoveryStrategyFactory`: Jandex or reflection) | Finds classes | Registry query (4.4) |
| `BackedAnnotatedType` from `java.lang.Class` | The annotated view of a class | Annotated type over a Reflection descriptor, with an overlay for extensions (10.2) |
| `BeanAttributesFactory` | Types, qualifiers, scope, name | The same rules on Reflection's annotations (4.2 to 4.8) |
| `ConstructorInjectionPoint`, `FieldInjectionPoint`, `MethodInjectionPoint` (reflection) | Create and inject | Dispatchers: `Constructor.newInstance`, `Property.set`, `Method.invoke` of Reflection (6) |
| `CreationalContextImpl` | Dependent instances, destruction, incomplete instances for cycles | Dependent instances and their destruction, and the interceptor and decorator instances of an intercepted instance (6.8, 9.1); incomplete instances are not needed, because cycles are legal only through client proxies, which create nothing when injected (6.9) |
| `TypeSafeBeanResolver`, `TypeSafeObserverResolver` with `ComputingCache`; `BeanTypeAssignabilityRules` on `java.lang.reflect.Type` | Cached resolution | Same design over Reflection's `Type` (5.4, 8.1) |
| `Validator` | Definition errors, deployment problems | Same checks, run at bootstrap and at build time (12.5) |
| `ProxyFactory`, `ClientProxyFactory` (bytecode with `jboss-classfilewriter`, `defineClass`) | Client proxies as generated classes, one per bean, cached | Reflection's proxies, generated at build time as Scala source for the bean's traits or class, one per bean (7.2) |
| `ContextBeanInstance`, `ContextualInstanceStrategy` | Target looked up on every call; application-scoped instances cached in a field | Reflection's `TargetSource`, resolved once per call (Refl. 11.2) |
| `AbstractContext`, managed and bound contexts, `ThreadLocal` state; context propagation API (`getAllContextualInstances`, `clearAndSet`) | Scopes and their activation | Same model (7.3), propagation in the core API (7.5) |
| `InterceptedSubclassFactory`, `InterceptionDecorationContext` (suppresses self-invocation) | Interception and decoration through a generated subclass | Reflection's interceptor chain on its generated proxy; self-invocation not intercepted, as in Weld (9.2, 9.5, Q-C15) |
| `DecoratorProxyFactory` | Completes abstract decorators | `export` in the decorator's source (9.4) |
| `InterceptedProxyFactory` | `InterceptionFactory` for producers | Reflection's generated proxy for the product's type (9.6) |
| `ObserverNotifier`, executor configuration | Event delivery | Same, with `ExecutionContext` (8) |
| `LiteExtensionTranslator` | Runs BCEs as portable extensions | Not adopted (Q-C7, decided) |
| Weld SE `Weld`/`WeldContainer` (`SeContainerInitializer`) | Java SE bootstrap | `SeContainerInitializer`/`SeContainer` (11.5) |
| Weld Testing (`@EnableWeld`, `WeldInitiator`) | Test support | `scala-ee-cdi-testkit` (phase C4) |
| Native image | No official support; Helidon runs Weld natively with its own substitutions (E-C5) | A design goal from the start (G-C3, E-C3) |

### 3.7 Prior art

From primary sources (E-C6); the comparison table there is summarised here.

| | Weld | Quarkus ArC | Micronaut | Dagger 2 | Avaje Inject | MacWire | distage |
|---|---|---|---|---|---|---|---|
| Where the work happens | Run time | Build steps over a Jandex index | Annotation processor; wiring at run time | Annotation processor | Annotation processor | Macros at the call site | Macros plus a run-time planner |
| Validation | At deployment | Whole application at build time | Run time | Root component at compile time | Per module, strict at `@MainClass` | Per call site | Whole application through `PlanCheck` |
| Contextual proxies | Generated subclasses | Generated subclasses | Generated subclasses | None (`Provider`, `Lazy`) | Subclass for `@Lazy` | javassist | ByteBuddy, for cycles |
| Interception | Subclass; self-invocation not intercepted | Subclass; self-invocation intercepted (non-standard) | Subclass | None | Subclass with reflective `Method` lookup | Proxy | None |
| Multi-module | Bean archives | One archive, Jandex | `ServiceLoader` references | Explicit modules | `ServiceLoader` with `requires`/`provides` | Trait composition | Plugin scan |
| Native image | Not official | Yes | Yes (private members by reflection) | No claim | Yes (AOP needs `reflect-config.json`) | No claim | Claimed |
| Extension model | Portable extensions; BCE via translation | Build steps; BCE | `TypeElementVisitor` | `BindingGraphPlugin` | Plugins | None | Custom checks |

Lessons taken: Weld's architecture (3.6); application-level validation at build time with library checks limited to definitions (ArC, Dagger, Avaje, distage, ADR-C03); MacWire's treatment of implicit parameters, which it leaves to the compiler, matches 6.7; generated subclass proxies, which every surveyed JVM container uses (Weld, ArC, Micronaut, Avaje), are what Reflection generates too since the owner's decision of 2026-12-03, but at build time as Scala source and on every platform (ADR-C05, revised). Draft 0.1 had committed to interface-only proxies, with Spring's documented limits: injection points of interface type, self-invocation not intercepted (E-C6).

### 3.8 Native-image initialisation at build time

Running the bootstrap while the native image is built would store the whole deployment in the image heap and remove start-up cost; GraalVM allows it for classes initialised at build time whose instances are reachable (Refl. 13.4). It needs Reflection's registry to be initialisable at build time (RR-14, Refl. A-12), and a rule that no contextual instance is created then (singletons and application-scoped beans may hold resources). Experimental, phase C5 **[E]**.

---

## 4. Bean model

The model is CDI 4.1's (E-C4: S ch. 2 and 3), transcribed to Scala. Where this section says "CDI" it means CDI 4.1 Full; deviations are marked as decisions and listed again in 11.4.

### 4.1 What is a bean

| Kind | Rule | Marker |
|---|---|---|
| Managed bean, class | A described, public, concrete class that carries a bean-defining annotation (4.4), is not an `Extension`, is not `@Vetoed`, and has a bean constructor. CDI's conditions of S §3.1.1, with "inner class" meaning an inner class of instances, which Reflection does not describe anyway (Refl. 7.4) | **[D]** ADR-C04 |
| Bean constructor | The **primary constructor**, unless one secondary constructor carries `@Inject`; two `@Inject` constructors are a definition error. CDI requires `@Inject` or a no-argument constructor (S §3.1.1, §3.5.1); in Scala the primary constructor is the declaration of a class's dependencies, and requiring `@Inject` on it (`class A @Inject() (b: B)`) would add noise without information. `@Inject` on the primary constructor is accepted | **[D]** ADR-C16; the facts **[V]** (E-C1, P4: the secondary constructor's `@Inject` has site `Constructor`) |
| Case class | A managed bean like any class. Normal-scoped or intercepted behind a trait, which every proxy form handles; through a proxy of the case class itself only as Reflection's generated class proxies allow (a case class is not final, but its primary constructor takes its fields: Q-C14, RR-26) | **[D]** |
| Scala `object` | A bean when it carries `@Singleton`, or a stereotype that declares no other scope. Its scope is `@Singleton` by construction and its instance is the object (`ObjectDescriptor.instance`); any other scope, written or from a stereotype, is a definition error, and it has no constructor or field injection, because the JVM initialises it, not the container, and code can reach it before any container exists. Its members can be producers, disposers and observers. An object without such an annotation contributes nothing: producers live in beans (S §3.2) | **[D]**; the instance **[V]** (E-C1, P5; the probe's miniature container looked for producers in every object, which the design does not) |
| Trait, abstract class | Never a bean; a bean type (4.2) | **[D]** (S §3.1.1) |
| Enum, enum case, value class, opaque type | Not managed beans; they can be produced (4.6) | **[D]** |
| Producer method or property | 6.7 | |
| Synthetic bean | Added by a portable extension (10.3) | |
| Built-in beans | `Instance[T]`, `Provider[T]`, `Event[T]`, `InjectionPoint`, `BeanManager`, `RequestContextController`, `Conversation` if Q-C1 adds it; the metadata beans `Bean[T]` of the injecting bean and `@Intercepted Bean[T]` in interceptors (S §5.5.8), and `EventMetadata` in observer methods (S §9.4.3) (also S §5.5.7, §5.6.2, §6.5.2.1, §9.2.4) | **[D]**. **As built [V]** (E-C24): `Instance`, `Provider`, `Event`, `InjectionPoint`, `BeanManager`, `EventMetadata`, `Bean[T]` and `@Intercepted Bean[?]` (as injection points, not through `Instance`); `Interceptor[T]`, the metadata of an interceptor itself, needs the SPI's `Interceptor` trait and is not built |
| Interceptor, decorator | Chapter 9 | |

### 4.2 Bean types

* **Managed bean:** the class's `baseTypes` as Reflection computes them: the class, every base class and trait in linearisation order, with type arguments substituted, ending in `Object`, `Matchable` and `Any` **[V]** (E-C1, P3: `JpaUserRepository, UserRepository, Repository[User], Object, Matchable, Any`). This is CDI's "the class, its superclasses and all interfaces it implements" (S §3.1.2).
* **Marker types removed [D]:** `Matchable`, `Product`, `Equals` and `java.io.Serializable` are compiler-added markers of every case class; as bean types they would make every case class a candidate for an injection point of that type. `Any` and `AnyRef` (`Object`) stay, as `Object` does in CDI.
* **Illegal types removed** as in CDI (S §2.2.1): a type parameter on its own, a parameterized type with a wildcard argument. A generic bean class (`class InMemoryRepo[T] extends Repository[T]`) keeps `Repository[T]` with `T` its own parameter (E-C1, P3) and must be `@Dependent` (S §3.1).
* **Primitive types** are identical to their boxes (S §2.2.1): `Int` and `java.lang.Integer` are one bean type. Reflection represents both as `Type.Class` of different symbols; the resolver normalises **[D]**.
* **`@Typed(classOf[A], classOf[B])`** restricts the bean types to those whose class is listed, plus `Any` and `AnyRef` (S §2.2.2). Raw classes, as in CDI; that keeps the annotation within Reflection's argument subset (`classOf` is `ClassRef`, Refl. 8.6) and needs no type arguments on annotations (RR-13).
* **Producers:** the result type and all its supertypes (S §3.2.1). For a result type without descriptor, such as `java.time.Clock` or a collection of the standard library, Reflection has only the type itself today **[V]** (E-C1, P6: `given_Clock` has the bean type `Clock` alone); the supertypes need skeleton types (RR-8).

### 4.3 Qualifiers

* A qualifier is an annotation class that carries `@Qualifier` (CDI's meta-annotation). The container finds qualifiers through `Annotation.metaAnnotations` **[V]** (E-C1, P6: `@Premium` and `@Named` recognised as qualifiers through the meta-annotation on their classes).
* `@Default`, `@Any` and `@Named` follow S §2.3.1 and §3.9: every bean has `@Any`; a bean without a qualifier other than `@Named` and `@Any` has `@Default`; an injection point without qualifiers requires `@Default` **[D]**. The miniature container of E-C1 implements the last rule and the `@Default` of unqualified beans **[V]** (P6: `PaymentGateway` resolves to `StandardGateway`, `@Premium PaymentGateway` to `PremiumGateway`); `@Any` and the exception for `@Named` are not in it (`greeting` has only `Named`).
* **Members.** Qualifier members are compared by their structural values, except members marked `@Nonbinding` (S §5.2.6). Reflection gives the structural value of every argument and the known defaults of annotation classes compiled with the plugin (Refl. 8.1, decision on P3), which every framework and application qualifier is. Array and nested-annotation members, non-portable in CDI, are compared structurally and allowed **[D]**.
* **Qualifier instances in programmatic lookup** are Scala annotation instances: `instances.select(Named("orders"))`. CDI's `AnnotationLiteral` and `NamedLiteral` are Java's workaround for the missing annotation constructors and are dropped (11.4). The container reads an instance's members through the descriptor of its class **[A]** A-C7.
* **The name `@Any`** clashes with `scala.Any` under a wildcard import (`import com.anjunar.scalaee.cdi.inject.*` would make every `Any` in the file the annotation). Decision (Q-C5, owner, E-C7) **[D]**: the CDI name nested in an object, `@Qualifiers.Any`; `@Default` stays at top level. A wildcard import of `cdi.inject` therefore never shadows `scala.Any`.

### 4.4 Scopes and bean-defining annotations

| Scope | Kind | Bean-defining | Proxy | State |
|---|---|---|---|---|
| `@Dependent` | Pseudo-scope | Yes (S §2.5.1) | Only if intercepted or decorated (9.2) | Phase C0 |
| `@Singleton` | Pseudo-scope | **Yes, deviating from S §2.5.1** | Only if intercepted or decorated | Phase C0 |
| `@ApplicationScoped` | Normal scope | Yes | Client proxy over the bean's traits (7.2) | Phase C2 |
| `@RequestScoped` | Normal scope | Yes | Client proxy | Phase C2 |
| `@SessionScoped` | Normal scope, not passivating | Yes | Client proxy; the session store comes from a web integration (7.6) | Phase C4, **[Q-C1]** |
| `@ConversationScoped` | Normal scope | Yes | Client proxy | **[Q-C1]**: recommended not in 1.0 |
| Custom scopes | `@NormalScope` or `@Scope` meta-annotation, plus a `Context` registered by an extension (10.3) | Yes, pseudo-scopes included (below) | As above | Phase C2; custom pseudo-scopes C1 |

**Why `@Singleton` is bean-defining [D] ADR-C04.** In CDI a `@Singleton` class is found only in an explicit bean archive, one whose `beans.xml` says `bean-discovery-mode="all"` (S §2.5.1, §24.1). Scala EE CDI has no `beans.xml` and no mode `all` (11.4), so without this rule a `@Singleton` class could not be a bean at all. `@Singleton` is also the scope a Scala developer will reach for most: it needs no trait and no proxy. The same argument holds for every pseudo-scope declared with `@Scope`, so every scope annotation is bean-defining **[D]**.

**Discovery [V]** (E-C1, P2): the bean-defining annotation classes carry one CDI meta-annotation, and `registry.metaAnnotatedWith[...]` returns every class that carries one of them, directly, through a stereotype or through a scope's meta-annotation, computed from the module indexes alone (Refl. 8.5). The result also contains the annotation classes themselves and traits (`ScopedByTrait`), which the container filters out, and classes that inherit a scope from a trait (`ImplementsScopedTrait`), which CDI's inheritance rule excludes (4.8).

### 4.5 Stereotypes

As S §2.8: `@Stereotype` on an annotation class that may carry one scope, interceptor bindings, an empty `@Named`, `@Alternative`, `@Priority` and other stereotypes, transitively. A user stereotype is found by the same registry query **[V]** (E-C1: `OrderService` with `@Service`, which carries `@Stereotype @ApplicationScoped`). The built-in stereotype `@Model` (`@Named @RequestScoped`, made for JSF pages) is dropped (11.4); `@Interceptor` and `@Decorator` remain.

### 4.6 Alternatives, priorities and specialization

* **Alternatives** are selected by `@Priority` only, on the class, the producer, the class declaring the producer, or a stereotype (S §5.1.1.1, with the 4.1 change that `@Priority` may stand on a producer). Per-archive selection in `beans.xml` (S §16.1.1.2) is dropped with `beans.xml` (11.4); an application that needs to switch an alternative per environment uses a portable extension (10.1) or a build setting that the plugin turns into a system property read by an extension **[D]**.
* **Ambiguity resolution** as S §5.2.2: non-alternatives are dropped when alternatives remain; among alternatives that all have a priority, the highest wins.
* **Specialization** (`@Specializes`, S ch. 15) is dropped as legacy (11.4): it exists to disable a bean in a deployment one cannot edit, which `@Alternative @Priority` and `ProcessAnnotatedType.veto` do with less magic **[D]**, open to the owner's veto in 11.4.
* **CDI 5.0's `@Reserve`** (S5 §2.8: "other, non-reserve beans take precedence over reserves") is the clean answer to library defaults and is a candidate for early adoption **[Q-C11]**.

### 4.7 Named beans

`@Named` keeps its CDI meaning (S §3.9): a qualifier with a default name derived from the class (`orderService`) or from the producer (`greeting`). Its only use without Expression Language is lookup by name (`BeanManager.getBeans(name)`, `Instance.select(Named(...))`) and future template integration; EL integration is dropped (11.4).

### 4.8 Inheritance of type-level and member-level metadata

**Decision [D] ADR-C06.** CDI's own rules (S ch. 4), not Reflection's effective view:

* **Type level** (S §4.1): scope, qualifiers, stereotypes and interceptor bindings are inherited from *superclasses* only, and only when their annotation class carries CDI's meta-annotation `@Inherited` and no class in between redeclares them (for scopes: declares any scope). Scala annotation classes cannot carry `java.lang.annotation.Inherited`, which applies to Java annotation interfaces; Scala EE CDI defines its own `@Inherited`. The built-in normal scopes and `@Dependent` carry it, as in the CDI API; qualifiers, `@Named`, the built-in stereotypes, `@Alternative`, `@Typed` and `@Vetoed` do not (E-C4: checked in the API source).
* **Traits contribute nothing** at the type level: "annotations on interfaces are never inherited" (S ch. 4). Reflection's effective view does include them (Refl. ADR-025): in E-C1 `ImplementsScopedTrait` has the effective annotation `@ApplicationScoped` with source `ScopedByTrait` **[V]**. The container therefore reads type-level metadata from `declaredAnnotations` of the class and of each superclass along `baseTypes`, and reports a CDI annotation on a trait as warning C3xx. Where a superclass has no descriptor, its annotations reach the class as copies with provenance (Refl. 8.7), and whether that ancestor is a class or a trait needs its skeleton (RR-8) **[A]**.
* **Reflection's `@notInherited` on CDI's annotation classes [D].** Every CDI annotation class that CDI does not mark `@Inherited` carries Reflection's `@notInherited` (Refl. 8.7, ADR-025): qualifiers, `@Singleton`, `@Alternative`, `@Typed`, `@Vetoed`, the meta-annotations, and the member annotations `@Inject`, `@Produces`, `@Disposes`, `@Observes`, `@ObservesAsync`, `@PostConstruct`, `@PreDestroy`, `@Priority`. Reflection's effective view and its index queries (`annotatedWith`, `metaAnnotatedWith`) then agree with CDI for them: never inherited from a superclass, a trait or an overridden member, which is CDI's rule for type-level annotations without `@Inherited` (S ch. 4) and for overridden initializer, observer and callback methods (S §4.2, Interceptors 2.2 §2.4), and makes discovery return fewer false candidates. `@Dependent` and the normal scopes carry CDI's `@Inherited` instead; for them the container applies the superclass-only rule above.
* **Member level** (S §4.2): injected fields, initializer methods, observer methods, `@PostConstruct` and `@PreDestroy` and method-level interceptor bindings are inherited unless overridden; producers and disposers are not. Reflection lists inherited members with types as seen from the class (Refl. 7.4); the container takes producers and disposers from `declared`.
* **Concrete members of traits [D].** A Scala trait can declare concrete `@Inject var`s, initializer methods, observer methods and `@PostConstruct` methods. They are members of every class that mixes the trait in, and the container treats them like members of a superclass, in Scala's own initialisation order: the base classes and traits of the linearisation from the most basic to the class itself. CDI has no such case (Java interfaces declare no fields and no inherited initializers), so the rule follows the language.
* **Interceptor bindings on trait members** are where a Scala developer will want to write them, because the proxy implements the trait; CDI does not inherit them. Working assumption: they are ignored with a warning, as CDI would **[Q-C9]**.

---

## 5. Typesafe resolution

### 5.1 The rules to implement

CDI's assignability rules (S §5.2.4), with what each needs from Reflection:

| Case: bean type against required type | CDI rule | Needs | Stage |
|---|---|---|---|
| Same class, no type arguments | Identical | `Type` equality | 1 |
| Both parameterized, actual type arguments | Identical raw type and identical arguments, recursively: **invariant** | `Type` equality | 1 |
| Required type with unbounded wildcard (`Repository[?]`) | Any argument | Argument check skipped | 1 |
| Required type with bounded wildcard (`Repository[? <: Entity]`) | Argument within the bounds | Conformance with three-valued answers (Refl. 6.8) | 2 |
| Bean type with a type variable (`Repository[T]` of a generic bean) against an actual argument | The actual type within the variable's upper bound | Matching with bindings (RR-7) and conformance | 2 |
| Type variable against wildcard or type variable | Bounds compatible | Conformance of bounds | 2 |
| Primitive against box | Identical (S §2.2.1) | A normalisation table in the resolver | 1 |
| Aliases | Dealiased before comparison | Reflection dealiases transparent aliases (Refl. 6.6) | 1 |
| Opaque types | Nominal: an opaque type is its own type, not its underlying type | `Type.Opaque` from the generator and the `TypeToken` macro alike, and equal **[V]** (E-C8); injecting one needs signatures with opaque types to be invocable (RR-20) | 1 for resolution; RR-20 for injection |
| Unions, intersections | No CDI rule; equality only, `A & B` as a required type by conformance | Equality; conformance | 1; 2 |
| Scala variance (`Source[+A]`) | No CDI rule: CDI is invariant. Decision (Q-C2, owner, E-C7) **[D]**: invariant, declaration-site variance is ignored; a family is required as `Source[? <: Animal]` | `Type` equality | 1 (stage 2 for the wildcard form) |

**Opaque types are a Scala gain [D]:** `opaque type DatabaseUrl = String` with a producer of `DatabaseUrl` gives an injection point that cannot be confused with any other `String`, without inventing a qualifier. CDI users write a qualifier for this. Today the gain is half there: a producer property of opaque type can be read, but a constructor or method with a parameter of opaque type is not invocable (Reflection's R101, "outside the renderable subset") **[V]** (E-C8); RR-20 asks Reflection to close that limit.

### 5.2 What Reflection provides today [V]

Measured with the published Reflection 0.1.0-SNAPSHOT (E-C1):

| Need | Reflection API | Result |
|---|---|---|
| Bean types of a class, with substituted arguments | `ClassDescriptor.baseTypes` | `Repository[User]` for `JpaUserRepository extends UserRepository`, `UserRepository extends Repository[User]` (P3) |
| Required type of an injection point | `Parameter.tpe`, `Property.tpe`, `TypeToken` for programmatic lookup | Full applied types, also for `using` clauses (P4) |
| Comparing them | `Type` equality, interned (Refl. 6.7) | `Repository[User] in baseTypes: true`; `Source[Animal]` against `Source[Dog]`: `false`, because there is no conformance (P3) |
| A type argument of a base type | `typeArgumentsOf[Repository[?]]` | `Some(User)` (P3) |
| Candidates by class | `subtypesOf[T]` | With an unbounded wildcard every subclass; with arguments filtered by equality (P3) |
| Qualifiers and their members | `declaredAnnotations`, `metaAnnotations`, `values` | P6 |
| Type parameters of a generic bean | `Type.Param` in `baseTypes` | `Repository[InMemoryRepo#0]` (P3) |

The miniature container of E-C1 (100 lines, `spikes/registry-probe/app/.../MiniContainer.scala`) resolves by type and qualifier, constructs a three-level graph through `Constructor.newInstance` with a `using` clause, a field injected through `Property.setAny`, a `given` producer and a producer method, calls `@PostConstruct` and delivers an event to an `@Observes` method, all through Reflection's public API, on the JVM and in a native image (E-C3).

### 5.3 Staged plan

| Stage | Built in | Supports | Undecidable cases |
|---|---|---|---|
| 1 | Phase C0/C1, on Reflection as it is | Everything marked stage 1 in 5.1, and a bean type's type parameter without bounds against any actual argument | A required type with a bounded wildcard or a type variable, and a generic bean type whose parameter has a bound, are reported as deployment problem C2xx "not decidable before conformance (Reflection phase 4)". Never guessed. A programmatic lookup (`Instance.select`) that is not decidable raises `UnsatisfiedResolutionException` with that reason |
| 2 | Phase C3, after Reflection phase 4 (RR-6 to RR-8) | Everything in 5.1 | Where Reflection's conformance answers `Unknown` (Refl. ADR-009), the container reports a deployment problem naming the reason; it never treats `Unknown` as a match |

**Rule [D] ADR-C07:** resolution is sound before it is complete. A `Yes` or `No` from the resolver is never wrong; a case it cannot decide is a build-time error with a reason, which the developer can resolve with `@Typed`, a qualifier or a more specific type.

### 5.4 Algorithm and caching

As in Weld (E-C5): bean types are indexed by the class symbol of each type (`Type.classSymbol`); a required type looks up the candidates of its class symbol, checks arguments (5.1), filters by qualifiers, then applies alternative and priority selection (S §5.2.2), in which a producer declared by an alternative bean counts as an alternative, with its own priority or else its bean's. Results are cached per (required type, qualifier set); the cache is built during validation, so that every injection point is resolved once at bootstrap, and programmatic lookups through `Instance` hit the cache after their first call. Types are interned by the registry (Refl. 6.7), so most comparisons are reference checks.

---

## 6. Injection, lifecycle and programmatic lookup

### 6.1 Constructor injection

Every parameter of the bean constructor is an injection point, in every parameter clause, `using` clauses included **[V]** (E-C1, P4: `Regular(repo, gateway)Using(clock)`, and `clock` resolved to a `given` producer, P6). Qualifiers are written on the parameter (`@Premium gateway: PaymentGateway`), where Reflection records them with site `ConstructorParameter` **[V]** (P4). The container calls `Constructor.newInstance` with the resolved arguments; the generated dispatcher calls `new` (Refl. 10.1).

* **Defaults.** A parameter with a default value is still an injection point, and an unsatisfied one is a deployment problem like any other: it does not fall back to its default (Q-C10, owner, E-C7) **[D]**. Optional dependencies are written as `Instance[T]`.
* **By-name parameters** (`repo: => Repo`): Reflection passes a `Function0` (Refl. 10.3); injecting a thunk that resolves on each evaluation would be a Scala-shaped `Provider`, but it re-resolves (and for `@Dependent` re-creates) on every access. Reported as a definition error in 1.0, with the hint to use `Provider[T]` **[D]**; an experimental form may follow **[E]**.

### 6.2 Field and property injection

`@Inject var audit: AuditLog = uninitialized` (`scala.compiletime.uninitialized`). Reflection records the annotation with site `Field` and writes the property through its setter **[V]** (E-C1, P4, P6). A `val` cannot be injected (definition error, as CDI's final fields, S §3.6). A `private var` is injected through `derives PrivateAccess` (Refl. ADR-027) **[V]** for private `var`s in Reflection's own tests (Refl. E-31); without the opt-in the member is not described and the container reports why (C1xx naming `derives PrivateAccess`).

### 6.3 Initializer methods

`@Inject def init(a: A, b: B): Unit`: non-abstract, non-generic, called after field injection, superclass first (S §3.7, §5.5.2), through the dispatcher.

### 6.4 Order of a managed bean's creation

As S §5.5.1 and §5.5.2: `@AroundConstruct` interceptors around the constructor; constructor; fields and initializer methods of each class from the root superclass down; `@PostConstruct` of each class after all injection of that class and its superclasses, with lifecycle interceptors around it; then the instance is published to its context.

### 6.5 Programmatic lookup

`Instance[T]` and `Provider[T]` as S §5.6, with Scala types (11.3): `get`, `select(qualifiers*)`, `select[U <: T]` with a `TypeToken` (two methods, E-C9), iteration through `iterator` and `foreach`, `isUnsatisfied`, `isAmbiguous`, `isResolvable`, `destroy`, `handle` and `handles` (lazy handles, `Handle.close()` destroys a dependent instance). `Instance` is deliberately not a Scala collection: `Iterable.toString` iterates, so logging an `Instance` would create every bean it can resolve. A raw `Instance` cannot be written in Scala, so CDI's definition error for it disappears. `@Dependent` instances obtained through an `Instance` are dependents of that `Instance` and live until `destroy`, their handle's `close` or the destruction of the bean that holds the `Instance` (S §6.4.1); a loop over `get` keeps them, as in CDI. `CDI.current` is kept for code outside the container's reach; its use from inside beans is discouraged, as in CDI. `Unmanaged[T]` (CDI's `jakarta.enterprise.inject.spi.Unmanaged`) creates, injects, calls the callbacks of and destroys an instance of a described class that is not a bean, for integration code that owns its objects.

### 6.6 `InjectionPoint`

The built-in `@Dependent` bean (S §5.5.7), with Scala types: `tpe: Type`, `qualifiers: Set[Annotation]`, `bean: Option[Bean[?]]`, `member: Option[Member]` (Reflection's, never `java.lang.reflect.Member`), `annotated: Option[AnnotatedElement]`, `isDelegate: Boolean`. `isTransient` is dropped with passivation (11.4).

* **Through `Instance.get`:** the injection point of the `Instance`, with the required type and qualifiers of the `select` (S §5.5.7).
* **Without any injection point** (`SeContainer.select`, `CDI.current`, a `@Dependent` bean instantiated to receive an observer call): `bean`, `member` and `annotated` are `None` **[D]**. CDI 4.1 leaves this case undefined; CDI 5.0 defines one (E-C4), which Q-C11 can adopt.
* A bean of another scope than `@Dependent` that injects `InjectionPoint` is a definition error (S §5.5.7).

### 6.7 Producers and disposers

* **Where.** On classes: non-static members of a bean, called on its contextual instance. On objects: the Scala equivalent of static producers. A `def` with parameters is a producer method; a `val`, a parameterless `def`, a `lazy val` and a `given` are producer properties, CDI's producer fields **[V]** (E-C1, P5: `@Produces given java.time.Clock` is a property `given_Clock` of kind `LazyVal`, its annotation with site `Field`; `@Produces @Named("greeting") def greeting(clock: Clock): String` a method whose parameter is an injection point, resolved in P6).
* **Interception.** The container's calls of producers, disposers and observers are business method invocations and are intercepted by the bean's interceptors (S §7.2); the container runs the chain around the dispatcher call itself, so no proxy and no trait are needed (9.3).
* **Givens** (Q-C8, owner, E-C7) **[D]**: a `given` is a bean only when it carries `@Produces`. CDI does not perform given resolution and does not turn every `given` into a bean: givens are scoped by imports, beans are global to a deployment, and silently promoting one into the other would surprise both sides.
* **Rules** as S §3.2 to §3.4: no wildcard in the result type; a type parameter in the result type requires `@Dependent`; a `null` result is allowed only for `@Dependent` and raises `IllegalProductException` otherwise; interceptor bindings on a producer do not apply to the product (S §8.3; `InterceptionFactory` in 9.6).
* **Disposers:** a method with one `@Disposes` parameter, other parameters injection points, in the same class as the producer (S §3.4).

### 6.8 Lifecycle callbacks and destruction

`@PostConstruct` and `@PreDestroy` on methods of any visibility (private ones through `derives PrivateAccess`), at most one each per class (Interceptors 2.2 §2.7). Dependent objects are destroyed with their parent, after its `@PreDestroy` (S §6.4.2); dependents injected into observer or disposer parameters are destroyed at the end of that call. A `CreationalContext` per contextual instance tracks its dependents, as in Weld (E-C5). CDI 5.0's `@AutoClose` (destroy calls `close()` on an `AutoCloseable` product) is a candidate for early adoption **[Q-C11]**.

### 6.9 Circular dependencies

As CDI (S ch. 5 intro): a cycle in which every bean is pseudo-scoped is a deployment problem, reported at build time with the cycle (C2xx); a cycle through at least one normal-scoped bean is legal, because the client proxy defers resolution (7.2, phase C2). Before phase C2 every cycle is a deployment problem. Edges through `Instance[T]` and `Provider[T]` are not cycle edges: they resolve when called.

---

## 7. Contexts and scopes

### 7.1 Pseudo-scopes without proxies

`@Dependent` and `@Singleton` beans are injected as direct references: no proxy, no trait requirement, nothing beyond Reflection's phases 1 to 3 (E-C1, E-C3). A `@Singleton` instance is created on first injection or lookup and destroyed at shutdown. This is the default a Scala developer should reach for, and the AP0 of section 17 is built on it.

### 7.2 Normal scopes through Reflection's generated proxies

**Decision [D] ADR-C05**, revised on 2026-12-03. Draft 0.1 followed Reflection's ADR-023 and the owner's rule of 2026-12-01: JDK interface proxies over the bean's traits. On 2026-12-03 the owner decided that Reflection generates its proxies at build time as Scala source, for traits and classes, so that every platform has the same mechanism (E-C7); the runtime contracts (`ProxyFactory`, `TargetSource`, `Interceptor`, `InvocationContext`, `ObjectMethods`) and the request annotations (`@proxied`, `@proxiedResult`, `@proxiedParameter`, `@proxied(optional = true)`, `reflectionProxyShapes`) stay with their semantics. A client proxy is a Reflection proxy for the bean's type, created through `ProxyFactory` (RR-1), with:

* **shape:** the minimal set of proxyable traits the bean class implements, or the bean class itself where Reflection can generate a proxy for it (the same for a producer's result type, RR-3), in canonical order (Refl. 11.4); requested at build time by `@proxied` on CDI's `@NormalScope` meta-annotation (RR-2). Whether a class or its traits are preferred when both are possible follows Reflection's design **[A]** A-C10;
* **target source:** `context.get(bean, creationalContext)` of the bean's scope, resolved once per invocation, on the calling thread (Refl. 11.2, 11.5); an inactive context raises `ContextNotActiveException`, as in CDI. A client proxy therefore always delegates to a separate target, whatever form Reflection chooses for interception proxies (RR-27);
* **interceptors:** none on the client proxy itself; the contextual instance of an intercepted or decorated bean is its interception proxy (9.1), so a call through the client proxy passes two proxies;
* **object methods:** `toString` delegated to the instance and `equals` and `hashCode` by proxy identity: CDI defines only `toString` on a client proxy (S §5.4.1). The mixed policy is requirement RR-18, met for JDK proxies as `ObjectMethods.TargetToString` (Refl. 11.9).

One client proxy per bean, shared by every injection point, as Weld does (E-C5).

**Legal injection point types of a normal-scoped bean:** the types its registered proxy implements: the traits of its shape and their base traits, `Any`/`AnyRef`, and, where Reflection generates a proxy for the class, the class and its superclasses. Which classes those are is Reflection's design, not settled on 2026-12-03 (Q-C14): a final class cannot be subclassed, and a class whose primary constructor takes dependencies, the normal Scala bean (ADR-C16), cannot be subclassed safely without a rule for that constructor (RR-26). CDI's rule does not wait for it: an injection point whose type the bean's registered proxy does not implement (`repo: JpaUserRepository` when only the trait is proxied) is deployment problem C2xx "unproxyable", naming the bean, the type and the alternatives: inject a trait, make the bean `@Singleton`, or make the class proxyable. This is CDI's unproxyable rule (S §3.10: final classes, final methods, no usable constructor) in the form Reflection's generated proxies give it **[A]** A-C10. A final class and a case class stay normal-scoped behind a trait. Sealed traits stay unproxyable (Refl. 11.4), as sealed types do in CDI (S §3.10).

**Normal-scoped beans that are never injected need no shape.** An `@ApplicationScoped` class without a trait that only observes `Startup` is legal, as in CDI, where an unproxyable type is a problem only for an injection point that resolves to the bean (S §3.10). Reflection reports a class that requests a shape without having a proxyable trait (Refl. 11.5); `@proxied(optional = true)`, built in Reflection's phase-5 follow-up, makes such a request optional and leaves the judgement to CDI (RR-21, Refl. 11.9), which the generated proxies are meant to keep.

Cost: 7 to 11 ns per call on HotSpot and 10 ns in a native image for Reflection's JDK proxy without interceptors (Refl. 11.8, E-22), plus the context lookup. A generated proxy calls the target directly and is expected to cost less; it is measured when it exists **[A]**.

### 7.3 Context SPI

`Context` and `AlterableContext` as S §6.2 (`scope`, `get(contextual, creationalContext)`, `get(contextual): Option[T]`, `isActive`, `destroy`). Built-in contexts: application (one store per container), request (a store per activation), session (a store supplied by the web integration, phase C4), singleton and dependent. Custom contexts are registered by extensions (`AfterBeanDiscovery.addContext`, 10.3). The context-management API that Weld adds for integrators (bound contexts with a caller-supplied store, E-C5) is the model for the request and session contexts.

### 7.4 Context activation

`RequestContextController` (`activate`, `deactivate`; a `@Dependent` built-in bean, S §6.5.2.1) needs no proxy and comes with the request context. `@ActivateRequestContext` is an interceptor binding at priority `PLATFORM_BEFORE + 100` (S §6.5.2.1) and needs interception (phase C2). The container activates the request context while it notifies asynchronous observers and during `@PostConstruct` (S §6.6.1).

### 7.5 Concurrency and asynchronous code

* **No transaction semantics.** Contexts know nothing of transactions; transactional observers come from Scala EE Transaction through an SPI (8.4).
* **Thread safety.** Application and singleton contexts create each instance once under concurrent first access (one creation per bean, published safely), as Reflection's registry does (Refl. 9.7).
* **Which context is active** is held per thread by an internal seam, and propagated explicitly: `Contexts.snapshot()` captures the active request (and session) context; `snapshot.run(body)` and an `ExecutionContext` wrapper (`Contexts.propagating(ec)`) re-activate them on another thread, so that a `Future` callback can use request-scoped beans. A client proxy resolves its target when it is called, so a proxy captured in a closure and called on a thread without a propagated context raises `ContextNotActiveException`, as Weld's do. The mechanism behind the seam, `ThreadLocal` or `ScopedValue` (final in JDK 25 and not inherited by threads started inside the scope **[V]**, E-C2), is open **[Q-C4]**.
* **Interception and asynchronous results**: Reflection's chain sees the call that creates a `Future` and can act on its completion (Refl. 11.5, E-22).
* **Effect systems** (cats-effect, ZIO) need their own propagation (`IOLocal`, `FiberRef`); integration modules after 1.0.
* **Shared request state.** After propagation several threads use the same request store, so request-scoped beans used that way must be thread-safe, as in Weld (E-C5). When the request ends while a propagated task still runs, the store is destroyed and the task's next call through a client proxy raises `ContextNotActiveException`; destruction does not wait for propagated tasks **[D]**.
* **Creation and locks.** An instance of an application-scoped or singleton bean is created once, under a lock per bean. Creating it may create its dependencies, but only along pseudo-scoped edges, which are acyclic (6.9); normal-scoped dependencies are client proxies that create nothing when injected. Locks are therefore taken in dependency order and cannot wait on each other in a cycle **[D]**.

### 7.6 Session, conversation and passivation

* **Session scope** needs a store per HTTP session: an SPI that the web module of Scala EE implements, with the store's lifecycle defined by the platform, as Jakarta EE 11 moved it there (E-C4: P §13.4.3.2). Phase C4 **[Q-C1]**.
* **Conversation scope** belongs to JSF-style page flows (S §17.6, P §13.4.3.4). Recommended: not in 1.0 **[Q-C1]**.
* **Passivation** (S §17.5) means serializing contextual instances and client proxies with Java serialization, which Reflection's ADR-007 forbids in framework code and which a closed world does not need: session replication is an infrastructure concern. Passivation and its validation rules are dropped; `@SessionScoped` beans need not be serializable **[D]** (11.4).

---

## 8. Events and observers

### 8.1 Event types and observer resolution

* **Event types** (S §9.1): the runtime class of the event and all its supertypes, `baseTypes` of `Reflection.ofInstance(event)` **[D]**; E-C1 verifies the lookup of the runtime class and delivery by exact type (P6: an `OrderPlaced` delivered to `onOrder(@Observes event: OrderPlaced)`), not yet the supertypes. The type of `Event[T]` fills in type arguments the runtime class cannot carry (`Event[List[User]]`, S §9.2.3); a type variable that stays unresolved raises `IllegalArgumentException` (S §9.3).
* **Runtime classes without descriptor** (a `String`, a JDK type, a class outside the discovery scope) **[D]**: the event types are the specified type of the `Event` and its supertypes as far as skeletons reach (RR-8); in addition, observers whose observed type has no type arguments are matched by the run-time class of their event parameter (`Parameter.runtimeClass.isInstance(event)`, Refl. 6.9), which is exact for such types. Observers of parameterized types are matched through the specified type only.
* **Qualifiers** on the `Event` injection point and through `select`; every event has `@Any` (S §9.1).
* **Observer methods**: a method with one parameter annotated `@Observes` or `@ObservesAsync`, other parameters injection points (S §9.4). Reflection records the annotation with site `Parameter` **[V]** (E-C1, P4). The container's call of an observer is a business method invocation and is intercepted (S §7.2, 9.3); `EventMetadata` can be injected into it (S §9.4.3).
* **Resolution** (S §9.3): observed type assignable from an event type under the rules of 5.1 (with type variables in stage 2), observer qualifiers a subset of the event's, `@Default` observers only for unqualified events. Cached per (event type, qualifiers), as Weld does (E-C5).
* **Ordering** of synchronous observers by `@Priority` on the event parameter, smaller first, default `APPLICATION + 500` (S §9.5.2).
* **Conditional observers** (`notifyObserver = Reception.IfExists`, not on `@Dependent` beans, S §9.4.4); observers on `@Dependent` beans get a new instance per notification, destroyed afterwards.

### 8.2 Synchronous events

`event.fire(e)`: observers in order on the caller's thread; an exception aborts notification and propagates (checked exceptions do not exist in Scala's types, so CDI's wrapping in `ObserverException` for checked exceptions applies only to Java-declared ones and is otherwise moot).

### 8.3 Asynchronous events

* `event.fireAsync(e): Future[U]` instead of `CompletionStage[U]`; `NotificationOptions` carries an `ExecutionContext` instead of an `Executor` **[D]** (11.3). The default executor on the JVM runs on virtual threads; on Scala.js the JavaScript event loop.
* Failures: the future fails with an `ObserverException` that carries every observer's exception as suppressed, as CDI's `CompletionException` does (S §9.5.1).
* The request context is active during notification (S §6.6.1).

### 8.4 Container lifecycle events and transactional observers

* `Startup` and `Shutdown` (S §9.6, added in 4.0) and the context lifecycle events `@Initialized(classOf[RequestScoped])`, `@BeforeDestroyed`, `@Destroyed` (S §6.6.1, §6.6.2).
* **Transactional observers** (`during = TransactionPhase.AfterSuccess` …) are part of CDI Lite (S §9.4.5) but need a transaction manager. `Observes` keeps the member `during: TransactionPhase` from 1.0, because a member cannot be added to an annotation class later without breaking its uses. Without a transaction manager the specification's own rule applies: "If no transaction is in progress when the event is fired, they are notified at the same time as other observers" (S §9.4.5). Scala EE Transaction will contribute the deferral through a container SPI (a wrapper of the observer method that registers the notification with the transaction); Weld, too, leaves it to its environment, its own notifier having no transaction support (E-C5) **[D]** ADR-C10.

---

## 9. Interceptors and decorators

### 9.1 Interceptor bindings and interceptors

Declared as in CDI (S §8, Interceptors 2.2):

```scala
@InterceptorBinding @Inherited
final class Logged extends scala.annotation.StaticAnnotation

@Interceptor @Logged @Priority(Interceptor.Priority.Application)
class LoggingInterceptor(log: Logger):
  @AroundInvoke def around(ctx: InvocationContext): Any =
    log.info("enter " + ctx.member.name)
    ctx.proceed()
```

* **Enablement and order** by `@Priority` only; the ranges of Interceptors 2.2 §5.2.1 (`PlatformBefore` 0, `LibraryBefore` 1000, `Application` 2000, `LibraryAfter` 3000, `PlatformAfter` 4000), smaller first. `beans.xml` enablement and `@Interceptors(classOf[...])` lists are dropped (11.4).
* **The interceptor method** keeps CDI's form: a method annotated `@AroundInvoke` taking an `InvocationContext` and returning `Any`, checked at build time (C1xx), called through the dispatcher. A trait (`def aroundInvoke(ctx)`) would be the more Scala-like contract; the annotation is kept because it is what a Java EE developer looks for, and because one interceptor class may also declare `@AroundConstruct`, `@PostConstruct` and `@PreDestroy` methods **[D]** ADR-C08.
* **Interceptors are `@Dependent` objects of the intercepted instance** (S §8.2, §6.4.1). **Decision [D] ADR-C17**, Weld's structure (E-C5) built from Reflection's proxies: every contextual instance of an intercepted or decorated bean gets its own *interception proxy*, a Reflection proxy over the bean's shape with that instance as its fixed target, whose interceptor and decorator instances live in the instance's `CreationalContext`; the `@AroundConstruct` interceptor instances, created before the target, are the same objects. The interception proxy is what the context stores and what pseudo-scoped injection points receive; the client proxy of a normal-scoped bean resolves to it (7.2). This works with any `Context` implementation, because a context stores one object per bean, and needs no lookup by target identity. Its cost is a second proxy hop for calls through a client proxy **[A]** A-C8. With Reflection's generated proxies (2026-12-03) the interception proxy may become the instance itself, a generated subclass as in Weld; the per-instance proxy and the instance are then one object and the client proxy stays separate (RR-27). ADR-C17 is revisited when Reflection's design is settled.
* **`@Nonbinding`** members are ignored in binding resolution (S §8.4).

### 9.2 How the chain runs

```text
caller ─▶ client proxy (normal scope only; TargetSource = the context's contextual instance)
           ─▶ interception proxy of that instance (fixed target; created with the instance, ADR-C17)
                ├─ interceptors: for the called trait member, the CDI interceptors bound to the overriding member of
                │  the bean class and to the class, each adapted to Reflection's Interceptor
                │     adapter.aroundInvoke(rctx) = interceptorInstance.@AroundInvoke(cdiContext(rctx))  (dispatcher call)
                └─ last element: the first decorator that implements the member (9.4), called instead of proceed;
                   without decorators, proceed: the bean's method through the generated dispatcher
```

* **Which bindings apply.** Reflection hands the member the proxy was called through (`InvocationContext.member`, Refl. 11.6): a trait member, or with a class proxy a member of the class. The container maps it at bootstrap to the bean class's member that overrides it (Reflection's `Method.overridden`, Refl. 7.3) and takes the bindings declared on that member and on the class (4.8), so a binding is written where a Java EE developer writes it: on the bean class or its methods.
* **Pseudo-scoped beans** that are intercepted or decorated get the interception proxy alone; their injection points must therefore have a type the proxy implements (7.2; C2xx otherwise).
* **Container-invoked business methods** (producers, disposers, observers) and lifecycle callbacks do not pass a proxy: the container runs the same chain around its own dispatcher call (9.3).
* **`InvocationContext`** (11.3): `target`, `member: Option[Member]` (Reflection's `Member` instead of `java.lang.reflect.Method`; `None` for `@AroundConstruct` and for a lifecycle callback when the target class declares none, where Jakarta returns `null`), `parameters`, `proceed()`, `proceedWith(parameters)`, `contextData`, `interceptorBindings`; for `@AroundConstruct` the `constructor`. `getTimer` (EJB timers) is dropped.

### 9.3 Interception without proxies: lifecycle callbacks and container-invoked methods

`@AroundConstruct`, `@PostConstruct` and `@PreDestroy` methods of interceptor classes are run by the container itself around the constructor and the callbacks of a bean with matching class-level bindings. The same holds for the business methods the container calls itself: "Invocations of producer, disposer and observer methods by the container are business method invocations and are intercepted by method interceptors" (S §7.2), and the container runs the bean's chain around its dispatcher call. **As built in phase C1 M2 [V]** (E-C17): an interceptor is a `@Dependent` managed bean with its own injection points; every intercepted instance gets one instance of each interceptor its chains need, created before the target (for `@AroundConstruct`), held in its creational context and found by the target's identity when a producer, disposer or observer of it is called; `proceed()` of `@AroundConstruct` creates the target, which `target` then shows; `@PostConstruct` and `@PreDestroy` of the interceptors run before the target's own callbacks; a producer property is no method call and is not intercepted. A binding on a method the container does not call is a definition error until phase C2 adds proxies (C125); a class-level binding that resolves to an `@AroundInvoke` interceptor is a warning (C303), because application calls are not intercepted yet. No proxy is involved, so all of this works for every bean, class-typed ones included, and on Scala.js **[D]**.

### 9.4 Decorators

CDI Full (S ch. 20) **[Q-C1]**, recommended for 1.0, phase C3:

* **Declaration** as CDI: `@Decorator`, one `@Delegate` injection point, decorated types are the decorator's traits (S §20.1). The `@Delegate` injection point is a constructor parameter of a trait type, a stable path, which `export` needs (E-C2) **[D]**.
* **No abstract decorators [D] ADR-C09.** CDI lets a decorator be abstract and generates the forwarding methods (S §20.1.3). Draft 0.1 had no subclass generation; since 2026-12-03 Reflection's generated class proxies could complete abstract decorators, but they stay dropped under the legacy rule (11.4) unless the owner brings them back (Q-C1). Scala's `export` does it in the source: a concrete decorator overrides what it decorates and forwards the rest with `export delegate.{bye, name}` **[V]** (E-C2: an export clause implements the trait's abstract members).
* **Mechanism [D] ADR-C09.** Decoration routes per member (S §20.4): a call goes to the first decorator of the instance that implements the called member, and that decorator's call on its delegate goes to the next decorator that implements the member, else to the bean. Plain object composition cannot do this once a bean has two traits or two decorators with different decorated types, and Reflection's target source has no member argument (Refl. 11.2). Therefore: (1) the last element of the interception proxy's chain (9.2) calls the first decorator that implements the member, through the dispatcher, instead of `proceed`; (2) each decorator's `@Delegate` is a target-less Reflection proxy over the delegate type (`newTargetless`, Refl. 11.6) whose handler routes each member to the next decorator that implements it, or to the bean instance. Decorators are `@Dependent` objects of the decorated instance and live in its `CreationalContext`, like its interceptors (ADR-C17). The delegate proxies need registered shapes for the delegate types, requested by `@Delegate` on a constructor parameter (RR-22; met for JDK proxies as `@proxiedParameter`, Refl. 11.9). Interceptors run before decorators (S §20.2).

### 9.5 What interception cannot do, and how a developer learns it at build time

| Case | Behaviour | Build-time report |
|---|---|---|
| A binding on a method the bean's proxy does not implement (with a trait proxy a class-only method; with a class proxy a final or private one) and that the container does not call itself | Not reachable through the proxy (Refl. 11.5) | Definition error C1xx naming the method and the bean's traits; producer, disposer and observer methods and lifecycle callbacks are intercepted by the container (9.3) and are not affected |
| A binding on a private method | Not reachable | Definition error, as ArC does (E-C6) |
| Self-invocation (`this.m()` inside the bean) | Not intercepted. With a proxy that delegates to a separate target the target calls itself (Refl. 11.5, E-22); with a generated subclass that is the instance, the call passes the override, and CDI suppresses interception while a call of the same instance is in progress, as Weld does (Q-C15, RR-27). CDI 4.1 does not settle the question (E-C4: S §7.2 implies no interception, §18.1 leaves it open). Weld does not intercept it either: its generated subclass suppresses interception while a call is in progress (`InterceptionDecorationContext`, E-C5); ArC intercepts it as a documented non-standard feature, Spring's JDK-proxy mode does not (E-C6). The behaviour matches Weld's | Documented. A warning needs to see method bodies, which only the Reflection generator does: RR-19 (P3) |
| An intercepted bean injected through a type its proxy does not implement | No proxy of that type | Deployment problem C2xx (7.2) |
| Interception of `val`, `var` and parameterless `def` in a trait | Intercepted: they reach the chain as `Property` members (Refl. 11.5) | n/a |
| Checked exceptions of Java-declared methods without `@throws` on the trait | With JDK proxies wrapped in `UndeclaredThrowableException` (Refl. 11.5); a generated proxy calls the target in Scala source and passes every exception unchanged **[A]** | Reflection's generator warned for JDK proxies (Refl. R16) |
| `final` method in a trait | A JDK proxy implemented it as a JVM default method and ran the chain; a proxy generated as Scala source cannot override a `final` member, so it is not intercepted **[A]** | A binding on it is a definition error C1xx |

### 9.6 `InterceptionFactory`

S §23.8 (CDI Full): interception of a producer's product. It is a Reflection proxy for the product's type with a fixed target, which Reflection can create when the shape is registered (RR-3 covers producers that carry bindings). Phase C3.

---

## 10. Portable extensions and the `BeanManager`

### 10.1 The extension model

**Decision [D] ADR-C15:** Weld's model, CDI's portable extensions (S ch. 23), executed during bootstrap, which runs at run time and, for validation, at build time (3.4).

* **Discovery:** an extension is a described class or object that implements `com.anjunar.scalaee.cdi.spi.Extension`, found by `registry.subtypesOf[Extension]`; CDI's `META-INF/services` registration is not needed in a closed world **[D]**. One instance per container (S §23.6); not a bean itself, but injectable as an `@ApplicationScoped` bean as in CDI. Its one instance is injected directly, without a client proxy: it lives exactly as long as the container, so a proxy would add nothing, and AP0 has none **[D]** (as built in AP0, E-C10). With `SeContainerInitializer.disableDiscovery()` only the extensions given to the initializer are used, as in Weld SE, whose `Weld.getExtensions()` loads `ServiceLoader` extensions only `if (discoveryEnabled)` **[V]** (E-C16; AP0 had assumed the opposite).
* **Observer methods** of extensions observe the container lifecycle events (S §24.2 order): `BeforeBeanDiscovery`, `ProcessAnnotatedType[T]` (with `@WithAnnotations`), `AfterTypeDiscovery`, `ProcessInjectionPoint`, `ProcessInjectionTarget`, `ProcessBeanAttributes`, `ProcessBean` (and `ProcessManagedBean`, `ProcessProducerMethod`, `ProcessProducerField`, `ProcessSyntheticBean`), `ProcessProducer`, `ProcessObserverMethod`, `AfterBeanDiscovery`, `AfterDeploymentValidation`, `BeforeShutdown`. The event types carry Scala types (11.3). **As built in phase C1 M3a and M3b [V]** (E-C18, E-C19): all of them, in the order of S §24.4.4 per bean: the class's `ProcessInjectionPoint` events, `ProcessInjectionTarget` (managed beans and interceptors; a Scala `object` has no injection target, the JVM initialises it, 4.1), `ProcessBeanAttributes`, the subtype of `ProcessBean`; then for each producer its `ProcessInjectionPoint` events, `ProcessProducer`, `ProcessBeanAttributes` and `ProcessProducerMethod` or `ProcessProducerField`; for each disposer its `ProcessInjectionPoint` events; for each observer method its `ProcessInjectionPoint` events and `ProcessObserverMethod`. A vetoed managed bean takes its producers, disposers and observers with it. The extensions' own observer methods get `ProcessObserverMethod` after the beans', synthetic beans `ProcessSyntheticBean` and synthetic observers `ProcessObserverMethod` after `AfterBeanDiscovery`. An event is built only when some extension observes its class (E-C14), and its type arguments are matched as for any observer: `ProcessInjectionPoint[NeedsGreeting, String]` sees only that bean class and that required type; an observer of `ProcessBean[T]` sees every subtype, which the container passes as the event's supertype, because the event classes are not described under `reflectionScope := Annotated` (12.3). **Decision [D]:** `ProcessProducerMethod[T, X]` and `ProcessProducerField[T, X]` are `ProcessBean[T]`, where Jakarta's are `ProcessBean<X>` with `X` the declaring class although `getBean()` is the producer; in Scala the bean is then a `Bean[T]`, which is its type.
* **Injection targets and producers [V]** (E-C19). A managed bean creates and destroys its instances through its `InjectionTarget` (`produce`, `inject`, `postConstruct`; `preDestroy`, `dispose`), a producer through its `Producer` (S §23.2); `ProcessInjectionTarget` and `ProcessProducer` (`setProducer`, `configureProducer` with `produceWith` and `disposeWith`) wrap or replace them. The container's own target builds the instance's interceptors in `produce` (ADR-C17) and runs the lifecycle chains only for an instance that has them, so that a replaced `produce` that makes the instance itself gets plain callbacks; the registry of interceptor instances is cleared by the bean, not by the target. The injection point an instance receives (S §5.5.7) travels with its creational context, not in a thread-local, so a wrapping target still passes it on.
* **Determinism.** Because the same extensions run in the build-time validation, they must not depend on the environment beyond the class path and system properties the build passes. The documentation says so; strict validation bootstraps twice and compares the deployment.
* **Order.** Observers of one lifecycle event run by `@Priority` (default `APPLICATION + 500`, as for other observers), then by the `SymbolId` of extension and method, so that the order never depends on discovery order **[D]**.
* **Extensions and proxy shapes [D] ADR-C15.** Reflection's generator registers proxy shapes at build time (Refl. 11.4) and never sees what an extension changes at bootstrap: a normal scope or a binding added in `ProcessAnnotatedType`, a normal-scoped synthetic bean, a binding type added with `addInterceptorBinding`. The closed world is kept: such a bean works only if its shape is registered, and `cdiValidate`, which runs the extensions, reports every missing shape with the exact `cdiProxyShapes` line that registers it (12.4). At run time a missing shape is a deployment problem, never a silent fallback. The container needs Reflection to say whether an interface set is a registered shape (RR-1, RR-4).

### 10.2 Annotated types over descriptors

CDI's `AnnotatedType` is the view of a class that extensions read and change. Scala EE CDI builds it, as Weld builds its own annotated types (E-C5), from the Reflection descriptor plus an overlay of annotations added or removed by `ProcessAnnotatedType.configureAnnotatedType()`. The container reads every annotation through this view, never from the descriptor directly. An annotation an extension adds is a Scala annotation instance; its structural members come from its class's descriptor **[A]** A-C7. `AnnotatedType`s added in `BeforeBeanDiscovery` or `AfterTypeDiscovery` must name described classes: an extension cannot make an undescribed class a bean, which is the closed world (Refl. G2).

**As built in phase C1 M3a [V]** (E-C18). The overlay holds, per annotated type, the type-level annotations as a whole (CDI's inherited ones included, 4.8: the configurator starts from what the container would read and replaces it), the annotations of each member by its `SymbolId`, and those of each parameter by member and position. A member inherited from a superclass is changed for the annotated type that is configured only, as in Weld. Every read of the bootstrap goes through it: scopes, qualifiers, stereotypes, `@Inject`, `@Produces`, `@Disposes`, `@Observes`, callbacks and interceptor bindings; without a change the view is the descriptor itself, so a deployment without extensions pays nothing (E-C18). A type whose type-level annotations an extension replaced stays a bean as discovered, even without a bean-defining annotation left (the extension decided; to remove it, it vetoes). `BeforeBeanDiscovery.addAnnotatedType` adds a described class as a bean without a bean-defining annotation, like a class named to `SeContainerInitializer`; a class that cannot be a bean is C199. `@WithAnnotations` is matched on the type, every member and every parameter, written or as a meta-annotation of an annotation there (S §11.5.6); on any other lifecycle event it is C192. `addQualifier`, `addScope`, `addStereotype` (with the annotations the stereotype declares, as instances) and `addInterceptorBinding` make the annotation model report the meta-annotation the class lacks. Annotation instances in configurators are read through their class's descriptor, which verifies A-C7 for instances of qualifiers, `@Inject` and `@Named` (E-C18).

### 10.3 Synthetic beans, observers and contexts

`AfterBeanDiscovery.addBean()` with a configurator (`types`, `qualifiers`, `scope`, `createWith(ctx => …)`, `destroyWith`), `addObserverMethod()`, `addContext(context)`. Because extensions run at run time, the creation callback is a Scala function, not a class named for later instantiation as CDI Lite's `SyntheticBeanCreator` must be (E-C4: S §12.5) **[D]**.

**As built in phase C1 M3a [V]** (E-C18). `addObserverMethod()` returns the same `ObserverMethodConfigurator` that `ProcessObserverMethod.configureObserverMethod()` returns for a declared observer (`observedType`, qualifiers, priority, `async`, `reception`, `beanClass`, `notifyWith`); a synthetic observer without `observedType` or `notifyWith` is C199, and `notifyWith` on a declared observer replaces its method call. `addContext` registers the context of a pseudo-scope: a scope that already has a context or an annotation that is no scope is C199, the context of a normal scope C190 until phase C2 brings client proxies. Beans of that scope are created and found through the extension's context; an inactive context gives `ContextNotActiveException` (S §6.5.1). The container does not destroy an extension's context at shutdown; that is the extension's (as in Weld).

### 10.4 `BeanManager`

The CDI 4.1 `BeanManager` and its Lite part `BeanContainer` (S §11.1, §23.3), with Scala types: `getBeans(tpe: Type, qualifiers*)`, `getBeans(name)`, `resolve`, `getReference`, `getInjectableReference`, `createCreationalContext`, `getContext`, `getContexts`, `getEvent`, `createInstance`, `resolveObserverMethods`, `resolveInterceptors`, `resolveDecorators`, `isQualifier`, `isScope`, `isNormalScope`, `isStereotype`, `isInterceptorBinding`, `isMatchingBean`, `isMatchingEvent` (4.1), `validate(injectionPoint)`, `getExtension[E]`, `createInjectionTarget` through `getInjectionTargetFactory`, and the invokers of CDI 4.1 (S ch. 10) mapped onto Reflection's dispatchers. The EL methods (`ELAwareBeanManager`, deprecated in 4.1 and removed in 5.0) are dropped.

**As built in phase C1 M3a [V]** (E-C18): the AP0 subset plus `resolveObserverMethods(event, qualifiers*)` (a `Seq` in notification order, synchronous before asynchronous), `resolveInterceptors(kind, bindings*)` (the enabled interceptors by priority; no binding or a non-binding annotation is `IllegalArgumentException`, S §11.3.13), `createAnnotatedType(descriptor)` (the type as extensions see it before any change), and `getContext` for the contexts extensions add. For an event whose class has no descriptor, `resolveObserverMethods` knows only its run-time class, so it finds declared observers of a type without arguments (8.1) but not synthetic ones, which have no event class; firing the event with its type through `Event[T]` finds both. **As built in M3b [V]** (E-C19): `getContexts(scope)` (S §11.1.12) and `getInjectionTargetFactory(annotatedType)` (S §23.3.13), whose factory builds the injection target of any described class, contextual or not, with the deployment's interceptors and its injection points resolved against the deployment, through a bootstrap of its own over the running container; `configure()` changes the annotations first. Because `configure()` can change the injection points, a definition error or an unresolvable dependency is an `IllegalArgumentException` from `createInjectionTarget`, not already from `getInjectionTargetFactory` as S §23.3.13 words it **[D]**. `getProducerFactory`, `createInjectionPoint` and the invokers of S ch. 10 are not built yet.

### 10.5 Build compatible extensions

CDI Lite's extension model (S ch. 12) was designed so that extensions can run at build time without the application's classes (E-C4: S §13). Scala EE CDI bootstraps at run time like Weld, which runs build compatible extensions by translating them into portable extensions (E-C4, E-C5). Supporting both models doubles the SPI; decision (Q-C7, owner, E-C7) **[D]**: portable extensions only. A build compatible extension is rewritten as a portable extension.

---

## 11. Public API: the CDI 4.1 API in Scala types

**Decision [D] ADR-C01** (owner, 2026-12-02, E-C7): Scala EE CDI takes over the CDI 4.1 API as far as it makes sense, with Scala types only, so that the API also compiles for Scala.js, and drops what is legacy. A Java EE developer finds the same names in the same roles; Jakarta API compatibility is not a goal (the platform rule of 2026-12-01).

### 11.1 Type mapping

| CDI 4.1 (Java) | Scala EE CDI | Reason |
|---|---|---|
| `java.lang.reflect.Type`, `TypeLiteral<T>` | `com.anjunar.scalaee.reflection.Type`, `TypeToken[T]` | Full Scala types, no erasure; works on Scala.js (Refl. 6.3, 7.1) |
| `java.lang.annotation.Annotation`, `AnnotationLiteral<A>` | Reflection's `Annotation` (structural), Scala annotation instances (`Named("x")`) | Scala annotations are classes with constructors; literals are a Java workaround |
| `java.lang.reflect.Member`, `Method`, `Constructor`, `Field` | Reflection's `Member`, `Method`, `Constructor`, `Property`, `Field` | No `java.lang.reflect` in the API (Refl. ADR-007, 13.3) |
| `Class<?>` in `Bean.getBeanClass` | `ClassDescriptor[?]` | Descriptor carries the Scala view |
| `Set<T>`, `List<T>`, `Iterator<T>`, `Stream<T>` | `Set`, `Seq`, `Iterable` | Scala collections |
| `CompletionStage<U>`, `Executor` | `Future[U]`, `ExecutionContext` | Scala's asynchronous types; on every platform |
| `null` for "absent" (`Context.get(contextual)`, `InjectionPoint.getBean()`) | `Option` | No nulls in the API (Refl. G1) |
| `Optional<T>` | `Option[T]` | |
| `@Target`, `@Retention`, `@Repeatable` meta-annotations | None: Scala annotations extend `StaticAnnotation`, are read from TASTy, may repeat (Refl. 8.5) | |
| Java enums `Reception`, `TransactionPhase` | Scala enums | Enum cases are annotation arguments in Reflection's subset (Refl. 8.6) |
| `jakarta.annotation.Priority` constants (`Interceptor.Priority.APPLICATION`) | `Interceptor.Priority.Application` in an `object`, `final val`s | Constant references fold to literals in annotation arguments (Refl. 8.6) |

### 11.2 Annotations

Packages follow Jakarta's, merged where the split is historical **[D]** ADR-C11: `com.anjunar.scalaee.cdi.inject` holds what `jakarta.inject` (JSR 330) and `jakarta.enterprise.inject` hold, because a Scala EE developer has no reason to know that two specifications once defined them; `com.anjunar.scalaee.cdi.context`, `.event`, `.interceptor`, `.decorator`, `.spi` and `.se` mirror their Jakarta counterparts. `Priority`, `PostConstruct` and `PreDestroy` come from Jakarta Annotations, which other Scala EE modules will need as well; they live in the family artifact `scala-ee-annotation`, package `com.anjunar.scalaee.annotation`, cross-built, a module of this repository until it moves out (Q-C12, owner, E-C7) **[D]**.

| Jakarta | Scala EE CDI | Note |
|---|---|---|
| `@Inject`, `@Named`, `@Qualifier`, `@Scope`, `@Singleton` | Same names in `cdi.inject` | `@Singleton` bean-defining (4.4) |
| `@Produces`, `@Disposes`, `@Default`, `@Alternative`, `@Typed`, `@Vetoed`, `@Stereotype` | Same | `@Typed(classOf[A], …)` (4.2) |
| `@Any` | `@Qualifiers.Any` in `cdi.inject` | Name clash with `scala.Any` (Q-C5, decided) |
| `@New`, `@Specializes`, `@Model` | Dropped | 11.4 |
| `@ApplicationScoped`, `@RequestScoped`, `@Dependent`, `@NormalScope` | Same, in `cdi.context` | `@NormalScope` without `passivating` |
| `@SessionScoped`, `@ConversationScoped` | **[Q-C1]** | |
| `@Initialized`, `@BeforeDestroyed`, `@Destroyed`, `@ActivateRequestContext` | Same | |
| `@Observes`, `@ObservesAsync` | Same, in `cdi.event` | `notifyObserver: Reception`, `during: TransactionPhase` (8.4) |
| `@Interceptor`, `@InterceptorBinding`, `@AroundInvoke`, `@AroundConstruct`, `@Nonbinding` | Same, in `cdi.interceptor` | `@AroundTimeout` dropped (EJB timers) |
| `@Interceptors`, `@ExcludeClassInterceptors`, `@ExcludeDefaultInterceptors` | Dropped | Pre-CDI interception (11.4) |
| `@Decorator`, `@Delegate` | Same, in `cdi.decorator` | |
| `@PostConstruct`, `@PreDestroy`, `@Priority` | Same names, in `com.anjunar.scalaee.annotation` (artifact `scala-ee-annotation`) | Q-C12, decided |
| `@WithAnnotations`, `@TransientReference` | `@WithAnnotations` kept; `@TransientReference` kept (destroys a dependent after a constructor or initializer call) | |
| — | `@Inherited` | CDI's own, for Scala annotation classes (4.8) |
| `@Reserve`, `@Eager`, `@AutoClose` (CDI 5.0) | **[Q-C11]** | |

Every CDI annotation class is a Scala class extending `StaticAnnotation` with `val` parameters and carries Reflection's `@reflect`, so the generator enforces the argument subset (Refl. 8.2) and the classes are discovery roots under `reflectionScope := Annotated` (12.3).

### 11.3 Interfaces and classes

```scala
// Type, TypeToken, SymbolId, Member, Constructor, AnnotatedElement, ClassDescriptor and Annotation (the structural
// view) are Scala EE Reflection's types. Qualifier *instances* passed to select are Scala annotations
// (scala.annotation.StaticAnnotation), e.g. Named("orders").

package com.anjunar.scalaee.cdi.inject

trait Provider[+T]:
  def get: T

trait Instance[T] extends Provider[T]:             // not a Scala collection (6.5)
  def select(qualifiers: scala.annotation.StaticAnnotation*): Instance[T]   // adds qualifiers, keeps the type (E-C9)
  def select[U <: T](using TypeToken[U]): Instance[U]                      // narrows the type; chains with the above
  def iterator: Iterator[T]
  def foreach[U](f: T => U): Unit
  def isUnsatisfied: Boolean
  def isAmbiguous: Boolean
  def isResolvable: Boolean
  def destroy(instance: T): Unit
  def handle: Instance.Handle[T]
  def handles: Iterator[Instance.Handle[T]]

object Instance:
  trait Handle[T] extends AutoCloseable:
    def get: T
    def bean: Bean[T]
    def destroy(): Unit

package com.anjunar.scalaee.cdi.event

trait Event[T]:
  def fire(event: T): Unit
  def fireAsync[U <: T](event: U, options: NotificationOptions = NotificationOptions.Default): Future[U]
  def select(qualifiers: scala.annotation.StaticAnnotation*): Event[T]
  def select[U <: T](using TypeToken[U]): Event[U]

final case class NotificationOptions(executionContext: Option[ExecutionContext], options: Map[String, Any])

package com.anjunar.scalaee.cdi.spi

trait InjectionPoint:
  def tpe: Type
  def qualifiers: Set[Annotation]
  def bean: Option[Bean[?]]
  def member: Option[Member]               // None without an injection point (6.6)
  def annotated: Option[AnnotatedElement]
  def isDelegate: Boolean

trait Contextual[T]:
  def create(context: CreationalContext[T]): T
  def destroy(instance: T, context: CreationalContext[T]): Unit

trait BeanAttributes[T]:
  def types: Set[Type]
  def qualifiers: Set[Annotation]
  def scope: SymbolId                    // the scope annotation class
  def name: Option[String]
  def stereotypes: Set[SymbolId]
  def isAlternative: Boolean

trait Bean[T] extends Contextual[T], BeanAttributes[T]:
  def beanClass: ClassDescriptor[?]
  def injectionPoints: Set[InjectionPoint]

trait Context:
  def scope: SymbolId
  def get[T](contextual: Contextual[T], creationalContext: CreationalContext[T]): T
  def get[T](contextual: Contextual[T]): Option[T]
  def isActive: Boolean

package com.anjunar.scalaee.cdi.interceptor

trait InvocationContext:
  def target: Option[Any]                // None in @AroundConstruct before proceed
  def member: Option[Member]             // a Method or Property; None for @AroundConstruct (E-C17)
  def constructor: Option[Constructor[?]] // @AroundConstruct only
  def parameters: Seq[Any]
  def proceed(): Any
  def proceedWith(parameters: Seq[Any]): Any
  def contextData: scala.collection.concurrent.Map[String, Any]
  def interceptorBindings: Set[Annotation]
```

The listing gives the shape, not the final signatures; `BeanManager`, the extension events and the configurators follow S §11 and §23 in the same manner. **State:** the AP0 subset is written in `scala-ee-cdi-api` and compiles against Reflection as published.

**Two `select` methods with different argument lists [V]** (E-C9). CDI's two forms, `select(qualifiers…)` and `select(type, qualifiers…)`, cannot be two Scala overloads with the same argument list: Scala 3.9 reports every call without a type argument as ambiguous. One polymorphic method `select[U <: T](qualifiers*)(using TypeToken[U])` is no way out either: when its result is used directly (`orders.select(Named("journal")).get.save(…)`), Scala infers `U = Nothing` for the inline `TypeToken` given, which the AP0 fixture showed (E-C9 parts 5 and 5b; draft 0.2 had briefly adopted it on parts 2 and 3, which all had an expected type). The API therefore has `select(qualifiers*)`, which adds qualifiers and keeps the type, and `select[U <: T]`, which narrows the type and takes no value arguments; they chain in either order: `container.select[Warehouse].select(Region("eu"))`, `container.select[OrderService].get`.

**No `null` in exception constructors [D].** Exceptions that take a cause do so through a secondary constructor (`def this(message, cause)`), not through a `cause: Throwable = null` default, which would put `null` into the API.

### 11.4 Legacy removed

The owner's rule of 2026-12-02: legacy of CDI is dropped (E-C7). Each row is a decision **[D]** ADR-C13 that the owner can veto.

| CDI feature | Why it is legacy here | Replacement |
|---|---|---|
| `beans.xml` (discovery modes, `<alternatives>`, `<interceptors>`, `<decorators>`, `<scan>`, `<trim>`) | Per-archive XML configuration of an open world; CDI 4.0 already made `annotated` the default (E-C4: S §24.1) | Annotations, `@Priority`, `@Vetoed`, extensions, sbt settings (12.4) |
| Discovery mode `all` | Every class a bean: needs scanning and defeats native-image dead-code elimination | Bean-defining annotations, `@Singleton` included (4.4) |
| Bean archives and their visibility rules (EAR, WAR) | Deployment units of application servers | One flat deployment per container (as ArC, E-C6) |
| `@New` | Removed in CDI 4.0 (E-C4) | `@Dependent` |
| `@Specializes` | Disabling a bean one cannot edit | `@Alternative @Priority`, `ProcessAnnotatedType.veto` (4.6) |
| Passivation, `PassivationCapable`, passivation-capable dependencies and their validation, serializable proxies | Java serialization (forbidden, Refl. ADR-007) | Session state is the web layer's concern (7.6) |
| Expression Language integration, `ELAwareBeanManager`, `@Model` | JSF/JSP; deprecated in 4.1, removed in 5.0 (E-C4) | `@Named` for lookup by name |
| `@Interceptors(classOf[...])`, `@ExcludeClassInterceptors`, `@ExcludeDefaultInterceptors`, default interceptors | Pre-CDI interception of Jakarta Interceptors | Interceptor bindings |
| `@AroundTimeout`, `InvocationContext.getTimer` | EJB timers | None |
| `AnnotationLiteral`, `TypeLiteral`, `NamedLiteral`, `Default.Literal` | Java workarounds | Annotation constructors, `TypeToken` |
| Abstract decorators | Need generated subclasses | `export` (9.4) |
| `Instance.stream()`, `Iterator` | Java collections | `Iterable` |
| `BeanManager.fireEvent`, `createInjectionTarget(AnnotatedType)` | Removed in 4.0 (E-C4) | `getEvent()`, `getInjectionTargetFactory` |
| `jakarta.inject` and `jakarta.enterprise.inject` as two packages | Two historical specifications | One package (11.2) |
| `SecurityManager` integration | Removed in 5.0 (E-C4); deprecated in Java | None |

Kept although old, because they still carry their weight: `@Named`, `InjectionPoint`, `BeanManager`, `CDI.current`, portable extensions, `Unmanaged` (injection into instances the container did not create, for integration code).

### 11.5 Java SE bootstrap

CDI's Java SE API (S §25) is how a Scala application starts a container, as Weld SE does (E-C5):

```scala
import com.anjunar.scalaee.cdi.se.SeContainerInitializer
import scala.util.Using

@main def run(): Unit =
  Using.resource(SeContainerInitializer().initialize()) { container =>
    container.select[OrderService].get.place(userId, 7)
  }
```

`SeContainer` extends `Instance[Any]` (a producer may produce a value of a primitive type) and `AutoCloseable` (S §25.2). The initializer's options that select classes, packages, extensions, interceptors and alternatives (S §25.1) are kept for tests and tools; they narrow what the registry offers, they never add an undescribed class.

### 11.6 Exceptions

`DefinitionException`, `DeploymentException` (with every problem found, each with its code), `UnsatisfiedResolutionException`, `AmbiguousResolutionException`, `UnproxyableResolutionException`, `ContextNotActiveException`, `IllegalProductException`, `CreationException`, `InjectionException`, `ObserverException`. Exceptions thrown by application code propagate unchanged (Refl. ADR-014).

---

## 12. Module architecture and build integration

### 12.1 Modules

| Module | Platforms | Depends on | Contains | Must not contain |
|---|---|---|---|---|
| `scala-ee-annotation` (Q-C12) | JVM; Scala.js and Scala Native from phase C1, as the API | `scala-ee-reflection-api`, for the build-time directives `@reflect` and `@notInherited` (4.8, 11.2) | `@Priority` with the constants of Interceptors 2.2 §5.2.1, `@PostConstruct`, `@PreDestroy`; the family's counterpart of Jakarta Annotations, a module of this repository until it moves to a repository of its own | Anything CDI-specific |
| `scala-ee-cdi-api` | JVM; Scala.js and Scala Native from the start of the build (`projectMatrix`), linked in a check (13.3) | `scala-ee-reflection-api`, `scala-ee-annotation` | The annotations of 11.2; `Instance`, `Provider`, `Handle`, `Event`, `InjectionPoint`, `BeanManager`, `Bean`, `Contextual`, `CreationalContext`, `Context`, the extension SPI and its events (section 10), `SeContainerInitializer` and `SeContainer` (the SE bootstrap of 11.5), the exceptions of 11.6; Reflection directives on the CDI annotation classes (`@reflect`, and `@proxied` from phase 5) | Any JVM-only type in a signature (`java.lang.reflect`, `CompletionStage`, `java.util.stream`); the container implementation |
| `scala-ee-cdi-runtime` | JVM first; the core without proxies is written to cross-compile (13.3) | `scala-ee-cdi-api`, `scala-ee-reflection-runtime` (run time) | Bootstrap, the extension event bus, bean definitions, resolver, validator, contexts, event notifier, `Instance` and `Event` implementations, interceptor and decorator chains; client proxies and interception through Reflection's `ProxyFactory`, on every platform once Reflection's generated proxies exist (the owner's decision of 2026-12-03; draft 0.1 planned a JVM-only source set for JDK proxies) | Generated code, `java.lang.reflect` beyond what Reflection's ADR-007 allows at the proxy boundary (the CDI runtime calls Reflection's proxy API, never `java.lang.reflect.Proxy` itself) |
| `scala-ee-cdi-validator` | JVM, build time only | `scala-ee-cdi-runtime` | The command-line entry point of the build-time validation run (3.4): bootstraps the container in validation mode over a class path, writes diagnostics, exits 0 or 1 | Anything an application loads at run time |
| `sbt-scala-ee-cdi` | sbt 2.1 metabuild | `sbt-scala-ee-reflection` | An `AutoPlugin` that `requires` Reflection's plugin, adds `scala-ee-cdi-api` (compile) and `scala-ee-cdi-runtime` (run time), sets Reflection's settings for CDI (12.3) and wires the validation task (12.4); built in phase C1 M4 with scripted tests (E-C20) | Container logic |
| `scala-ee-cdi-testkit` (phase C4) | JVM | `scala-ee-cdi-runtime` | A container per test with chosen beans, alternatives and mocks, in the spirit of Weld JUnit | n/a |
| `scala-ee-cdi-tests` | JVM, native image | all of the above | Conformance suite (16.2), fixtures, negative tests, scripted sbt tests | n/a |

Package root `com.anjunar.scalaee.cdi` (Reflection's decision on Q-1, Refl. 5.3), organisation `com.anjunar`, artifacts `scala-ee-cdi-*` **[D]** ADR-C12.

### 12.2 Dependency directions

```text
   application code ──────────▶ scala-ee-cdi-api ──────────▶ scala-ee-reflection-api
          │                          ▲                              ▲
          │ (run time)               │                              │
          ▼                          │                              │
   scala-ee-cdi-runtime ─────────────┘──────────────▶ scala-ee-reflection-runtime (registry, proxies)
          ▲
          │ (build time, forked JVM)
   scala-ee-cdi-validator ◀──── sbt-scala-ee-cdi ────▶ sbt-scala-ee-reflection
```

Rules **[D]**: application code compiles against `scala-ee-cdi-api` only, as it does against `scala-ee-reflection-api` (Refl. ADR-020); the runtime is found through the same kind of provider seam as Reflection's (`ServiceLoader` on the JVM behind an internal discovery object, a fixed generated name on Scala.js and Scala Native, Refl. 9.3); CDI generates no code of its own (ADR-C02), so application code never references generated code and there is no cyclic compilation by construction.

### 12.3 What the plugin sets in Reflection

| Reflection setting or directive | Set by CDI | Why |
|---|---|---|
| `enablePlugins(ScalaEeReflectionPlugin)` | Implied: `sbt-scala-ee-cdi` `requires` it | Every bean class needs a descriptor and a dispatcher (ADR-C02) |
| `@reflect` on CDI's bean-defining annotation classes (`@ApplicationScoped`, `@RequestScoped`, `@SessionScoped`, `@Dependent`, `@Singleton`, `@Stereotype`, `@Interceptor`, `@Decorator`) and member annotations (`@Produces`, `@Inject`, `@Observes`, `@ObservesAsync`, `@Disposes`) | In `scala-ee-cdi-api`, once | Makes them framework annotations: their argument subset is enforced (Refl. 8.2) and, with `reflectionScope := Annotated`, they are discovery roots (Refl. 9.1). Measured: today a class with a user stereotype is **not** a root, and the traits used as bean types and the qualifier annotation classes are not described (E-C1, `scoped` run); requirement RR-5 |
| `@proxied` (Reflection phase 5) on `@NormalScope`, `@InterceptorBinding` and `@Decorator`, and on `@Delegate` for the delegate's type | In `scala-ee-cdi-api`, once | Requests proxy shapes for normal-scoped, intercepted and decorated beans and for the delegate proxies of decorators (Refl. 11.4). Needs transitivity through meta-annotations (RR-2), shapes from producer result types (RR-3), no diagnostic for classes without traits (RR-21) and shapes requested from a parameter annotation (RR-22) |
| `reflectionScope` | In application and library modules left at Reflection's default; the CDI documentation recommends `Annotated` for native images, once RR-5 is built. In `scala-ee-annotation` and `scala-ee-cdi-api` `Annotated` **[D]**: they describe their annotation classes only (every one carries `@reflect` and is a root) and the enums their arguments reach, 26 classes without a diagnostic instead of 80 with 13 warnings about API traits the container never invokes through Reflection; `subtypesOf[Extension]` needs no descriptor of `Extension` (E-C9) | Native size (Refl. Q-2, 2.3); descriptors of annotation classes for argument defaults and qualifier instances (4.3, A-C7) |
| `reflectionProxyShapes` | Set by the plugin from `cdiProxyShapes` (12.4), for shapes known only to the application module | Refl. 11.4 |

### 12.4 Plugin surface

| Key | Default | Purpose |
|---|---|---|
| `cdiValidate` | task | Runs the build-time validation (3.4) over `Runtime / fullClasspath` in a forked JVM; cached in sbt 2's action cache by the content hashes of that class path **[D]** ADR-C03 |
| `cdiApplication` | `false` | Marks the module that assembles a deployment. Only there does `cdiValidate` check deployment problems (unsatisfied, ambiguous, cycles, unproxyable injection points); every other module that enables the plugin, which every module declaring beans does, gets the definition checks only (3.4) (Q-C3, decided) |
| `cdiValidateOn` | `Set(Test, Package, Run)` | Which tasks depend on `cdiValidate` in an application module; not `compile`, so that an edit-compile cycle pays nothing (Q-C3, owner, E-C7) **[D]** |
| `cdiStrict` | `false` | Warnings become errors |
| `cdiProxyShapes` | empty | Extra shapes, passed to `reflectionProxyShapes` |
| `cdiReport` | task | Writes the deployment report: beans with their types, qualifiers, scope, alternatives selected, injection points and what each resolves to, observers, interceptors and decorators per bean, proxy shapes |

The plugin adds nothing else: enabling it in the application module and setting `cdiApplication := true` is the whole configuration, as for Reflection (Refl. G5, its phase-3 report 11.13 on "one line").

**As built in phase C1 M4 [V]** (E-C20): `com.anjunar:sbt-scala-ee-cdi` (artifact `sbt-scala-ee-cdi_sbt2_3`), object `ScalaEeCdiPlugin`, package `com.anjunar.scalaee.cdi.sbt`, with every key of the table but `cdiProxyShapes`: the Reflection published at M4 had no `reflectionProxyShapes`; the one published from `f40e476` on 2026-12-03 has it (its phase 5, checked in the plugin's JAR), but how proxies are requested is settled again with Reflection's generated proxies (ADR-C05, revised in draft 0.11), so the key comes with phase C2. Two keys for resolution, as Reflection's plugin has them: `cdiVersion` (the plugin's own by default) and `cdiManagedDependencies` (default `true`: `scala-ee-cdi-api` on the compile class path, `scala-ee-cdi-runtime` on the run-time class path, `scala-ee-cdi-validator_3` in the hidden configuration `cdi-tool`, from which `cdiValidatorClasspath` is taken; `false` for a build that compiles the container itself, which then sets `cdiValidatorClasspath`). This build's metabuild compiles the plugin's sources (`project/plugins.sbt`), so the AP0 fixtures run it as it is developed; the published plugin is what the scripted tests and `samples/hello` use. The artifacts are published with `publishLocal` into the local Ivy repository, this build's own modules only (owner's decision, E-C7).
### 12.5 The validation run

```text
Compile / compile ─▶ Reflect / compile (Reflection's second pass) ─▶ Runtime / fullClasspath
                                                                         │
cdiValidate (cached by class-path hash) ─▶ forked JVM: scala-ee-cdi-validator
                                             the bootstrap, mode = Validate
                                               discovery ▶ extension events ▶ bean definitions ▶ validation
                                               (no bean instance created, no Startup event)
                                             ─▶ diagnostics (one per line, stable codes C1xx) and the report
```

* **What runs.** The same bootstrap code as at run time (ADR-C02, ADR-C03), in mode `Validate`: it stops after `AfterDeploymentValidation`, creates no contextual instance, activates no context and fires no `Startup` event. Portable extensions do run, because they shape the deployment (section 10); they must therefore be deterministic and must not depend on the environment, a rule the documentation states and the run checks by bootstrapping twice in strict mode **[D]**. In this mode `BeanManager.getReference`, `getInjectableReference` and `Instance.get` are refused with an exception that says so, an extension can ask the container which mode it runs in, and no `ObjectDescriptor.instance` is touched, so that no application object is initialised.
* **Cache key.** The content hashes of the class path, the system properties the build passes to the run (they can select alternatives through extensions, 4.6) and the plugin's settings. As built in AP0 (E-C11, E-C13): the class path is `Runtime / fullClasspath`, the module's own JAR included, as sbt has already hashed it; `test`, `package` and `run` depend on `cdiValidate`, never `packageBin`, which Reflection's second pass compiles against (a dependency of `packageBin` on `cdiValidate` is a cycle that sbt does not detect behind `taskDyn`).
* **Why a forked JVM.** The registry is assembled by the Reflection runtime from the class path the application runs with (Refl. 9.3), and only a JVM with exactly that class path sees what the deployment will see. sbt's own class loaders would mix the metabuild's Scala in (Refl. 12.1, "Generator process"). The cost is not measured yet: a forked JVM's start plus the registry plus validation, cached by class-path hash **[A]** A-C3, measured in AP0 (17.5).
* **Positions.** Diagnostics name the bean class and member by `SymbolId` and full name. Source positions need Reflection to carry them for build-time tools (RR-12); until then, the message names the member and the annotation.
* **Diagnostic codes.** `C1xx` definition errors (a managed bean with two `@Inject` constructors, a producer with a type variable in a normal scope, an interceptor binding on a member no proxied trait declares, …), `C2xx` deployment problems (unsatisfied, ambiguous, unproxyable injection point, pseudo-scoped cycle, unregistered proxy shape), `C3xx` warnings (an annotation on a trait that CDI does not inherit, 4.8; self-invocation of an intercepted member once RR-19 exists, 9.5). The catalogue is part of phase C1.

**Diagnostic catalogue, final for phase C1 [V]** (`Codes` in `scala-ee-cdi-runtime`, E-C23). Codes are stable: tests and builds refer to them, a later phase adds codes and never renumbers. C119 is not assigned. Every code has a case in the negative suite of `scala-ee-cdi-tests`, bootstrapped at run time and through the validation entry point with the same classes (18.4 M1), but C302, which only discovery produces and the suite disables discovery: `scripts/verify-ap0.sh` checks it in `cdiValidate` of `ap0/app` (check 12).

| Code | Severity | Problem | Rule | Negative cases |
|---|---|---|---|---|
| C101 | error | two `@Inject` constructors | S §3.1.1 | 1 |
| C102 | error | a producer's result type contains a wildcard | S §3.2, §3.3 | 1 |
| C103 | error | `@Inject` on a `val` or a `def` | S §3.6 | 1 |
| C104 | error | a type variable in a producer's result type, not `@Dependent` | S §3.2, §3.3 | 1 |
| C105 | error | a malformed disposer method | S §3.4 | 1 |
| C106 | error | a disposer method without a producer | S §3.4.2 | 1 |
| C107 | error | conflicting scopes, declared or from stereotypes | S §2.4.3, §2.8.1.1 | 1 |
| C108 | error | an object with another scope than `@Singleton`, also set by `ProcessBeanAttributes` | 4.1 | 1 |
| C109 | error | `InjectionPoint` injected into a bean that is not `@Dependent` | S §5.5.7 | 1 |
| C110 | error | a by-name parameter as injection point | 6.1 | 1 |
| C111 | error | a member without a dispatch case, with Reflection's reason (opaque types: RR-20) | Refl. 10.3 | 1 |
| C112 | error | a malformed or repeated lifecycle callback | Interceptors 2.2 §2.7 | 1 |
| C113 | error | a malformed observer method | S §9.4 | 1 |
| C114 | error | a conditional observer of a `@Dependent` bean, also set by `ProcessObserverMethod` | S §9.4.4 | 1 |
| C115 | error | no described constructor (a private one needs `derives PrivateAccess`) | S §3.1.1, 6.2 | 1 |
| C116 | error | injection or lifecycle callbacks on an object | 4.1 | 1 |
| C117 | error | a generic class that is not `@Dependent` | S §3.1 | 1 |
| C118 | error | a producer that is also an initializer, disposer or observer | S §3.2, §3.3 | 2 |
| C120 | error | `Instance`, `Provider` or `Event` without an actual type argument | S §5.6, §9.2 | 1 |
| C121 | error | `@Named` without a value outside an injected field | S §3.11 | 1 |
| C122 | error | two disposer methods for one producer | S §3.4.2 | 1 |
| C123 | error | a malformed initializer method | S §3.7 | 1 |
| C124 | error | `@Typed` naming a class that is no bean type | S §2.2.2 | 1 |
| C125 | error | an interceptor binding on a method the container does not call (needs a proxy, phase C2) | 9.5 | 1 |
| C126 | error | an interceptor method without exactly one `InvocationContext` parameter | Interceptors 2.2 §2.5 | 1 |
| C127 | error | an interceptor without a binding, with two methods of one kind, or with producers or observers | S §9.2 | 1 |
| C128 | error | bean metadata where it may not be injected (a disposer or observer method, `@Intercepted` outside an interceptor) or with another type argument | S §5.5.8 | 3 |
| C190 | error | a feature of a later phase: a normal scope, also the context of one an extension adds (phase C2) | 7.2, 10.3 | 2 |
| C191 | error | an extension that cannot be instantiated or is not described | 10.1 | 1 |
| C192 | error | a malformed lifecycle observer or one that threw (also `@WithAnnotations` on another event, `setProducer` with `configureProducer` in one notification) | S §11.5, §11.5.6, §23.6.11 | 4 |
| C199 | error | a problem an extension added, or a malformed change it made (a synthetic observer without observed type or notification, an attribute scope that is no scope, a context for a scope that has one or is none, a type added that cannot be a bean) | S §11.5 | 4 |
| C201 | error | an unsatisfied dependency | S §5.2.2 | 1 |
| C202 | error | an ambiguous dependency | S §5.2.2 | 1 |
| C203 | error | a cycle of pseudo-scoped beans | 6.9 | 1 |
| C204 | error | not decidable before Reflection's phase 4 | 5.3, ADR-C07 | 1 |
| C299 | error | a deployment problem an extension added | S §11.5.4 | 1 |
| C301 | warning | a CDI annotation on a trait, which CDI does not inherit | 4.8 | 1 |
| C302 | warning | a class that would be a bean only through a trait's annotation | 4.8 | check 12 |
| C303 | warning | a class-level binding to an `@AroundInvoke` interceptor, whose application calls are intercepted from phase C2 on | 9.3 | 1 |

---

## 13. Native image, Scala.js and Scala Native

### 13.1 Native image

| Concern | How it is met | Marker |
|---|---|---|
| No class-path scanning | Discovery is a registry query (`metaAnnotatedWith`, `subtypesOf`), computed from module indexes that are string constants (Refl. 9.3, 10.9) | **[V]** for the queries CDI needs, on the JVM (E-C1) and in a native image (E-C3) |
| No reflective invocation | Constructors, initializer methods, property writes, producers, disposers, observers, lifecycle callbacks and interceptor methods are called through Reflection's generated dispatchers | **[V]** for constructor, property, producer (method and `given`), observer and `@PostConstruct` calls (E-C1, E-C3) |
| Proxies | Generated by Reflection at build time as Scala source for the registered shapes (the owner's decision of 2026-12-03): ordinary classes, so a native image needs no proxy registration; unregistered shapes fail identically everywhere (Refl. 11.4) | JDK proxies **[V]** (Refl. E-22, E-45); generated proxies **[A]**, not built |
| No resources at run time | CDI reads nothing but the registry; it writes no deployment file (ADR-C02) | **[D]** |
| Executors | Asynchronous events run on a Scala `ExecutionContext` the application supplies, by default one backed by virtual threads on the JVM (8.3) | **[D]** |
| `lazy val` | Not used in the CDI runtime, as in Reflection's (Refl. 13.1 rule 2) | **[D]** |
| Bootstrap cost | Run-time bootstrap, as Weld's. Bootstrapping the container while the image is built (Refl. 13.4, **[E]**, A-12) would remove it; it needs the registry to be initialisable at image build time and a rule for contexts and beans that must not be created then. Phase C5 **[E]** | **[A]** A-C4 |

### 13.2 What must hold for an application

Only the class path. No hand-written metadata, no agent run, no `beans.xml`, no CDI-specific configuration file. The native-image build of E-C3 used `--exact-reachability-metadata` and no metadata file: the registry probe and the miniature container of E-C1 printed the same lines as on the JVM (13.1, E-C3).

### 13.3 Scala.js and Scala Native

The owner's rule of 2026-12-02: the API takes Scala types only, so that it also runs on Scala.js (E-C7). Reflection's core runs there (Refl. 13.7, E-26), its registry included; JDK proxies do not exist there (Refl. 11.1), which is why the owner decided on 2026-12-03 that Reflection generates its proxies as Scala source, the same mechanism on every platform (E-C7).

| Feature | JVM, native image | Scala.js, Scala Native | Marker |
|---|---|---|---|
| `scala-ee-cdi-api` | Yes | Compiles and links: a link check per platform, as Reflection's (Refl. 13.7). **[V]** (E-C22): `scala-ee-annotation` and `scala-ee-cdi-api` as `projectMatrix`; the link-check program reads the API's annotations, a qualifier instance and a bean class's annotations through Reflection, and its lines are identical on the JVM, Node.js and natively. The one platform seam is the provider lookup of `CDIProvider`: `ServiceLoader` on the JVM, Reflection's discovery (`subtypesOf[CDIProvider]`, fed by the module list of the linked program) on Scala.js and Scala Native | **[D]** phase C1 |
| Discovery, resolution, validation, `@Dependent`, `@Singleton`, producers, disposers, `Instance`, events, lifecycle callbacks, `@AroundConstruct`, lifecycle interceptors and the interception of container-invoked methods (9.3) | Yes | Written to cross-compile; linked and tested after 1.0 | **[D]**; **[A]** A-C5 |
| Asynchronous events | Virtual threads or an `ExecutionContext` | The JavaScript event loop (`ExecutionContext` of Scala.js); single-threaded | **[A]** A-C5 |
| Normal scopes, `@AroundInvoke` interceptors, decorators | Through Reflection's proxies (JDK proxies until its generated proxies replace them) | Through the same generated proxies, once Reflection builds them; this answers Q-C6 (decision of 2026-12-03) | **[A]** A-C11 |
| Context propagation | 7.5 | Single-threaded; one active request context at a time | **[D]** |

---

## 14. Requirements on Scala EE Reflection

Everything CDI needs from Reflection that is not built on 2026-12-02 (master `72d36b5`). Priorities: **P0** blocks the phase named, **P1** needed for 1.0, **P2** needed for a feature that can follow 1.0 or for quality, **P3** nice to have. "Phase" is Reflection's phase (Refl. 18) in which the item fits.

**Seen on 2026-12-03 (E-C20, E-C22), not yet checked item by item [A]:** Reflection's `master` is at `f40e476`, which contains "Merge phase 5: JDK interface proxies and interception" (`a6944ac`) and `ProxyFactory.shapeFor` (`58b7b74`), so RR-1 to RR-4 and RR-21 may be built. The owner published that commit into the local Ivy repository on 2026-12-03, the Scala.js and Scala Native variants of api and runtime included (RR-25); this build passes every check against it unchanged, and CI pins it (E-C22). Reflection's `master` at `607d1e6` (its revision 9) states RR-1 to RR-4, RR-18, RR-21 and RR-22 as met for JDK proxies, RR-15 met for described Java interfaces, RR-19 not built and RR-20 phase 4 (Refl. 11.9).

**The owner's decision of 2026-12-03 (E-C7):** Reflection replaces its JDK interface proxies (Refl. ADR-023, built in phase 5) with proxies it generates at build time as Scala source in its second pass, for traits and classes, the same mechanism on the JVM, in native images, on Scala.js and on Scala Native. The runtime contracts and the request annotations stay with their semantics, as Reflection's main session announced. The proxy requirements RR-1 to RR-4, RR-18, RR-21 and RR-22 keep their meaning for the generated proxies and are checked again when those are merged; RR-15 (Java interfaces) and RR-19 (a report of self-invocations) are to be read again against them; RR-26 and RR-27 are new. Phase C2 starts with that check.

| # | Requirement | Why CDI needs it | Reflection phase | Priority | Evidence |
|---|---|---|---|---|---|
| RR-1 | **The proxy and interception runtime of phase 5 in `scala-ee-reflection-runtime`**, with `registry.proxies: ProxyFactory`, `TargetSource`, `Interceptor`, `InvocationContext` (`member: Member`), `ObjectMethods`, `isProxy`, `newTargetless`, as AP0-P built it (Refl. 11.6), plus `shapeFor(interfaces): Option[ProxyShape]`, the registered shape of an interface set (10.1) | Client proxies of normal scopes (7.2), `@AroundInvoke` interception (9.2), decorators (9.4). Without it CDI is limited to pseudo-scopes | 5 | P0 for phase C2 | Refl. E-22; the published API has no `proxies` (E-C1 compiles against it) |
| RR-2 | **Shape requests through meta-annotations, transitively**: a class requests its shape when it carries, on the class or on a member, an annotation whose class carries `@proxied` directly *or through other annotation classes*, as `metaAnnotatedWith` already follows (Refl. 8.5) | CDI marks `@NormalScope` and `@InterceptorBinding` once; every scope type and binding, built in or user-defined, and every stereotype that carries them must request a shape without a Reflection directive in user code | 5 | P0 for phase C2 | Refl. 11.4 states one level only |
| RR-3 | **Shapes from producer result types**: a method or property that carries such an annotation (`@Produces @RequestScoped def session: UserSession`) requests the shape of the minimal proxyable traits of its *result type* | Producer methods and fields of normal scope are proxied over their return type, not over their declaring class | 5 | P1 | Refl. 11.4 covers classes only |
| RR-4 | **Proxyability and shape facts with reasons, at run time and in the build manifest**: `ClassDescriptor.proxyShape`, whether a trait is proxyable and, if not, the reason of 11.4, and whether a given interface set is a registered shape | The validator reports an unproxyable injection point with the reason (7.2, C2xx); the build-time run sees the same facts | 5 | P1 | Refl. 7.2 (`proxyShape` deferred to phase 5) |
| RR-5 | **Root-driven scope that follows CDI's discovery**: under `reflectionScope := Annotated`, a class is a root also when it carries a `@reflect` annotation through a meta-annotation chain (user stereotypes). Described with the roots: the traits a root's proxy shape needs; the annotation classes that carry a CDI meta-annotation (`@Qualifier`, `@InterceptorBinding`, `@Stereotype`, a scope meta-annotation), whose members CDI compares structurally (4.3); the subtypes of `Extension` (10.1). Event classes are reached through the observer signatures of roots | Smaller native images (Refl. Q-2) with CDI's own discovery. Measured: under `Annotated` the class `OrderService` with a user stereotype, the bean types `PaymentGateway`, `UserRepository` and `Repository`, and the qualifier `Premium` were not described (E-C1, `scoped` run). The object `Producers`, with only member-level `@Produces`, was not described either, rightly: without `@Singleton` it is no bean (4.1) | 3 (follow-up) or 5 | P1 | E-C1 |
| RR-6 | **Conformance algebra of phase 4** (Refl. 6.8): `conformsTo` with wildcard bounds and type parameters, three-valued; `subtypesOf[T]` by conformance | CDI's assignability rules for bounded wildcards and for type variables in required types (5.3) | 4 | P1 | Refl. 9.4; E-C1 shows equality only |
| RR-7 | **Matching of a type with type parameters against a type**: `unify(beanType, requiredType): Option[Map[Type.Param, Type]]` (or the conformance algebra returning the bindings) | Generic beans (`class InMemoryRepo[T] extends Repository[T]`, bean type `Repository[T]`, E-C1) and observer methods with type variables (8.1) | 4 | P2 | E-C1: `InMemoryRepo[InMemoryRepo#0]` |
| RR-8 | **Skeleton types for classes that occur only in signatures** (Refl. Q-7) and `typeInfo` (Refl. 9.4): base types of a producer's result type when that type has no descriptor | The bean types of a producer are its result type *and all its supertypes* (CDI 4.1, 5.2); a producer returning `ArrayBuffer[String]` must satisfy an injection point `Seq[String]`. Today the probe sees only `Clock` for `given Clock` (E-C1) | 4 | P1 | E-C1 |
| RR-9 | **An answer to Reflection's Q-6 for CDI: no generator extension point is needed in 1.0.** CDI runs over the registry at run time and validates at build time in a forked JVM (ADR-C02, ADR-C03) | Recorded so that Reflection's roadmap does not build one for CDI | 3 | (none) | 3.2 |
| RR-10 | **A documented downstream-plugin contract for `sbt-scala-ee-reflection`**: its keys and the order of its tasks are public, so that `sbt-scala-ee-cdi` can `require` it and depend on the second pass; `reflectionProxyShapes` built. The contract should say that the second pass compiles against the module's exported products, so that `packageBin` must not depend on a task that needs the pass: CDI's plugin hung when it did (E-C11) | 12.3, 12.4 | 3 (follow-up) / 5 | P1 | Reflection phase-3 report 11.7: `reflectionProxyShapes` not built |
| RR-11 | **Run-time duplicate rules of 9.6** (owning over adopted, equal fingerprints) | An application with a library adopted twice must still bootstrap; at `72d36b5` any duplicate stopped the registry (Reflection phase-3 report, section 12) | 3 (follow-up) | **Built** in Reflection `a7dee94`, on `master` since `cf90778`, in the published 0.1.0-SNAPSHOT (`RegistryConflictException` present) | Refl. phase-3 report, section 16 |
| RR-12 | **Source positions for build-time tools**: file and line of each class and member, available to a tool that reads the registry in the validation run (a build-time-only record or a side file next to the manifest), not needed at run time | Diagnostics of `cdiValidate` with positions, as the generator's own (Refl. 12.5) | 3 or 6 | P2 | 12.5 |
| RR-13 | **Annotation type arguments** in `AnnotationData`, or a rule that framework annotations have none | Not needed if CDI keeps `@Typed(classOf[...])` with raw classes (4.2); needed if the owner prefers `@Typed[A \| B]` | 2 (follow-up) | P3 | Refl. 8.1 (`annotationType: SymbolId` only) |
| RR-14 | **Registry initialisation at image build time** (Refl. 13.4, A-12) | Container bootstrap at image build time (13.1, phase C5) | 6 | P3 | Refl. 13.4 |
| RR-15 | **Java interfaces in proxy shapes** (Refl. A-19) | Beans whose bean type is a Java interface: `@Produces @RequestScoped def connection: java.sql.Connection` is the standard producer pattern | 5 | P1 | Refl. A-19 |
| RR-16 | **The private-access route for injected private members** (`derives PrivateAccess`, Refl. ADR-027) stays as built, and its R108 cases are diagnosed | Field and initializer injection into private members (6.4) | built | (none) | Refl. E-31 |
| RR-17 | **Scala.js and Scala Native: the registry and its discovery seam** (built in phase 3, Refl. 13.7) and a link check that a downstream module can reuse | 13.3 | built / 6 | P3 | Refl. phase-3 report, section 8 |
| RR-18 | **A mixed `ObjectMethods` policy**: `toString` delegated to the target, `equals` and `hashCode` by proxy identity | CDI defines only `toString` on a client proxy and leaves the other methods of `Object` undefined (S §5.4.1); Reflection offers all-identity or all-delegated (Refl. 11.6) | 5 | P2 | Refl. 11.6 |
| RR-19 | **A build-time report of self-invocations**: for a class with a proxy shape, the calls in its own method bodies, through `this`, to members of its proxied traits | The only way to warn that such a call is not intercepted (9.5); only the generator sees method bodies, and it does not enter them today (Refl. 4.2) | 5 or 6 | P3 | Refl. 4.2 |
| RR-20 | **Invocable signatures with opaque types**: constructors and methods with a parameter of opaque type are dispatched (the renderer's "at first" limit of Refl. 16.6) | Injecting opaque-typed dependencies, the Scala alternative to many qualifiers (5.1). Measured: the type is represented and resolvable, a producer property of opaque type is readable, but a constructor or method with an opaque-typed parameter is not invocable, R101 (E-C8) | 4 (or earlier, as a renderer change) | P1 | E-C8 |
| RR-21 | **No diagnostic and no shape for a class without a proxyable trait** whose annotations request a shape: an empty shape, at most an info, and the judgement left to the downstream framework | A normal-scoped or intercepted bean that no injection point resolves to is legal in CDI (7.2); Refl. 11.5 reports it at build time | 5 | P0 for phase C2 | Refl. 11.5 |
| RR-23 | **No R102 warning for the `@throws` the compiler records on an override of a Java method** such as `AutoCloseable.close` (its argument is a type argument, outside the subset of 8.6), or a way to tell it from one written in source | Every class that implements `AutoCloseable`, a common CDI producer result and disposer argument, makes the generator warn once (E-C9 part 4, E-C10: `Connection.close` in the AP0 fixture); with `reflectionStrict` the build would fail | 2 (follow-up) | P3 | E-C10 |
| RR-24 | **An index of member-level annotations from the build**: for an annotation class `A`, the described classes that have a member (constructor, property, method or parameter) annotated with `A`, directly or through a meta-annotation, computed from the module indexes without decoding a class specification, as `annotatedWith` and `metaAnnotatedWith` are for class annotations (Refl. 8.5, 9.4) | The bootstrap must find injected fields, initializers, callbacks, producers, disposers and observers; today it reads every member of every candidate class, and that first decoding is about 390 ms of the 564 ms of a cold JVM bootstrap of 1,000 beans (E-C13); with the index it decodes only what it uses. Not required by a budget since the owner chose option (c) of Q-C13; it would shorten every cold start, and the native bootstrap (22.7 ms of 20) is the first place it would show | 3 (follow-up) | P2 | E-C13 |
| RR-22 | **Shapes requested by a parameter annotation**: `@Delegate` on a constructor parameter requests the shape of the parameter's type | The delegate proxies of decorators (9.4); RR-2 covers class and member annotations only | 5 | P1 for phase C3 | Refl. 11.4 |
| RR-25 | **`scala-ee-reflection-api` published for Scala.js and Scala Native** (`_sjs1_3`, `_native0.5_3`), with the version of the JVM artifacts; `-runtime` too, for the link check's program. Built since Reflection's phase 3 (its `projectMatrix`, link check, module lists, the plugin's link pass), but its Scala.js and Scala Native rows set `publish / skip := true`, at `cf90778` and at `master` `f40e476`. **Met for this build [V]** (E-C22): the owner published `f40e476` with those rows on 2026-12-03, and CI lifts the setting for its publication (`set every publish / skip := false`); Reflection's build still skips them by default | `scala-ee-annotation` and `scala-ee-cdi-api` depend on it and must compile and link on both platforms (13.3, 18.2 phase C1, milestone M5); this build consumes Reflection's published artifacts only | 3 (packaging) | P0 for phase C1 (M5) | E-C21, E-C22 |
| RR-26 | **Proxies for classes whose primary constructor takes dependencies**, compatible with ADR-C16: the generated proxy of such a class must not run the bean's primary constructor and class body with stand-in arguments. Jakarta CDI's answer, a non-private no-argument constructor (S §3.10), is a fallback the owner decides, not the rule (Q-C14) | Normal-scoped and intercepted classes are injectable through their class type only if their proxy can be built; with ADR-C16 a class whose primary constructor takes its dependencies is the normal Scala bean | Generated proxies (decided 2026-12-03) | P0 for class-typed injection in phase C2; traits remain the route until it is met | E-C7; the open point of Reflection's session "Generierte Proxys für Traits und Klassen" |
| RR-27 | **Both proxy forms, with defined semantics**: a delegating proxy whose target comes from a `TargetSource` on every call (the client proxies of normal scopes, 7.2), and for interception either a delegating proxy with a fixed target (ADR-C17 as designed) or a generated subclass that is the instance; for the second, a way for CDI to suppress interception of self-invocation, as Weld does (Q-C15) | A client proxy's target changes with the active context, so it must delegate; interception must keep Weld's semantics (9.5) | Generated proxies (decided 2026-12-03) | P0 for phase C2 | E-C5, E-C7 |

Not required, contrary to what one might expect: a generator extension point (RR-9); Java annotations (CDI never reads `jakarta.inject.*`, ADR-C11); method handles or `java.lang.reflect` invocation (everything goes through dispatchers, E-C1).

---

## 15. Architectural decision records

Each record states context, decision, consequences and when to revisit. "Accepted" means accepted for implementation; ADR-C01 records the owner's decision, the others are proposals of this draft that the owner may change.

**ADR-C01: CDI 4.1 concepts, Weld as the template, the CDI API in Scala types.** *Accepted (owner, 2026-12-02, E-C7).*
Context: the brief asked to evaluate CDI Lite and its build-time extensions; the owner decided that Scala EE CDI follows the CDI of Jakarta EE 11 (CDI 4.1, E-C4: P §6.28) with its full concept set and Weld as the template, so that an experienced Java EE developer finds his way, and that the API is CDI's, transcribed into Scala types, so that it also compiles for Scala.js, with legacy removed. Decision: concepts, names and semantics of CDI 4.1; Weld's architecture of a run-time container (3.6); API types of 11.1; Jakarta API compatibility is not a goal (platform rule of 2026-12-01). Consequences: sections 4 to 11; the deviations forced by the platform rules (Reflection's proxies, JDK interface proxies until the owner's decision of 2026-12-03 and generated ones since; Scala annotations; closed world) and the removals of 11.4 are documented decisions. Revisit when CDI 5.0's platform, Jakarta EE 12, is final (Q-C11).

**ADR-C02: The container runs over Reflection's registry; CDI generates no code.** *Proposed; kept after AP0 (Q-C13, E-C7): the cold-JVM budget is 750 ms for 1,000 beans, which AP0 meets (718 ms, E-C13).*
Context: 3.2 compares a run-time container, a generator of its own and both. Reflection already supplies discovery from build-time indexes, the annotation model with meta-annotations and provenance, full Scala types and dispatchers for every call CDI makes; E-C1 and E-C3 built a miniature container on it in 100 lines, identical on the JVM and in a native image. Decision: bootstrap, resolution, validation and every call into application code happen at run time through Reflection's public API; CDI has no generator, no generated sources, no third compilation pass and no deployment file. Proxy shapes are generated by Reflection (phase 5) on CDI's request through directives on CDI's annotation classes (12.3). Consequences: no build-time artifact can go stale against the run-time class path; CDI 4.1's run-time extension model is natural (10.1); bootstrap cost is paid at start-up (A-C2, measured in AP0, mitigated in phase C5 by image-build-time initialisation, A-C4). Revisit if AP0's bootstrap measurement misses its budget (17.6): then a precomputed deployment plan, written by the validation run into a string constant of a generated class (which would need Reflection's Q-6 extension point, RR-9), is the prepared fallback.

**ADR-C03: Deployment validation at build time by running the same bootstrap.** *Proposed; activation decided (Q-C3, E-C7): `cdiApplication := true`, before `test`, `package` and `run`.*
Decision: `cdiValidate` bootstraps the container in validation mode in a forked JVM over the application module's run-time class path and fails the build on definition errors and deployment problems (12.5). Library modules get definition checks only, because unsatisfied dependencies of a library may be satisfied by the application, as in every surveyed container that validates at build time: Dagger validates the root component, ArC the application, distage's PlanCheck the whole application (E-C6). Consequences: one implementation of the rules; extensions must be deterministic (10.1); diagnostics name members until RR-12 adds positions.

**ADR-C04: Discovery by bean-defining annotations only; `@Singleton` is bean-defining; no `beans.xml`.** *Proposed.*
Decision: a class is a bean candidate when it carries a bean-defining annotation (S §2.5.1) or any other scope annotation, `@Singleton` included (4.4); objects only with `@Singleton` (4.1); extensions are found as `subtypesOf[Extension]` (10.1). No discovery mode `all`, no `beans.xml`, no scanning. Consequences: one registry query finds every bean (E-C1); `@Singleton` classes and objects are beans without a scope proxy; a class without annotations becomes a bean only through a producer or an extension.

**ADR-C05: Normal scopes, interception and decoration through Reflection's proxies.** *Revised 2026-12-03 after the owner's decision on Reflection's proxies (E-C7); proposed in draft 0.1 with JDK interface proxies.*
Context: draft 0.1 followed Reflection's ADR-023 and the platform rule of 2026-12-01: JDK interface proxies, hence a trait for every normal-scoped, intercepted or decorated bean, and no proxies on Scala.js and Scala Native. On 2026-12-03 the owner decided that Reflection generates its proxies at build time as Scala source, for traits and classes, "damit wir auf jeder Plattform den gleichen Mechanismus haben"; the runtime contracts and request annotations stay. Decision: client proxies and interception proxies are Reflection's proxies for the bean's traits or class (7.2, 9.2); an injection point of a normal-scoped, intercepted or decorated bean must have a type the bean's registered proxy implements, otherwise a deployment problem with a hint. Consequences: the trait requirement goes for every class Reflection can proxy; final classes and case classes stay injectable through a trait; which classes can be proxied and whether self-invocation passes the proxy follow Reflection's design, not settled yet (Q-C14, Q-C15, RR-26, RR-27); normal scopes and interception exist on Scala.js and Scala Native too (Q-C6 answered); self-invocation stays not intercepted, as in Weld (9.5). Revisit when Reflection's generated proxies are merged.

**ADR-C06: CDI's inheritance rules for type-level metadata; traits contribute none.** *Proposed.*
Decision: 4.8: scope, qualifiers, stereotypes and class-level bindings along the superclass chain under CDI's own `@Inherited`; type-level annotations on traits are ignored with a warning; member-level rules of S §4.2, with concrete members of traits inherited like those of superclasses; bindings on trait members ignored, a working assumption of Q-C9. Consequences: CDI semantics where a Java EE developer expects them, at the price of not using Reflection's effective view for type-level metadata. Revisit with Q-C9.

**ADR-C07: Resolution is sound before it is complete.** *Proposed.*
Decision: CDI's rules of S §5.2.4 in two stages (5.3); undecidable cases are build-time deployment problems, never guesses; Reflection's `Unknown` is never a match. Consequences: before Reflection phase 4 bounded wildcards and generic beans are rejected with a reason.

**ADR-C08: Interceptors keep CDI's annotation form.** *Proposed.*
Decision: interceptor classes with `@Interceptor`, a binding, `@Priority` and `@AroundInvoke`, `@AroundConstruct`, `@PostConstruct`, `@PreDestroy` methods; enablement by priority only; Reflection's `Interceptor` adapted per interceptor instance (9.1, 9.2). Lifecycle interception runs without proxies (9.3).

**ADR-C09: Decorators are concrete; `export` replaces abstract decorators.** *Proposed; depends on Q-C1.*
Decision: 9.4. Verified that an export clause implements the abstract members of the decorated trait (E-C2). Since 2026-12-03 Reflection's generated class proxies could complete abstract decorators; they stay dropped under ADR-C13 unless the owner brings them back (Q-C1).

**ADR-C10: Events with `Future` and `ExecutionContext`; transactional observers through an SPI.** *Proposed.*
Decision: 8.3 and 8.4.

**ADR-C11: Scala annotations of Scala EE CDI only; packages mirror Jakarta's, merged where historical.** *Proposed.*
Decision: CDI recognises only its own annotation classes (Reflection's ADR-022: Java annotations are not modelled); `jakarta.inject.*` and `jakarta.enterprise.*` annotations on a class mean nothing to it, and the generator lists them as R103 (Refl. 8). Packages as 11.2.

**ADR-C12: Modules and artifacts.** *Proposed.*
Decision: section 12; `scala-ee-cdi-api` cross-built from the start, runtime JVM first.

**ADR-C13: Legacy removed.** *Proposed under the owner's rule (E-C7).*
Decision: the table of 11.4.

**ADR-C14: Contexts without thread-bound assumptions in the API.** *Proposed; mechanism open (Q-C4).*
Decision: the active context is held behind one internal seam; propagation across threads is explicit (`Contexts.snapshot`, a propagating `ExecutionContext`), 7.5.

**ADR-C15: Portable extensions, executed at bootstrap; found in the registry.** *Proposed; build compatible extensions not supported (Q-C7, decided, E-C7).*
Decision: section 10. Observers of lifecycle events are ordered by priority, then `SymbolId`. A proxy shape that an extension makes necessary must be registered at build time; `cdiValidate`, which runs the extensions, names the missing shape and the setting that registers it, and the run time treats a missing shape as a deployment problem (10.1). Consequences: the closed world of Reflection holds; extensions cannot create proxy needs unannounced.

**ADR-C16: The primary constructor is the bean constructor.** *Proposed.*
Context: CDI requires `@Inject` on the bean constructor or a no-argument constructor (S §3.1.1). Decision: the primary constructor is the bean constructor without `@Inject`; `@Inject` selects a secondary one; two `@Inject` constructors are a definition error (4.1). Consequences: idiomatic Scala classes are beans as written; a Java EE developer's `@Inject` on the primary constructor is accepted; the difference is listed with the others in R-C2. Since 2026-12-03 Reflection's generated class proxies must handle such constructors (RR-26), or such classes are proxied through their traits only (Q-C14, R-C12).

**ADR-C17: Two proxy layers: a client proxy per bean, an interception proxy per instance.** *Proposed.*
Context: CDI binds interceptor and decorator instances to the intercepted instance (S §6.4.1, §8.2); Reflection assembles a chain once per proxy (Refl. 11.6); a custom `Context` stores only one object per bean. Decision: every contextual instance of an intercepted or decorated bean is wrapped in its own Reflection proxy with a fixed target, whose interceptor and decorator instances live in the instance's `CreationalContext`; the context stores that proxy; the client proxy of a normal-scoped bean resolves to it (9.1, 9.2). This is Weld's structure (a client proxy in front of the intercepting subclass instance, E-C5) built from interface proxies. Consequences: `Bean.create` returns the interception proxy; a call through a client proxy passes two proxies (A-C8); container-invoked methods use the same interceptor instances without a proxy (9.3). Revisit when Reflection's generated proxies are settled: if its interception proxy is the instance itself, the per-instance proxy and the instance become one object, as in Weld, and the client proxy stays separate (RR-27).

---

## 16. Risks, assumptions and open questions

### 16.1 Risks

| # | Risk | Likelihood | Impact | Mitigation | Checked in |
|---|---|---|---|---|---|
| R-C1 | The trait requirement for normal-scoped, intercepted and decorated beans is felt as a burden by Java EE developers, used to classes with client proxies (Reflection's R14). *Reduced by the owner's decision of 2026-12-03 (E-C7):* the requirement goes for every class Reflection's generated proxies can handle; it remains for final classes and, depending on RR-26, for classes whose primary constructor takes dependencies (R-C12) | High until generated class proxies exist; low after | Medium | `@Singleton` as the default scope for beans without traits (7.1); diagnostics that name the bean, its traits and the alternatives (7.2); the documentation's "which scope" guide | Phase C2, user feedback |
| R-C2 | Semantics that differ from Weld surprise experienced developers: injection points of normal-scoped and intercepted beans rejected where the registered proxy does not implement their type (7.2), bindings on class-only members unreachable, trait annotations ignored, every scope annotation bean-defining, the primary constructor injected without `@Inject` (ADR-C16) (self-invocation is not among them: Weld does not intercept it either, E-C5) | Certain for the listed cases | Medium | Each is a build-time diagnostic or documented (9.5, 4.8); a "differences from Weld" chapter in the documentation | Phases C1, C2 |
| R-C3 | Run-time bootstrap is too slow for large deployments (every bean class's specification decoded, every injection point resolved) | Low to medium **[A]** A-C2 | Medium | AP0 measures it with 1,000 beans (17.5); resolution cache; image-build-time bootstrap (phase C5); precomputed plan as fallback (ADR-C02) | AP0 (E-C13: 718 ms cold JVM, 18.7 ms warm, 22.7 ms native; budget 750 ms cold since Q-C13), C5 |
| R-C4 | Scala EE CDI depends on Reflection's phase 4 and on its generated proxies (decided 2026-12-03, replacing phase 5's JDK proxies) for its core features (normal scopes, interception, full assignability); their schedule is the CDI roadmap's critical path | Certain | High | AP0 and phase C1 need only Reflection as built; the requirements list of section 14 goes to Reflection's roadmap with priorities | Each phase |
| R-C5 | The build-time validation and the run time see different deployments (another class path, environment-dependent extensions) | Low | Medium | Validation over `Runtime / fullClasspath` of the application module; extension determinism checked in strict mode (10.1); the run-time bootstrap validates again | C1 |
| R-C6 | Native executable size with Reflection's scope `All`: every bean and every class its signatures reach is reachable (Reflection's R7, Q-2) | Medium | Medium | `reflectionScope := Annotated` with CDI's annotations as roots once RR-5 is built (E-C1 shows what is missing) | C1, Reflection phase 3 follow-up |
| R-C7 | The portable-extension SPI (annotated-type overlay, configurators, the full event sequence) is large; its breadth delays 1.0 | Medium | Medium | Phase C1 builds the events and operations the AP0 extension needs; the rest by demand, each with conformance tests | C1 to C4 |
| R-C8 | Without proxies on Scala.js and Scala Native, CDI there is a subset; applications written for the JVM do not port. *Reduced by the decision of 2026-12-03:* Reflection's generated proxies are meant for every platform | Low once generated proxies run there; certain until then | Low until after 1.0 | 13.3 | After Reflection's generated proxies |
| R-C9 | CDI 5.0 (final, August 2026) moves the target while 4.1 is implemented; Jakarta EE 12 is not final (E-C4) | Medium | Low | 4.1 as baseline (ADR-C01); 5.0 items adopted only by decision (Q-C11) | C5 |
| R-C10 | Context propagation in asynchronous Scala code is error-prone: a request-scoped proxy captured in a `Future` callback fails with `ContextNotActiveException` | High | Medium | Explicit propagation API and `ExecutionContext` wrapper (7.5); a clear exception message that names the scope and the thread | C2 |
| R-C11 | Conformance with CDI 4.1 cannot be measured by its TCK, which is Java code against `jakarta.*` | Certain | Medium | A conformance suite organised by specification section, porting the TCK's assertions where they apply (18.3) | Every phase |
| R-C12 | Reflection finds no safe way to generate a proxy for a class whose primary constructor takes dependencies (RR-26): a subclass must run that constructor and the class body. Normal-scoped and intercepted classes in idiomatic Scala (ADR-C16) would then still need a trait, or a no-argument constructor as in Jakarta CDI | Medium | Medium | Keep the trait route, which works with every proxy form; a no-argument-constructor rule only as a fallback the owner decides (Q-C14); Reflection's session stops and asks the owner if no safe strategy exists (E-C7) | Phase C2 |
| R-C13 | The proxy mechanism changes while phase C2 is prepared: Reflection's phase-5 JDK proxies are built and published, its generated proxies are not (E-C7) | Certain | Medium | Phase C2 starts after Reflection's generated proxies are merged; the runtime contracts are meant to stay, so CDI codes against them; RR-1 to RR-4, RR-18, RR-21, RR-22, RR-26 and RR-27 checked first (14) | Phase C2 |

### 16.2 Verified capabilities

All on Windows 11, Scala 3.9.0, Oracle GraalVM 25.3.4.1 (JDK 25.0.4.1), with the published Reflection 0.1.0-SNAPSHOT.

| Statement | Evidence |
|---|---|
| Bean classes are found through transitive meta-annotations (scope types, user stereotypes) from Reflection's indexes | E-C1, E-C3 |
| Bean types are `baseTypes` with substituted type arguments; `Type` equality decides parameterized injection points | E-C1, E-C3 |
| Constructor parameters in every clause, `using` included, `@Inject` secondary constructors, `@Inject var`, `@PostConstruct`, `@Observes` parameters and qualifier annotations with their meta-annotations are all visible with sites | E-C1, E-C3 |
| A `@Produces given` in an object is described as a property; a `@Produces def` as a method; both can be invoked | E-C1, E-C3 |
| A miniature container on the public Reflection API resolves, constructs, injects, calls `@PostConstruct` and delivers an event, with identical output on the JVM and in a native image built with `--exact-reachability-metadata` and no metadata file | E-C1, E-C3 |
| Reflection's effective view inherits class annotations from traits, unlike CDI | E-C1 |
| Under `reflectionScope := Annotated`, classes with user stereotypes, traits used as bean types and qualifier annotation classes are not described today | E-C1 |
| An `export` clause in a concrete class implements abstract members of its trait (concrete decorators) | E-C2 |
| `ScopedValue` is final in JDK 25 and not visible in a thread started inside the scope | E-C2 |
| Opaque types are represented as `Type.Opaque`, equal from the generator and from `TypeToken`, and a producer property of opaque type is readable; constructors and methods with an opaque-typed parameter are not invocable today | E-C8 |
| JDK proxies with Reflection's dispatcher carry contextual targets and interceptor chains on the JVM and in a native image (Reflection's AP0-P and phase 5; the mechanism the owner replaced on 2026-12-03 with generated proxies) | Refl. E-22, E-45 |

### 16.3 Assumptions

| Id | Assumption | Verified in |
|---|---|---|
| A-C1 | Reflection's generated proxies (the owner's decision of 2026-12-03) deliver RR-1 to RR-4, RR-18, RR-21 and RR-22 with the semantics phase 5 built for JDK proxies (Refl. 11.9), as Reflection's main session announced: the runtime contracts and request annotations stay | Reflection's generated proxies; CDI phase C2 |
| A-C2 | Bootstrapping 1,000 beans at run time, registry included, takes at most 750 ms on a cold JVM (300 ms until Q-C13), 100 ms on a warm one and 20 ms in a native image | Measured (E-C13, E-C14): after the profiling of 17.6, 653 ms cold JVM, 15.6 ms warm, 19.3 ms native; met, the cold-JVM budget being 750 ms since the owner's decision on Q-C13 (E-C7). Before: 718 ms (461 ms with JDK 25's AOT cache), 18.7 ms, 22.7 ms |
| A-C3 | The build-time validation of an application of 1,000 beans takes at most 5 s, of which the forked JVM's start and the registry are the larger part, and is skipped on an sbt cache hit | **[V]** E-C13: 1.0 s cold, 16 ms on a cache hit |
| A-C4 | The container can be bootstrapped while the native image is built, once Reflection's registry can (RR-14) | Phase C5 |
| A-C5 | The container core without proxies cross-compiles to Scala.js and Scala Native, and runs there with identical results | After 1.0 |
| A-C6 | *Resolved by E-C8:* opaque types arrive as `Type.Opaque` from the generator and from `TypeToken` alike; invocation of members with opaque-typed parameters does not work today, which is RR-20 | (E-C8) |
| A-C7 | An annotation instance created in code (`Named("x")`) can be turned into structural data through its class's descriptor (properties of its `val` parameters) | **[V]** AP0 check 3 for `select` (E-C10); the configurators of extensions for qualifiers, `@Inject`, `@Named` and stereotype definitions (E-C18) |
| A-C8 | The second proxy hop of ADR-C17 (client proxy, then interception proxy) costs about as much as the first, 7 to 11 ns on HotSpot and 10 ns in a native image for JDK proxies (Refl. 11.8); generated proxies are to be measured | Phase C2 |
| A-C9 | Every proxy shape a deployment needs is known at build time from CDI's directives and `cdiProxyShapes`, so that the closed world of Reflection's 11.4 holds | Phase C2 |
| A-C10 | CDI's unproxyable rule in the form Reflection's generated proxies give it (7.2) is close enough to S §3.10 for a Java EE developer: final classes and final or private members unproxyable, sealed types unproxyable, and a stated rule for constructors (RR-26); and the choice between a class proxy and a trait proxy, when both are possible, is stated by Reflection | Reflection's generated proxies; phase C2 |
| A-C11 | Normal scopes, interceptors and decorators behave on Scala.js and Scala Native as on the JVM once Reflection's generated proxies run there | Reflection's generated proxies |

### 16.4 Open questions for the owner

Each with a recommendation. Where the document already proceeds on a recommendation, it says "working assumption" at that place; the owner's answer replaces it. On 2026-12-02 the owner answered Q-C2, Q-C3, Q-C5, Q-C7, Q-C8, Q-C10 and Q-C12, each as recommended (E-C7); the decision is applied where the question was raised. On 2026-12-03 the owner answered Q-C13, raised by the AP0 measurements (E-C13), with option (c), not the recommended (a) (E-C7). The owner's decision of 2026-12-03 on Reflection's proxies (generated for traits and classes, on every platform) answers Q-C6 and raises Q-C14 and Q-C15 (E-C7). Open: Q-C1, Q-C4, Q-C9, Q-C11, Q-C14, Q-C15.

| Id | Question | Recommendation | Needed by |
|---|---|---|---|
| Q-C1 | **Which CDI Full features belong to 1.0?** Decorators, `@SessionScoped`, `@ConversationScoped` (specialization and passivation are dropped under the owner's legacy rule, ADR-C13, where the owner can veto them) | Decorators yes (phase C3, ADR-C09); session scope yes through a web SPI, without passivation (phase C4); conversation scope no in 1.0 | Phase C2 |
| Q-C2 | **Variance in typesafe resolution.** CDI is invariant (S §5.2.4); Scala has declaration-site variance. Should `Source[Animal]` be satisfied by a bean of type `Source[Dog]` when `Source` is covariant? (E-C1: today it is not) | CDI's invariant rule. Variance would turn many unique resolutions into ambiguous ones and make resolution depend on the conformance algebra for every parameterized type; developers write `Source[? <: Animal]` when they want a family, as in CDI | Phase C1; **decided 2026-12-02 as recommended** (E-C7) |
| Q-C3 | **Activation of the build-time validation.** How the application module is marked, and which tasks fail on a deployment problem | An explicit `cdiApplication := true`; `cdiValidate` runs before `test`, `package` and `run` of that module, not on `compile`, so that an edit-compile cycle pays nothing | Phase C1; **decided 2026-12-02 as recommended** (E-C7) |
| Q-C4 | **Mechanism for the active context per thread.** `ThreadLocal` or `ScopedValue` | `ThreadLocal` behind the internal seam: CDI's `RequestContextController.activate()` and `deactivate()` are imperative, which `ScopedValue`'s structured binding cannot express (E-C2); a structured `RequestContext.run { … }` can be added on `ScopedValue` later; on Scala.js a single variable | Phase C2 |
| Q-C5 | **`@Any` clashes with `scala.Any`** under a wildcard import of the package that holds it (4.3) | Keep the CDI name, nested in an object: `@Qualifiers.Any`, next to `@Default` at top level; alternatives are a rename (`@AnyQualifier`) or `Any` at top level with selective imports | Phase C0; **decided 2026-12-02 as recommended** (E-C7) |
| Q-C6 | **Normal scopes on Scala.js and Scala Native**, where no proxy mechanism exists | After 1.0. Proposal for then: on those platforms `@ApplicationScoped` behaves as `@Singleton` (one instance, created lazily, injected directly; no circular references through it), other normal scopes and `@AroundInvoke` are definition errors there | After 1.0; **answered 2026-12-03** by the owner's decision that Reflection's proxies are generated as Scala source on every platform (E-C7): normal scopes and interception as on the JVM, once they are built (A-C11) |
| Q-C7 | **Build compatible extensions** (CDI Lite, S ch. 12) in addition to portable extensions | Not supported. The container bootstraps at run time like Weld; one extension model is enough; a BCE can be rewritten as a portable extension | Phase C1; **decided 2026-12-02 as recommended** (E-C7) |
| Q-C8 | **Are `given` instances beans without `@Produces`?** | No (6.7) | Phase C0; **decided 2026-12-02 as recommended** (E-C7) |
| Q-C9 | **Interceptor bindings on trait members.** CDI ignores annotations on interfaces; a trait proxy implements the trait | Follow CDI in 1.0 (bindings on the bean class and its members), warn on trait annotations; revisit with user feedback | Phase C2 |
| Q-C10 | **Default arguments of injection points.** Should an unsatisfied constructor parameter with a default value take the default? | No in 1.0: an unsatisfied dependency should fail at build time, and `Instance[T]` expresses optional dependencies explicitly | Phase C1; **decided 2026-12-02 as recommended** (E-C7) |
| Q-C11 | **CDI 5.0 additions** (`@Reserve`, `@Eager`, `@AutoClose`, global application scope) before Jakarta EE 12 is final | Stay on 4.1; adopt `@Reserve` and `@AutoClose` early if a Scala EE module needs them, as additions that remove no 4.1 concept | Phase C5 |
| Q-C12 | **Where `@Priority`, `@PostConstruct` and `@PreDestroy` live** (Jakarta Annotations, used by CDI, REST, validation and others) | A small family artifact `scala-ee-annotation` (package `com.anjunar.scalaee.annotation`), cross-built, on which `scala-ee-cdi-api` depends | Phase C0; **decided 2026-12-02 as recommended** (E-C7) |
| Q-C13 | **The cold-JVM bootstrap misses its budget by a factor of 2.4** (718 ms for `ap0/synth` against 300 ms; warm 18.7 ms and native 22.7 ms are close to or within theirs, E-C13). 17.6 says: profile, then revisit ADR-C02, with a precomputed plan as fallback. The profile puts about 390 ms into Reflection's first decoding of every class specification the bootstrap reads and about 220 ms into the container's own cold work. Options: (a) keep ADR-C02 and make the first task of phase C1 to read less: decode only classes and members that carry CDI annotations, through an index of member-level annotations from Reflection's build (RR-24), and recommend JDK 25's AOT cache for JVM start-up (461 ms without any code change); re-measure, then set the cold-JVM budget; (b) a precomputed deployment plan written at build time, which needs Reflection's generator extension point (Q-6 of Reflection, RR-9 becomes P1) and a rule for when the run time may skip its own validation; (c) accept about 750 ms on a cold JVM for 1,000 beans as the budget | (a): the measured cost is mostly decoding that the bootstrap does not need, which an index removes without a second artefact that could go stale; (b) stays the fallback if (a) does not reach the budget | Phase C1; **decided 2026-12-03: (c)**, against the recommendation (E-C7): 750 ms on a cold JVM; ADR-C02 stands |
| Q-C14 | **Normal-scoped and intercepted classes whose primary constructor takes dependencies** (ADR-C16), now that Reflection generates class proxies. Reflection's session "Generierte Proxys für Traits und Klassen" settles first whether such a class can be proxied safely (RR-26); if not, the owner decides again there (E-C7) | Whatever Reflection settles: keep ADR-C16, and keep traits as the route that works with every proxy form. If class proxies need a no-argument constructor, require it only of classes injected through their class type, where a deployment problem (7.2) names the class and both ways out, not of every normal-scoped class | Phase C2 |
| Q-C15 | **Self-invocation with generated proxies.** If Reflection's interception proxy is a generated subclass that is the instance, `this.m()` inside the bean passes the override and would be intercepted (ArC's non-standard behaviour); with a delegating proxy it is not (Weld's behaviour) | Weld's behaviour either way: not intercepted. With a subclass that is the instance, CDI suppresses interception while a call of the same instance is in progress, as Weld's `InterceptionDecorationContext` does (E-C5); a Java EE developer who knows Weld expects it, and both proxy forms of RR-27 then behave alike | Phase C2 |

### 16.5 Experimental features

By-name constructor parameters as lazy providers (6.1); container bootstrap at native-image build time (13.1); a structured request-context API on `ScopedValue` (Q-C4).

### 16.6 Explicitly unsupported

* Everything in 11.4.
* Normal scopes, interception and decoration of beans injected through a type their registered proxy does not implement (7.2); self-invocation interception (Q-C15); interception of members the proxy cannot override (with a trait proxy class-only members, with a class proxy final and private ones); abstract decorators (9.4, 9.5).
* `jakarta.*` and other Java annotations as CDI metadata (ADR-C11); classes written in Java as beans by annotation (Refl. ADR-022): they become beans through producers or extensions.
* Beans from classes that Reflection does not describe: undescribed library classes (unless adopted, Refl. 9.1), inner classes of instances, local and anonymous classes.
* Before Reflection phase 4: bounded wildcards and type variables in required types, generic bean types against actual arguments (5.3).
* On Scala.js and Scala Native: the proxy-based features, until Reflection's generated proxies run there (13.3).

---

## 17. AP0 for CDI: proof-of-concept specification

### 17.1 Purpose

AP0 proves that a CDI 4.1 container can be built on Reflection *as it is today*, without proxies, with the run-time bootstrap of ADR-C02 and the build-time validation of ADR-C03, on the JVM and in a native image. It produces the bootstrap and validation measurements that decide whether ADR-C02 stands. It is not product code, but its API follows section 11 so that phase C1 can keep it.

### 17.2 Repository layout

```text
scala-ee-cdi/
├── build.sbt                          sbt 2.1.2, Scala 3.9.0; consumes sbt-scala-ee-reflection 0.1.0-SNAPSHOT
├── scala-ee-annotation/               @Priority, @PostConstruct, @PreDestroy (Q-C12); JVM only in AP0
├── scala-ee-cdi-api/                  the annotations and interfaces AP0 needs (11.2, 11.3); JVM only in AP0, linked for
│                                      Scala.js and Scala Native from phase C1
├── scala-ee-cdi-runtime/              bootstrap, resolver, validator, Dependent and Singleton contexts, events,
│                                      Instance, extensions (the AP0 subset)
├── scala-ee-cdi-validator/            the forked validation entry point (12.5)
├── project/CdiPlugin.scala            the plugin as build code for AP0 (since phase C1 M4 the module sbt-scala-ee-cdi/, which the metabuild compiles)
├── ap0/
│   ├── lib/                           a library module: beans, a qualifier, a stereotype, an extension
│   ├── app/                           the application module: beans, producers, observers; conformance main
│   ├── broken/                        an application with the deployment problems of check 11
│   └── synth/                         generated module of 1,000 beans for the measurements
└── docs/
```

Two modules contribute beans so that discovery across modules is exercised, as in Reflection's AP0 (Refl. 17.2). The layout as of the end of phase C1, with the modules phase C1 added, is in `docs/handover.md`.

### 17.3 Fixture

```scala
// ap0/lib
package com.acme.lib
@Qualifier final class Premium extends StaticAnnotation
@Stereotype @Singleton final class Service extends StaticAnnotation

trait PaymentGateway:
  def charge(amount: Int): String
@Dependent class StandardGateway extends PaymentGateway:
  def charge(amount: Int) = "standard:" + amount
@Dependent @Premium class PremiumGateway extends PaymentGateway:
  def charge(amount: Int) = "premium:" + amount

// ap0/app
package com.acme.app
opaque type DatabaseUrl = String                  // a bean type; injecting it needs RR-20 (E-C8)
object DatabaseUrl:
  def apply(s: String): DatabaseUrl = s

final class Connection(val url: String) extends AutoCloseable:   // a stand-in resource
  def close(): Unit = ()

trait OrderRepository:
  def save(order: String): Unit
@Dependent class InMemoryOrders extends OrderRepository:
  def save(order: String): Unit = ()

@Singleton object Config:
  @Produces given DatabaseUrl = DatabaseUrl("jdbc:h2:mem:ap0")
  @Produces @Named("clock") def clock: java.time.Clock = java.time.Clock.systemUTC()
  @Produces @Named("db") def url: String = "jdbc:h2:mem:ap0"
  @Produces def connection(@Named("db") url: String): Connection = Connection(url)
  def close(@Disposes c: Connection): Unit = c.close()

@Service
class OrderService(@Premium gateway: PaymentGateway, orders: Instance[OrderRepository])(using connection: Connection)
    derives PrivateAccess:                                         // Reflection's opt-in for private members
  @Inject var audit: AuditLog = uninitialized
  @Inject private var events: Event[OrderPlaced] = uninitialized
  @PostConstruct def init(): Unit = …
  @PreDestroy def shutdown(): Unit = …
  def place(user: UUID, amount: Int): String = …

@Dependent class AuditLog(ip: InjectionPoint):
  def onOrder(@Observes @Priority(10) e: OrderPlaced): Unit = …

@Alternative @Priority(100) @Dependent class FastGateway extends PaymentGateway …   // selected over StandardGateway
@Vetoed @Dependent class Ignored
```

plus an extension in `lib` that vetoes one class in `ProcessAnnotatedType`, adds a synthetic `@Singleton` bean with a Scala function in `AfterBeanDiscovery`, and counts events in `AfterDeploymentValidation`.

### 17.4 Checks

Identical result lines on the JVM and in a native image built with `--exact-reachability-metadata` and no metadata file, as Reflection's AP0 (Refl. 17.4):

| # | Check |
|---|---|
| 1 | Discovery: the bean set equals the expected set across `lib` and `app`: classes with scope annotations, with a stereotype, objects with `@Singleton`; not traits, annotation classes, `@Vetoed` classes, vetoed types, or classes that inherit a scope from a trait (4.8) |
| 2 | Bean types: `baseTypes` without marker types (4.2); `@Typed`; an opaque type as the bean type of a producer property, resolved by equality and distinct from its underlying type (E-C8); its injection into a constructor is a pending check until RR-20 |
| 3 | Qualifiers: `@Default`, `@Any` (as decided on Q-C5), `@Named` defaults, a qualifier member compared structurally and one `@Nonbinding`; `select(Named("clock"))` with an instance (A-C7) |
| 4 | Injection: primary constructor, `@Inject` secondary constructor, `using` clause, public `@Inject var`, private `@Inject var` through `derives PrivateAccess`, `@Inject` initializer method; creation order of 6.4 logged |
| 5 | Producers and disposers: `given`, `val`, parameterless `def`, method with injected parameters; the disposer called when the `@Dependent` product's parent is destroyed |
| 6 | `Instance[T]`: `get`, `select` with type and qualifiers, iteration, `isAmbiguous`, `isUnsatisfied`, `handles` and `Handle.close()`; `Provider[T]` |
| 7 | `@Dependent` lifecycle: `@PostConstruct`, `@PreDestroy`, dependents destroyed with their parent, `InjectionPoint` injected into a dependent bean, with `member` empty when the bean is instantiated to receive an observer call (6.6); dependents of an `Instance` destroyed through `destroy` and `Handle.close()` |
| 8 | `@Singleton`: one instance across injection points, created lazily, destroyed at container shutdown |
| 9 | Events: synchronous with qualifiers, event-type hierarchy and `@Priority` order; asynchronous with `fireAsync` on an `ExecutionContext`, a failing observer reported as suppressed exception |
| 10 | Alternatives: `@Alternative @Priority` selected; two alternatives of one priority ambiguous |
| 11 | Deployment problems at bootstrap, each with its code and message: unsatisfied dependency, ambiguous dependency, cycle of pseudo-scoped beans, two `@Inject` constructors, producer with a wildcard result type, `@Inject val`; `DeploymentException` lists all of them |
| 12 | Build-time validation: `cdiValidate` fails the build of `ap0/broken` with the problems of check 11 and passes `ap0/app`; `ap0/lib` alone, which has an unsatisfied dependency that `app` satisfies, passes with definition checks only |
| 13 | Portable extension: the events of 17.3 in the order of S §24.2, the veto, the synthetic bean injected and resolved |
| 14 | No reflection: the forbidden-API scan of Reflection's ADR-007 over `scala-ee-cdi-api` and `-runtime` passes; the agent trace of the JVM run shows only the `ServiceLoader` resources of Reflection (Refl. 13.5) and of CDI's provider seam (12.2) |
| 15 | Determinism: the deployment report, printed by the conformance program through the public `BeanManager` API (the content `cdiReport` writes), is byte-identical across two runs and between the JVM and the native image |

### 17.5 Measurements

For the fixture and for `ap0/synth` (1,000 beans in 10 packages, 3,000 injection points, 100 producers, 100 observers, generated by a build task as Reflection's synthetic module is): container bootstrap time (registry already assembled and registry included, cold and warm JVM, native image, median of five); time of the first `Instance.get`; `cdiValidate` time (cold, and on a cache hit); native executable growth per bean with the method of Refl. 14.4; heap after bootstrap.

### 17.6 Exit criteria

Go for phase C1 if all hold:

1. Checks 1 to 15 pass on the JVM and in a native image, on Windows locally and on Linux in CI.
2. The native image is built with `--exact-reachability-metadata` and no metadata file.
3. Bootstrap of `ap0/synth`, registry included: at most 750 ms on a cold JVM (the first bootstrap of a fresh process; 300 ms until the owner's decision on Q-C13, E-C7), 100 ms on a warm one and 20 ms in the native image (A-C2).
4. `cdiValidate` of `ap0/synth`: at most 5 s cold, under 0.5 s on a cache hit (A-C3).
5. The measurements of 17.5 are recorded and section 14 is updated with what AP0 found missing in Reflection.

Kill criteria and fallbacks:

| Finding | Action |
|---|---|
| Bootstrap misses criterion 3, but by less than a factor of two | Go, with profiling and optimisation of the bootstrap as the first task of phase C1 |
| Bootstrap misses criterion 3 by more than a factor of two | Revisit ADR-C02: profile, then the precomputed-plan fallback (ADR-C02), which needs Reflection's Q-6 extension point (RR-9 changes to P1) |
| A-C7 fails: an annotation instance created in code cannot be read structurally | Qualifier instances in `select` are built by a small structural API (`Qualifier.of[Named]("value" -> "x")`) until Reflection can read them; the gap goes to section 14 |
| The forked validation run cannot see the deployment the application runs with (class path, extensions) | Revisit ADR-C03: validation inside the test configuration's JVM, or only at run time |
| A CDI 4.1 rule needs information Reflection cannot give without a new phase | Add it to section 14 with its priority; if it blocks AP0, the owner decides whether Reflection takes it first |
| The native image needs any hand-written metadata | Stop: G-C3 is broken; analyse with Reflection |

### 17.7 Out of scope for AP0

Normal scopes and client proxies, interceptors, decorators (they need Reflection phase 5); request and session contexts; stage 2 of resolution; the published plugin (phase C1); `BeanManager` beyond what extensions and `Instance` need; Scala.js.

### 17.8 Expected effort

About three weeks for one engineer who knows Reflection and CDI; stop and reassess after five. An estimate, not a commitment.

### 17.9 State

| Part of 17.2 | State (2026-12-02) |
|---|---|
| `scala-ee-annotation`, `scala-ee-cdi-api` | The AP0 subset written and compiled (E-C9) |
| `scala-ee-cdi-runtime` | The core of 3.6 built: bootstrap with the lifecycle events of S §24.2 that AP0 fires (`BeforeBeanDiscovery`, `ProcessAnnotatedType`, `AfterTypeDiscovery`, `ProcessBean`, `AfterBeanDiscovery` with synthetic beans, `AfterDeploymentValidation`, `BeforeShutdown`), discovery by registry query, bean definitions with the definition errors of the catalogue below, stage-1 resolution with alternatives, `@Dependent` and `@Singleton` contexts, events (synchronous, asynchronous on virtual threads, conditional, `EventMetadata`), `Instance`, `InjectionPoint`, `BeanManager` (AP0 subset), the SE bootstrap, `CDI.current`, and `Validation.run`, the entry point for the validation mode (12.5) |
| `ap0/lib`, `ap0/app`, `ap0/broken` | Written; checks 1 to 11 and 13 pass on the JVM (E-C10) and in a native image built with `--exact-reachability-metadata` and no metadata file, with 82 identical lines (E-C12) |
| `scala-ee-cdi-validator`, `project/CdiPlugin.scala` | Built: `cdiValidate` (forked JVM over `Runtime / fullClasspath`, cached by sbt 2's action cache), `cdiApplication`, `cdiValidateOn` (`test`, `package`, `run`), `cdiStrict`, `cdiReport`; check 12 passes (E-C11). Since phase C1 M4 the published module `sbt-scala-ee-cdi` (E-C20) |
| `ap0/synth`, measurements of 17.5 | Generated by `project/SynthGen.scala` (1,000 bean classes, 3,000 injection points, 100 producers, 100 observers); measured (E-C13, table below) |
| Checks 14 and 15 | 14: the forbidden-API scan finds nothing in 243 classes, a control finds its five calls; the agent trace shows only the `ServiceLoader` resources (E-C12). 15: the native image's lines are identical to the JVM's and from run to run (E-C12); the deployment report of `cdiReport` is byte-identical across two processes once its summary carries no timing (E-C14) |
| CI | `scripts/verify-ap0.sh` (checks 1 to 15 against `ap0/expected/`, with `--native` the native image and the agent trace) and `.github/workflows/ci.yml` (Linux and Windows; Reflection checked out at `cf90778`, since M5 at `f40e476` with the Scala.js and Scala Native rows, built and published into the runner's local Ivy repository; Reflection's repository is public since 2026-12-03, so no secret is needed) (E-C15). Since phase C1 the script also runs the test suites (M1), the plugin's scripted tests and the sample (M4) and the link check (M5); since M6 CI runs it for Scala 3.9.0 and 3.10.1 on both systems (`SCALA_EE_SCALA_VERSION`). Not run yet: CI runs when the owner pushes |

**Exit criteria of 17.6 (2026-12-03):**

| Criterion | Result |
|---|---|
| 1. Checks 1 to 15 on the JVM and in a native image, Windows and Linux CI | Windows: checks 1 to 15 pass (E-C10 to E-C12, E-C14). Linux and CI not run: this machine has neither WSL nor Docker installed (E-C14). Prepared: `scripts/verify-ap0.sh [--native]` runs every check against the expected lines in `ap0/expected/`, and `.github/workflows/ci.yml` runs it on Linux and Windows after building and publishing Reflection at `cf90778` on the runner (E-C15); it runs once the owner pushes |
| 2. Native image without metadata | Met (E-C12, E-C13) |
| 3. Bootstrap of `ap0/synth`, registry included: 750 ms cold JVM (Q-C13; 300 ms before), 100 ms warm, 20 ms native | Met after the profiling 17.6 asks for (E-C14): cold JVM 653 ms, warm 15.6 ms, native 19.3 ms. Before it (E-C13): 718 ms (461 ms with JDK 25's AOT cache), 18.7 ms, 22.7 ms. The profile showed lifecycle events built and resolved for every type and bean although no extension observed them, and type-level metadata computed twice per class. Re-measured with phase C1 M3a (E-C18): cold JVM 685 ms, warm 13.9 ms; in the native image M3a is not distinguishable from the code E-C14 measured, both alternately run on a loaded machine (21.4 against 21.9 ms, then 23.0 against 22.6 ms after an optimisation of the overlay), so the 20 ms have no headroom that can be shown under load; M6 re-measures on a quiet machine. With M3b (E-C19) the cold JVM, M3a and M3b run alternately 16 times each: 715 and 735 ms in the median, fastest runs 672 and 667 ms. **Re-measured in M6 on a quiet machine (1 to 13 % load, E-C23): met**: cold JVM 687 ms, warm 14.2 ms, native 19.6 ms after one optimisation (without an enabled interceptor no chains are built; before it 20.3 ms), `cdiValidate` 775 ms cold and 16 ms on a cache hit |
| 4. `cdiValidate` of `ap0/synth`: 5 s cold, under 0.5 s on a cache hit | Met: 1.0 s cold, 16 ms for the task on a hit; sbt's own checks of the module make the whole command take several seconds (E-C13) |
| 5. Measurements recorded, section 14 updated | Done: E-C13; RR-10 note and RR-24 |

**Profile of the cold JVM (E-C13).** Of 564 ms (registry assembled), about 390 ms are Reflection's first decoding of every class specification the bootstrap reads, with the class loading and interpretation it causes, and about 220 ms the container's own work cold (19 ms warm). Measured against 300 ms the cold JVM missed by a factor of 2.4, which under 17.6 meant revisiting ADR-C02; the owner decided to keep ADR-C02 and set the cold-JVM budget to 750 ms (Q-C13, option (c), E-C7). With that, AP0 is a Go for phase C1 on Windows; Linux CI is still to run, and the profiling of the native bootstrap that 17.6 then asks for is done: with lifecycle events built only when observed and type-level metadata computed once, every budget is met (E-C14).

**Diagnostic catalogue as built** (the codes of 12.5, `Codes` in the runtime): definition errors C101 two `@Inject` constructors, C102 producer with a wildcard, C103 `@Inject` on a `val` or `def`, C104 type variable in a producer's result type (not `@Dependent`), C105 malformed disposer, C106 disposer without producer, C107 conflicting scopes, C108 an object with another scope than `@Singleton`, C109 `InjectionPoint` outside a `@Dependent` bean, C110 by-name parameter, C111 member without a dispatch case (Reflection's reason, e.g. RR-20), C112 malformed or repeated lifecycle callback, C113 malformed observer, C114 conditional observer of a `@Dependent` bean, C115 no described constructor, C116 injection or callbacks on an object, C117 generic bean not `@Dependent`, C118 producer that is also an initializer, disposer or observer, C120 `Instance`, `Provider` or `Event` without an actual type argument, C121 `@Named` without value outside a field, C122 two disposers for a producer, C123 malformed initializer, C124 `@Typed` naming a class that is no bean type, C125 an interceptor binding on a method the container does not call (needs a proxy, phase C2), C126 an interceptor method without one `InvocationContext` parameter, C127 an interceptor without a binding, with two methods of one kind, or with producers or observers, C190 a feature of a later phase (normal scopes, also a context an extension adds for one), C191 extension not instantiable, C192 malformed lifecycle observer or one that threw (also `@WithAnnotations` on another event than `ProcessAnnotatedType`), C199 problem added by an extension or a malformed change it made (a synthetic observer without observed type or notification, a bean attribute scope that is no scope, a context for a scope that has one or is none, a type added that cannot be a bean); deployment problems C201 unsatisfied, C202 ambiguous, C203 cycle of pseudo-scoped beans, C204 not decidable before Reflection phase 4, C299 problem added by an extension; warnings C301 CDI annotation on a trait, C302 class that would be a bean only through a trait's annotation, C303 a class-level binding to an `@AroundInvoke` interceptor, whose application calls are intercepted only from phase C2 on. Final for phase C1, as a table with the rule and the tests of each code: 12.5 (E-C23).

**Decisions taken while building AP0 [D]:** a bean with definition errors is still built when it has a usable constructor, so that its dependents resolve and the report lists the causes, not their consequences (the container does not start with errors); classes named through `addBeanClasses` or `addPackages` are beans without a bean-defining annotation, as in Weld SE's synthetic archive; warnings of a run-time bootstrap go to standard error with the prefix `[scala-ee-cdi]`, as Reflection's (the runtime has no logger).

---

## 18. Roadmap and acceptance criteria

### 18.1 Phases

| Phase | Goal | Main deliverables | Depends on (Reflection) | Size |
|---|---|---|---|---|
| C0 = AP0 | Prove ADR-C02 and ADR-C03 | Section 17 | Phases 1 to 3 (done) | M |
| C1 | Core container without proxies | The bean model of section 4 for pseudo-scopes; resolution stage 1; injection, lifecycle, producers, disposers, `Instance`, `InjectionPoint`; events; portable extensions and `BeanManager` (the operations of section 10 that need no proxy); lifecycle interceptors and `@AroundConstruct` (9.3); `SeContainer`; `scala-ee-cdi-api` cross-built with a link check; the published `sbt-scala-ee-cdi` with `cdiValidate` and `cdiReport`; diagnostic catalogue; the decisions on Q-C2, Q-C3, Q-C5, Q-C7, Q-C8, Q-C10, Q-C12 (taken 2026-12-02, E-C7) implemented | 1 to 3; RR-10, RR-5, RR-20 (none blocks the core) | L |
| C2 | Normal scopes and interception | `@ApplicationScoped`, `@RequestScoped`, custom normal scopes, client proxies (7.2), `RequestContextController`, `@ActivateRequestContext`, context propagation (7.5), `@AroundInvoke` interceptors (9.1, 9.2), cycles through normal scopes; decisions on Q-C1, Q-C4, Q-C9, Q-C14, Q-C15 | Reflection's generated proxies (decided 2026-12-03): RR-1 to RR-4, RR-18, RR-21, RR-26, RR-27 | L |
| C3 | Type-system depth and decorators | Resolution stage 2 (5.3): bounded wildcards, generic beans, producer bean types with supertypes; decorators (9.4); `InterceptionFactory` (9.6) | Phase 4: RR-6 to RR-8; generated proxies: RR-22 | M |
| C4 | Web-facing scopes and tooling | `@SessionScoped` through a web SPI (7.6); `scala-ee-cdi-testkit`; IDE and BSP behaviour of `cdiValidate`; source positions in diagnostics (RR-12) | RR-12 | M |
| C5 | Performance, native optimisation, 1.0 | Bootstrap at image build time (13.1, RR-14); benchmarks; API freeze; decision on Q-C11; documentation including "differences from Weld" | Phase 6 | M |
| After 1.0 | Scala.js and Scala Native | The core on both, with normal scopes and interception through Reflection's generated proxies (13.3; Q-C6 answered 2026-12-03) | RR-17; generated proxies on both platforms | M |

AP0 (C0) needs nothing from Reflection that does not exist. Phase C1 needs RR-10 for the published plugin, RR-5 for the `Annotated` scope and RR-20 for opaque-typed injection; none of them blocks its core. C2 starts when Reflection's generated proxies (the owner's decision of 2026-12-03, replacing phase 5's JDK proxies) deliver RR-1 to RR-4, RR-18, RR-21, RR-26 and RR-27; C3 when phase 4 delivers RR-6 to RR-8 and the generated proxies RR-22. Reflection's roadmap says "Dependency injection needs phases 1, 2, 3 and 5" (Refl. 18); this document refines it: AP0 and phase C1 need only 1 to 3, normal scopes and interception need Reflection's generated proxies, full assignability needs 4.

### 18.2 Acceptance criteria per phase

Every phase additionally requires: the conformance suite (18.3) green on the JVM and in a native image, on Linux and Windows, for Scala 3.9 LTS and the current Next release; no new forbidden-API finding; every unsupported construct the phase introduces covered by a negative test with its diagnostic code.

**Phase C1:**
* Every rule of sections 4 and 6 for pseudo-scoped beans has a conformance test that names its CDI 4.1 section; every definition error and deployment problem of the catalogue has a negative test, at bootstrap and in `cdiValidate`.
* An external sample build consumes the published plugin with one `addSbtPlugin` line and `cdiApplication := true`, as Reflection's `samples/hello` does.
* `cdiValidate` of a three-module build fails on a deployment problem that only the application module's class path shows, and passes each library module alone.
* Bootstrap and validation budgets of 17.6 hold for the synthetic module, re-measured.
* `scala-ee-cdi-api` links for Scala.js and Scala Native.

**Phase C2:**
* A normal-scoped final class and a case class, each behind a trait, and a class Reflection can proxy, through its class type, are injected through client proxies on the JVM, in a native image, on Scala.js and on Scala Native, without hand-written metadata; an injection point whose type the bean's registered proxy does not implement fails at build time with C2xx.
* Self-invocation of an intercepted bean is not intercepted, with whichever proxy form Reflection provides (Q-C15).
* Request context: activation by `RequestContextController` and `@ActivateRequestContext`, an inactive context raising `ContextNotActiveException`, propagation into a `Future` through the propagating `ExecutionContext`.
* Interceptors: ordering by priority, bindings with members and `@Nonbinding`, stereotype-declared bindings, `proceed` zero, one and several times, an interceptor instance per contextual instance (A-C8); the diagnostics of 9.5.
* A cycle through a normal-scoped bean resolves; a pseudo-scoped cycle still fails.
* Per-call overhead of a client proxy with and without two interceptors measured against Reflection's 11.8 plus the context lookup.

**Phase C3:**
* The assignability table of 5.1 is covered for every row, against the CDI 4.1 rules, with `Unknown` reported as a deployment problem.
* A producer of `ArrayBuffer[String]` satisfies an injection point of `Seq[String]` (RR-8).
* Decorators: order, interaction with interceptors, `export`-based forwarding, decorator instances per contextual instance.

**Phase C4 and C5:** as listed in 18.1, with the session scope tested through the web module's SPI and the image-build-time bootstrap measured against the run-time bootstrap.

### 18.3 Testing strategy

| Layer | Content |
|---|---|
| Conformance suite | Organised by CDI 4.1 section; each test names the section and, where one exists, the assertion of the CDI TCK it ports. The TCK itself is Java code against `jakarta.*` and cannot run (R-C11). Runs as one program on the JVM and as a native image, with identical lines, as Reflection's conformance suite does (Refl. 14.1) |
| Negative suite | One fixture per definition error and deployment problem; checks the code and the message at bootstrap and in `cdiValidate` |
| Build tests | sbt scripted tests: the sample, multi-module validation, cache hits, strict mode |
| Benchmarks | Bootstrap, first lookup, proxied call, event delivery; JMH on the JVM, loops in the native image |
| Platform checks | Link checks for Scala.js and Scala Native of the API (phase C1) and later of the core |

### 18.4 Phase C1: working plan

The order in which phase C1's deliverables (18.1) and acceptance criteria (18.2) are built, from AP0's state (17.9). Each milestone ends with its checks green on the JVM and in a native image, evidence, and this document updated.

| Milestone | Content | Why in this order |
|---|---|---|
| M1 Test suites | Module `scala-ee-cdi-tests` (12.1): the negative suite, one case per code of the diagnostic catalogue (17.9), checked at bootstrap and through the validation entry point with the same class selection; the conformance suite by CDI 4.1 section for what AP0 built (sections 4 to 8 for pseudo-scopes); one program, JVM and native image, identical lines. Prerequisite: a deployment per test case, selected with `SeContainerInitializer.disableDiscovery()` and `addBeanClasses`, and the same selection for the validator | AP0 tested its happy path and six problems; most of the catalogue has no test yet. Every later milestone adds cases here |
| M2 Interception without proxies | `InvocationContext`, interceptor classes with `@AroundConstruct`, `@PostConstruct`, `@PreDestroy`, and `@AroundInvoke` around the business methods the container calls itself (producers, disposers, observers), 9.3 | Needs no Reflection phase 5; phase C2 adds the proxy path to the same chain |
| M3 The extension SPI | `ProcessInjectionPoint`, `ProcessInjectionTarget`, `ProcessBeanAttributes`, `ProcessProducer`, `ProcessObserverMethod`, `configureAnnotatedType`, `@WithAnnotations`, the additions of `BeforeBeanDiscovery` and `AfterBeanDiscovery` (`addObserverMethod`, `addContext`), the rest of `BeanManager` that needs no proxy (10). Built in two steps: **M3a** the annotation overlay and everything that changes metadata (`configureAnnotatedType`, `@WithAnnotations`, `BeforeBeanDiscovery`, `ProcessInjectionPoint`, `ProcessBeanAttributes`, `ProcessObserverMethod`, `addObserverMethod`, `addContext`, three `BeanManager` methods); **M3b** what wraps or replaces how instances are made (`ProcessInjectionTarget` with `InjectionTarget`, `ProcessProducer` with `Producer`, the subtypes of `ProcessBean`, `getInjectionTargetFactory`, `getContexts`) | R-C7: the SPI is large; it is built against the suites of M1. M3a first: M3b's wrappers build on metadata that M3a lets extensions change |
| M4 The published plugin | `sbt-scala-ee-cdi` from `project/CdiPlugin.scala`, resolving `scala-ee-cdi-validator` itself; an external sample build with one `addSbtPlugin` line; three-module validation; scripted tests (18.2) | The plugin's behaviour is settled by AP0 (E-C11); publishing it is packaging |
| M5 API on Scala.js and Scala Native | `scala-ee-annotation` and `scala-ee-cdi-api` cross-built, with a link check per platform (13.3) | Independent of the runtime; the API must not grow JVM-only types meanwhile |
| M6 Close | Budgets of 17.6 re-measured, diagnostic catalogue final, phase report | |

**M1 as built (2026-12-03, E-C16).** `scala-ee-cdi-tests` holds the conformance suite, 46 checks from S §2.2 to §25 (bean types, qualifiers with members and `@Nonbinding`, names, alternatives, stereotypes, constructors, field and initializer order, type-level and member-level inheritance, producers, disposers and their receivers, `InjectionPoint`, dependents, `@TransientReference`, `Instance` and `Provider`, event ordering, qualifiers, metadata, asynchronous and conditional observers, the lifecycle events, veto, synthetic beans, shutdown order, extensions with discovery disabled), and the negative suite, 36 cases that cover every code of the catalogue but C302, which only discovery produces and `ap0/app` covers. Every case selects its own deployment; each negative case is bootstrapped at run time and through the validation entry point, and both report exactly its code. One program, 83 lines, identical on the JVM and in a native image without metadata; `scripts/verify-ap0.sh` compares it with `scala-ee-cdi-tests/expected.txt`. What the suites found and what was fixed: `@Produces @Inject` reported as C116 on an object and twice (C118 and C123) on a class, now C118 once; the subject of C112 was a `SymbolId`; a by-name parameter or `@Named` without value was followed by an unsatisfied or undecidable dependency, now the injection point is marked invalid and not resolved; extensions were discovered with discovery disabled, unlike Weld SE.

**M2 as built (2026-12-03, E-C17).** `@AroundInvoke`, `@AroundConstruct` and `InvocationContext` in `scala-ee-cdi-api`; interceptor classes with their bindings (also through stereotypes and with `@Nonbinding` members), priorities and interceptor methods; chains for `@AroundConstruct`, `@PostConstruct` and `@PreDestroy` from class-level bindings, and `@AroundInvoke` chains around producer, disposer and observer methods from class- and method-level bindings; one interceptor instance per intercepted instance (ADR-C17), without any proxy (9.3). New codes C125, C126, C127 and the warning C303; C190 now means normal scopes only. Tested by six conformance checks and four negative cases (52 and 39 in all, JVM and native image).

**M3a as built (2026-12-03, E-C18).** In `scala-ee-cdi-api` the lifecycle events and configurators of 10.1 to 10.3 in Scala types (`AnnotatedTypeConfigurator` with member and parameter configurators, `@WithAnnotations`, `ProcessInjectionPoint`, `InjectionPointConfigurator`, `ProcessBeanAttributes`, `BeanAttributesConfigurator`, `ObserverMethod`, `ProcessObserverMethod`, `ObserverMethodConfigurator`, the additions of `BeforeBeanDiscovery` and `AfterBeanDiscovery`, `InterceptionType`) and three `BeanManager` methods (10.4). In the runtime the annotation overlay through which the bootstrap reads every annotation (10.2), the events in the order of 10.1, synthetic observers and the contexts of extensions (10.3); observers declared and synthetic share one base, so that `ProcessObserverMethod` and `addObserverMethod` use one configurator. No new code: C190, C192 and C199 cover the new problems (17.9). Tested by 17 conformance checks and four negative cases (69 and 43 in all, JVM and native image); every new case passed on its first run, and the 52 and 39 earlier ones were unchanged. A deployment without extensions never consults the empty overlay; the budgets of 17.6 re-measured (17.9): on the JVM met, in the native image M3a not distinguishable from M2 on a loaded machine. M3b remains (table above).

**M3b as built (2026-12-03, E-C19).** In `scala-ee-cdi-api` `Producer`, `InjectionTarget`, `ProcessInjectionTarget`, `ProcessProducer` with `ProducerConfigurator`, `ProcessManagedBean`, `ProcessProducerMethod`, `ProcessProducerField`, `ProcessSyntheticBean`, `AnnotatedMember` and `AnnotatedParameter` (the read views the configurators now extend), `InjectionTargetFactory`, `BeanContainer.getContexts` and `BeanManager.getInjectionTargetFactory`. In the runtime managed beans and producers make their instances through a replaceable injection target or producer (10.1), the events follow S §24.4.4 per bean (before, `ProcessBean` and `ProcessObserverMethod` came in a pass after all definitions), and injection targets are built at run time (10.4). No new code: an observer that calls `setProducer` and `configureProducer` in one notification throws and is C192; `addDefinitionError` is C199. Tested by eight conformance checks, one of them the whole order of S §24.4.4 for an object with a producer property, a bean without injection points and a bean with a constructor injection point, a producer method, a disposer and an observer, and two negative cases (77 and 45 in all, JVM and native image); every new case passed on its first run, the earlier ones were unchanged. Not built: `getProducerFactory`, `createInjectionPoint`, the invokers of S ch. 10, and the `IllegalStateException` for event methods called after their notification (S §23.6). On the cold JVM, M3b and M3a run alternately are within the machine's spread (735 against 715 ms in the median, E-C19). With M3b, milestone M3 is complete.

**M4 as built (2026-12-03, E-C20).** The module `sbt-scala-ee-cdi` (12.1, 12.4) holds the plugin that was `project/CdiPlugin.scala`, now `ScalaEeCdiPlugin`, with managed dependencies on the container and the validator resolved in `cdi-tool`; the metabuild compiles the same sources for the AP0 fixtures. Where the artifacts go was the owner's decision (E-C7): `publishLocal` of this build's own five modules (`scala-ee-annotation`, `scala-ee-cdi-api`, `-runtime`, `-validator`, `sbt-scala-ee-cdi`) into the local Ivy repository, never an artifact of Reflection. Two scripted tests consume the published plugin: `cdi/basic` (two modules, managed dependencies, validation before `run`, the container started through `ServiceLoader`, the report of the application) and `cdi/three-modules` (each library passes `cdiValidate` alone; the application's class path holds two beans of one type, so its `cdiValidate`, `package` and `run` fail with C202, while `compile` passes). The external build `samples/hello` has one `addSbtPlugin` line and `cdiApplication := true`; `run` validates and prints "Hello, Scala EE CDI!". Both scripted tests and the sample passed on their first run; `scripts/verify-ap0.sh` and CI run them. The two phase C1 criteria of 18.2 on the plugin hold. Not built: `cdiProxyShapes` (12.4, phase C2).

**M5 state (2026-12-03, E-C21).** Not built: Reflection publishes `scala-ee-reflection-api` and `-runtime` for the JVM only (its Scala.js and Scala Native rows set `publish / skip := true`, at `cf90778` and at `master` `f40e476`), so neither module of M5 can be compiled or linked on the other platforms from published artifacts: RR-25 (14). The owner decided to have Reflection publish first, which also brings its phase 5 for phase C2 (E-C21). What M5 then needs in this build: `scala-ee-annotation` and `scala-ee-cdi-api` as `projectMatrix`; one platform seam, the provider lookup of `CDIProvider`, which uses `ServiceLoader` (on the JVM unchanged, elsewhere Reflection's module lists), the only JVM-only construct in both modules; a link-check program with identical lines on the three platforms.

**M5 as built (2026-12-03, E-C22).** The owner published Reflection `master` `f40e476` into the local Ivy repository, with the Scala.js and Scala Native variants of its api and runtime (RR-25 met for this build) and with its phase 5. First this build was verified against it unchanged: every check of `scripts/verify-ap0.sh --native` passed with a fresh action cache. Then: `scala-ee-annotation` and `scala-ee-cdi-api` as `projectMatrix` for the JVM, Scala.js and Scala Native (rows `annotation`, `api` and their `JS` and `Native` rows; sbt-scalajs 1.23.0, sbt-scala-native 0.5.13, Reflection's versions); `ProviderDiscovery` as the platform seam of `CDIProvider` (13.3), with a message that names no class path; the link-check program `platforms/link-check` and the task `linkCheck` (`project/LinkCheck.scala`), 22 lines identical on the JVM, Node.js and natively on the first run; a step in `scripts/verify-ap0.sh` and CI, whose Reflection pin moved to `f40e476` with the Scala.js and Scala Native rows published. The phase C1 criterion of 18.2 "`scala-ee-cdi-api` links for Scala.js and Scala Native" holds. The Scala.js and Scala Native rows of this build are publishable but not published: nothing consumes them yet.

**M6 as built (2026-12-03, E-C23).** The close of phase C1, with the phase report `docs/phase-c1/report.md`. The budgets of 17.6 re-measured on a quiet machine: met, the native one only after an optimisation of the definitions phase, which M2 and M3 had grown by 1.3 ms (17.9). The diagnostic catalogue final, as a table in 12.5; the one code without a negative case, C302, which only discovery produces, now checked in check 12. An audit of the rules of sections 4 and 6 against AP0's checks and the conformance suite found eight rules without a test; seven conformance checks and one negative case were added (84 and 46 in all), and every one passed on its first run. The Scala version is selectable with `SCALA_EE_SCALA_VERSION`; with Scala 3.10.1, the Next release, every check passes on the JVM and in a native image, the plugin's scripted tests and the sample left out, because the published artifacts are built with 3.9 LTS. Open (report, section 6): the Linux CI run, and the metadata beans `Bean[T]` and `@Intercepted Bean[T]` of S §5.5.8, which the bean model of 4.1 lists and phase C1 did not build.

**Bean metadata as built (2026-12-03, E-C24).** The owner's answer to the report's open item: built. `@Intercepted` in `cdi.inject` (S §5.5.8); the resolver's built-in targets `Bean[T]` with `@Default` (the bean that declares the injection point: the class declaring a constructor, field or initializer, a producer method's result type) and `@Intercepted Bean[?]` in interceptors, whose instances carry the bean they intercept in their creational context (ADR-C17); everything else is the new definition error C128 (12.5). `Interceptor[T]` metadata, which needs the SPI's `Interceptor` trait, is not built. Tested by three conformance checks and three negative cases (87 and 49 in all), all green on the first run, with Scala 3.9.0 and 3.10.1.

---

## Appendix A — Evidence

| Id | Kind | Content | Where |
|---|---|---|---|
| E-C1 | exp | Registry probe on the JVM: stand-in CDI annotations, beans across two modules, the queries a container needs (P1 to P5) and a miniature container (P6); the same sources under `reflectionScope := Annotated` | `docs/evidence/E-C1-probe-run.txt` (summary and findings), `docs/evidence/E-C1-probe-run-raw.txt` (sbt log), `spikes/registry-probe/` |
| E-C2 | exp | Language facts: `export` implements abstract trait members; `ScopedValue` final in JDK 25 and not inherited by a started thread | `docs/evidence/E-C2-lang-facts.txt`, `spikes/lang-facts/Lang.scala` |
| E-C3 | exp | The probe of E-C1 as a native image with `--exact-reachability-metadata` and no metadata file: 45 lines identical to the JVM's | `docs/evidence/E-C3-native-probe.txt`, `docs/evidence/E-C3-native-run-raw.txt` |
| E-C4 | doc, src | Jakarta CDI 4.1 specification (S), CDI 5.0 (S5), Jakarta EE 11 Platform (P), Jakarta Interceptors 2.2; the CDI API source at the tags 3.0.0, 4.0.0 and 4.1.0 and `jakarta.inject` 2.0.1, read on 2026-12-02; statements on toString of client proxies (S §5.4.1), bean-defining annotations (S §2.5.1), interfaces (S ch. 4) and asynchronous observers (S §6.6.1) re-checked against the specification text | Appendix B |
| E-C5 | doc, src | Weld: reference guide (latest, Weld 7.0), release posts for 6.0 and 7.0, the `weld/core` sources named in 3.6 (`main` branch; 6.0.0.Final `pom.xml`), Weld Testing | Appendix B |
| E-C6 | doc, src | Prior art: Quarkus ArC guides and sources, Micronaut 5.2 guide, Dagger developer guide and sources, Avaje Inject documentation, MacWire README, distage documentation, Spring Framework AOT and AOP documentation | Appendix B |
| E-C7 | rec | The owner's rules of 2026-12-01 (in the brief of this work) and decisions of 2026-12-02 (CDI of Jakarta EE 11 with Weld as the template; the CDI API with Scala types for Scala.js, legacy removed) and of 2026-12-03, among them Reflection's proxies generated as Scala source for traits and classes on every platform (relayed by Reflection's main session) | `docs/evidence/E-C7-owner-decisions.md` |
| E-C8 | exp | Opaque types with Reflection as built: represented and resolvable, a producer property readable, constructors and methods with opaque-typed parameters not invocable (R101) | `docs/evidence/E-C8-opaque-types.txt`, `docs/evidence/E-C8-opaque-run-raw.txt`, probe lines P7 |
| E-C9 | exp | `Instance.select` and `Event.select`: CDI's two forms as two Scala overloads with the same argument list are ambiguous; one polymorphic method infers `U = Nothing` under a member selection with an inline token such as `TypeToken`; `select(qualifiers*)` plus `select[U]` without value arguments works in every pattern; the API module under `reflectionScope := Annotated` describes its 26 annotation classes and enums without a diagnostic | `docs/evidence/E-C9-select-inference.txt`, `spikes/select-overload/`, `scala-ee-cdi-api/src/test/scala/.../SelectInference.scala` |
| E-C10 | exp | The first AP0 run on the JVM: the runtime core over `ap0/lib` and `ap0/app`, checks 1 to 11 and 13 of 17.4 except check 12, and `ap0/broken` failing with the six problems of check 11 | `docs/evidence/E-C10-ap0-jvm.txt`, `docs/evidence/E-C10-ap0-jvm-raw.txt`, `ap0/` |
| E-C11 | exp | Check 12: `cdiValidate` passes `ap0/app` (24 beans), checks only definitions in `ap0/lib`, fails `ap0/broken` with the six problems of check 11, is a cache hit on the second run and before `package`; the hang of a first version that hooked `packageBin` (thread dump) | `docs/evidence/E-C11-cdivalidate.txt`, `docs/evidence/E-C11-cdivalidate-raw.txt`, `docs/evidence/E-C11-sbt-hang.jstack.txt`, `project/CdiPlugin.scala` |
| E-C12 | exp | The AP0 program as a native image with `--exact-reachability-metadata` and no metadata file: 82 lines identical to the JVM's and from run to run; the forbidden-API scan (0 in 243 classes, a control finds 5); the agent trace (only the `ServiceLoader` resources) | `docs/evidence/E-C12-native-scan-agent.txt`, `docs/evidence/E-C12-*-lines.txt`, `docs/evidence/E-C12-agent-reachability-metadata.json`, `scripts/forbidden-api.sh` |
| E-C13 | exp | The measurements of 17.5 over `ap0/synth` (1,110 beans): cold, AOT-cached and warm JVM, native image, first lookup, first event, heap, `cdiValidate` cold and on a cache hit, executable size; the profile of the cold bootstrap | `docs/evidence/E-C13-measurements.txt`, `docs/evidence/E-C13-measure-raw.txt`, `scripts/measure-synth.sh`, `project/SynthGen.scala`, `ap0/synth/` |
| E-C14 | exp | Check 15 completed (`cdiReport` byte-identical across processes once its summary carries no timing); no WSL or Docker on this machine; the profile of the native bootstrap (phase timings, Java Flight Recorder) and its optimisation: cold JVM 653 ms, warm 15.6 ms, native 19.3 ms | `docs/evidence/E-C14-profile-and-report.txt`, `docs/evidence/E-C14-measure-raw.txt`, `docs/evidence/E-C14-cdi-report.txt` |
| E-C15 | exp | `scripts/verify-ap0.sh --native` passes every AP0 check locally against `ap0/expected/` (2 min); `.github/workflows/ci.yml` prepared for Linux and Windows, building Reflection at `cf90778` on the runner; not run until pushed | `docs/evidence/E-C15-ci.txt`, `docs/evidence/E-C15-verify-ap0-local.txt`, `scripts/verify-ap0.sh`, `.github/workflows/ci.yml`, `ap0/expected/` |
| E-C16 | exp, src | Phase C1 M1: the conformance suite (46 checks by CDI section) and the negative suite (36 cases, every code of the catalogue but C302), JVM and native image with identical lines; four defects of the bootstrap found and fixed; Weld SE loads `ServiceLoader` extensions only with discovery enabled (`Weld.getExtensions()`) | `docs/evidence/E-C16-test-suites.txt`, `docs/evidence/E-C16-verify-local.txt`, `scala-ee-cdi-tests/` |
| E-C17 | exp | Phase C1 M2: interception without proxies, lifecycle (`@AroundConstruct`, `@PostConstruct`, `@PreDestroy`) and `@AroundInvoke` around producer, disposer and observer methods; 52 conformance checks and 39 negative cases on the JVM and as a native image | `docs/evidence/E-C17-interception.txt`, `docs/evidence/E-C17-verify-local.txt`, `scala-ee-cdi-runtime/.../Interception.scala` |
| E-C18 | exp | Phase C1 M3a: the annotation overlay, `@WithAnnotations`, the additions of `BeforeBeanDiscovery`, `ProcessInjectionPoint`, `ProcessBeanAttributes`, `ProcessObserverMethod`, synthetic observers, contexts of extensions, three `BeanManager` methods; 69 conformance checks and 43 negative cases on the JVM and as a native image; the budgets of 17.6 re-measured | `docs/evidence/E-C18-extension-spi.txt`, `docs/evidence/E-C18-verify-local.txt`, `scala-ee-cdi-runtime/.../Lifecycle.scala` |
| E-C19 | exp, spec | Phase C1 M3b: injection targets and producers, `ProcessInjectionTarget`, `ProcessProducer`, the subtypes of `ProcessBean`, the event order of S §24.4.4 per bean (read in the specification), `getInjectionTargetFactory`, `getContexts`; 77 conformance checks and 45 negative cases on the JVM and as a native image | `docs/evidence/E-C19-instances-spi.txt`, `docs/evidence/E-C19-verify-local.txt`, `scala-ee-cdi-runtime/.../Model.scala` |
| E-C20 | exp, src | Phase C1 M4: `sbt-scala-ee-cdi` published locally with this build's own modules (owner's decision, E-C7), scripted tests `cdi/basic` and `cdi/three-modules`, the external build `samples/hello` with one line; Reflection's `master` seen with its phase 5 merged, the local Reflection artifacts older | `docs/evidence/E-C20-published-plugin.txt`, `docs/evidence/E-C20-verify-local.txt`, `sbt-scala-ee-cdi/` |
| E-C21 | src | Phase C1 M5 blocked: Reflection publishes its api and runtime for the JVM only (`publish / skip := true` on the Scala.js and Scala Native rows, read at `cf90778` and `f40e476`), RR-25; the one JVM-only construct of the API (`ServiceLoader` in `CDIProvider`); the owner's decision to have Reflection publish first | `docs/evidence/E-C21-platforms-blocked.txt` |
| E-C22 | exp | Phase C1 M5: this build verified unchanged against Reflection `f40e476` (with phase 5) as the owner published it, Scala.js and Scala Native variants included; `scala-ee-annotation` and `scala-ee-cdi-api` as `projectMatrix`, the provider lookup as a platform seam, the link check with 22 lines identical on the JVM, Node.js and natively; CI pinned to `f40e476` | `docs/evidence/E-C22-platforms.txt`, `docs/evidence/E-C22-verify-local.txt`, `platforms/link-check/` |
| E-C23 | exp | Phase C1 M6: the budgets of 17.6 on a quiet machine (cold JVM 687 ms, warm 14.2 ms, native 19.6 ms after an optimisation, `cdiValidate` 775 ms and 16 ms), the diagnostic catalogue final, the audit of sections 4 and 6 with eight tests added, every check with Scala 3.9.0 and 3.10.1 | `docs/evidence/E-C23-close.txt`, `docs/evidence/E-C23-verify-local.txt`, `docs/phase-c1/report.md` |
| E-C24 | exp, spec | The bean metadata of S §5.5.8 after M6: `Bean[T]` and `@Intercepted Bean[?]` as built-in injection targets, C128; 87 conformance checks and 49 negative cases with Scala 3.9.0 and 3.10.1 | `docs/evidence/E-C24-bean-metadata.txt`, `docs/evidence/E-C24-verify-local.txt` |

Evidence of Scala EE Reflection is cited as "Refl. E-n" and lives in that repository (`docs/ARCHITECTURE.md`, Appendix A).

## Appendix B — Sources

**Jakarta EE and CDI**
* Jakarta CDI 4.1 specification: https://jakarta.ee/specifications/cdi/4.1/jakarta-cdi-spec-4.1.html, release page https://jakarta.ee/specifications/cdi/4.1/
* Jakarta CDI 5.0 specification: https://jakarta.ee/specifications/cdi/5.0/jakarta-cdi-spec-5.0.html; release record https://projects.eclipse.org/projects/ee4j.cdi/releases/cdi-5.0
* Jakarta EE 11 Platform: https://jakarta.ee/specifications/platform/11/jakarta-platform-spec-11.0.html; Jakarta EE 12: https://jakarta.ee/specifications/platform/12/
* Jakarta Interceptors 2.2: https://jakarta.ee/specifications/interceptors/2.2/jakarta-interceptors-spec-2.2.html
* CDI API source: https://github.com/jakartaee/cdi (tags 3.0.0, 4.0.0, 4.1.0); Jakarta Inject: https://github.com/jakartaee/inject (tag 2.0.1)

**Weld**
* Reference guide: https://docs.jboss.org/weld/reference/latest/en-US/html_single/
* Releases: https://weld.cdi-spec.org/posts/weld-6-0-0-final/, https://weld.cdi-spec.org/posts/weld-7-0-0-final/, https://weld.cdi-spec.org/get-started/, https://github.com/weld/core/releases
* Sources: https://github.com/weld/core (`impl/.../bootstrap/WeldStartup.java`, `Validator.java`, `bean/proxy/ProxyFactory.java`, `ClientProxyFactory.java`, `ClientProxyProvider.java`, `ContextBeanInstance.java`, `InterceptedSubclassFactory.java`, `InterceptionDecorationContext.java`, `DecoratorProxyFactory.java`, `contexts/CreationalContextImpl.java`, `AbstractContext.java`, `resolution/TypeSafeResolver.java`, `BeanTypeAssignabilityRules.java`, `event/ObserverNotifier.java`, `environments/se/.../Weld.java`, `weld-lite-extension-translator/.../LiteExtensionTranslator.java`)
* Weld Testing: https://github.com/weld/weld-testing
* Weld in a native image (Helidon): https://lists.jboss.org/pipermail/weld-dev/2020-July/003826.html

**Prior art**
* Quarkus: https://quarkus.io/guides/cdi-reference, https://quarkus.io/guides/cdi, https://quarkus.io/guides/cdi-integration, https://quarkus.io/guides/writing-extensions
* Micronaut: https://docs.micronaut.io/5.2.x/core/
* Dagger: https://dagger.dev/dev-guide/, https://dagger.dev/dev-guide/compiler-options, https://dagger.dev/dev-guide/spi
* Avaje Inject: https://avaje.io/inject/, https://github.com/avaje/avaje-inject/blob/master/graalvm-native-image.md
* MacWire: https://github.com/softwaremill/macwire
* distage: https://izumi.7mind.io/distage/, https://izumi.7mind.io/distage/distage-framework.html, https://izumi.7mind.io/distage/advanced-features.html
* Spring: https://docs.spring.io/spring-framework/reference/core/aot.html, https://docs.spring.io/spring-framework/reference/core/aop/proxying.html

**Scala EE Reflection**
* `docs/ARCHITECTURE.md` (draft 0.9), `docs/ap0/proxy-poc.md`, `docs/phase3/report.md`, `samples/hello`, `scala-ee-reflection-api/src/main/scala/com/anjunar/scalaee/reflection/`, `spikes/ap0-proxy/`, at `master` `72d36b5`

## Appendix C — Change log

| Version | Date | Change |
|---|---|---|
| Draft 0.1 | 2026-12-02 | First draft: sections 1 to 18, evidence E-C1 to E-C8, requirements RR-1 to RR-22 on Reflection, open questions Q-C1 to Q-C12. Revised the same day after an independent review: interception of container-invoked methods (9.3), decorator routing per member with target-less delegate proxies (9.4), two proxy layers (ADR-C17), empty shapes for classes without traits (RR-21), extensions and proxy shapes (10.1), opaque types measured (E-C8, RR-20), `InjectionPoint` without an injection point (6.6), `Instance` not a collection, `during` kept on `@Observes`, the primary constructor as ADR-C16. The owner's decisions of 2026-12-02 (E-C7) changed the brief's emphasis from CDI Lite with build compatible extensions to CDI 4.1 with Weld as the template |
| Draft 0.2 | 2026-12-02 | The owner's answers to Q-C2, Q-C3, Q-C5, Q-C7, Q-C8, Q-C10 and Q-C12, all as recommended (E-C7), applied where each was raised (2.3, 3.5, 4.3, 5.1, 6.1, 6.7, 10.5, 11.2, 12.4, ADR-C03, ADR-C15, 16.4); the module `scala-ee-annotation` added (12.1, 17.2); Reflection re-checked at `master` `cf90778`: RR-11 built. AP0 started: the build, `scala-ee-annotation` and the AP0 subset of `scala-ee-cdi-api` written and compiled; one `select` instead of two overloads (11.3, E-C9); Reflection's `@notInherited` on CDI's non-inherited annotation classes (4.8); the API modules under `reflectionScope := Annotated` (12.3). Then, the same day: the runtime core of AP0 and the fixture `ap0/lib`, `ap0/app`, `ap0/broken`, passing checks 1 to 11 and 13 on the JVM (17.9, E-C10); the one `select` withdrawn for two methods, `select(qualifiers*)` and `select[U]`, after the fixture showed `U = Nothing` (11.3, E-C9 parts 5 to 7); the diagnostic catalogue as built (17.9); RR-23 |
| Draft 0.3 | 2026-12-03 | AP0 completed but for Linux CI: `scala-ee-cdi-validator` and `cdiValidate`, `cdiReport` in `project/CdiPlugin.scala`, check 12 (E-C11); the native image of the AP0 program with identical lines, the forbidden-API scan and the agent trace, checks 14 and 15 in part (E-C12); `ap0/synth` and the measurements of 17.5 with a profile of the cold bootstrap (E-C13); 17.9 with the exit criteria of 17.6; Q-C13 raised and decided by the owner on the same day, option (c): 750 ms on a cold JVM, ADR-C02 kept (E-C7); RR-24 (P2) (member-level annotation index), RR-10 extended (`packageBin` and the second pass), A-C2 measured, A-C3 verified, 12.5 as built. Then: check 15 completed and the native bootstrap profiled and optimised, every budget of 17.6 met (E-C14); `scripts/verify-ap0.sh` and the CI workflow for Linux and Windows (E-C15) |
| Draft 0.4 | 2026-12-03 | Phase C1 begun: its working plan (18.4); milestone M1 built, `scala-ee-cdi-tests` with the conformance suite by CDI section and the negative suite over the diagnostic catalogue, on the JVM and as a native image, run by `scripts/verify-ap0.sh` and CI (E-C16); the defects they found fixed; 10.1 corrected (extensions with discovery disabled, as Weld SE) |
| Draft 0.5 | 2026-12-03 | Phase C1 M2: interception without proxies (9.3 as built, 18.4, E-C17); `InvocationContext.member` an `Option` (9.2, 11.3); codes C125 to C127 and C303 (17.9) |
| Draft 0.6 | 2026-12-03 | Phase C1 M3 split into M3a and M3b (18.4); M3a built: the annotation overlay (10.2 as built), the lifecycle events that change metadata (10.1), synthetic observers and the contexts of extensions (10.3), three `BeanManager` methods (10.4), E-C18; C190, C192 and C199 extended (17.9); A-C7 verified |
| Draft 0.7 | 2026-12-03 | Phase C1 M3b built, M3 complete: injection targets and producers with `ProcessInjectionTarget` and `ProcessProducer`, the subtypes of `ProcessBean` (`ProcessProducerMethod` and `ProcessProducerField` as `ProcessBean[T]`, a decision), the event order of S §24.4.4 per bean (10.1), `getInjectionTargetFactory` and `getContexts` (10.4), E-C19 |
| Draft 0.8 | 2026-12-03 | Phase C1 M4 built: the published plugin `sbt-scala-ee-cdi` (12.1, 12.4 as built), published locally with this build's own modules after the owner's decision (E-C7), its scripted tests and `samples/hello` in `scripts/verify-ap0.sh` and CI (18.4), E-C20; section 14: Reflection's phase 5 seen on its `master`; M5 found blocked by RR-25, the API audited for Scala.js and Scala Native, E-C21 |
| Draft 0.9 | 2026-12-03 | Phase C1 M5 built after the owner published Reflection `f40e476` with its Scala.js and Scala Native variants (RR-25 met, 14): the API and the annotations as `projectMatrix`, the provider lookup as a platform seam, the link check (13.3, 18.4), CI pinned to `f40e476`, E-C22; 3.1 and the "Builds on" line name the new Reflection commit |
| Draft 0.10 | 2026-12-03 | Phase C1 M6: budgets re-measured and met (17.9), the catalogue final as a table (12.5), an audit of sections 4 and 6 with eight tests added, Scala 3.10.1 in the verification (18.4), the phase report `docs/phase-c1/report.md`, E-C23 |
| Draft 0.11 | 2026-12-03 | The owner's decision of 2026-12-03 on Scala EE Reflection's proxies applied: generated at build time as Scala source for traits and classes, the same mechanism on every platform, replacing the JDK interface proxies of Reflection's phase 5 (E-C7). ADR-C05 revised (7.2 rewritten: legal injection point types are the types the registered proxy implements); ADR-C09, ADR-C16 and ADR-C17 given what changes for them; 1, 2.1 to 2.3, 3.6, 3.7, 4.1, 9.1, 9.2, 9.4 to 9.6, 12.1, 13.1, 13.3, 16.6, 18.1 and 18.2 adjusted; section 14 notes Reflection's revision 9 and adds RR-26 (class proxies with dependency-taking primary constructors) and RR-27 (both proxy forms, defined semantics); 16: R-C1, R-C2, R-C4 and R-C8 reduced or restated, R-C12 and R-C13 new, A-C1 and A-C8 restated, A-C10 and A-C11 new, Q-C6 answered, Q-C14 and Q-C15 new. What depends on Reflection's design, not settled on 2026-12-03, is marked as an assumption or open question |
| Draft 0.12 | 2026-12-03 | The bean metadata of S §5.5.8, open after M6, built: `@Intercepted`, the built-in targets `Bean[T]` and `@Intercepted Bean[?]`, the definition error C128 (4.1, 12.5, 18.4), E-C24; for the handover to another agent: `docs/handover.md` (state, open items, working notes), stale statements of 12.4 and 17.9 brought up to date |
