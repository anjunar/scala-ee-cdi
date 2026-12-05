// Part three of phase C5, M11 (architecture document 12.4, RR-12, E-C50): the validator follows each problem with the
// source position of the declaration its subject names, read from the positions Reflection's generator records, and the
// plugin logs that line at the problem's level. The deployment report carries the same lines; checkPositions compares each
// problem's code and subject with the position after it.
lazy val checkPositions = taskKey[Unit]("Every problem of the application is followed by the position of its declaration.")

lazy val lib = project.enablePlugins(ScalaEeCdiPlugin)

lazy val app = project
  .dependsOn(lib)
  .enablePlugins(ScalaEeCdiPlugin)
  .settings(
    cdiApplication := true,
    checkPositions := {
      val lines    = IO.readLines(cdiReport.value)
      val expected = IO.readLines(baseDirectory.value / "expected-positions.txt").filter(_.nonEmpty)
      val found = lines.sliding(2).collect {
        case Seq(problem, at) if problem.matches("C[0-9]+ .*") && at.startsWith("  at ") =>
          problem.split(' ').take(3).mkString(" ").stripSuffix(":") + " " + at.trim.stripPrefix("at ")
      }.toVector
      if found != expected then
        sys.error("problems and positions:\n  " + found.mkString("\n  ") + "\nexpected:\n  " + expected.mkString("\n  ") + "\nreport:\n  " + lines.mkString("\n  "))
    }
  )
