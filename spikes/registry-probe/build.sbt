// Registry probe for the Scala EE CDI architecture document (evidence E-C1 .. E-C3).
// stub:   stand-ins for the CDI annotations (not the API design; just enough meta-annotation structure)
// app:    beans and the probe main; reflectionScope All (the default)
// scoped: the same sources as app, with reflectionScope := Annotated, to see what a root-driven scope describes
ThisBuild / scalaVersion := "3.9.0"
ThisBuild / organization := "com.anjunar.probe"

lazy val stub = project.in(file("stub")).enablePlugins(ScalaEeReflectionPlugin)

lazy val writeClasspath = taskKey[Unit]("Writes the run-time class path of app to target/native-cp.txt (for native-image).")

lazy val app = project.in(file("app")).dependsOn(stub).enablePlugins(ScalaEeReflectionPlugin)
  .settings(
    Compile / mainClass := Some("probe.app.Probe"),
    run / fork := true,
    writeClasspath := Def.uncached {
      val conv = fileConverter.value
      val cp   = (Runtime / fullClasspath).value.map(a => conv.toPath(a.data).toAbsolutePath.toString)
      IO.write((ThisBuild / baseDirectory).value / "target" / "native-cp.txt", cp.mkString(java.io.File.pathSeparator))
    }
  )

lazy val scoped = project.in(file("scoped")).dependsOn(stub).enablePlugins(ScalaEeReflectionPlugin)
  .settings(
    Compile / unmanagedSourceDirectories := Seq((ThisBuild / baseDirectory).value / "app" / "src" / "main" / "scala"),
    reflectionScope := ReflectionScope.Annotated,
    Compile / mainClass := Some("probe.app.Probe"),
    run / fork := true
  )
