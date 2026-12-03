// Scala EE CDI: the AP0 build (architecture document 17.2).
//
// scala-ee-annotation     @Priority, @PostConstruct, @PreDestroy: the family's Jakarta Annotations (Q-C12)
// scala-ee-cdi-api        the CDI 4.1 API in Scala types, the subset AP0 needs (11.2, 11.3)
// scala-ee-cdi-runtime    the container (3.6)
// scala-ee-cdi-validator  the entry point of the build-time validation (12.5)
// ap0/lib, ap0/app        the AP0 fixture (17.3); ap0/broken the problems of check 11
// project/CdiPlugin.scala the plugin as build code (12.4): cdiApplication, cdiValidate, cdiReport
//
// Settings are scoped to ThisBuild or to a project: a bare setting in this file would apply to every subproject (sbt 2).
//
// The two API modules describe their annotation classes only (reflectionScope Annotated: every one carries @reflect and
// is a root): the container needs their descriptors for argument defaults and for reading qualifier instances
// (architecture document 4.3, A-C7), and nothing else of the API (subtypesOf[Extension] works from the index, E-C9 run).

import xsbti.HashedVirtualFileRef

ThisBuild / scalaVersion := "3.9.0"
ThisBuild / organization := "com.anjunar"
ThisBuild / version      := "0.1.0-SNAPSHOT"
ThisBuild / scalacOptions ++= Seq("-deprecation", "-feature", "-unchecked")

// The version of Scala EE Reflection this build consumes (the plugin's own version, project/plugins.sbt).
val reflectionRelease = "0.1.0-SNAPSHOT"

lazy val root = project
  .in(file("."))
  .aggregate(annotation, api, runtime, validator, tests, ap0Lib, ap0App, ap0Broken, ap0Synth)
  .settings(
    name           := "scala-ee-cdi-build",
    publish / skip := true
  )

lazy val annotation = project
  .in(file("scala-ee-annotation"))
  .enablePlugins(ScalaEeReflectionPlugin)
  .settings(
    name            := "scala-ee-annotation",
    reflectionScope := ReflectionScope.Annotated
  )

lazy val api = project
  .in(file("scala-ee-cdi-api"))
  .dependsOn(annotation)
  .enablePlugins(ScalaEeReflectionPlugin)
  .settings(
    name            := "scala-ee-cdi-api",
    reflectionScope := ReflectionScope.Annotated
  )

// The container (12.1). It generates no code and needs no descriptors of its own (ADR-C02), so it does not enable the
// plugin; it uses Reflection's public API and needs Reflection's runtime at run time.
lazy val runtime = project
  .in(file("scala-ee-cdi-runtime"))
  .dependsOn(api)
  .settings(
    name := "scala-ee-cdi-runtime",
    libraryDependencies += "com.anjunar" %% "scala-ee-reflection-runtime" % reflectionRelease
  )

// The validation run's entry point (12.5); cdiValidate forks a JVM with it on the class path.
lazy val validator = project
  .in(file("scala-ee-cdi-validator"))
  .dependsOn(runtime)
  .settings(name := "scala-ee-cdi-validator")

// What the published plugin will resolve itself (phase C1): the validator's class path, content-hashed.
lazy val cdiWiring = Seq(
  cdiValidatorClasspath := Def.uncached {
    val c = fileConverter.value
    (validator / Runtime / fullClasspath).value.map(a => c.toVirtualFile(c.toPath(a.data)): HashedVirtualFileRef).toVector
  }
)

// Writes the run-time class path for native-image (17.4: the same program as a native image, no metadata file).
lazy val writeClasspath = taskKey[File]("Writes the run-time class path to target/native/<name>.cp for native-image.")

lazy val fixtureRun = Seq(
  writeClasspath := Def.uncached {
    val c   = fileConverter.value
    val cp  = (Runtime / fullClasspath).value.map(a => c.toPath(a.data).toAbsolutePath.toString)
    val out = (ThisBuild / baseDirectory).value / "target" / "native" / (name.value + ".cp")
    IO.write(out, cp.mkString(java.io.File.pathSeparator))
    out
  },
  publish / skip     := true,
  run / fork         := true,
  run / javaOptions ++= Seq("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
)

// ---- AP0 fixture (17.2, 17.3): two modules contribute beans, so that discovery crosses modules.

// A library: definition checks only; Stamp depends on a bean that only the application provides (check 12).
lazy val ap0Lib = project
  .in(file("ap0/lib"))
  .dependsOn(api)
  .enablePlugins(CdiPlugin)
  .settings(cdiWiring)
  .settings(name := "ap0-lib", publish / skip := true)

lazy val ap0App = project
  .in(file("ap0/app"))
  .dependsOn(ap0Lib, runtime % "runtime->compile")
  .enablePlugins(CdiPlugin)
  .settings(cdiWiring, fixtureRun)
  .settings(
    name                := "ap0-app",
    cdiApplication      := true,
    Compile / mainClass := Some("com.acme.app.Conformance")
  )

// An application whose bootstrap must fail with the problems of check 11 (17.4). cdiValidateOn is empty so that `run`
// shows the run-time bootstrap failing; `ap0Broken/cdiValidate` shows the build failing (check 12).
lazy val ap0Broken = project
  .in(file("ap0/broken"))
  .dependsOn(api, runtime % "runtime->compile")
  .enablePlugins(CdiPlugin)
  .settings(cdiWiring, fixtureRun)
  .settings(
    name                := "ap0-broken",
    cdiApplication      := true,
    cdiValidateOn       := Set.empty,
    Compile / mainClass := Some("com.acme.broken.Broken")
  )

// The generated module of 17.5 (project/SynthGen.scala): 1,000 beans, 3,000 injection points, 100 producers, 100
// observers, for the bootstrap and validation measurements.
lazy val ap0Synth = project
  .in(file("ap0/synth"))
  .dependsOn(api, runtime % "runtime->compile")
  .enablePlugins(CdiPlugin)
  .settings(cdiWiring, fixtureRun)
  .settings(
    name                := "ap0-synth",
    cdiApplication      := true,
    Compile / mainClass := Some("synth.Measure"),
    Compile / sourceGenerators += Def.task(SynthGen.generate((Compile / sourceManaged).value / "synth")).taskValue
  )

// The conformance and negative suites of phase C1 (12.1, 18.3, 18.4 M1): fixtures and one program, JVM and native image.
// Its fixtures are broken on purpose, so it enables Reflection's plugin, not CdiPlugin: nothing validates the module as
// a whole; every case selects its own deployment.
lazy val tests = project
  .in(file("scala-ee-cdi-tests"))
  .dependsOn(api, runtime)
  .enablePlugins(ScalaEeReflectionPlugin)
  .settings(fixtureRun)
  .settings(
    name                := "scala-ee-cdi-tests",
    Compile / mainClass := Some("com.anjunar.scalaee.cdi.tests.Suite")
  )
