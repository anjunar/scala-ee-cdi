// Scala EE CDI: the AP0 build (architecture document 17.2).
//
// scala-ee-annotation     @Priority, @PostConstruct, @PreDestroy: the family's Jakarta Annotations (Q-C12)
// scala-ee-cdi-api        the CDI 4.1 API in Scala types (11.2, 11.3), frozen in phase C5 M7 (18.8)
// scala-ee-cdi-runtime    the container (3.6), for the JVM, Scala.js and Scala Native (phase C6, 18.9)
// scala-ee-cdi-validator  the entry point of the build-time validation (12.5)
// scala-ee-cdi-testkit    a container per test (12.1); scala-ee-cdi-tests the conformance and negative suites
// tools/api-listing       the listing of the public API that a check compares (18.8, phase C5 M7)
// ap0/lib, ap0/app        the AP0 fixture (17.3); ap0/broken the problems of check 11; ap0/platforms the same for
//                         Scala.js and Scala Native (phase C6)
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
val scalaV = sys.env.get("SCALA_EE_SCALA_VERSION").map(_.trim).filter(_.nonEmpty).getOrElse("3.9.0")

ThisBuild / scalaVersion := scalaV
ThisBuild / organization := "com.anjunar"
ThisBuild / scalacOptions ++= Seq("-deprecation", "-feature", "-unchecked")

// Phase C5, part three, M13 (18.8, 12.1; docs/release.md): the metadata of the published POMs, from what the repository
// records: its address on GitHub (the git remote) and its author (git config user.name), as Reflection's POMs carry them;
// no e-mail address is published. The licence is MIT, as Reflection's: the owner's decision on Q-C17 (16.4, E-C7);
// Maven Central requires one.
ThisBuild / description   := "Scala EE CDI: a dependency-injection container for Scala 3 with the concepts of CDI 4.1."
ThisBuild / homepage      := Some(uri("https://github.com/anjunar/scala-ee-cdi"))
ThisBuild / scmInfo       := Some(ScmInfo(uri("https://github.com/anjunar/scala-ee-cdi"), "scm:git:https://github.com/anjunar/scala-ee-cdi.git"))
ThisBuild / developers    := List(Developer("anjunar", "Patrick Bittner", "", uri("https://github.com/anjunar")))
ThisBuild / licenses      := List(License.MIT)
// Semantic versioning from 1.0.0 on (docs/compatibility.md).
ThisBuild / versionScheme := Some("early-semver")
// Maven Central through sbt's own Central Portal support, as Reflection publishes: `publishSigned` stages into a local
// directory, `sonaUpload` or `sonaRelease` uploads the bundle with the owner's credentials. Snapshots go to Central's
// snapshot repository. Nothing here runs without the owner.
ThisBuild / publishTo := {
  if (isSnapshot.value) Some("central-snapshots" at "https://central.sonatype.com/repository/maven-snapshots/")
  else localStaging.value
}

// The published artifacts (12.1): annotation, API, container and test kit for the JVM, Scala.js and Scala Native (the
// container's and the test kit's platform rows since the close of phase C6, 18.9 M4), the validator and the sbt plugin.
// `publishAllLocal` and `publishAllSigned` publish all of them (docs/release.md).
lazy val publishedProjects = Seq(
  "annotation", "annotationJS", "annotationNative", "api", "apiJS", "apiNative",
  "runtime", "runtimeJS", "runtimeNative", "validator", "testkit", "testkitJS", "testkitNative", "sbtScalaEeCdi"
)
addCommandAlias("publishAllLocal", publishedProjects.map(_ + "/publishLocal").mkString(";", ";", ""))
addCommandAlias("publishAllSigned", publishedProjects.map(_ + "/publishSigned").mkString(";", ";", ""))

// Compatibility (docs/compatibility.md): every published version of project/compatibility-baselines.txt is a baseline
// that later releases stay binary (MiMa) and TASTy (TASTy-MiMa) compatible with, until a major release. Until 1.0.0 is
// published, scripts/verify-compatibility.sh publishes the baseline from a commit into a scratch Ivy home. Checked are the
// libraries an application or extension compiles against, annotation, API and test kit, and the plugin; the container
// and the validator are no API (an application reaches the container through `SeContainerInitializer` and the API's
// service lookup, the plugin runs the validator of its own release).
def compatibilityBaselines(root: File): Seq[String] =
  IO.readLines(root / "project" / "compatibility-baselines.txt").map(_.trim).filter(l => l.nonEmpty && !l.startsWith("#"))

