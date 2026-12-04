// Scala EE CDI: the AP0 build (architecture document 17.2).
//
// scala-ee-annotation     @Priority, @PostConstruct, @PreDestroy: the family's Jakarta Annotations (Q-C12)
// scala-ee-cdi-api        the CDI 4.1 API in Scala types (11.2, 11.3), frozen in phase C5 M7 (18.8)
// scala-ee-cdi-runtime    the container (3.6)
// scala-ee-cdi-validator  the entry point of the build-time validation (12.5)
// scala-ee-cdi-testkit    a container per test (12.1); scala-ee-cdi-tests the conformance and negative suites
// tools/api-listing       the listing of the public API that a check compares (18.8, phase C5 M7)
// ap0/lib, ap0/app        the AP0 fixture (17.3); ap0/broken the problems of check 11
// sbt-scala-ee-cdi        the published sbt plugin (12.4, phase C1 M4); the metabuild compiles the same sources
// samples/hello           an external build that consumes the published plugin with one line
//
// Settings are scoped to ThisBuild or to a project: a bare setting in this file would apply to every subproject (sbt 2).
//
// The two API modules describe their annotation classes only (reflectionScope Annotated: every one carries @reflect and
// is a root): the container needs their descriptors for argument defaults and for reading qualifier instances
// (architecture document 4.3, A-C7), and nothing else of the API (subtypesOf[Extension] works from the index, E-C9 run).

import xsbti.HashedVirtualFileRef

// Scala 3.9 LTS; SCALA_EE_SCALA_VERSION selects another version (the Next release, 18.2), as Reflection's build does. The sbt plugin
// is always built with 3.9.0, the Scala version of sbt 2.1's metabuild.
val scalaV = sys.env.getOrElse("SCALA_EE_SCALA_VERSION", "3.9.0")

ThisBuild / scalaVersion := scalaV
ThisBuild / organization := "com.anjunar"
ThisBuild / scalacOptions ++= Seq("-deprecation", "-feature", "-unchecked")

// The version of Scala EE Reflection this build consumes (the plugin's own version, project/plugins.sbt).
val reflectionRelease = "0.1.0-SNAPSHOT"

lazy val root = project
  .in(file("."))
  .aggregate(annotation, api, runtime, validator, testkit, tests, ap0Lib, ap0App, ap0Broken, ap0Synth, ap0Bench)
  .settings(
    name           := "scala-ee-cdi-build",
    publish / skip := true,
    // Phase C1 M5 (13.3): the API's link-check program linked for Scala.js and Scala Native and run on the three
    // platforms with the lines compared (project/LinkCheck.scala).
    LinkCheck.linkCheck := {
      val conv   = fileConverter.value
      val jvmCp  = (LocalProject("cdiLinkCheck") / Runtime / fullClasspath).value.map(e => conv.toPath(e.data).toFile)
      val _      = (LocalProject("cdiLinkCheckJS") / Compile / fastLinkJS).value
      val jsDir  = (LocalProject("cdiLinkCheckJS") / Compile / fastLinkJS / scalaJSLinkerOutputDirectory).value
      val native = (LocalProject("cdiLinkCheckNative") / Compile / nativeLink).value
      LinkCheck.run(jvmCp, "cdi.link.Main", jsDir / "main.js", conv.toPath(native).toFile, target.value / "link-check", streams.value.log)
    }
  )

// Phase C1 M5 (12.1, 13.3): scala-ee-annotation and scala-ee-cdi-api for the JVM, Scala.js and Scala Native, as Reflection
// builds its api. The JVM rows keep the project ids annotation and api (the references below), the Scala.js and Scala
// Native rows are annotationJS, apiJS, annotationNative and apiNative. Platform sources: the provider lookup of
// CDIProvider in src/main/scalajvm, src/main/scalajs and src/main/scalanative.
lazy val annotationMatrix = projectMatrix
  .in(file("scala-ee-annotation"))
  .withId("annotation")
  .enablePlugins(ScalaEeReflectionPlugin)
  .settings(
    name            := "scala-ee-annotation",
    reflectionScope := ReflectionScope.Annotated
  )
  .jvmPlatform(scalaVersions = Seq(scalaV))
  .jsPlatform(scalaVersions = Seq(scalaV))
  .nativePlatform(scalaVersions = Seq(scalaV))

