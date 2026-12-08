# Scala EE CDI

A dependency-injection container for Scala 3 with the concepts, names and semantics of CDI 4.1, the CDI of Jakarta EE
11, built the way Weld is built: it bootstraps at run time, fires the container lifecycle events to portable
extensions and validates the deployment. A Java EE developer finds `@Inject`, `@ApplicationScoped`, `@Produces`,
`Instance`, `Event`, interceptors, decorators and the `BeanManager` in their usual roles, in Scala types.

It is built on [Scala EE Reflection](https://github.com/anjunar/scala-ee-reflection), which describes the application's
classes at build time. The container therefore scans no class path, invokes no member reflectively and generates no
bytecode: it calls application code through Reflection's generated dispatchers, and its proxies are Scala source that
Reflection generates at build time. The same program runs on the JVM and as a GraalVM native image without
reachability metadata, and on Node.js and natively with Scala.js and Scala Native. The build fails when the deployment
is wrong: an unsatisfied dependency is a build error, not a start-up error.

**Status: 1.0.0**, the tag `v1.0.0` on the branch `1.0.x`, on Maven Central. The container covers CDI 4.1 as this project defines it (legacy
removed, see below), its public API is frozen, and it is verified on Windows, on the JVM, in native images, on Node.js
and with Scala Native, by a
conformance suite organised by CDI section, a suite of negative cases, the test kit's checks and the sbt plugin's
scripted tests, and its releases are checked for binary and TASTy compatibility ([docs/compatibility.md](docs/compatibility.md)).
It is built on Scala EE Reflection 1.0 (1.0.1, on Maven Central). The CI runs of the release on Linux and Windows
failed in the verification scripts, not in a check of the container: on Linux the scripts were not executable, on
Windows sbt coloured the logs they read. The scripts are fixed, and the next push runs CI again
([docs/handover.md](docs/handover.md), open item 2).

## What it offers

* **Beans:** managed beans (classes and `object`s), producer methods and fields (`@Produces` also on a `given`),
  disposers, qualifiers, `@Named`, `@Typed`, alternatives selected by `@Priority`, stereotypes, `@Vetoed`,
  `@TransientReference`. The primary constructor is the bean constructor, and `using` clauses are injection points.
* **Scopes:** `@Dependent`, `@Singleton`, `@ApplicationScoped`, `@RequestScoped`, and `@SessionScoped` driven by a web
  module through an SPI (requests over several turns, a session attached to the request that begins it); client proxies
  for the normal scopes; custom scopes from extensions; `RequestContextController`, `@ActivateRequestContext`, and the
  propagation of the request and session contexts to other threads and `Future`s (`Contexts`).
* **Events:** `Event[T]`, synchronous and asynchronous observers (`Future`, a Scala `ExecutionContext`), ordering by
  `@Priority`, `Startup` and `Shutdown`, the context lifecycle events. Transactional observers
  (`@Observes(during = TransactionPhase.AfterSuccess)`) wait for the transaction from 1.1, through the SPI
  `TransactionServices` that the owner of transactions implements (Scala EE ORM's CDI module); without it they are
  notified at once.
* **Interception:** interceptors (`@AroundInvoke`, `@AroundConstruct`, lifecycle callbacks), decorators,
  `InterceptionFactory`.
* **Programmatic access:** `Instance[T]` with `select` and handles, `InjectionPoint`, `CDI.current`, `Unmanaged`, and
  the Java SE bootstrap `SeContainerInitializer`.
* **Portable extensions:** the container lifecycle events, the `BeanManager`, synthetic beans, observers and contexts,
  and the method invokers of CDI 4.1.
* **Tooling:** an sbt plugin that validates the deployment in the build (`cdiValidate`) and writes a deployment report
  (`cdiReport`), and shows the problems in an IDE through sbt's build server; a test kit with a container per test.

Not offered, by decision: `beans.xml` and discovery mode `all`, `@New`, `@Specializes`, passivation, EL integration,
`@Interceptors`, EJB timers, annotation literals, abstract decorators and `@ConversationScoped` (section 11.4 of the
architecture document); build compatible extensions (Q-C7); and in 1.0 the additions of CDI 5.0, which may follow
after it (Q-C11). Only Scala annotations count: `jakarta.*` annotations mean nothing to the container. The
container runs on the JVM, in GraalVM native images, on Scala.js and on Scala Native (see below).

## Requirements

* JDK 25; Oracle GraalVM 25 for native images
* sbt 2.1.2
* Scala 3.9.0 (LTS) or 3.10.1 (Next)

## Getting the artifacts

Scala EE CDI 1.0.0 and Scala EE Reflection 1.0.1 are on Maven Central (`com.anjunar`); the plugin below brings both.

## A first application

### The build

`project/plugins.sbt`, the one line that adds the container:

```scala
addSbtPlugin("com.anjunar" % "sbt-scala-ee-cdi" % "1.0.0")
```

`build.sbt`:

```scala
scalaVersion := "3.9.0"

lazy val hello = project
  .in(file("."))
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(cdiApplication := true)
```

The plugin enables Scala EE Reflection's plugin, puts `scala-ee-cdi-api` on the compile class path and
`scala-ee-cdi-runtime` on the run-time class path. `cdiApplication := true` marks the module that assembles the
deployment: before `run`, `test` and `package` of that module the plugin validates the whole deployment in a forked JVM
(`cdiValidate`). It does not validate on `compile`, so the edit-compile cycle pays nothing.

### The beans

`src/main/scala/hello/Hello.scala`, as in [`samples/hello`](samples/hello):

```scala
package hello

import com.anjunar.scalaee.cdi.context.{ApplicationScoped, Dependent}
import com.anjunar.scalaee.cdi.inject.{Named, Produces, Singleton}
import com.anjunar.scalaee.cdi.se.SeContainerInitializer

trait Greeting:
  def text(name: String): String

@ApplicationScoped class FriendlyGreeting extends Greeting:
  def text(name: String): String = "Hello, " + name + "!"

@Singleton object Settings:
  @Produces @Named("audience") val audience: String = "Scala EE CDI"

@Dependent class Greeter(greeting: Greeting, @Named("audience") audience: String):
  def greet(): String = greeting.text(audience)

object Main:
  def main(args: Array[String]): Unit =
    val container = SeContainerInitializer().initialize()
    try println(container.select[Greeter].get.greet())
    finally container.close()
```

* `FriendlyGreeting` is application-scoped. What `Greeter` receives is a client proxy, here one that implements the
  trait `Greeting`; the instance is created at the first call.
* `Settings` is a bean too, an `object` marked `@Singleton`; its producer field provides the `String` qualified
  `@Named("audience")`.
* `Greeter` receives its dependencies through its primary constructor, which needs no `@Inject`.
* `SeContainerInitializer().initialize()` discovers the beans in Reflection's registry, runs the extensions, validates
  the deployment and starts the container; `select[Greeter].get` is programmatic lookup, as in CDI SE.

```
$ sbt run
[info] cdiValidate[hello]: forked JVM in 471 ms, exit 0
[info] summary level=application beans=4 errors=0 warnings=0 bootstrap-ms=178
Hello, Scala EE CDI!
```

### When the deployment is wrong

Delete `FriendlyGreeting`, and `sbt run` stops before the program starts:

```
[info] cdiValidate[hello]: forked JVM in 463 ms, exit 1
[error] C201 error hello.Greeter(greeting): unsatisfied dependency: no bean has the type Greeting and the qualifiers @Default
[info] summary level=application beans=3 errors=1 warnings=0 bootstrap-ms=174
[error] cdiValidate failed for hello:
```

Every problem has a code; section 12.5 of the architecture document lists them with the CDI rule each one enforces. An
IDE connected to sbt's build server shows them at the class that has them when it runs or tests the application; with
`cdiValidateOn += "bspCompile"` every compile the IDE requests validates as well.

### Libraries and several modules

Every module that declares beans enables the plugin; only the module that assembles the deployment sets
`cdiApplication := true`. A library's build checks the definitions of its own beans; whether every dependency is
satisfied and unambiguous is checked where the whole deployment is known, in the application module.

```scala
lazy val domain = project.enablePlugins(ScalaEeCdiPlugin)

lazy val app = project
  .dependsOn(domain)
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(cdiApplication := true)
```

`cdiStrict := true` turns warnings into errors; `sbt cdiReport` writes the deployment report: every bean with its
types, qualifiers and scope, what each injection point resolves to, the observers, interceptors, decorators and proxies.

## Contexts in asynchronous code

A request or session context is active on the thread that activated it, and nowhere else. `Contexts.snapshot()`
captures the contexts active now, and `snapshot.run { … }` makes them active for its body and restores the thread's
previous state afterwards. `Contexts.propagating(ec)` wraps an execution context so that every task captures a snapshot
**when it is submitted** and runs inside it.

When that happens matters for a `Future`'s callbacks. A callback registered on a completed future is submitted at once,
by the code that registers it, and gets that code's contexts. A callback registered on a pending future is submitted
when the future completes, by the code that completes it: it runs with the completing code's contexts, which in a
server may be another request's. To give a callback the contexts of the code that registers it, take the snapshot
there:

```scala
val request = Contexts.snapshot()
pending.map(result => request.run(render(result)))
```

or make an execution context that captures **when it is made**, `Contexts.capturing(ec)`, and register the callbacks on
it: every task submitted to it runs inside the snapshot taken then.

```scala
given ExecutionContext = Contexts.capturing(ec)  // in the request
pending.map(render)
```

A context destroyed before the callback runs is inactive inside it, and a client proxy called there raises
`ContextNotActiveException`.

`Contexts.unbound { … }` runs its body with no request or session context and restores the thread's contexts
afterwards. Code that suspends a turn, for example around an await under JSPI on Scala.js, runs the suspension inside
it, so that the turn's contexts are unbound while it waits and bound again when it resumes.

## Tests

The test kit comes as a dependency of the tests:

```scala
libraryDependencies ++= Seq(
  "com.anjunar"   %% "scala-ee-cdi-testkit" % cdiVersion.value % Test,
  "org.scalameta" %% "munit"                % "1.3.6"          % Test
)
```

```scala
package hello

import com.anjunar.scalaee.cdi.inject.Named
import com.anjunar.scalaee.cdi.testkit.CdiTestKit
import com.anjunar.scalaee.reflection.Reflection

class GreeterTest extends munit.FunSuite:
  test("the greeter greets its audience"):
    val text = CdiTestKit
      .of(Reflection.of[Greeter], Reflection.of[FriendlyGreeting])
      .mock[String]("tests", Named("audience"))
      .run(c => c.select[Greeter].get.greet())
    assertEquals(text, "Hello, tests!")
```

`CdiTestKit` starts a container with exactly the classes given, as Weld Testing's `WeldInitiator` does. `alternatives`
selects alternatives for this container only, `mock` replaces the beans of a type and qualifiers by an instance,
`inRequest` and `inSession` run a body with those contexts active, and `start()` returns the container for a test
framework's own fixture. It works with any test framework.

Scala EE Reflection's plugin describes every class of the test sources by default. A suite that extends a test
framework's class then draws Reflection's warnings about the framework's inherited members (R101, R109). This line
limits the test sources to annotated classes, as bean classes are:

```scala
ReflectTest / reflectionScope := ReflectionScope.Annotated
```

The same scope suits an application's own sources (`reflectionScope := ReflectionScope.Annotated`) where its native
image should stay small: it describes what CDI's discovery needs, classes with a bean-defining annotation or a
stereotype, the classes their signatures reach, annotation classes and extensions, and leaves the rest out. A class
without an annotation that a test or a program selects with `addBeanClasses` must then be admitted with
`reflectionInclude`.

## Native image

The container needs no reachability metadata. Build the image with GraalVM's `native-image` from the application's
run-time class path, sbt's `Runtime / fullClasspath`, which this task writes to a file:

```scala
lazy val nativeClasspath = taskKey[File]("Writes the run-time class path for native-image to target/native.cp.")

// in the settings of the application module:
nativeClasspath := Def.uncached {
  val c   = fileConverter.value
  val cp  = (Runtime / fullClasspath).value.map(a => c.toPath(a.data).toAbsolutePath.toString)
  val out = baseDirectory.value / "target" / "native.cp"
  IO.write(out, cp.mkString(java.io.File.pathSeparator))
  out
}
```

```
sbt cdiValidate nativeClasspath
native-image -cp "$(cat target/native.cp)" --exact-reachability-metadata -o target/hello hello.Main
./target/hello
```

In PowerShell the class path is `(Get-Content target/native.cp)`, and the executable is `target\hello.exe`.

### Bootstrapped at image build time

An application that needs the fastest start opts in with one more option. It names the Scala EE packages, the Scala
library and the application's own packages:

```
native-image -cp "$(cat target/native.cp)" --exact-reachability-metadata \
  --initialize-at-build-time=com.anjunar.scalaee,scala,hello -o target/hello hello.Main
```

The image builder then runs the definitions of the default deployment, which is `SeContainerInitializer().initialize()`
without options: discovery, the extensions' definition events and validation. It keeps the result in the image heap,
so at run time only `AfterDeploymentValidation` and the start remain. For the 1,000 beans of `ap0/synth` the native
bootstrap falls from about 20 ms to 0.4 ms (E-C44). What changes for the application:

* the extensions' observers of the definition events run in the image builder, so what they read from the environment
  is the builder's;
* the application's packages are initialised at build time;
* for a large deployment the executable grows by the stored definitions.

The opt-in is experimental (ADR-C18).

## Scala.js and Scala Native

The same application runs on Node.js with Scala.js and natively with Scala Native. Add the platform's sbt plugin to
`project/plugins.sbt` and build the module for the platform, for example as a project matrix; the plugin adds the
container's artifacts of that platform:

```scala
// project/plugins.sbt, besides the plugin of Scala EE CDI
addSbtPlugin("org.scala-js"     % "sbt-scalajs"      % "1.23.0")
addSbtPlugin("org.scala-native" % "sbt-scala-native" % "0.5.13")
```

```scala
lazy val app = projectMatrix
  .in(file("app"))
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(cdiApplication := true)
  .jsPlatform(scalaVersions = Seq("3.9.0"), settings = Seq(scalaJSUseMainModuleInitializer := true))
  .nativePlatform(scalaVersions = Seq("3.9.0"))
```

`cdiValidate` and `cdiReport` work as on the JVM, and `run` validates first. The validator still runs in a forked JVM,
over the module's class files and the JVM variants of its libraries, so a library the beans use needs a JVM artifact
too, which a cross-built library has. What differs from the JVM:

* Scala.js has one thread. Asynchronous observers run in a later task of the event loop, after `fireAsync` has
  returned; a program sees their outcome in the future `fireAsync` returns. A task that runs while a request context is
  active sees it, since one thread has one active request context at a time; `Contexts.propagating` and
  `Contexts.snapshot` carry a request or session into a task that runs after it was unbound.
* A request whose work spans several event-loop turns stays bound to the thread after the turn that activated it, so
  the next turn, which may belong to another request, would see it. A platform that serves interleaved requests on
  Node.js therefore runs the first turn of each request inside `Contexts.unbound`, which restores the empty state when
  the turn ends, and every later turn of the request inside the request's own snapshot. Scala EE Servlet and Scala EE
  UI's server render do so; an application that carries a request across turns itself does the same.
* Scala Native has threads and behaves as the JVM; the default executor of asynchronous observers is a pool of daemon
  threads instead of virtual threads.
* Normal scopes, interceptors and decorators work through the same generated proxies as on the JVM.
* The bootstrap of the 1,000 beans of `ap0/synth` takes about 150 ms on Node.js and 33 ms natively (E-C58).

## Coming from Weld

[`docs/differences-from-weld.md`](docs/differences-from-weld.md) is the guide for a Weld user: what stays the same,
every difference with the decision behind it, and the measurements against Weld 6. The differences you meet first:

* The annotations are Scala annotations in Scala packages (`com.anjunar.scalaee.cdi.inject.Inject`, ...);
  `jakarta.*` annotations are not read.
* There is no `beans.xml`: beans are found in Reflection's registry, and interceptors, decorators and alternatives are
  enabled by `@Priority`.
* A normal-scoped class is proxied as a class only where Reflection proves that constructing it has no effects and
  every member a caller can reach is a `def`; otherwise it is injected through its traits, as final and case classes
  always are (Q-C14). An `@Inject var` or a `val` with a logger rules the class proxy out: inject through the
  constructor, `class Orders @Inject() (repository: Repository)`, and keep loggers in a `private lazy val` or the
  companion object ([the shapes and the ways out](docs/differences-from-weld.md#which-normal-scoped-classes-get-a-class-proxy)).
* A call of an intercepted bean on itself (`this.m()`) is intercepted where its interception proxy is a generated
  subclass, as in Quarkus ArC, not as in Weld (Q-C15).
* The deployment is validated in the build; the API has `Option` where CDI has `null`, and `Future` where it has
  `CompletionStage`.

Measured against Weld 6 SE on the JVM (E-C42), a call through a client proxy or an interceptor chain takes 2.2 to 4.1
times less time. Weld starts faster on a cold JVM, 533 against 688 ms for 1,000 beans, and equally fast with JDK 25's
AOT cache. A native image has no Weld counterpart.

## Documentation

* [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md): the architecture, its decisions (ADR-Cn), the requirements on Scala
  EE Reflection (RR-n), the owner's open questions (Q-Cn), the phases and the measurements.
* [`docs/differences-from-weld.md`](docs/differences-from-weld.md): the guide for a Weld user.
* `docs/phase-c1/report.md` to [`docs/phase-c5/report.md`](docs/phase-c5/report.md) and
  [`docs/phase-c5/report-part-two.md`](docs/phase-c5/report-part-two.md): what each phase built and how it was verified.
* [`docs/evidence/`](docs/evidence): the experiments and measurements the documents cite (E-Cn).
* [`docs/handover.md`](docs/handover.md): the working notes for whoever continues the work: the state, the open items,
  how to verify, measure and add tests.
* `scala-ee-annotation/api.txt`, `scala-ee-cdi-api/api.txt`, `scala-ee-cdi-testkit/api.txt`: the public API,
  signature by signature. A deliberate change of the API is recorded with `sbt "apiListing/run write"`.

## This repository

| Directory | Content |
|---|---|
| `scala-ee-annotation` | `@Priority`, `@PostConstruct`, `@PreDestroy`: the Jakarta Annotations of the Scala EE family |
| `scala-ee-cdi-api` | The CDI 4.1 API in Scala types, also for Scala.js and Scala Native |
| `scala-ee-cdi-runtime` | The container, for the JVM, Scala.js and Scala Native |
| `scala-ee-cdi-validator` | The validation that `cdiValidate` runs in a forked JVM |
| `scala-ee-cdi-testkit` | A container per test, for the JVM, Scala.js and Scala Native |
| `sbt-scala-ee-cdi` | The sbt plugin and its scripted tests |
| `scala-ee-cdi-tests` | The conformance suite by CDI section and the negative suite, on the JVM, in a native image, on Node.js and natively |
| `ap0` | The proof of concept's fixture, its broken deployment, and the 1,000 beans the budgets are measured on; `ap0/platforms` builds them for Scala.js and Scala Native |
| `samples/hello` | An external build that uses the published plugin |
| `platforms/link-check` | The API linked and run on the JVM, Node.js and Scala Native |
| `spikes` | Experiments, among them the comparison with Weld SE (`spikes/weld-compare`) |
| `tools/api-listing` | Writes and checks the listings of the public API |
| `scripts/verify-ap0.sh` | The full verification: the suites, the plugin, the sample, the link check, the platforms, the API listings |
| `scripts/verify-compatibility.sh` | MiMa and TASTy-MiMa against the released versions ([docs/compatibility.md](docs/compatibility.md)) |
| `docs/release.md` | How a release is published |

`scripts/verify-ap0.sh` verifies on the JVM; `scripts/verify-ap0.sh --native` adds the native images. It runs in Git
Bash on Windows and needs Node.js, LLVM's clang (for Scala Native) and GraalVM's `native-image`.

Organisation `com.anjunar`, root package `com.anjunar.scalaee.cdi`.

Licence: MIT ([LICENSE](LICENSE)), as Scala EE Reflection's.