// The code Reflection generates into a described module, its metadata classes (`C$$Reflection`) and its module class
// (`com.anjunar.scalaee.reflection.generated.<module>.Module`), is Reflection's ABI, not this build's API: no caller
// refers to it, and Reflection's ABI version governs its compatibility (its 5.4, ABI 4), so the checks leave it out.
val generatedCode = Seq("*$$Reflection*", "com.anjunar.scalaee.reflection.generated.*")

/** MiMa and TASTy-MiMa of a JVM row or the plugin against every baseline; `artifact` names the published module. */
def compatibilitySettings(artifact: (String, String) => String): Seq[Setting[?]] = TastyMima.settings ++ Seq(
  mimaPreviousArtifacts := compatibilityBaselines((ThisBuild / baseDirectory).value)
    .map(v => organization.value % artifact(moduleName.value, scalaBinaryVersion.value) % v).toSet,
  // MiMa compares the JAR, what is published, as TASTy-MiMa does: Reflection's pass writes its generated classes into a
  // class directory of its own, which MiMa's default, `Compile / classDirectory`, does not hold (E-C52).
  mimaCurrentClassfiles := Def.uncached(fileConverter.value.toPath((Compile / packageBin).value).toFile),
  mimaBinaryIssueFilters ++= generatedCode.map(com.typesafe.tools.mima.core.ProblemFilters.exclude[com.typesafe.tools.mima.core.Problem](_)),
  TastyMima.tastyMiMaPreviousArtifacts := compatibilityBaselines((ThisBuild / baseDirectory).value)
    .map(v => organization.value % artifact(moduleName.value, scalaBinaryVersion.value) % v).toSet,
  TastyMima.tastyMiMaProblemFilters := generatedCode
)

/** TASTy-MiMa of a Scala.js row: the TASTy of the published `<name>_sjs1_3`. MiMa runs on the JVM rows, whose class files
  * come from the same shared sources; the Scala Native rows are not checked, as in Reflection's build.
  */
lazy val jsCompatibilitySettings: Seq[Setting[?]] = TastyMima.settings ++ Seq(
  TastyMima.tastyMiMaPreviousArtifacts := compatibilityBaselines((ThisBuild / baseDirectory).value)
    .map(v => organization.value % (moduleName.value + "_sjs1_" + scalaBinaryVersion.value) % v).toSet,
  TastyMima.tastyMiMaProblemFilters := generatedCode
)

/** The TASTy files of Reflection's generated metadata classes kept in the JAR of a library that the checks compare.
  * Reflection's plugin leaves them out (its Q-18, 37 % of a described module's JAR), but the generated class files keep
  * their TASTy attribute, and MiMa, which reads the TASTy a class file names, fails on a JAR without it
  * (`NoSuchFileException: .../Priority$$Reflection.tasty`, E-C52; RR-35). The three libraries describe only their
  * annotation classes and the test kit's extension (reflectionScope Annotated): the files add 5, 68 and 2 KB compressed
  * to the JARs of annotation, API and test kit (the API's 420 KB, 16 %), and nothing of them reaches a native image.
  */
lazy val keepGeneratedTasty: Seq[Setting[?]] = Seq(
  Compile / packageBin / mappings := Def.uncached {
    val c     = fileConverter.value
    val kept  = (Compile / packageBin / mappings).value
    val paths = kept.map(_._2).toSet
    val tasty = kept.collect {
      case (file, path) if path.endsWith("$$Reflection.class") =>
        val cls = c.toPath(file)
        (cls.resolveSibling(cls.getFileName.toString.stripSuffix(".class") + ".tasty"), path.stripSuffix(".class") + ".tasty")
    }.collect { case (file, path) if java.nio.file.Files.exists(file) && !paths(path) => (c.toVirtualFile(file): HashedVirtualFileRef, path) }
    kept ++ tasty
  }
)

lazy val jvmCompatibility = compatibilitySettings((name, binary) => name + "_" + binary)

/** Methods a minor release added to traits of the API that only the container implements: extensions and applications
  * obtain them from the container and call them, and never implement them, so MiMa's `ReversedMissingMethodProblem` and
  * TASTy-MiMa's new abstract member break no caller (docs/compatibility.md, section 3). Each entry names its release.
  */
