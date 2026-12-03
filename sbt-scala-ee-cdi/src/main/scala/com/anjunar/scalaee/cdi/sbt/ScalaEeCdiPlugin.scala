package com.anjunar.scalaee.cdi.sbt

import java.nio.file.{Files, Path}

import scala.jdk.CollectionConverters.*

import sbt.*
import sbt.Keys.*
import sbt.util.CacheImplicits.given
import xsbti.HashedVirtualFileRef

import com.anjunar.scalaee.reflection.sbt.ScalaEeReflectionPlugin

/** Scala EE CDI's sbt plugin (architecture document 12.4), published as `com.anjunar:sbt-scala-ee-cdi`. Every module
  * that declares beans enables it; the module that assembles the application sets `cdiApplication := true` (Q-C3). It
  * requires Reflection's plugin, adds `scala-ee-cdi-api` (compile) and `scala-ee-cdi-runtime` (run time), and resolves
  * `scala-ee-cdi-validator` for the validation run in a configuration of its own.
  *
  * `cdiValidate` runs the validator in a forked JVM over the module's run-time class path (12.5, ADR-C03): the same
  * bootstrap as at run time, in validation mode. It is cached by sbt 2's action cache on the content hashes of that
  * class path and the settings, so a second run over the same classes is a cache hit (A-C3). In an application module
  * `test`, `package` and `run` depend on it (`cdiValidateOn`); a library module gets definition checks only and runs it
  * on request.
  */
