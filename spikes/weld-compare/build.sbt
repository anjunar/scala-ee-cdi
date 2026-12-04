// Weld SE beside Scala EE CDI, for phase C5 M4 of the architecture document (18.8; evidence E-C42).
// The same measurements as the main build's ap0/synth (17.5: the bootstrap of 1,000 beans) and ap0/bench (18.5 M4: ns
// per call of one method in each form a call can take), run with Weld SE 6.0.4.Final, which implements CDI 4.1 as
// Scala EE CDI does. Weld and its jakarta.* annotations stay in this spike; the main build does not see it.
//
//   sbt --server -batch "writeClasspath"            target/weld-cp.txt, the run-time class path
//   java -cp "$(cat target/weld-cp.txt)" wsynth.Measure
//   java -cp "$(cat target/weld-cp.txt)" wbench.Bench <form>
ThisBuild / scalaVersion := "3.9.0"
ThisBuild / organization := "com.anjunar.spike"

lazy val writeClasspath = taskKey[Unit]("Writes the run-time class path to target/weld-cp.txt.")

lazy val root = project
  .in(file("."))
  .settings(
    name := "weld-compare",
    libraryDependencies += "org.jboss.weld.se" % "weld-se-core" % "6.0.4.Final",
    Compile / sourceGenerators += Def.task(WeldSynthGen.generate((Compile / sourceManaged).value / "synth")).taskValue,
    writeClasspath := Def.uncached {
      val conv = fileConverter.value
      val cp   = (Runtime / fullClasspath).value.map(a => conv.toPath(a.data).toAbsolutePath.toString)
      IO.write((ThisBuild / baseDirectory).value / "target" / "weld-cp.txt", cp.mkString(java.io.File.pathSeparator))
    }
  )