lazy val apiMatrix = projectMatrix
  .in(file("scala-ee-cdi-api"))
  .withId("api")
  .dependsOn(annotationMatrix)
  .enablePlugins(ScalaEeReflectionPlugin)
  .settings(
    name            := "scala-ee-cdi-api",
    reflectionScope := ReflectionScope.Annotated
  )
  .jvmPlatform(scalaVersions = Seq(scalaV))
  .jsPlatform(scalaVersions = Seq(scalaV))
  .nativePlatform(scalaVersions = Seq(scalaV))

// The JVM rows by project id, so that every other project refers to them as before the matrix.
lazy val annotation: ProjectReference = LocalProject("annotation")
lazy val api: ProjectReference        = LocalProject("api")

// The link-check program of the API (13.3): it reads the API's annotations and values through Reflection on each
// platform; no runtime of Scala EE CDI, which phase C1 builds for the JVM only.
lazy val cdiLinkCheckMatrix = projectMatrix
  .in(file("platforms/link-check"))
  .withId("cdiLinkCheck")
  .dependsOn(apiMatrix)
  .enablePlugins(ScalaEeReflectionPlugin)
  .settings(
    name                := "cdi-link-check",
    publish / skip      := true,
    Compile / mainClass := Some("cdi.link.Main")
  )
  .jvmPlatform(scalaVersions = Seq(scalaV))
  .jsPlatform(scalaVersions = Seq(scalaV), settings = Seq(scalaJSUseMainModuleInitializer := true))
  .nativePlatform(scalaVersions = Seq(scalaV))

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

