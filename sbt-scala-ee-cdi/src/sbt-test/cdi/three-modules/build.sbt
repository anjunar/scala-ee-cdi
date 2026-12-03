// Three modules (18.2, phase C1): each library passes cdiValidate alone, because a library gets definition checks only;
// the application's class path holds two beans of type Sender, an ambiguous dependency (C202) that only the
// application module's validation reports, and the tasks of cdiValidateOn fail with it.
ThisBuild / scalaVersion := "3.9.0"
ThisBuild / organization := "com.example"

lazy val checkAmbiguous = taskKey[Unit]("The application's deployment report shows the ambiguous dependency C202.")

lazy val lib1 = project.enablePlugins(ScalaEeCdiPlugin)

lazy val lib2 = project.dependsOn(lib1).enablePlugins(ScalaEeCdiPlugin)

lazy val app = project
  .dependsOn(lib1, lib2)
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(
    cdiApplication := true,
    checkAmbiguous := {
      val lines = IO.readLines(cdiReport.value)
      if !lines.exists(l => l.startsWith("C202 error app.Notifier(sender)")) then sys.error("no C202 in the report:\n" + lines.mkString("\n"))
    }
  )
