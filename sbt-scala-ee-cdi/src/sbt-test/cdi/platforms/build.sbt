// Scala.js and Scala Native (18.9, phase C6 M3): an application for both platforms consumes the published plugin as on
// the JVM. The library greeting is cross-built for the JVM, Scala.js and Scala Native and published first, so that the
// application depends on it as on any library. cdiValidate runs the validator in a forked JVM over the application's
// class files and the JVM variants of its libraries: greeting_3 for greeting_sjs1_3 and greeting_native0.5_3, the
// container's own from the validator's class path. Both platforms report the same deployment; a missing bean fails
// both; `run` validates first, then runs on Node.js and natively.
ThisBuild / scalaVersion := "3.9.0"
ThisBuild / organization := "com.example"
ThisBuild / version      := "0.1.0-SNAPSHOT"

lazy val checkReport      = taskKey[Unit]("The deployment report lists the library's bean, found through its JVM variant.")
lazy val checkUnsatisfied = taskKey[Unit]("The deployment report shows the unsatisfied dependency C201.")
lazy val checkLinked      = taskKey[Unit]("XR-UI9: the container's runtime is on the compile class path, which the linker links.")
lazy val checkClasspath   = taskKey[Unit]("The validator's class path holds greeting_3, not the platform variant, and no Scala.js or Scala Native library.")

lazy val greeting = projectMatrix
  .in(file("greeting"))
  .enablePlugins(ScalaEeCdiPlugin)
  .jvmPlatform(scalaVersions = Seq("3.9.0"))
  .jsPlatform(scalaVersions = Seq("3.9.0"))
  .nativePlatform(scalaVersions = Seq("3.9.0"))

lazy val app = projectMatrix
  .in(file("app"))
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(
    cdiApplication := true,
    libraryDependencies += "com.example" %% "greeting" % "0.1.0-SNAPSHOT",
    checkReport := {
      val lines = IO.readLines(cdiReport.value)
      if !lines.exists(_ == "bean managed bean greeting.Greeting [Greeting, Object, Any]") then sys.error("no greeting.Greeting in the report:\n" + lines.mkString("\n"))
      if lines.exists(_.contains(" error ")) then sys.error("errors in the report:\n" + lines.mkString("\n"))
    },
    checkUnsatisfied := {
      val lines = IO.readLines(cdiReport.value)
      if !lines.exists(_.startsWith("C201 error app.Doorman(bell)")) then sys.error("no C201 in the report:\n" + lines.mkString("\n"))
    },
    checkLinked := Def.uncached {
      val names = (Compile / fullClasspath).value.map(_.data.id.split(Array('/', '\\')).last)
      if !names.exists(_.startsWith("scala-ee-cdi-runtime")) then sys.error("no scala-ee-cdi-runtime on the compile class path: " + names.mkString(", "))
    },
    checkClasspath := Def.uncached {
      val names = cdiRuntimeClasspath.value.map(_.id.split(Array('/', '\\')).last)
      if !names.exists(_.startsWith("greeting_3")) then sys.error("no greeting_3: " + names.mkString(", "))
      if names.exists(n => n.contains("_sjs1_") && n.startsWith("greeting") || n.contains("_native0.5_") && n.startsWith("greeting")) then
        sys.error("a platform variant of greeting: " + names.mkString(", "))
      if names.exists(n => n.startsWith("scalajs-") || n.startsWith("nativelib") || n.startsWith("scala-ee-")) then
        sys.error("a platform library or the container's platform variant: " + names.mkString(", "))
    }
  )
  .jsPlatform(scalaVersions = Seq("3.9.0"), settings = Seq(scalaJSUseMainModuleInitializer := true))
  .nativePlatform(scalaVersions = Seq("3.9.0"))
