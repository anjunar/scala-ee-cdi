# Scala EE CDI — instructions for agents

## What this project is

Scala EE CDI is a dependency-injection container for Scala 3 with the concepts, names and semantics of **CDI 4.1**
(the CDI of Jakarta EE 11), built the way **Weld** is built (a container that bootstraps at run time, fires the
container lifecycle events to portable extensions, validates the deployment). It is the second member of the Scala EE
family and is built on **Scala EE Reflection**.

State (2026-12-03): architecture draft 0.12; AP0 and phase C1 are built, the bean metadata of S §5.5.8 included (the
document's status line, `docs/phase-c1/report.md`); the first CI run (Linux and Windows) waits for the owner's push.
Everything starts from `docs/ARCHITECTURE.md`; `docs/handover.md` holds the working notes of the session that built
phase C1 (state, open items, how to verify, measure and add tests, lessons).
Read at least sections 1, 3.2, 11, 14, 15, 16.4 and 17 before you change anything; cite its sections, ADRs (ADR-Cn),
requirements (RR-n), open questions (Q-Cn) and evidence (E-Cn) by id.

## The owner's binding rules

* Adopt the **concepts and ergonomics** of Jakarta EE, not its API; Jakarta API compatibility is not a goal. An
  experienced Java EE developer must find his way: CDI 4.1 names in the same roles.
* Take over the **CDI API with Scala types only** (`Option`, `Seq`, `Future`, `ExecutionContext`, Reflection's
  `Type`/`TypeToken`/`Annotation`/`Member`), so that `scala-ee-cdi-api` also compiles for Scala.js and Scala Native.
  No `java.lang.reflect`, `CompletionStage`, `java.util.stream` or `null` in the API.
* **Drop CDI legacy** (the list is section 11.4: `beans.xml`, discovery mode `all`, `@New`, `@Specializes`,
  passivation, EL, `@Interceptors`, EJB timers, annotation literals, abstract decorators).
* "Use what the Java platform already provides. Build only what is missing."
* **Proxies come only from Scala EE Reflection.** The owner's decision of 2026-12-03: Reflection generates its proxies
  at build time as Scala source, for traits **and classes**, the same mechanism on the JVM, in native images, on
  Scala.js and on Scala Native; they replace the JDK interface proxies of its phase 5 (ADR-C05, revised in draft 0.11).
  CDI creates proxies only through Reflection's `ProxyFactory` and generates none of its own: no bytecode generation,
  no Byte Buddy, CGLIB, Javassist, no GraalVM run-time class loading. A normal-scoped, intercepted or decorated class
  no longer needs a trait where Reflection can proxy the class; final classes, and classes whose primary constructor
  takes dependencies until Reflection settles them (Q-C14, RR-26), go through their traits. Whether self-invocation
  is intercepted is open (Q-C15; the recommendation is Weld's behaviour: not intercepted). Until Reflection's generated
  proxies are merged, the published `0.1.0-SNAPSHOT` has the JDK-proxy API of phase 5. An explicit `Context[T]`
  wrapper instead of client proxies was withdrawn by the owner: **never propose it again**.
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
recommendation. Open on 2026-12-03: Q-C1, Q-C4, Q-C9, Q-C11, Q-C14 and Q-C15 (phase C2 and later); the owner's answers
so far are recorded in `docs/evidence/E-C7-owner-decisions.md`.

## Scala EE Reflection: the dependency

* Repository `C:\Users\Patrick\IdeaProjects\scala-ee-reflection` (GitHub `anjunar/scala-ee-reflection`, branch
  `master`). Its architecture is `docs/ARCHITECTURE.md` there (cited here as "Refl."); `samples/hello` shows how a build
  consumes its plugin; `docs/ap0/proxy-poc.md` and `spikes/ap0-proxy/` hold the JDK-proxy runtime that its phase 5
  moves into the product.
* **Read-only for this project.** Never change files, branches or worktrees of that repository, and never publish or
  overwrite artifacts in the local Ivy repository (`~/.ivy2/local/com.anjunar/...`).
* Consume the published artifacts: `com.anjunar:sbt-scala-ee-reflection`, `scala-ee-reflection-api_3`, `-runtime_3`,
  version `0.1.0-SNAPSHOT`, with one line in `project/plugins.sbt`, as `spikes/registry-probe` does.
* What Reflection does not offer yet is a **requirement** (RR-n in section 14), not something to work around or build
  here. Add new findings to section 14 with phase, priority and evidence. Built in Reflection: phases 1, 1b, 2, 3 and
  5 (JDK interface proxies and interception, with RR-1 to RR-4, RR-18, RR-21 and RR-22 met, Refl. 11.9). Not built:
  phase 4 (conformance, `typeInfo`, skeletons) and the generated proxies that replace phase 5's JDK proxies (decided
  2026-12-03; Reflection's session "Generierte Proxys für Traits und Klassen", branch prefix `generated-proxies`).
* Measured limits to remember: Reflection's effective annotation view inherits from traits, CDI must not (4.8);
  members with opaque-typed parameters are not invocable (E-C8, RR-20); under `reflectionScope := Annotated`
  stereotyped classes are not roots yet (E-C1, RR-5).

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

* Oracle GraalVM 25.3.4.1 (JDK 25.0.4.1), Scala 3.9.0 (3.10.1 as Next), sbt launcher 2.1.2, scala-cli 1.16.0.
* sbt's thin client works only from **PowerShell**; from Git Bash use `sbt --server -batch "<commands>"`.
* `native-image` is on the PowerShell path only (`native-image.cmd`); build with `--exact-reachability-metadata` and no
  metadata file.
* Use a private `SBT_LOCAL_CACHE` for experiments; sbt 2 replays cached results, failures included.
* sbt 2 traps: bare settings in `build.sbt` apply to every subproject; side-effecting tasks need `Def.uncached`;
  `export` prints nothing under `--server -batch` (write the class path from a task, as `spikes/registry-probe` does).
* There is no Python on this machine.

## Repository and commits

The owner manages the repository and its remote himself. **Do not create repositories, add remotes or push.** Commit
only when the owner asks for it, directly on `master`: never create a branch (the owner's rule of 2026-12-02).

## Agents and models

* **Every further agent is started as a nested session** of the session that needs it (a side session, which the
  app's sidebar nests under the session that started it), never as a hidden subagent. The owner can then open, follow
  and steer each one.
* **Claude Fable** is used when a task needs it, for example an independent review of an architecture decision or a
  design document, or a hard design question. It is then started with **effort `xhigh`**, as a nested session like
  every other agent, and the owner is told that it was started and why.

## Next step

AP0 (section 17) and phase C1 (18.4) are built; open for phase C1 is the first CI run on Linux and Windows after the
owner's push (`docs/phase-c1/report.md`, section 6, which also lists what was left for later phases). Phase C2 (normal
scopes, interception) waits for Reflection's generated proxies (decided 2026-12-03) and starts with a check of RR-1 to
RR-4, RR-18, RR-21, RR-22, RR-26 and RR-27 against them (section 14).
