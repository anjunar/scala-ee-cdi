// An external sample build (architecture document 18.2, phase C1 M4): it consumes the published plugin, and enabling the
// plugin and marking the module as the application are its only configuration. The plugin adds scala-ee-cdi-api
// (compile) and -runtime (run time), resolves the validator, and requires Scala EE Reflection's plugin; `run` validates
// the deployment first.
scalaVersion := "3.9.0"

lazy val hello = project.in(file(".")).enablePlugins(ScalaEeCdiPlugin).settings(cdiApplication := true)
