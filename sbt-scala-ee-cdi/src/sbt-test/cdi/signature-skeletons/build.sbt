// Producer bean types through Reflection's type information (architecture document 4.2, 5.3, RR-8): the plugin passes
// --signature-skeletons to Reflection's generator, so that a producer of a JDK class has the class's supertypes as bean
// types; a module built with `--signature-skeletons false` gets C129 for the same producer, whose supertypes are then
// unknown. Since Reflection's phase 6a-T (`a5ecf08`) the option is on by default, so the plugin's pair changes
// nothing there.
ThisBuild / scalaVersion := "3.9.0"
ThisBuild / organization := "com.example"

lazy val checkOptions = taskKey[Unit]("The plugin passes --signature-skeletons to both of Reflection's passes.")
lazy val checkOut     = taskKey[Unit]("The program's output: the instant of the produced clock, through InstantSource.")
lazy val checkC129    = taskKey[Unit]("Without signature skeletons the report names C129 for the producer.")

lazy val app = project
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(
    cdiApplication := true,
    checkOptions := {
      val options = Seq("Reflect" -> (Reflect / reflectionGeneratorOptions).value, "ReflectTest" -> (ReflectTest / reflectionGeneratorOptions).value)
      for (pass, opts) <- options if !opts.containsSlice(Seq("--signature-skeletons", "true")) do
        sys.error(pass + " / reflectionGeneratorOptions: " + opts)
    },
    checkOut := {
      // `run` does not fork: the program writes out.txt into the build's root, where the test script expects it.
      val out = IO.read((ThisBuild / baseDirectory).value / "out.txt").trim
      if out != "stamp 1970-01-01T00:00:00Z" then sys.error("unexpected output: " + out)
    }
  )

lazy val plain = project
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(
    cdiApplication := true,
    Reflect / reflectionGeneratorOptions --= Seq("--signature-skeletons", "true"),
    Reflect / reflectionGeneratorOptions ++= Seq("--signature-skeletons", "false"),
    checkC129 := {
      val lines = IO.readLines(cdiReport.value)
      if !lines.exists(_.startsWith("C129 error plain.Clocks.clock: ")) then sys.error("no C129:\n" + lines.mkString("\n"))
    }
  )
