// The shapes of a normal-scoped bean in a real build (architecture document 6.2, 7.2; F-AS20, F-AS23): constructor
// injection with a logger in a private lazy val gets a class proxy; an @Inject var rules the class proxy out, so an
// injection point typed with the class fails cdiValidate with C205, whose message names constructor injection; an
// @Inject on a private var of a class without `derives PrivateAccess` is a member Reflection does not describe, which
// Reflection's generator reports as R117 and cdiValidate as the definition error C134.
ThisBuild / scalaVersion := "3.9.0"
ThisBuild / organization := "com.example"

lazy val checkReport = taskKey[Unit]("The bean with constructor injection has its class proxy, and nothing is wrong.")
lazy val checkOut    = taskKey[Unit]("The program's output: the call through the class proxy.")
lazy val checkC205   = taskKey[Unit]("C205 for the injection point of the class with an @Inject var, naming constructor injection.")
lazy val checkC134   = taskKey[Unit]("C134 for the private @Inject var, from Reflection's R117.")

lazy val app = project
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(
    cdiApplication := true,
    checkReport := {
      val lines    = IO.readLines(cdiReport.value)
      val expected = "bean managed bean app.Orders [Orders, Object, Any] @ApplicationScoped class proxy [app.Orders]"
      if !lines.contains(expected) then sys.error("missing in the report: " + expected + "\n" + lines.mkString("\n"))
      if !lines.exists(_.startsWith("summary level=application beans=3 errors=0")) then sys.error("unexpected summary:\n" + lines.mkString("\n"))
    },
    checkOut := {
      // `run` does not fork: the program writes out.txt into the build's root, where the test script expects it.
      val out = IO.read((ThisBuild / baseDirectory).value / "out.txt").trim
      if out != "orders at 42, proxied" then sys.error("unexpected output: " + out)
    }
  )

lazy val injectVar = project
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(
    cdiApplication := true,
    checkC205 := {
      val lines = IO.readLines(cdiReport.value)
      if !lines.exists(l => l.startsWith("C205 error injectvar.Front(orders): ") && l.contains("through the constructor (`class A(b: B)`)")) then
        sys.error("no C205 naming constructor injection:\n" + lines.mkString("\n"))
    }
  )

lazy val hidden = project
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(
    cdiApplication := true,
    checkC134 := {
      val lines = IO.readLines(cdiReport.value)
      if !lines.exists(l => l.startsWith("C134 error hidden.Orders.clock: ") && l.contains("derives PrivateAccess")) then
        sys.error("no C134:\n" + lines.mkString("\n"))
    }
  )
