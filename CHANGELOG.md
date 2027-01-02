# Changelog

## 2.1.0 (2027-01-02)

* **A start-up log** (architecture document 11.7): the container tells the `System.Logger` `com.anjunar.scalaee.cdi` what it
  starts with: the extensions, the beans by kind, every observer of `Startup` and `Shutdown` with its time, and how long the
  start took; the phases of the bootstrap with the level DEBUG. The level of `com.anjunar.scalaee` sets that of the whole
  family. On Scala.js and Scala Native only where the system property `com.anjunar.scalaee.log` is `info` or `debug`.

## 2.0.0 (2026-12-28)

- Support definition-object modules and synthetic constructor injection, including scoped proxies and declaration-position diagnostics in the CDI validator.

* **No warning C301 for a REST contract** (architecture document 4.8): an application whose resource classes implement
  a trait with `@Path` got "CDI ignores type-level annotations on traits" once per contract, in `cdiValidate` and at
  every start, though JAX-RS reads the trait's `@Path` and nothing was missing. C301 is no longer given for an
  annotation that an extension declared as a stereotype with the scope `@Dependent` alone. CDI's own annotations on a
  trait, and declared ones that bring a scope, a qualifier, a name or an interceptor binding, are reported as before.

## 1.1.0 (2026-12-13)

Additions to the API only; the API check compares 1.1 with 1.0.0. Four changes of behaviour, without a change of
signature: observers of an inactive scope, `CDI.current` with several containers, C135 where 1.0 threw
`NoClassDefFoundError`, and the application context during `AfterDeploymentValidation`.

