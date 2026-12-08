# E-C7: the owner's rules and decisions

## Rules of 2026-12-01 (from the brief of this work)

* Adopt Jakarta EE concepts and ergonomics, not its API; Jakarta API compatibility is not a goal. "We adopt the concepts
  of Jakarta EE, not necessarily its historical implementation mechanisms."
* "Use what the Java platform already provides. Build only what is missing."
* Proxies are JDK interface proxies (`java.lang.reflect.Proxy`) only; no generated subclass or delegation proxies, no
  bytecode generation, no Byte Buddy, CGLIB or Javassist, no GraalVM run-time class loading. A bean that needs
  contextual resolution or interception exposes a trait (Reflection's ADR-023). An explicit `Context[T]` wrapper instead
  of client proxies was considered and withdrawn; not to be proposed again.
* Application methods are invoked through Reflection's generated dispatchers, never through `Method.invoke`.
* Only Scala annotations are modelled (Reflection's ADR-022).
* Native image first, closed world, no class-path scanning at run time. Scala.js and Scala Native are goals after 1.0
  for Reflection's core, without proxies.
* Prefer a simple explicit Scala abstraction where it costs no established Jakarta ergonomics.

## Decisions of 2026-12-02 (messages of the owner in the session that wrote draft 0.1; German originals, then English)

1. "Nein wir nehmen Weld als vorlage, wir sollten uns auch an die CDI version von Java EE 11 halten von den Konzepten
   her, damit ein erfahrender Java EE Entwickler sich wiederfindet"
   — Weld is the template, and the concepts follow the CDI version of Jakarta EE 11 (CDI 4.1), so that an experienced
   Java EE developer finds his way. Applied in ADR-C01, sections 2.3, 3, 4 to 11.
2. "Also am besten währe es wenn wir die CDI API übernehmen, soweit sinnvoll, aber halt nur mit Scala Typen, damit es
   natürlich auch in ScalaJS läuft. Wenn es altlasten aus CDI gibt, schmeißen wir diese raus"
   — Adopt the CDI API where it makes sense, but with Scala types only, so that it also runs on Scala.js; legacy of CDI
   is removed. Applied in ADR-C01, ADR-C13, section 11 (11.4 lists the removals), 13.3.
3. The owner creates and manages the repository's remote himself; nothing is pushed and no remote is added.

## Decisions of 2026-12-02 on the open questions AP0 and phase C1 need (second session)

The owner answered the seven questions of section 16.4 that AP0 and phase C1 need, each put to him in German with the
options and the recommendation of draft 0.1; he chose the recommended option every time. Question as asked (German),
option chosen, and what it means in English:

| Id | Question as asked | Option chosen | Decision |
|---|---|---|---|
| Q-C2 | "Soll die typsichere Auflösung Scala-Varianz beachten? Beispiel: Erfüllt ein Bean vom Typ `Source[Dog]` einen Injection Point `Source[Animal]`, wenn `Source[+A]` kovariant ist?" | "Nein, CDIs invariante Regel (Empfohlen)" | Resolution follows CDI's invariant rule (S §5.2.4); declaration-site variance is ignored; a family is required with `Source[? <: Animal]` |
| Q-C3 | "Wie wird die Build-Zeit-Validierung (`cdiValidate`, geforkte JVM über den Klassenpfad des Anwendungsmoduls) aktiviert, und welche Tasks scheitern bei einem Deployment-Problem?" | "cdiApplication, vor test/package/run (Empfohlen)" | An explicit `cdiApplication := true` marks the application module; `cdiValidate` runs before its `test`, `package` and `run`, not on `compile` |
| Q-C5 | "CDIs Qualifier `@Any` kollidiert mit `scala.Any`, sobald jemand `import com.anjunar.scalaee.cdi.inject.*` schreibt. Wie soll er heißen?" | "@Qualifiers.Any (Empfohlen)" | The CDI name nested in an object, `@Qualifiers.Any`; `@Default` stays at top level |
| Q-C7 | "Sollen neben den Portable Extensions (Welds Modell) auch die Build Compatible Extensions von CDI Lite unterstützt werden?" | "Nein, nur Portable Extensions (Empfohlen)" | Portable extensions only; build compatible extensions are not supported |
| Q-C8 | "Sind Scala-`given`s ohne `@Produces` automatisch Beans?" | "Nein, nur mit @Produces (Empfohlen)" | A `given` is a bean only when it carries `@Produces` |
| Q-C10 | "Soll ein unerfüllter Konstruktorparameter mit Default-Wert (`class A(timeout: Duration = 5.seconds)`) den Default nehmen?" | "Nein, Deployment-Problem (Empfohlen)" | An unsatisfied injection point is a deployment problem even when the parameter has a default value; optional dependencies use `Instance[T]` |
| Q-C12 | "Wo sollen `@Priority`, `@PostConstruct` und `@PreDestroy` leben?" | "scala-ee-annotation (Empfohlen): kleines, cross-gebautes Familienartefakt, Paket com.anjunar.scalaee.annotation; für AP0 als Modul in diesem Repo, auslagerbar" | A family artifact `scala-ee-annotation`, package `com.anjunar.scalaee.annotation`, cross-built; a module of this repository for AP0, to be moved out later |

Still open: Q-C1, Q-C4, Q-C6, Q-C9, Q-C11 (needed by phase C2 or later).

## Decision of 2026-12-03 on Q-C13 (third session)

The AP0 measurements (E-C13) showed the cold-JVM bootstrap of `ap0/synth` (1,110 beans) at 718 ms against the budget of
300 ms of 17.6 criterion 3 (factor 2.4). The owner was given three options, in German, with (a) recommended:
(a) keep ADR-C02 and make reading less the first task of phase C1 (an index of member-level annotations from
Reflection, RR-24; JDK 25's AOT cache for JVM start-up); (b) a precomputed deployment plan written at build time;
(c) accept about 750 ms on a cold JVM for 1,000 beans as the budget.

Answer: "C"

Decision: the budget for the cold JVM becomes 750 ms for the bootstrap of `ap0/synth`, registry included; ADR-C02
stands; no precomputed plan. The other budgets of criterion 3 (100 ms warm, 20 ms native) are unchanged.

## Decision of 2026-12-03 on publishing for milestone M4 (third session)

CLAUDE.md says, in its section on Scala EE Reflection, never to publish or overwrite artifacts in the local Ivy
repository (`~/.ivy2/local/com.anjunar/...`). Milestone M4 (18.4) needs a published `sbt-scala-ee-cdi` that an external
sample build consumes with one `addSbtPlugin` line, as Reflection's `samples/hello` does. The owner was asked, in German,
where the Scala EE CDI artifacts go, with two options: (1) `publishLocal` of this project's own modules only
(`scala-ee-annotation`, `scala-ee-cdi-api`, `-runtime`, `-validator`, `sbt-scala-ee-cdi`) into
`~/.ivy2/local/com.anjunar/`, Reflection's artifacts untouched, recommended; (2) a repository inside the project
(`target/local-repo`), `~/.ivy2` untouched, with one more resolver line in the sample.

Answer: "Lokales Ivy, nur CDI (Empfohlen)"

Decision: this project publishes its own modules with `publishLocal` into the local Ivy repository; it never publishes,
overwrites or deletes an artifact of Scala EE Reflection there. The rule of CLAUDE.md keeps its meaning for Reflection's
artifacts.

## Decision of 2026-12-03 on Scala EE Reflection's proxies (relayed by Reflection's main session)

The owner decided, in the Scala EE Reflection main session: "Ja, Klassen-Proxies! damit wir auf jeder Plattform den
gleichen Mechanismus haben." That session relayed it to the session that wrote draft 0.1 of this document, as
information for CDI; the owner then asked that session to change this document ("ändere mal das dokument!").

What was relayed: Reflection replaces its JDK interface proxies (its ADR-023, built in its phase 5) with proxies
generated at build time as Scala source in its second pass, for traits and classes, the same mechanism on the JVM, in
native images, on Scala.js and on Scala Native. The trait requirement for normal-scoped, intercepted and decorated beans
is meant to go away; `java.lang.reflect.Method` disappears from the proxy boundary. The runtime contracts
(`ProxyFactory`, `TargetSource`, `Interceptor`, `InvocationContext`, `ObjectMethods`) and the request annotations
(`@proxied`, `@proxiedResult`, `@proxiedParameter`, `@proxied(optional = true)`, `reflectionProxyShapes`) are meant to
stay, with their semantics. Open, and settled first by Reflection's session "Generierte Proxys für Traits und Klassen"
(branch prefix `generated-proxies`): how a class whose primary constructor takes dependencies is proxied, and whether
the proxy delegates to a separate target or is the instance; if no safe strategy exists for constructor-injected
classes, that session stops and the owner decides again. Until its result is merged, the published `0.1.0-SNAPSHOT`
keeps the JDK-proxy API of phase 5.

Applied in draft 0.11: ADR-C05 revised; Q-C6 answered; Q-C14, Q-C15, RR-26, RR-27, R-C12, R-C13, A-C10, A-C11 added;
sections 1, 2, 3.6, 3.7, 4.1, 7.2, 9, 12.1, 13, 14, 15, 16 and 18 changed (Appendix C).

## Decisions of 2026-12-03 on Q-C1, Q-C4, Q-C9, Q-C14 and Q-C15 (fourth session)

After the read-only check of Reflection's finished generated proxies (`claude/generated-proxies-4e08e0` at `1f1cd00`,
E-C25), the five open questions of section 16.4 that concern phase C2 were put to the owner in German, each with the
options and the recommendation of draft 0.13. He chose the recommended option for Q-C14, Q-C4, Q-C9 and Q-C1, and decided
**against** the recommendation on Q-C15:

| Id | Question as asked | Option chosen | Decision |
|---|---|---|---|
| Q-C14 | "Q-C14 – Normal-scoped Klassen mit Konstruktor-Injektion: Reflection hat geklärt, dass ein Client-Proxy einer Klasse (S5) nur entsteht, wenn ihre Konstruktion nachweislich inert ist. Ein No-Arg-Konstruktor hilft in Scala nicht, weil der Body trotzdem läuft. Wie soll CDI damit umgehen?" | "(Empfohlen) ADR-C16 bleibt: Injektion über den Klassentyp, wenn Reflection eine S5-Shape registriert, sonst über Traits; sonst C2xx mit Reflections Begründung und Auswegen (Trait, @Singleton, lazy val/def); keine No-Arg-Regel" | ADR-C16 stands. A normal-scoped class is injectable through its class type when Reflection registers an S5 class shape, otherwise through its traits; an injection point of the class type without S5 is deployment problem C2xx with Reflection's reason and the ways out (a trait, `@Singleton`, derived state as `lazy val` or `def`). No no-argument-constructor rule |
| Q-C15 | "Q-C15 – Self-Invocation: Mit S4 (Proxy = Instanz) erreicht this.m() den Override. Soll CDI das wie Weld unterdrücken (ein Guard als erster Interceptor ruft proceedToTarget, Zustand pro Thread und Instanz)?" | "Nein, Self-Invocation intercepten (ArC-Verhalten, nicht standardkonform)" | **Against recommendation:** self-invocation (`this.m()`) on an S4-intercepted bean reaches the generated override and **is** intercepted, as in Quarkus ArC, with no suppression guard. Calls from the bean's own constructor are not intercepted (Reflection's handle `val` is `null` while the superclass constructor runs), and beans intercepted through a delegating proxy (final classes, producer results, `InterceptionFactory`) do not intercept self-invocation because the target is a separate object. `proceedToTarget` remains used in phase C3 when a decorator's `@Delegate` invokes an S4 bean instance, so the chain does not run twice |
| Q-C4 | "Q-C4 – Wie soll der aktive Kontext pro Thread gehalten werden?" | "(Empfohlen) ThreadLocal hinter der internen Schnittstelle (passt zu activate()/deactivate()); auf Scala.js eine einfache Variable; ein strukturiertes RequestContext.run auf ScopedValue kann später dazukommen" | `ThreadLocal` behind the internal seam on the JVM and Scala Native, a single variable on Scala.js; a structured `RequestContext.run` on `ScopedValue` remains an optional experimental addition later (16.5) |
| Q-C9 | "Q-C9 – Interceptor-Bindings auf Trait-Membern?" | "(Empfohlen) Wie CDI in 1.0: Bindings auf der Bean-Klasse und ihren Membern, Warnung bei Annotationen auf Traits; später anhand von Nutzerfeedback neu bewerten" | Follow CDI in 1.0: interceptor bindings are read from the bean class and its members; interceptor bindings on traits and trait members are ignored with warning C301; revisit with user feedback |
| Q-C1 | "Q-C1 – Welche CDI-Full-Features gehören in 1.0?" | "(Empfohlen) Decorators ja (Phase C3), @SessionScoped ja über eine Web-SPI ohne Passivation (C4), @ConversationScoped nicht in 1.0" | Decorators in 1.0 (phase C3, ADR-C09); `@SessionScoped` in 1.0 through a web SPI without passivation (phase C4); `@ConversationScoped` and `Conversation` not in 1.0 (11.4) |

Only Q-C11 (CDI 5.0 additions, phase C5) remains open.

## Decisions of 2026-12-04 on Q-C11 and Q-C16 (after phase C5)

Q-C16 was raised after phase C2 by E-C29, after the record above. Phase C5 recorded both open questions under working
assumptions (Q-C11 in M8, E-C46; Q-C16 since M6, E-C44, and re-measured in M9, E-C47). After the close of phase C5 and
the two gaps after it (E-C48), the owner asked in German whether anything was left to do. The answer listed his open
items with a recommendation for each decision ("Q-C11, CDI 5.0. Ich empfehle, für 1.0 bei CDI 4.1 zu bleiben";
"Q-C16 ... 20 ms für den Bootstrap zur Laufzeit, als Schutz gegen Wachstum ... 1 ms für den Opt-in aus ADR-C18") and
asked "Q-C11 und Q-C16 nach meinen Empfehlungen festschreiben?". He answered "Ja, festschreiben": both as recommended.

| Id | Decision |
|---|---|
| Q-C11 | Scala EE CDI 1.0 stays on CDI 4.1. None of CDI 5.0's additions is in 1.0. `@Reserve`, `@Eager` and `@AutoClose` may be added after 1.0, each as an addition that breaks no caller (an annotation class, a rule of resolution or destruction, a member of `BeanAttributes` with the default `false`), when a Scala EE module needs one or the owner asks for it. The global application scope and the injection point of an `Instance` that is not injected are what the container does already (E-C46) |
| Q-C16 | Two native budgets for `ap0/synth` (17.6, criterion 3): **20 ms for the bootstrap at run time**, kept as a guard against growth although it has sat within noise of 20 ms since phase C2 (19.8 ms in M9), and **1 ms for the bootstrap with the opt-in of ADR-C18** (0.4 ms in M9, E-C47). An application that needs a faster native start uses the opt-in; the 20 ms are not raised |

No open question of section 16.4 remains.

## Decision of 2026-12-05 on Q-C17 (after phase C6)

Q-C17 was raised in part three of phase C5 (M13, E-C52) and recorded under the working assumption MIT. While preparing
the release of 1.0.0 the owner was asked in German: "Soll CDI unter der MIT-Lizenz erscheinen, wie Reflection?
(Q-C17, meine Empfehlung; die Dateien stehen schon auf MIT.)" He answered "Alles ja, wir publishen erst wenn alles auf
1.0 steht": MIT as recommended, and the Scala EE family is published to Maven Central only once every member is at 1.0.

| Id | Decision |
|---|---|
| Q-C17 | Scala EE CDI is published under the MIT licence, as Scala EE Reflection: `LICENSE`, `ThisBuild / licenses := List(License.MIT)` and the README's licence line stay as they are |

No open question of section 16.4 remains.

## Decision of 2026-12-08 on the family's requests (draft 0.40)

Draft 0.39 recorded the requests of the family's other members (16.7, E-C60) and left three additions to the public API
open for the owner. While the family was brought to 1.0, the owner was given seven decisions in German, each with a
recommendation; for this container:

> 4. **CDI, Anfragen von Servlet, JAX-RS und UI:** [...] b) Zwei kleine API-Ergänzungen: `Contexts.unbound` (XR-S1) und
> ein Execution Context, der beim Erzeugen erfasst (XR-RS2). [...] Empfehlung: ja, in 1.0. c) Die zwei Session-Lücken
> (XR-S2): Eine asynchrone Anfrage hält ihre Session über `invalidate` hinweg am Leben, und eine Session, die mitten in
> einer Anfrage beginnt, ist sofort aktiv. Empfehlung: ja, in 1.0.

He answered, in the project chat, verbatim: "alles wie empfohlen".

| Id | Decision |
|---|---|
| XR-S1 | `Contexts.unbound[T](body: => T): T` in 1.0, the name of the empty snapshot and the family's device for a suspension (7.5) |
| XR-RS2 (1) | An execution context that captures when it is made, `Contexts.capturing(ec)`, in 1.0 (7.5) |
| XR-S2 | Both session gaps closed in 1.0, as additions: a request of a session that runs until it leaves (`enter`, `SessionRequest`) and a session attached to the request that begins it (`attach`) (7.6) |

Built and verified in draft 0.40 (E-C61).
