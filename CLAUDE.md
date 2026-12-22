# Scala EE CDI — instructions for agents

## What this project is

Scala EE CDI is a dependency-injection container for Scala 3 with the concepts, names and semantics of **CDI 4.1**
(the CDI of Jakarta EE 11), built the way **Weld** is built (a container that bootstraps at run time, fires the
container lifecycle events to portable extensions, validates the deployment). It is the second member of the Scala EE
family and is built on **Scala EE Reflection**.

State (2026-12-22): 1.1.0 is released; `master` is 1.2.0-SNAPSHOT, `1.1.x` and `1.0.x` the release lines. Architecture draft 0.49, 1.2: no C301 for a trait's annotation that an extension declared as a stereotype of `@Dependent` alone, the `@Path` of a REST contract (4.8, E-C70). 1.0.1, prepared on Reflection 1.0.2-SNAPSHOT and not released on its own, has C134 from Reflection's R117 and F-AS20's constructor injection (E-C63) and is merged into `master` (architecture draft 0.46, E-C68). Architecture draft 0.47: the application context is active during `AfterDeploymentValidation`, `@Initialized(ApplicationScoped)` and `Startup` follow it, as in Weld SE (the stack's F-C4-13, 7.3, E-C69). Architecture draft 0.45: A-C5 of the stack plan, the bootstrap measured at the stack's shape, 58 modules and 534 beans: 494 to 570 ms cold, 13 to 21 ms warm, `cdiValidate`'s fork 2.4 to 3.3 s (E-C67, on Reflection's `spikes/stack-scale`). Draft 0.44: A-C4 of the stack plan for 1.1, `ClientProxy.unwrap` for Validation's XR-V2 (7.2) and the platforms' own libraries on `cdiValidate`'s class path with C135 for a class that cannot be loaded, UI's XR-U1 (12.5, E-C66). Draft 0.43: A-C3 of the stack plan for 1.1, an observer on a bean of an inactive scope is not called (S §9.5, 8.1) and `CDI.current` is per container (6.5, E-C65). Draft 0.41: transactional observers for 1.1 through the SPI `TransactionServices`, which the owner of transactions (the ORM) declares as one bean (8.4, ADR-C10, A-C2 of the stack plan, C133, C209, E-C62). Draft 0.40: the family's requests of 16.7 built (`Contexts.unbound`, `Contexts.capturing`,
`SessionContextController.enter` with `SessionRequest`, `attach`; E-C61, decided by the owner, E-C7); AP0, phase C1 (with the bean metadata of S §5.5.8), phase C2 (normal
scopes, client proxies, interception through Reflection's generated proxies), phase C3 (resolution stage 2,
decorators, `InterceptionFactory`), phase C4 (`@SessionScoped` through a web SPI, `scala-ee-cdi-testkit`,
`cdiValidate` in IDEs and BSP) and part one of phase C5 (Reflection `a5ecf08`, the method invokers of S ch. 10, the
rest of the SPI, the comparison with Weld SE and `docs/differences-from-weld.md`), part two (M6 the bootstrap at
image build time as an opt-in, ADR-C18; M7 the API freeze, `<module>/api.txt` compared by `verify-ap0.sh`; M8 Q-C11
reviewed against CDI 5.0 and the README; M9 the close; the two gaps after it, E-C48) and part three (M10 Reflection
at its 1.0 freeze, `ac44447`; M11 source positions in diagnostics, RR-12; M12 RR-28, RR-30, RR-29 and RR-5 put to use;
M13 the release preparation: version `1.0.0-SNAPSHOT`, POM, signing and staging, MiMa and TASTy-MiMa with
`scripts/verify-compatibility.sh`, `docs/release.md`; M14 the close) and phase C6 (the container, its suites and its
build integration on Scala.js and Scala Native, before 1.0.0 and without a change of the public API; E-C54 to E-C58)
are built and verified on Windows, on the JVM and in native images, since phase C6 also on Node.js and with Scala
Native, with Scala 3.9.0 and 3.10.1 (the document's status line, `docs/phase-c{1,2,3,4,5,6}/report.md`,
`docs/phase-c5/report-part-two.md`, `docs/phase-c5/report-part-three.md`); Q-C11, Q-C16 and Q-C17 (the licence: MIT) are
decided (E-C7); 1.0.0 is released (2026-12-08, the tag `v1.0.0` on `1.0.x`, on Maven Central with the family); the
release 1.0.0 consumes Reflection 1.0.1 from Maven Central since 2026-12-08, the family's move to 1.0.1 (`docs/release.md`,
section 3); `master` consumes Reflection 1.1.0, from Maven Central since 2026-12-13 and as a snapshot before (the
Anjunar stack's F-C4-2: plugin and validator bring Reflection 1.1, whose generator gives annotations written through a
secondary constructor their typed instance). The first CI runs, after the owner's push of 2026-12-08, failed: on Linux the scripts
lacked the executable bit, on Windows sbt coloured its log under CI and check 12 found no plain `[error]` lines;
`scripts/` is fixed (A-C6 of the Anjunar stack plan, E-C64) and the next push runs CI again. Everything starts from `docs/ARCHITECTURE.md`; `docs/handover.md` holds the working notes of the
sessions that built phases C1 to C6 (state, open items, how to verify, measure and add tests, lessons).
Read at least sections 1, 3.2, 11, 14, 15, 16.4 and 17 before you change anything; cite its sections, ADRs (ADR-Cn),
requirements (RR-n), open questions (Q-Cn) and evidence (E-Cn) by id.