* **Transactional observers wait for the transaction** (architecture document 8.4): `cdi.spi.TransactionServices`, an
  SPI that the member owning transactions implements (Scala EE ORM's CDI module). With such a bean and an active
  transaction an observer whose `during` is not `InProgress` is registered with the transaction and notified in its
  phase, in a request context, its failure caught and written to the standard error stream (S §9.5). Without one, or
  outside a transaction, it is notified at once, as in 1.0, where `during` was accepted and every observer notified at
  once. `ObserverMethod.transactionPhase` reports the declared phase, and `ObserverMethodConfigurator.transactionPhase`
  sets it. New diagnostics: C133 (an asynchronous observer made transactional) and C209 (two `TransactionServices`
  beans).
* **An observer on a bean whose scope is not active is not called** (architecture document 8.1, S §9.5), a
  conditional one neither, as in Weld. 1.0 threw `ContextNotActiveException` to the caller of `fire`. A behaviour
  change without a change of signature: code that caught that exception around `fire` now sees `fire` return.
* **`CDI.current` per container** (6.5): where several containers run at once, as tests that run in parallel start
  them, it is the container whose request or session context is active on the calling thread, else the one the
  calling thread started, else the one started last. With one container nothing changes; 1.0 gave the one started
  last, whatever the thread.
* **The application context is active during `AfterDeploymentValidation`** (architecture document 7.3; the Anjunar
  stack's F-C4-13): an extension's observer of `AfterDeploymentValidation` may use an application-scoped bean, the
  idiom of eager initialization (S §26.1.1; Weld's application context is always active). 1.0 threw
  `ContextNotActiveException` there, so that an application whose extensions call such a bean then, as the family's
  `-cdi` modules do (the JSON mapper's validator takes Validation's application-scoped factory), failed to start with
  C192. `@Initialized(ApplicationScoped)` and `Startup` still follow `AfterDeploymentValidation`, as in Weld SE; a
  deployment problem it finds destroys the instances its observers created, without the context's events.
* **`ClientProxy.unwrap`** (7.2): `cdi.spi.ClientProxy.unwrap(reference)` returns the contextual instance behind the
  client proxy of a normal-scoped bean, in the active context of its scope on the calling thread, and any other object
  itself; `ClientProxy.isClientProxy` says whether a reference is such a proxy. For integration code that needs the
  instance's class, such as Scala EE Validation's `Unwrapper`. `CDIProvider` gains `isClientProxy` and
  `clientProxyTarget`, which the runtime implements.
* **`cdiValidate` keeps the platforms' own libraries on Scala.js and Scala Native** (12.5): `scalajs-dom`, the Scala.js
  library and Scala Native's `nativelib`, `clib`, `posixlib` and `windowslib` stay on the validator's class path, so
  that a bean may name their types; 1.0 left out every artifact of `org.scala-js` and `org.scala-native`, and the
  validator stopped with an uncaught `NoClassDefFoundError` at such a bean. A class whose description names a class
  missing from the class path is the new definition error C135, naming the bean, in the build and at run time.
* **Built on Scala EE Reflection 1.1** (the Anjunar stack's F-C4-2): the plugin `sbt-scala-ee-cdi` brings Reflection's
  plugin in version 1.1, and the container and `cdiValidate`'s validator its runtime 1.1, so that a module that applies
  only CDI's plugin generates with Reflection 1.1. Among other things, an annotation written through a secondary
  constructor, such as Scala EE ORM's `@Column("x")` beside a widened primary constructor, now has its typed instance.

## 1.0.1 (not released on its own; part of 1.1.0)

A patch release on Scala EE Reflection 1.0.2. No change of the API (`api.txt` as in 1.0.0).

* **C134, a CDI annotation on a member nobody sees** (the Anjunar stack's F-AS23). `@Inject private var dep` (or
  `protected`, or `@PostConstruct`, `@Produces` and the other member annotations) in a class without
  `derives PrivateAccess` is not described by Reflection, so the container never injected it and said nothing: `dep`
  stayed `null` at run time. Reflection 1.0.2 warns about such a member (its R117), and `cdiValidate` now reports it as
  the definition error C134, naming the fix: `derives PrivateAccess`, a public member, or constructor injection. The
  plugin passes the generator's diagnostics file to the validator (its new option `--reflection-diagnostics`); the
  container at run time cannot know of such a member.
* **Normal-scoped classes and constructor injection** (F-AS20). The README and `docs/differences-from-weld.md` (3.8,
  "Which normal-scoped classes get a class proxy") show which shapes of a normal-scoped class get a class proxy and
  that constructor injection, `class Orders @Inject() (repository: Repository)`, is the one that works everywhere;
  C205's message says so too.
* **The release notes of 1.0.0 claimed transactional observers.** 1.0 accepts `@Observes(during = ...)` but notifies
  every observer at once; transactional observers come with 1.1. Corrected below.

## 1.0.0 (2026-12-08)

The first release, built on Scala EE Reflection 1.0.1, the release the whole family moves to. A dependency-injection container for Scala 3 with the concepts,
names and semantics of CDI 4.1, without CDI's legacy (architecture document 11.4), validated in the build and running
on the JVM and in native images without reachability metadata, and on Scala.js and Scala Native.

* **Beans:** managed beans with the primary constructor as bean constructor (`@Inject` selects a secondary one),
  objects, producer methods and properties with disposers, synthetic beans; qualifiers, alternatives, stereotypes,
  `@Named`, `@Vetoed`, resolution by CDI's rules on Reflection's types.
* **Scopes:** `@Dependent`, `@Singleton`, `@ApplicationScoped`, `@RequestScoped`, `@SessionScoped` (through a web SPI,
  with requests that run over several turns and a session attached to the request that begins it), custom scopes;
  client proxies generated by Reflection at build time, for traits and for classes whose construction it proves inert.
* **Contexts in asynchronous code:** `Contexts.snapshot`, `Contexts.propagating` (captures when a task is submitted),
  `Contexts.capturing` (captures when it is made) and `Contexts.unbound` (no context, as around a suspension).
* **Events:** synchronous and asynchronous observers, conditional observers, event metadata. `@Observes(during = ...)`
  is accepted, but every observer is notified at once: 1.0 has no transactions (corrected after the release, which
  said "conditional and transactional observers"; transactional observers come with 1.1).
* **Interception and decoration:** interceptors (`@AroundInvoke`, `@AroundConstruct`, lifecycle callbacks), decorators,
  `InterceptionFactory`; an intercepted class is its own interception proxy, Reflection's generated subclass, through its
  bean constructor, and self-invocation is intercepted.
* **Extensions:** portable extensions with the lifecycle events of CDI 4.1 and their configurators, the `BeanManager`,
  method invokers (CDI 4.1 chapter 10), `Unmanaged`.
* **Build integration:** the sbt plugin `sbt-scala-ee-cdi`: `cdiValidate` fails the build on definition errors and
  deployment problems, at the source position of the declaration (Reflection 1.0's positions), in the log and in IDEs
  through sbt's build server; the deployment report. On Scala.js and Scala Native the plugin puts the runtime on the
  compile class path, which their linkers link.
* **Native image:** no reachability metadata, no agent run; with an opt-in, the container's definitions are bootstrapped
  at image build time (0.4 ms for 1,000 beans).
* **Testing:** `scala-ee-cdi-testkit`, a container per test with chosen beans, alternatives and mocks.
* **Platforms:** the container, the test kit, the annotation and API modules also for Scala.js and Scala Native, with
  normal scopes, interceptors and decorators through the same generated proxies; on Scala.js asynchronous observers run
  in a later task of the event loop. The plugin validates modules for both platforms in a forked JVM, over their class
  files and the JVM variants of their libraries.
* **Compatibility:** semantic versioning from 1.0.0 on; the annotation, API and test-kit modules and the plugin are
  checked for binary (MiMa) and TASTy (TASTy-MiMa) compatibility with every earlier 1.x release
  ([docs/compatibility.md](docs/compatibility.md)).

What differs from Weld: [docs/differences-from-weld.md](docs/differences-from-weld.md).
