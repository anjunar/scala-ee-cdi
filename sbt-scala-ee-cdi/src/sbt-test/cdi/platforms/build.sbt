// Scala.js and Scala Native (18.9, phase C6 M3): an application for both platforms consumes the published plugin as on
// the JVM. The library greeting is cross-built for the JVM, Scala.js and Scala Native and published first, so that the
// application depends on it as on any library. cdiValidate runs the validator in a forked JVM over the application's
// class files and the JVM variants of its libraries: greeting_3 for greeting_sjs1_3 and greeting_native0.5_3, the
// container's own from the validator's class path. Both platforms report the same deployment; a missing bean fails
// both; `run` validates first, then runs on Node.js and natively. Since 1.1 a bean on each platform names a type of the
// platform's own libraries, scalajs-dom and Scala Native's nativelib (Scala EE UI's XR-U1): the validator keeps them,
// and the Scala.js library, and leaves out only the platform's own Java and Scala libraries; a class missing from its
// class path is the definition error C135 naming the bean.
ThisBuild / scalaVersion := "3.9.0"
ThisBuild / organization := "com.example"
ThisBuild / version      := "0.1.0-SNAPSHOT"

lazy val checkReport        = taskKey[Unit]("The deployment report lists the library's bean, found through its JVM variant.")
lazy val checkUnsatisfied   = taskKey[Unit]("The deployment report shows the unsatisfied dependency C201.")
lazy val checkLinked        = taskKey[Unit]("XR-UI9: the container's runtime is on the compile class path, which the linker links.")
lazy val checkClasspath     = taskKey[Unit]("The validator's class path holds greeting_3, not the platform variant, and none of the platform's own Java and Scala libraries.")
lazy val checkPlatformBean  = taskKey[Unit]("XR-U1: the validator keeps the platform's own libraries, and the report lists the bean that names their types.")
lazy val checkUnloadable    = taskKey[Unit]("XR-U1: a class missing from the validator's class path is the definition error C135 naming the bean.")

def fileNames(files: Seq[xsbti.HashedVirtualFileRef]): Seq[String] = files.map(_.id.split(Array('/', '\\')).last)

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
      val names = fileNames(cdiRuntimeClasspath.value)
      if !names.exists(_.startsWith("greeting_3")) then sys.error("no greeting_3: " + names.mkString(", "))
      if names.exists(n => n.contains("_sjs1_") && n.startsWith("greeting") || n.contains("_native0.5_") && n.startsWith("greeting")) then
        sys.error("a platform variant of greeting: " + names.mkString(", "))
      val platformOwn = Seq("scalajs-scalalib", "scalajs-javalib", "scala3-library_sjs1", "javalib_native", "scalalib_native", "scala3lib_native", "auxlib_native")
      if names.exists(n => platformOwn.exists(n.startsWith) || n.startsWith("scala-ee-")) then
        sys.error("a platform's own Java or Scala library, or the container's platform variant: " + names.mkString(", "))
    }
  )
  .jsPlatform(
    scalaVersions = Seq("3.9.0"),
    settings = Seq(
      scalaJSUseMainModuleInitializer := true,
      libraryDependencies += "org.scala-js" %% "scalajs-dom" % "2.8.1",
      // The test's C135 step leaves scalajs-dom out of the validator's class path, as 1.0 left it out.
      cdiRuntimeClasspath := Def.uncached {
        val classpath = cdiRuntimeClasspath.value
        if ((ThisBuild / baseDirectory).value / "without-dom").exists then classpath.filterNot(_.id.contains("scalajs-dom")) else classpath
      },
      checkPlatformBean := Def.uncached {
        val names = fileNames(cdiRuntimeClasspath.value)
        if !names.exists(_.startsWith("scalajs-dom_sjs1_3")) then sys.error("no scalajs-dom: " + names.mkString(", "))
        if !names.exists(_.startsWith("scalajs-library")) then sys.error("no scalajs-library: " + names.mkString(", "))
        val lines = IO.readLines(cdiReport.value)
        if !lines.exists(_.startsWith("bean managed bean app.Page ")) then sys.error("no app.Page in the report:\n" + lines.mkString("\n"))
      },
      checkUnloadable := Def.uncached {
        val lines = IO.readLines(cdiReport.value)
        if !lines.exists(l => l.startsWith("C135 error app.Page: ") && l.contains("org.scalajs.dom.")) then
          sys.error("no C135 for app.Page in the report:\n" + lines.mkString("\n"))
      }
    )
  )
  .nativePlatform(
    scalaVersions = Seq("3.9.0"),
    settings = Seq(
      checkPlatformBean := Def.uncached {
        val names = fileNames(cdiRuntimeClasspath.value)
        if !names.exists(_.startsWith("nativelib_native0.5_3")) then sys.error("no nativelib: " + names.mkString(", "))
        val lines = IO.readLines(cdiReport.value)
        if !lines.exists(_.startsWith("bean managed bean app.Strings ")) then sys.error("no app.Strings in the report:\n" + lines.mkString("\n"))
      }
    )
  )