## The owner's binding rules

* Adopt the **concepts and ergonomics** of Jakarta EE, not its API; Jakarta API compatibility is not a goal. An
  experienced Java EE developer must find his way: CDI 4.1 names in the same roles.
* Take over the **CDI API with Scala types only** (`Option`, `Seq`, `Future`, `ExecutionContext`, Reflection's
  `Type`/`TypeToken`/`Annotation`/`Member`), so that `scala-ee-cdi-api` also compiles for Scala.js and Scala Native.
  No `java.lang.reflect`, `CompletionStage`, `java.util.stream` or `null` in the API.
* **Drop CDI legacy** (the list is section 11.4: `beans.xml`, discovery mode `all`, `@New`, `@Specializes`,
  passivation, EL, `@Interceptors`, EJB timers, annotation literals, abstract decorators, `@ConversationScoped`).
* "Use what the Java platform already provides. Build only what is missing."
* **Proxies come only from Scala EE Reflection.** The owner's decision of 2026-12-03: Reflection generates its proxies
  at build time as Scala source, for traits **and classes**, the same mechanism on the JVM, in native images, on
  Scala.js and on Scala Native; they replace the JDK interface proxies of its phase 5 (ADR-C05, revised in draft 0.11).
  CDI creates proxies only through Reflection's `ProxyFactory` and generates none of its own: no bytecode generation,
  no Byte Buddy, CGLIB, Javassist, no GraalVM run-time class loading. For interception, extendable classes use
  Reflection's S4 subclass ("the proxy is the instance"), where **self-invocation is intercepted** as in ArC (Q-C15,
  decided 2026-12-03 against recommendation); for normal-scoped client proxies, classes whose construction Reflection
  proves inert use S5, while non-inert, final and case classes go through their traits (Q-C14, decided 2026-12-03,
  E-C25). Reflection's generated proxies are merged at `5345ed4` (phase C2 builds on them). An explicit
  `Context[T]` wrapper instead of client proxies was withdrawn by the owner: **never propose it again**.
* Application code is invoked **only through Reflection's generated dispatchers**, never `Method.invoke`,
  `Constructor.newInstance` or `Field.set`.
* **Only Scala annotations** are modelled; `jakarta.*` annotations mean nothing to the container.
* **Native image first, closed world**: no class-path scanning, no hand-written reachability metadata.
* Prefer a simple explicit Scala abstraction where it costs no established Jakarta ergonomics.

## Architecture in five lines (details: `docs/ARCHITECTURE.md`)

1. The container runs at run time over Reflection's registry; CDI generates **no code** of its own (ADR-C02).
2. The same bootstrap runs at build time in a forked JVM (`cdiValidate`) and fails the application module's build on
   definition errors and deployment problems; libraries get definition checks only (ADR-C03).
3. `@Dependent` and `@Singleton` need no proxy; normal scopes use a client proxy per bean, intercepted or decorated
   beans an interception proxy per instance (ADR-C05, ADR-C17). Producers, disposers, observers and lifecycle callbacks
   are intercepted by the container without a proxy (9.3).
4. Resolution follows CDI's rules on Reflection's `Type`, sound before complete: what needs Reflection's phase-4
   conformance is reported, never guessed (ADR-C07).
