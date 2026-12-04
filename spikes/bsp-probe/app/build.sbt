// The build of experiment E-C37 (architecture document 12.4, 18.7 M3): samples/hello with a deployment problem added
// (Hello.scala, C201), consumed through the published plugin as an IDE would open it. `sbt bspConfig` writes
// .bsp/sbt.json, from which ../BspProbe.java starts sbt's build server. For the run with an IDE's compile validated, the
// setting below gains `cdiValidateOn += "bspCompile"`.
scalaVersion := "3.9.0"

lazy val hello = project.in(file(".")).enablePlugins(ScalaEeCdiPlugin).settings(cdiApplication := true)