object ScalaEeCdiPlugin extends AutoPlugin:

  override def requires = ScalaEeReflectionPlugin
  override def trigger  = noTrigger

  object autoImport:
    val cdiApplication = settingKey[Boolean]("Marks the module that assembles a deployment: only there are deployment problems checked (12.4, Q-C3).")
    val cdiValidateOn  = settingKey[Set[String]]("Tasks of an application module that depend on cdiValidate: test, package, run (Q-C3).")
    val cdiStrict      = settingKey[Boolean]("Warnings fail cdiValidate.")
    val cdiValidate = taskKey[Vector[String]]("Validates the deployment in a forked JVM (12.5); cached on the content of the run-time class path.")
    val cdiReport   = taskKey[File]("Writes the deployment report of a validation bootstrap: diagnostics and beans (12.4).")

    // Resolution of the container.
    val cdiVersion = settingKey[String]("Version of scala-ee-cdi-api, -runtime and -validator; the plugin's own by default.")
    val cdiManagedDependencies =
      settingKey[Boolean]("Add api, runtime and validator as library dependencies (default true; false for a build that compiles the container itself).")
    val cdiValidatorClasspath =
      taskKey[Seq[HashedVirtualFileRef]]("The class path of scala-ee-cdi-validator, content-hashed: resolved in CdiTool, or set by the build.")
    val cdiRuntimeClasspath =
      taskKey[Seq[HashedVirtualFileRef]]("The module's run-time class path, content-hashed: the input of cdiValidate.")

    /** The configuration the validator is resolved in; never on a class path of the application. */
    val CdiTool = config("cdi-tool").hide

  import autoImport.*

  override def projectSettings: Seq[Setting[?]] = dependencySettings ++ Seq(
    cdiApplication := false,
    cdiValidateOn  := Set("test", "package", "run"),
    cdiStrict      := false,
    // The class path the application runs with, the module's own JAR included, as sbt has already content-hashed it.
    // Reflection's second pass compiles against that JAR anyway; hashing the class directories again cost 436 ms per
    // cache hit for the synthetic module (E-C13). `packageBin` must therefore never depend on cdiValidate (E-C11).
    cdiRuntimeClasspath := Def.uncached((Runtime / fullClasspath).value.map(_.data).distinctBy(_.id).toVector),
    cdiValidate := {
      val s           = streams.value
      val c           = fileConverter.value
      val module      = name.value
      val application = cdiApplication.value
      val strict      = cdiStrict.value
      val classpath   = cdiRuntimeClasspath.value
      val validator   = cdiValidatorClasspath.value
      if validator.isEmpty then
        sys.error("cdiValidatorClasspath is empty: with cdiManagedDependencies := false the build must point it at scala-ee-cdi-validator")
      val args          = Vector("--level", if application then "application" else "library") ++ (if strict then Vector("--strict") else Vector.empty)
      val t0            = System.nanoTime()
      val (code, lines) = CdiValidatorRunner.run((classpath ++ validator).map(c.toPath).distinct, args)
      val ms            = (System.nanoTime() - t0) / 1000000
      lines.foreach(CdiValidatorRunner.log(s.log, _))
      s.log.info(s"cdiValidate[$module]: forked JVM in $ms ms, exit $code")
      if code != 0 then
        val errors = lines.filter(l => l.contains(" error ") || l.startsWith("crash"))
        throw new MessageOnlyException(s"cdiValidate failed for $module:\n  " + (errors :+ lines.lastOption.getOrElse("")).mkString("\n  "))
      lines
    },
    cdiReport := Def.uncached {
      val s          = streams.value
      val c          = fileConverter.value
      val args       = Vector("--level", if cdiApplication.value then "application" else "library", "--report")
      val (_, lines) = CdiValidatorRunner.run((cdiRuntimeClasspath.value ++ cdiValidatorClasspath.value).map(c.toPath).distinct, args)
      val out        = target.value / "cdi-report.txt"
      // The timing of the summary line is left out: the report is compared byte for byte (17.4 check 15, E-C14).
      IO.writeLines(out, lines.map(_.replaceAll(" bootstrap-ms=[0-9]+", "")))
      s.log.info(s"cdiReport[${name.value}]: $out")
      out
    },
    Test / test := (Test / test).dependsOn(validateBefore("test")).evaluated,
    // `package`, the task a user runs, not `packageBin`: Reflection's second pass compiles against the module's exported
    // products, which are `packageBin` when sbt 2 exports JARs, so a dependency of `packageBin` on `cdiValidate` (whose
    // class path needs the second pass) is a cycle; behind `taskDyn` sbt does not detect it and waits forever (E-C11).
    Compile / Keys.`package` := Def.uncached((Compile / Keys.`package`).dependsOn(validateBefore("package")).value),
    Compile / run            := (Compile / run).dependsOn(validateBefore("run")).evaluated
  )

  /** The container of the plugin's version: api on the compile class path, runtime on the run-time class path, the
    * validator in `CdiTool` (12.1).
    */
  private def dependencySettings: Seq[Setting[?]] = Seq(
    ivyConfigurations += CdiTool,
    cdiVersion             := PluginInfo.version,
    cdiManagedDependencies := true,
    libraryDependencies ++= {
      if !cdiManagedDependencies.value then Nil
      else
        val v = cdiVersion.value
        Seq(
          PluginInfo.organization %% "scala-ee-cdi-api"     % v,
          PluginInfo.organization %% "scala-ee-cdi-runtime" % v % Runtime,
          // The validator runs on the JVM whatever the project's platform: `_3`, not `%%`.
          PluginInfo.organization % "scala-ee-cdi-validator_3" % v % CdiTool
        )
    },
    cdiValidatorClasspath := Def.uncached {
      if !cdiManagedDependencies.value then Seq.empty[HashedVirtualFileRef]
      else Classpaths.managedJars(CdiTool, classpathTypes.value, update.value, fileConverter.value).map(_.data).toVector
    }
  )

  /** `cdiValidate` for an application module whose `cdiValidateOn` names `task`; nothing otherwise. */
  private def validateBefore(task: String): Def.Initialize[Task[Unit]] = Def.taskDyn {
    if cdiApplication.value && cdiValidateOn.value.contains(task) then Def.task { val _ = cdiValidate.value }
    else Def.task(())
  }

/** Runs the validator in a forked JVM, as Reflection's generator runner does: a Java argument file avoids the Windows
  * command-line length limit.
  */
object CdiValidatorRunner:

  final val MainClass = "com.anjunar.scalaee.cdi.validator.Main"

  def run(classpath: Seq[Path], args: Seq[String]): (Int, Vector[String]) =
    val javaExe = Path.of(sys.props("java.home"), "bin", "java").toString
    def q(s: String): String = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    val argFile = Files.createTempFile("cdi-validate", ".args")
    try
      val lines = Seq("-Dstdout.encoding=UTF-8", "-cp", classpath.mkString(java.io.File.pathSeparator), MainClass) ++ args
      Files.write(argFile, lines.map(q).asJava)
      val proc = new ProcessBuilder(javaExe, "@" + argFile.toString).redirectErrorStream(true).start()
      val out  = new String(proc.getInputStream.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8)
      val code = proc.waitFor()
      (code, out.linesIterator.filterNot(_.startsWith("WARNING")).toVector)
    finally Files.deleteIfExists(argFile)

  def log(logger: Logger, line: String): Unit =
    if line.contains(" error ") || line.startsWith("crash") then logger.error(line)
    else if line.contains(" warning ") then logger.warn(line)
    else logger.info(line)
