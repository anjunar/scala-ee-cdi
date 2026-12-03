// Two modules with the plugin, the application depending on the library: the container added as managed dependencies,
// the validation before run, the run-time bootstrap through ServiceLoader. Nothing is configured but enablePlugins and
// cdiApplication := true (architecture document 12.4).
ThisBuild / scalaVersion := "3.9.0"
ThisBuild / organization := "com.example"

lazy val checkReport = taskKey[Unit]("The application's deployment report lists both beans and no problem.")

lazy val lib = project.enablePlugins(ScalaEeCdiPlugin)

lazy val app = project
  .dependsOn(lib)
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(
    cdiApplication := true,
    checkReport := {
      val lines = IO.readLines(cdiReport.value)
      val expected = Seq("bean managed bean app.Hello [Hello, Object, Any]", "bean managed bean lib.Greeter [Greeter, Object, Any]")
      for e <- expected if !lines.contains(e) do sys.error("missing in the report: " + e + "\n" + lines.mkString("\n"))
      if !lines.exists(_.startsWith("summary level=application beans=2 errors=0")) then sys.error("unexpected summary:\n" + lines.mkString("\n"))
    }
  )
