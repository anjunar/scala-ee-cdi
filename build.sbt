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

lazy val root = project
  .in(file("."))
  .aggregate(annotation, api)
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