5. Portable extensions (Weld's model), found as `registry.subtypesOf[Extension]` (ADR-C15).

## Decisions that are the owner's

The open questions of section 16.4 are **not yours to decide**. Where the document proceeds on a recommendation it
says "working assumption". If your work needs an answer, ask the owner, briefly, with the options and your
recommendation. No question is open: on 2026-12-05 the owner decided Q-C17 (the licence, raised in phase C5 M13,
E-C52) as recommended, MIT, as Scala EE Reflection's (E-C7). On 2026-12-04 the owner decided Q-C11 and Q-C16 as recommended: Q-C11
(CDI 5.0): 1.0 stays on CDI 4.1, `@Reserve`, `@Eager` and `@AutoClose` may follow after 1.0 as additions (E-C46);
Q-C16 (the native bootstrap budget of `ap0/synth`): 20 ms for the bootstrap at run time, as a guard against growth,
and 1 ms with the opt-in of ADR-C18 (17.6; 19.8 and 0.4 ms in M9, E-C47). Q-C1, Q-C4, Q-C9, Q-C14 and Q-C15 were
decided on 2026-12-03; the owner's answers are recorded in `docs/evidence/E-C7-owner-decisions.md`.

## Scala EE Reflection: the dependency

* Repository `C:\Users\Patrick\IdeaProjects\scala-ee-reflection` (GitHub `anjunar/scala-ee-reflection`, branch
  `master`). Its architecture is `docs/ARCHITECTURE.md` there (cited here as "Refl."); `samples/hello` shows how a build
  consumes its plugin; `docs/ap0/proxy-poc.md` and `spikes/ap0-proxy/` hold the JDK-proxy runtime that its phase 5
  moves into the product.
* **Read-only for this project.** Never change files, branches or worktrees of that repository, and never publish or
  overwrite artifacts in the local Ivy repository (`~/.ivy2/local/com.anjunar/...`).
* Consume the published artifacts: `com.anjunar:sbt-scala-ee-reflection`, `scala-ee-reflection-api_3`, `-runtime_3`,
  version `1.0.1` for the release 1.0.0 (since 2026-12-08, the family's move to Reflection 1.0.1; `1.0.0` from 2026-12-05; both on Maven
  Central, `docs/release.md`), with one line in `project/plugins.sbt`, as `spikes/registry-probe` does. `1.0.x` names
  `1.0.2-SNAPSHOT` there (R117 for C134, E-C63), `master` and `1.1.x` `1.1.0`, there and in `reflectionRelease` (build.sbt), from Maven
  Central (F-C4-2; it has R117 too). A snapshot of Reflection comes from the local Ivy repository, published there by
  Reflection's own session; this project only reads it.
* What Reflection does not offer yet is a **requirement** (RR-n in section 14), not something to work around or build
  here. Add new findings to section 14 with phase, priority and evidence. Built in Reflection and merged at `5345ed4`:
  phases 1, 1b, 2, 3, 4 (conformance, `typeInfo`, `unify`) and the generated proxies (S4 subclass, S5 class proxy,
  trait proxies, ABI 4) that replaced phase 5's JDK proxies; at `a5ecf08` also phases 6a-X and 6a-T (RR-8, RR-20,
  RR-23, RR-32 met, E-C39); at `ac44447`, its 1.0 freeze, also 6a-P, 6b and 6c (RR-5, RR-12, RR-24, RR-25, RR-28 to
  RR-30 met, E-C49). Phases C2 to C4 were built against `5345ed4`, parts one and two of phase C5 against `a5ecf08`,
  part three and phase C6 against `ac44447`, each published from a clone into a private Ivy home (`-Dsbt.ivy.home`,
  handover); since the release of Reflection 1.0.0 the build consumes its releases from Maven Central and needs no
  private Ivy home.
* Measured limits to remember: Reflection's effective annotation view inherits from traits, CDI must not (4.8);
  members with refinement-typed parameters are not invocable (Refl. 16.6; opaque types are since `a5ecf08`, E-C39);
  under `reflectionScope := Annotated` a class without any annotation is not described, so the test suites run under
  `All` (E-C51); MiMa cannot read a JAR whose generated TASTy files Reflection left out (RR-35, `keepGeneratedTasty`,
  E-C52); parameters have no source positions in Reflection 1.0 (E-C50).
* C134 is checked by the validation run only: the container never sees a member Reflection does not describe. The
  plugin's `cdiValidation` and `cdiReport` read the generator's diagnostics file
  (`target/reflect-diagnostics/reflect/<moduleId>.txt`, Reflection's `reflectionOutputs` keeps it current) and pass it
  with `--reflection-diagnostics`; the negative suite passes the R117 line itself (`NegativeSuite.C134Warning`), the
  scripted test `cdi/bean-shapes` the real one. A new CDI member annotation belongs in `Validation.MemberAnnotations`.

## Conventions

* Organisation `com.anjunar`, root package `com.anjunar.scalaee.cdi`, artifacts `scala-ee-cdi-api`, `-runtime`,
  `-validator`, `sbt-scala-ee-cdi` (section 12). Packages mirror Jakarta's (`cdi.inject`, `cdi.context`, `cdi.event`,
  `cdi.interceptor`, `cdi.decorator`, `cdi.spi`, `cdi.se`), section 11.2.
