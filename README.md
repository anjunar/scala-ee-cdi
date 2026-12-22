# Scala EE CDI

A dependency-injection container for Scala 3 with the concepts, names and semantics of CDI 4.1, the CDI of Jakarta EE
11, built the way Weld is built: it bootstraps at run time, fires the container lifecycle events to portable
extensions and validates the deployment. A Jakarta EE developer finds `@Inject`, `@ApplicationScoped`, `@Produces`,
`Instance`, `Event`, interceptors, decorators and the `BeanManager` in their usual roles, in Scala types.

The container finds its beans in Scala EE Reflection's registry, which the build fills. It scans no class path,
invokes no member reflectively and generates no bytecode, so the same program runs on the JVM, in a GraalVM native
image without reachability metadata, on Node.js with Scala.js and with Scala Native. The build validates the whole
deployment: an unsatisfied dependency is a build error, not a start-up error.

CDI is a member of the [Scala EE family](https://docs.anjunar.com/en/start/family), Jakarta EE's concepts in Scala 3.

**Documentation: [docs.anjunar.com/en/guides/cdi](https://docs.anjunar.com/en/guides/cdi)**

The family's entry on GitHub, with a link to every library: [anjunar/scala-ee](https://github.com/anjunar/scala-ee)

## Adding it to a build

```scala
// project/plugins.sbt
addSbtPlugin("com.anjunar" % "sbt-scala-ee-cdi" % "1.1.0")

// build.sbt
lazy val app = project
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(cdiApplication := true)
```

The plug-in enables Scala EE Reflection's plug-in and adds `scala-ee-cdi-api` and `scala-ee-cdi-runtime`. Every module
that declares beans enables it; the module that assembles the application also sets `cdiApplication := true`. Before
`run`, `test` and `package` of that module, `cdiValidate` starts the deployment in a forked JVM and fails the build on
a problem. It needs sbt 2.1 and Scala 3.9.0 or later; the family is built and checked on JDK 25.

1.1.0 is the current release, on Maven Central under `com.anjunar`. The branch `master` builds the next version's
snapshot, which is not published: `sbt publishAllLocal` puts it into the local Ivy repository.

## A first example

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

@Dependent class Greeter(greeting: Greeting, @Named("audience") audience: String): // the constructor injects
  def greet(): String = greeting.text(audience)

object Main:
  def main(args: Array[String]): Unit =
    val container = SeContainerInitializer().initialize() // discovers, validates and starts
    try println(container.select[Greeter].get.greet())
    finally container.close()
```

```text
$ sbt run
[info] cdiValidate[app]: forked JVM in 652 ms, exit 0
[info] summary level=application beans=4 errors=0 warnings=0 bootstrap-ms=302
Hello, Scala EE CDI!
```

Delete `FriendlyGreeting`, and the build stops before the program starts:

```text
[error] C201 error hello.Greeter(greeting): unsatisfied dependency: no bean has the type Greeting and the qualifiers @Default
```

## Modules

| Artifact | Contents |
|---|---|
| `sbt-scala-ee-cdi` | the sbt 2 plug-in: `cdiValidate`, `cdiReport` |
| `scala-ee-cdi-api` | the CDI 4.1 API in Scala types (JVM, Scala.js, Scala Native) |
| `scala-ee-cdi-runtime` | the container (JVM, Scala.js, Scala Native); added by the plug-in |
| `scala-ee-cdi-testkit` | a container per test, with mocks and alternatives; add it as a test dependency |
| `scala-ee-cdi-validator` | the validation that `cdiValidate` runs in a forked JVM; resolved by the plug-in |
| `scala-ee-annotation` | `@Priority`, `@PostConstruct`, `@PreDestroy`: the Jakarta Annotations of the family |

## Documentation

The family's documentation is one site, [docs.anjunar.com](https://docs.anjunar.com/en). It describes the 1.1 line and
[marks what comes with 1.2](https://github.com/anjunar/scala-ee-docs/blob/master/content/en/start/next.md).

* [CDI guide](https://docs.anjunar.com/en/guides/cdi): beans and injection, scopes, qualifiers, producers, events,
  interceptors, testing, contexts in a `Future`, native images and Node.js.
* [Quickstart](https://docs.anjunar.com/en/start/quickstart) and [tutorial](https://docs.anjunar.com/en/tutorial): the
  members at work together, from an empty directory to a complete application.
* Reference: [annotations](https://docs.anjunar.com/en/reference/annotations),
  [the plug-in's keys](https://docs.anjunar.com/en/reference/build),
  [diagnostic codes](https://docs.anjunar.com/en/reference/diagnostics),
  [modules](https://docs.anjunar.com/en/reference/modules).

In this repository:

| Document | For |
|---|---|
| [Differences from Weld](docs/differences-from-weld.md) | a Weld user: what stays the same, every difference with its reason, the measurements against Weld 6 |
| [Architecture](docs/ARCHITECTURE.md) | the design, its decisions (ADR-Cn), what is left out of CDI 4.1 and why (11.4), the diagnostic codes (12.5) |
| [Compatibility](docs/compatibility.md) | the binary and TASTy compatibility of the releases |
| [`samples/hello`](samples/hello) | the example above as a build of its own, on the published plug-in |
| [Changelog](CHANGELOG.md), [release](docs/release.md), [handover](docs/handover.md) | what each release changed; the owner's steps to publish; the working notes |

## Building from source

JDK 25 (Oracle GraalVM 25 for native images), sbt 2.1.2, Scala 3.9.0 or 3.10.1, Node.js for Scala.js, clang for Scala
Native. Scala EE Reflection comes from Maven Central.

```text
scripts/verify-ap0.sh              # the suites, the plug-in, the sample, the link check, the platforms, the API listings
scripts/verify-ap0.sh --native     # the same, with the native images
scripts/verify-compatibility.sh    # MiMa and TASTy-MiMa against the released versions
```

The scripts run in Git Bash on Windows. A deliberate change of the public API is recorded in `<module>/api.txt` with
`sbt "apiListing/run write"`.

## Licence

MIT ([LICENSE](LICENSE)).