// The fixture modules run the plugin as the metabuild compiles it, over the container of this build: no managed
// dependencies, the validator's class path from this build, content-hashed.
lazy val cdiWiring = Seq(
  cdiManagedDependencies := false,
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
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(cdiWiring)
  .settings(name := "ap0-lib", publish / skip := true)

lazy val ap0App = project
  .in(file("ap0/app"))
  .dependsOn(ap0Lib, runtime % "runtime->compile")
  .enablePlugins(ScalaEeCdiPlugin)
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
  .enablePlugins(ScalaEeCdiPlugin)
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
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(cdiWiring, fixtureRun)
  .settings(
    name                := "ap0-synth",
    cdiApplication      := true,
    Compile / mainClass := Some("synth.Measure"),
    Compile / sourceGenerators += Def.task(SynthGen.generate((Compile / sourceManaged).value / "synth")).taskValue
  )

// The per-call measurement of phase C2 M4 (18.2, 18.5): ns per call through client proxies, the intercepted subclass
// and the delegating interception proxy, on the JVM and as a native image (scripts/measure-bench.sh). Not validated
// as a whole: every form runs in a container of its own.
lazy val ap0Bench = project
  .in(file("ap0/bench"))
  .dependsOn(api, runtime)
  .enablePlugins(ScalaEeReflectionPlugin)
  .settings(fixtureRun)
  .settings(ScalaEeCdiPlugin.signatureSkeletons)
  .settings(
    name                := "ap0-bench",
    Compile / mainClass := Some("bench.Bench")
  )

// The test kit (12.1, phase C4 M2): a container per test with chosen beans, selected alternatives and mocks. Its portable
// extension's observer methods are invoked through Reflection's dispatchers, so it enables Reflection's plugin; only that
// class carries @reflect (reflectionScope Annotated).
lazy val testkit = project
  .in(file("scala-ee-cdi-testkit"))
  .dependsOn(api, runtime)
  .enablePlugins(ScalaEeReflectionPlugin)
  .settings(
    name            := "scala-ee-cdi-testkit",
    reflectionScope := ReflectionScope.Annotated
  )

// The conformance and negative suites of phase C1 (12.1, 18.3, 18.4 M1): fixtures and one program, JVM and native image.
// Its fixtures are broken on purpose, so it enables Reflection's plugin, not ScalaEeCdiPlugin: nothing validates the module as
// a whole; every case selects its own deployment.
lazy val tests = project
  .in(file("scala-ee-cdi-tests"))
  .dependsOn(api, runtime, testkit)
  .enablePlugins(ScalaEeReflectionPlugin)
  .settings(fixtureRun)
  .settings(ScalaEeCdiPlugin.signatureSkeletons)
  .settings(
    name                := "scala-ee-cdi-tests",
    Compile / mainClass := Some("com.anjunar.scalaee.cdi.tests.Suite")
  )

// The frozen public API (18.8, phase C5 M7): tools/api-listing reads the TASTy files of the published library modules
// and compares their public definitions with <module>/api.txt. `apiListing/run check` fails on a difference (a step of
// scripts/verify-ap0.sh); `apiListing/run write` records a deliberate change. Not aggregated, not published.
lazy val apiListing = project
  .in(file("tools/api-listing"))
  .dependsOn(annotation, api, testkit)
  .settings(
    name                := "api-listing",
    publish / skip      := true,
    libraryDependencies += "org.scala-lang" %% "scala3-tasty-inspector" % scalaVersion.value,
    run / fork          := true,
    Compile / mainClass := Some("cdi.apilisting.Main")
  )

// ---- The published plugin (12.1, 12.4; phase C1 M4) ------------------------------------------------------------------

// com.anjunar:sbt-scala-ee-cdi, an sbt 2 plugin (artifact sbt-scala-ee-cdi_sbt2_3). The metabuild compiles the same
// sources (project/plugins.sbt), so that the fixture modules above run the plugin as it is developed; its scripted tests
// (sbt-scala-ee-cdi/src/sbt-test) and samples/hello consume the published plugin. `scripted` first publishes the plugin
// and the container's artifacts into the local Ivy repository: only this build's own modules, never an artifact of
// Scala EE Reflection (owner's decision of 2026-12-03, E-C7). Not aggregated.
lazy val sbtScalaEeCdi = project
  .in(file("sbt-scala-ee-cdi"))
  .enablePlugins(SbtPlugin)
  .settings(
    name := "sbt-scala-ee-cdi",
    scalaVersion := "3.9.0",
    addSbtPlugin("com.anjunar" % "sbt-scala-ee-reflection" % reflectionRelease),
    Compile / sourceGenerators += Def.task {
      val file = (Compile / sourceManaged).value / "PluginInfo.scala"
      IO.write(
        file,
        s"""package com.anjunar.scalaee.cdi.sbt
           |
           |/** Generated by the build: the organisation and version in which the plugin resolves the container. */
           |object PluginInfo:
           |  final val organization = "${organization.value}"
           |  final val version = "${version.value}"
           |""".stripMargin
      )
      Seq(file)
    }.taskValue,
    // Each scripted test is a fresh build in a temporary directory with a private, empty action cache, so that a state
    // an earlier run built is not restored instead of being built (as Reflection's scripted tests do).
    scriptedLaunchOpts ++= Seq(
      "-Xmx2g",
      "-Xss4M",
      "-Dplugin.version=" + version.value,
      "-Dsbt.global.localcache=" + (target.value / "scripted-action-cache" / System.currentTimeMillis.toString).getAbsolutePath
    ),
    // A private Ivy home (-Dsbt.ivy.home, as CI's runner has its own) is passed on, so that the scripted builds resolve
    // the artifacts this build and Reflection published there, not those of ~/.ivy2/local.
    scriptedLaunchOpts ++= sys.props.get("sbt.ivy.home").map("-Dsbt.ivy.home=" + _).toSeq,
    scriptedBufferLog := false,
    scriptedDependencies := Def.uncached {
      val _ = (annotation / publishLocal).value
      val _ = (api / publishLocal).value
      val _ = (runtime / publishLocal).value
      val _ = (validator / publishLocal).value
      scriptedDependencies.value
    }
  )