* Runtime code follows Reflection's rules (Refl. 13.1): no `lazy val`, no class loading by name, no resources at run
  time, no forbidden API of Refl. ADR-007; proxies are created only through Reflection's `ProxyFactory`, never by CDI.
* Documents and code are in **English**. The owner writes German; answer him in German.
* Documents use the markers of `docs/ARCHITECTURE.md`: **[V]** verified with evidence, **[D]** decision, **[A]**
  assumption, **[Q-Cn]** open question, **[E]** experimental, **[U]** unsupported. Plain, precise prose; tables where
  they help. Every experiment gets an evidence file `docs/evidence/E-Cn-*.txt` (setup, command, output, findings) and a
  row in Appendix A.
* CDI claims are checked against the CDI 4.1 specification
  (https://jakarta.ee/specifications/cdi/4.1/jakarta-cdi-spec-4.1.html, cited "S §x"); Weld claims against its sources.

## Toolchain on this machine (Windows 11)

* Oracle GraalVM 25.3.4.1 (JDK 25.0.4.1), Scala 3.9.0 (3.10.1 as Next), sbt launcher 2.1.2, scala-cli 1.16.0;
  Node.js v26 for Scala.js and LLVM in `C:/Program Files/LLVM` for Scala Native (`LLVM_BIN`, which `verify-ap0.sh` sets).
* sbt's thin client works only from **PowerShell**; from Git Bash use `sbt --server -batch "<commands>"`.
* `native-image` is on the PowerShell path only (`native-image.cmd`); build with `--exact-reachability-metadata` and no
  metadata file.
* Use a private `SBT_LOCAL_CACHE` for experiments; sbt 2 replays cached results, failures included.
* sbt 2 traps: bare settings in `build.sbt` apply to every subproject; side-effecting tasks need `Def.uncached`;
  `export` prints nothing under `--server -batch` (write the class path from a task, as `spikes/registry-probe` does).
* There is no Python on this machine.

## Repository and commits

The owner manages the repository and its remote himself. **Do not create repositories, add remotes or push.** Commit
only when the owner asks for it, directly on `master`: never create a branch (the owner's rule of 2026-12-02). The one
other branch, `1.0.x`, is the 1.0 line of the owner's release of 2026-12-08: a fix for 1.0 is committed there when the
owner asks, and `master` merges it.

## Agents and models

* **Every further agent is started as a nested session** of the session that needs it (a side session, which the
  app's sidebar nests under the session that started it), never as a hidden subagent. The owner can then open, follow
  and steer each one.
* **Claude Fable** is used when a task needs it, for example an independent review of an architecture decision or a
  design document, or a hard design question. It is then started with **effort `xhigh`**, as a nested session like
  every other agent, and the owner is told that it was started and why.

## Next step

AP0 (section 17) and phases C1 (18.4) to C6 (18.9) are built, verified and committed; the phase reports
(`docs/phase-c{1,2,3,4,6}/report.md`, `docs/phase-c5/report.md`, `docs/phase-c5/report-part-two.md`,
`docs/phase-c5/report-part-three.md`) say what each built, and the change log of `docs/ARCHITECTURE.md` (Appendix C)
says what each draft changed. The roadmap has no phase after C6. A change of the public API is a change of
`<module>/api.txt` (`sbt "apiListing/run write"`).

The owner released 1.0.0 on 2026-12-08 by `docs/release.md`, with Reflection 1.0.0 and 1.0.1 and the family, and pushed
`master`, `1.0.x` and the tag. `1.0.x` carries the 1.0 line (C134 and the documented class shapes of normal scopes,
A-C1 and A-C7 of the Anjunar stack plan, for 1.0.1), `master` 1.1 (transactional observers, A-C2, draft 0.41; A-C3, observers of an inactive scope and `CDI.current` per
container, draft 0.43; A-C4, `ClientProxy.unwrap` and the platforms' libraries in `cdiValidate`, draft 0.44; A-C5, the bootstrap measured at 58 modules, draft 0.45, E-C67). `1.0.x` is merged into
`master` (draft 0.46, E-C68: C134 reads R117, which Reflection 1.1.0-SNAPSHOT has too; where the lines differed, 1.1's
state holds); a later fix on `1.0.x` is merged the same way. Then the stack's F-C4-13 (draft 0.47, E-C69): the
application context during `AfterDeploymentValidation`. Next are the CI runs after the owner's next push.
