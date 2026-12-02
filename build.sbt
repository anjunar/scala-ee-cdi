// Scala EE CDI: the AP0 build (architecture document 17.2).
//
// scala-ee-annotation   @Priority, @PostConstruct, @PreDestroy: the family's Jakarta Annotations (Q-C12)
// scala-ee-cdi-api      the CDI 4.1 API in Scala types, the subset AP0 needs (11.2, 11.3)
//
// Every module that declares annotation classes or beans enables Reflection's plugin, which adds
// scala-ee-reflection-api (compile) and -runtime (run time). Settings are scoped to ThisBuild or to a project: a bare
// setting in this file would apply to every subproject (sbt 2).
//
// The two API modules describe their annotation classes only (reflectionScope Annotated: every one carries @reflect and
// is a root): the container needs their descriptors for argument defaults and for reading qualifier instances
// (architecture document 4.3, A-C7), and nothing else of the API (subtypesOf[Extension] works from the index, E-C9 run).

ThisBuild / scalaVersion := "3.9.0"
ThisBuild / organization := "com.anjunar"
ThisBuild / version      := "0.1.0-SNAPSHOT"
ThisBuild / scalacOptions ++= Seq("-deprecation", "-feature", "-unchecked")

// The version of Scala EE Reflection this build consumes (the plugin's own version, project/plugins.sbt).
val reflectionRelease = "0.1.0-SNAPSHOT"

lazy val root = project
  .in(file("."))
  .aggregate(annotation, api, runtime, ap0Lib, ap0App, ap0Broken)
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

// ---- AP0 fixture (17.2, 17.3): two modules contribute beans, so that discovery crosses modules.

lazy val ap0Lib = project
  .in(file("ap0/lib"))
  .dependsOn(api)
  .enablePlugins(ScalaEeReflectionPlugin)
  .settings(
    name           := "ap0-lib",
    publish / skip := true
  )

lazy val ap0App = project
  .in(file("ap0/app"))
  .dependsOn(ap0Lib, runtime % "runtime->compile")
  .enablePlugins(ScalaEeReflectionPlugin)
  .settings(
    name                := "ap0-app",
    publish / skip      := true,
    Compile / mainClass := Some("com.acme.app.Conformance"),
    run / fork          := true,
    run / javaOptions  ++= Seq("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
  )

// An application whose bootstrap must fail with the problems of check 11 (17.4).
lazy val ap0Broken = project
  .in(file("ap0/broken"))
  .dependsOn(api, runtime % "runtime->compile")
  .enablePlugins(ScalaEeReflectionPlugin)
  .settings(
    name                := "ap0-broken",
    publish / skip      := true,
    Compile / mainClass := Some("com.acme.broken.Broken"),
    run / fork          := true,
    run / javaOptions  ++= Seq("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
  )
