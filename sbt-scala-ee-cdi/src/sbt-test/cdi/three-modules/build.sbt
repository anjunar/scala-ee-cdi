// Three modules (18.2, phase C1): each library passes cdiValidate alone, because a library gets definition checks only;
// the application's class path holds two beans of type Sender, an ambiguous dependency (C202) that only the
// application module's validation reports, and the tasks of cdiValidateOn fail with it. For an IDE the problem is
// placed in the source of the class it names, and an IDE's compile fails with it only where cdiValidateOn names
// bspCompile (12.4).
import scala.jdk.OptionConverters.*

ThisBuild / scalaVersion := "3.9.0"
ThisBuild / organization := "com.example"

lazy val checkAmbiguous       = taskKey[Unit]("The application's deployment report shows the ambiguous dependency C202.")
lazy val checkLocated         = taskKey[Unit]("The plugin places C202 in the source of app.Notifier, on the line declaring it (12.4).")
lazy val checkBspCompileOk    = taskKey[Unit]("An IDE's compile of the application succeeds: it does not validate (Q-C3).")
lazy val checkBspCompileError = taskKey[Unit]("With cdiValidateOn += \"bspCompile\" the IDE's compile fails with C202 (12.4).")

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
    },
    checkLocated := Def.uncached {
      val c       = fileConverter.value
      val located = com.anjunar.scalaee.cdi.sbt.CdiBuildServer.locate(IO.readLines(cdiReport.value), (Compile / compile).value, c)
      val found = located.map { l =>
        val p = l.problem
        (c.toPath(l.source).getFileName.toString, p.position.line.toScala.map(_.intValue), p.diagnosticCode.toScala.map(_.code), p.severity.toString)
      }
      if found != Vector(("Notifier.scala", Some(6), Some("C202"), "Error")) then sys.error("located: " + found)
    },
    checkBspCompileOk := Def.uncached {
      val status = (Compile / bspBuildTargetCompileItem).value
      if status != 1 then sys.error("status " + status)
    },
    checkBspCompileError := Def.uncached {
      val status = (Compile / bspBuildTargetCompileItem).value
      if status != 2 then sys.error("status " + status)
    }
  )