val containerImplemented = Seq(
  "com.anjunar.scalaee.cdi.spi.ObserverMethodConfigurator.transactionPhase", // 1.1.0, A-C2 (E-C62)
  "com.anjunar.scalaee.cdi.spi.CDIProvider.isClientProxy",                    // 1.1.0, A-C4, XR-V2 (E-C66)
  "com.anjunar.scalaee.cdi.spi.CDIProvider.clientProxyTarget"                 // 1.1.0, A-C4, XR-V2 (E-C66)
)

lazy val apiJvmCompatibility: Seq[Setting[?]] = jvmCompatibility ++ Seq(
  mimaBinaryIssueFilters ++= containerImplemented.map(
    com.typesafe.tools.mima.core.ProblemFilters.exclude[com.typesafe.tools.mima.core.ReversedMissingMethodProblem](_)
  ),
  TastyMima.tastyMiMaProblemFilters ++= containerImplemented
)

lazy val apiJsCompatibility: Seq[Setting[?]] = jsCompatibilitySettings ++ Seq(TastyMima.tastyMiMaProblemFilters ++= containerImplemented)

// The version of Scala EE Reflection this build consumes (the plugin's own version, project/plugins.sbt). 1.0 consumes
// the family's 1.0.1 (the owner's decision: every member moves at once, docs/release.md section 3); `master` (1.1)
// consumes Reflection 1.1.0-SNAPSHOT from the local Ivy repository since 2026-12-08 (the stack thread's F-C4-2: the
// plugin and the validator of `cdi-tool` resolve Reflection in this version, and only Reflection 1.1's generator gives
// an annotation written through a secondary constructor its typed instance). The same version as in
// project/plugins.sbt; the release of 1.1.0 names Reflection 1.1.0.
val reflectionRelease = "1.1.0-SNAPSHOT"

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
    },
    // Phase C6 M1 (18.9): the AP0 program with the container on the three platforms, the lines compared.
    LinkCheck.ap0Platforms := {
      val conv   = fileConverter.value
      val jvmCp  = (ap0App / Runtime / fullClasspath).value.map(e => conv.toPath(e.data).toFile)
      val _      = (LocalProject("ap0PlatformsJS") / Compile / fastLinkJS).value
      val jsDir  = (LocalProject("ap0PlatformsJS") / Compile / fastLinkJS / scalaJSLinkerOutputDirectory).value
      val native = (LocalProject("ap0PlatformsNative") / Compile / nativeLink).value
      val out    = target.value / "ap0-platforms"
      LinkCheck.run(jvmCp, "com.acme.app.Conformance", jsDir / "main.js", conv.toPath(native).toFile, out, streams.value.log, "ap0-platforms")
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
  .settings(keepGeneratedTasty)
  .jvmPlatform(scalaVersions = Seq(scalaV), settings = jvmCompatibility)
  .jsPlatform(scalaVersions = Seq(scalaV), settings = jsCompatibilitySettings)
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
  .settings(keepGeneratedTasty)
  .jvmPlatform(scalaVersions = Seq(scalaV), settings = apiJvmCompatibility)
  .jsPlatform(scalaVersions = Seq(scalaV), settings = apiJsCompatibility)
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

// The container (12.1). It generates no code (ADR-C02); it uses Reflection's public API and needs Reflection's runtime
// at run time. On the JVM it needs no descriptors of its own and does not enable the plugin: the API finds its provider
// through ServiceLoader. Phase C6 (18.9, 13.3): the Scala.js and Scala Native rows, runtimeJS and runtimeNative, enable
// it for their one described class, the provider, which the API finds there through Reflection's discovery and which
// the linker keeps only because it is described. Platform sources in src/main/scalajvm, scalajs and scalanative.
lazy val runtimeMatrix = projectMatrix
  .in(file("scala-ee-cdi-runtime"))
  .withId("runtime")
  .dependsOn(apiMatrix)
  .settings(
    name := "scala-ee-cdi-runtime",
    libraryDependencies += "com.anjunar" %% "scala-ee-reflection-runtime" % reflectionRelease // sbt 2's `platform` adds _sjs1 or _native0.5
  )
  .jvmPlatform(scalaVersions = Seq(scalaV))
  .jsPlatform(scalaVersions = Seq(scalaV), axisValues = Nil, configure = describedProvider)
  .nativePlatform(scalaVersions = Seq(scalaV), axisValues = Nil, configure = describedProvider)

lazy val describedProvider: Project => Project =
  _.enablePlugins(ScalaEeReflectionPlugin).settings(reflectionScope := ReflectionScope.Annotated)

lazy val runtime: ProjectReference = LocalProject("runtime")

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
  .settings(Compile / unmanagedSourceDirectories += baseDirectory.value / "src" / "main" / "scalajvm") // Ap0Platform (phase C6 M1)

// Phase C6 M1 (18.9, 13.3): the same two modules for Scala.js and Scala Native, from the sources of ap0/lib and ap0/app
// and their platform seam (Ap0Platform in ap0/app/src/main/scalajs and scalanative). The JVM rows are ap0Lib and ap0App
// above; LinkCheck.ap0Platforms runs the three and compares the lines. Phase C6 M3: the plugin validates them as it does on
// the JVM, over their class files and the JVM variants of their libraries (CdiPlatforms); cdiReport equals ap0App's.
lazy val ap0PlatformLibMatrix = projectMatrix
  .in(file("ap0/platforms/lib"))
  .withId("ap0PlatformLib")
  .dependsOn(apiMatrix)
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(cdiWiring)
  .settings(
    name           := "ap0-lib",
    publish / skip := true,
    Compile / unmanagedSourceDirectories += (ThisBuild / baseDirectory).value / "ap0" / "lib" / "src" / "main" / "scala"
  )
  .jsPlatform(scalaVersions = Seq(scalaV))
  .nativePlatform(scalaVersions = Seq(scalaV))

lazy val ap0PlatformsMatrix = projectMatrix
  .in(file("ap0/platforms/app"))
  .withId("ap0Platforms")
  .dependsOn(ap0PlatformLibMatrix, runtimeMatrix)
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(cdiWiring)
  .settings(
    cdiApplication      := true,
    name                := "ap0-app",
    publish / skip      := true,
    Compile / mainClass := Some("com.acme.app.Conformance"),
    Compile / unmanagedSourceDirectories += (ThisBuild / baseDirectory).value / "ap0" / "app" / "src" / "main" / "scala"
  )
  .jsPlatform(
    scalaVersions = Seq(scalaV),
    settings = Seq(
      scalaJSUseMainModuleInitializer := true,
      Compile / unmanagedSourceDirectories += (ThisBuild / baseDirectory).value / "ap0" / "app" / "src" / "main" / "scalajs"
    )
  )
  .nativePlatform(
    scalaVersions = Seq(scalaV),
    settings = Seq(Compile / unmanagedSourceDirectories += (ThisBuild / baseDirectory).value / "ap0" / "app" / "src" / "main" / "scalanative")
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
    Compile / sourceGenerators += Def.task(SynthGen.generate((Compile / sourceManaged).value / "synth")).taskValue,
    Compile / unmanagedSourceDirectories += baseDirectory.value / "src" / "main" / "scalajvm" // SynthPlatform (phase C6 M4)
  )

// Phase C6 M4 (18.9): the same generated module for Scala.js and Scala Native, validated by the plugin as ap0Synth is, to
// measure the bootstrap on Node.js (fullLinkJS) and natively (releaseFast); scripts/measure-synth.sh, variants node and
// scala-native. 17.6 has no budget for them: the numbers are the baseline later changes are compared with.
lazy val ap0SynthPlatformsMatrix = projectMatrix
  .in(file("ap0/platforms/synth"))
  .withId("ap0SynthPlatforms")
  .dependsOn(apiMatrix, runtimeMatrix)
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(cdiWiring)
  .settings(
    name                := "ap0-synth",
    publish / skip      := true,
    cdiApplication      := true,
    Compile / mainClass := Some("synth.Measure"),
    Compile / sourceGenerators += Def.task(SynthGen.generate((Compile / sourceManaged).value / "synth")).taskValue,
    Compile / unmanagedSourceDirectories += (ThisBuild / baseDirectory).value / "ap0" / "synth" / "src" / "main" / "scala"
  )
  .jsPlatform(
    scalaVersions = Seq(scalaV),
    settings = Seq(
      scalaJSUseMainModuleInitializer := true,
      Compile / unmanagedSourceDirectories += (ThisBuild / baseDirectory).value / "ap0" / "synth" / "src" / "main" / "scalajs"
    )
  )
  .nativePlatform(
    scalaVersions = Seq(scalaV),
    settings = Seq(
      nativeConfig ~= (_.withMode(scala.scalanative.build.Mode.releaseFast)),
      Compile / unmanagedSourceDirectories += (ThisBuild / baseDirectory).value / "ap0" / "synth" / "src" / "main" / "scalanative"
    )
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
// Phase C6 M2 (18.9): also for Scala.js and Scala Native, the JVM row keeping the id testkit.
lazy val testkitMatrix = projectMatrix
  .in(file("scala-ee-cdi-testkit"))
  .withId("testkit")
  .dependsOn(apiMatrix, runtimeMatrix)
  .enablePlugins(ScalaEeReflectionPlugin)
  .settings(
    name            := "scala-ee-cdi-testkit",
    reflectionScope := ReflectionScope.Annotated
  )
  .settings(keepGeneratedTasty)
  .jvmPlatform(scalaVersions = Seq(scalaV), settings = jvmCompatibility)
  .jsPlatform(scalaVersions = Seq(scalaV), settings = jsCompatibilitySettings)
  .nativePlatform(scalaVersions = Seq(scalaV))

lazy val testkit: ProjectReference = LocalProject("testkit")

// The conformance and negative suites of phase C1 (12.1, 18.3, 18.4 M1): fixtures and one program, JVM and native image.
// Its fixtures are broken on purpose, so it enables Reflection's plugin, not ScalaEeCdiPlugin: nothing validates the module as
// a whole; every case selects its own deployment.
// Phase C6 M2 (18.9): the same program on Node.js (testsJS) and natively with Scala Native (testsNative); the JVM row
// keeps the id tests. Platform sources: src/main/scalathreads for the rows with threads (threadedChecks), src/main/scalajs
// for Scala.js (single-threaded counterparts, scala-ee-cdi-tests/expected-js.txt).
lazy val testsMatrix = projectMatrix
  .in(file("scala-ee-cdi-tests"))
  .withId("tests")
  .dependsOn(apiMatrix, runtimeMatrix, testkitMatrix)
  .enablePlugins(ScalaEeReflectionPlugin)
  .settings(ScalaEeCdiPlugin.signatureSkeletons)
  .settings(
    name                := "scala-ee-cdi-tests",
    publish / skip      := true,
    Compile / mainClass := Some("com.anjunar.scalaee.cdi.tests.Suite")
  )
  .jvmPlatform(scalaVersions = Seq(scalaV), settings = fixtureRun :+ threadedChecks)
  .jsPlatform(scalaVersions = Seq(scalaV), settings = Seq(scalaJSUseMainModuleInitializer := true))
  .nativePlatform(scalaVersions = Seq(scalaV), settings = Seq(threadedChecks))

// The checks that need a second thread, for the rows that have threads (src/main/scalathreads; Scala.js has its own).
lazy val threadedChecks = Compile / unmanagedSourceDirectories += (Compile / sourceDirectory).value / "scalathreads"

lazy val tests: ProjectReference = LocalProject("tests")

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
    // The plugin's POM has sbt as provided: the previous plugin's signatures name sbt's types, which the current class
    // path holds (as in Reflection's build).
    compatibilitySettings((name, _) => name + "_sbt2_3"),
    TastyMima.tastyMiMaPreviousWithProvided := true,
    Compile / sourceGenerators += Def.task {
      val file = (Compile / sourceManaged).value / "PluginInfo.scala"
      IO.write(
        file,
        s"""package com.anjunar.scalaee.cdi.sbt
           |
           |/** Generated by the build: the organisation and version in which the plugin resolves the container. Typed as
           |  * `String`, not as constants, so that a new version changes no type the compatibility checks see (E-C52).
           |  */
           |private[sbt] object PluginInfo:
           |  val organization: String = "${organization.value}"
           |  val version: String = "${version.value}"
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
      // The platform rows the scripted test platforms needs (phase C6 M3).
      val _ = (LocalProject("annotationJS") / publishLocal).value
      val _ = (LocalProject("annotationNative") / publishLocal).value
      val _ = (LocalProject("apiJS") / publishLocal).value
      val _ = (LocalProject("apiNative") / publishLocal).value
      val _ = (LocalProject("runtimeJS") / publishLocal).value
      val _ = (LocalProject("runtimeNative") / publishLocal).value
      scriptedDependencies.value
    }
  )
