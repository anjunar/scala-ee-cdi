// Normal scopes and interception through the published plugin (architecture document 7.2, 9.1, 12.4): the client proxies
// come from the shapes Reflection generates in each module for `@NormalScope`'s request; a trait proxy across a module
// boundary, a class proxy, an unproxyable injection point failing cdiValidate (C205), cdiProxyShapes passed on to
// Reflection; a class intercepted through its generated subclass by an interceptor and binding of another module; and a
// class decorated by a decorator of another module through a delegating proxy over the shape its delegate registers; and
// the class proxies of classes whose superclass is a library's (RR-29): a client proxy and an intercepted subclass.
ThisBuild / scalaVersion := "3.9.0"
ThisBuild / organization := "com.example"

lazy val checkReport = taskKey[Unit]("The report names both client proxies and no problem.")
lazy val checkShapes = taskKey[Unit]("cdiProxyShapes reaches Reflection's reflectionProxyShapes.")
lazy val checkC205   = taskKey[Unit]("The broken application's report names C205 for its injection point.")
lazy val checkOut    = taskKey[Unit]("The program's output: the client proxies, the intercepted and the decorated calls.")

lazy val lib = project.enablePlugins(ScalaEeCdiPlugin)

lazy val app = project
  .dependsOn(lib)
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(
    cdiApplication := true,
    cdiProxyShapes := Seq(Seq("lib.Clock", "app.Audit")),
    checkReport := {
      val lines = IO.readLines(cdiReport.value)
      val expected = Seq(
        "bean managed bean lib.SystemClock [SystemClock, Clock, Object, Any] @ApplicationScoped trait proxy [lib.Clock]",
        "bean managed bean app.Stats [Stats, Object, Any] @RequestScoped class proxy [app.Stats]",
        "bean managed bean app.Billing [Billing, Object, Any] intercepted by its subclass",
        "bean managed bean app.ListPricer [ListPricer, Pricer, Object, Any] decorated by Discount through a trait proxy [lib.Pricer]",
        "bean managed bean app.Account [Account, Ledger, Object, Any] @RequestScoped class proxy [app.Account]",
        "bean managed bean app.AuditedLedger [AuditedLedger, Ledger, Object, Any] intercepted by its subclass"
      )
      for e <- expected if !lines.contains(e) do sys.error("missing in the report: " + e + "\n" + lines.mkString("\n"))
      if !lines.exists(_.startsWith("summary level=application beans=7 errors=0")) then sys.error("unexpected summary:\n" + lines.mkString("\n"))
    },
    checkOut := {
      // `run` does not fork: the program writes out.txt into the build's root, where the test script expects it.
      val out = IO.read((ThisBuild / baseDirectory).value / "out.txt").trim
      if out != "now=42 calls=1,2 [timed total] total 3 price 19 ledger 1 [timed audit] audit [timed label] ledger" then sys.error("unexpected output: " + out)
    },
    checkShapes := {
      val shapes = reflectionProxyShapes.value
      if !shapes.contains(Seq("lib.Clock", "app.Audit")) then sys.error("reflectionProxyShapes: " + shapes)
    }
  )

lazy val broken = project
  .dependsOn(lib)
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(
    cdiApplication := true,
    checkC205 := {
      val lines = IO.readLines(cdiReport.value)
      if !lines.exists(_.startsWith("C205 error broken.NeedsClass(clock): ")) then sys.error("no C205:\n" + lines.mkString("\n"))
    }
  )
