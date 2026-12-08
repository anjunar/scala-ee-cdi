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
  * requires Reflection's plugin, adds `scala-ee-cdi-api` (compile) and `scala-ee-cdi-runtime` (run time on the JVM,
  * compile on Scala.js and Scala Native, whose linkers read the compile class path: XR-UI9), and resolves
  * `scala-ee-cdi-validator` for the validation run in a configuration of its own.
  *
  * `cdiValidate` runs the validator in a forked JVM over the module's run-time class path (12.5, ADR-C03): the same
  * bootstrap as at run time, in validation mode. It is cached by sbt 2's action cache on the content hashes of that
  * class path and the settings, so a second run over the same classes is a cache hit (A-C3). In an application module
  * `test`, `package` and `run` depend on it (`cdiValidateOn`); a library module gets definition checks only and runs it
  * on request. A client of sbt's build server (an IDE) gets its problems as diagnostics, can have its compile validated
  * (`bspCompile` in `cdiValidateOn`), and runs the application on the Runtime class path, validated first (12.4,
  * [[CdiBuildServer]]). On Scala.js and Scala Native the plugin adds the container's artifacts of that platform, and
  * the validator still runs in a forked JVM, over the module's class files and the JVM variants of its libraries
  * ([[CdiPlatforms]], 18.9 phase C6 M3).
  */
object ScalaEeCdiPlugin extends AutoPlugin:

  override def requires = ScalaEeReflectionPlugin
  override def trigger  = noTrigger

  object autoImport:
    val cdiApplication = settingKey[Boolean]("Marks the module that assembles a deployment: only there are deployment problems checked (12.4, Q-C3).")
    val cdiValidateOn = settingKey[Set[String]](
      "Tasks of an application module that depend on cdiValidate: test, package, run (Q-C3); bspCompile adds it to an IDE's build (12.4)."
    )
    val cdiStrict      = settingKey[Boolean]("Warnings fail cdiValidate.")
    val cdiValidate = taskKey[Vector[String]](
      "Validates the deployment in a forked JVM (12.5), cached on the content of the run-time class path; logs the problems and publishes them to a build server client (12.4)."
    )
    val cdiReport   = taskKey[File]("Writes the deployment report of a validation bootstrap: diagnostics and beans (12.4).")
    val cdiProxyShapes = settingKey[Seq[Seq[String]]](
      "Client proxy shapes known only at application assembly (7.2, 12.4): lists of trait names, or one class name; passed to Reflection's reflectionProxyShapes."
    )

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

  /** The validator's exit code and lines: the cached part of `cdiValidate`. */
  private val cdiValidation = taskKey[(Int, Vector[String])]("The validator's exit code and lines, cached on the content of the run-time class path.")

  /** Reflection's diagnostics file for the module and its warnings R117 (Reflection 1.0.2, F-AS23): members with a framework
    * annotation that Reflection does not describe. The validator reports those with a CDI annotation as C134; the lines
    * are an input of the cached validation, the file its argument.
    */
  private val cdiReflectionFindings =
    taskKey[(String, Vector[String])]("Reflection's diagnostics file of the module and its R117 lines, for the validator's C134.")

  /** Reflection's generator option for the skeletons of classes that occur only in signatures (RR-8, Refl. Q-7): the
    * supertypes of a producer's result type are bean types (4.2, 5.3). Passed until Reflection's 6a-T makes it the
    * default (E-C30 F1); a build that enables only Reflection's plugin, as this build's suites do, adds these settings.
    */
  val signatureSkeletons: Seq[Setting[?]] =
    import ScalaEeReflectionPlugin.autoImport.{Reflect, ReflectTest, reflectionGeneratorOptions}
    Seq(
      Reflect / reflectionGeneratorOptions ++= Seq("--signature-skeletons", "true"),
      ReflectTest / reflectionGeneratorOptions ++= Seq("--signature-skeletons", "true")
    )

  override def projectSettings: Seq[Setting[?]] = dependencySettings ++ signatureSkeletons ++ Seq(
    cdiApplication := false,
    cdiValidateOn  := Set("test", "package", "run"),
    cdiStrict      := false,
    // Combinations of traits that no class requests, for synthetic beans of a normal scope or a normal scope an
    // extension declares (7.2); Reflection registers them with their generated proxy classes in this module.
    cdiProxyShapes := Nil,
    ScalaEeReflectionPlugin.autoImport.reflectionProxyShapes ++= cdiProxyShapes.value,
    // The class path the application runs with, the module's own JAR included, as sbt has already content-hashed it.
    // Reflection's second pass compiles against that JAR anyway; hashing the class directories again cost 436 ms per
    // cache hit for the synthetic module (E-C13). `packageBin` must therefore never depend on cdiValidate (E-C11).
    // On Scala.js and Scala Native the module's class files and the JVM variants of its libraries (CdiPlatforms).
    cdiRuntimeClasspath := Def.uncached {
      val full = (Runtime / fullClasspath).value
      if platform.value == Platform.jvm then full.map(_.data).distinctBy(_.id).toVector
      else
        CdiPlatforms.validationClasspath(
          full,
          (Runtime / externalDependencyClasspath).value,
          dependencyResolution.value,
          updateConfiguration.value,
          (update / unresolvedWarningConfiguration).value,
          fileConverter.value,
          streams.value.log
        )
    },
    cdiReflectionFindings := Def.uncached {
      import ScalaEeReflectionPlugin.autoImport.{Reflect, reflectionDiagnosticsOutput, reflectionModuleId, reflectionOutputs}
      val _    = (Reflect / reflectionOutputs).value // the diagnostics directory, restored from the archive on a cache hit
      val file = (Reflect / reflectionDiagnosticsOutput).value / ((Reflect / reflectionModuleId).value + ".txt")
      val r117 = if file.isFile then IO.readLines(file).filter(_.matches("^(warning|error) R117 .*")).toVector else Vector.empty
      (file.getAbsolutePath, r117)
    },
    // The forked run is cached and never fails; cdiValidate logs and publishes its lines on every run, also on a cache
    // hit, and fails afterwards, so that a client of sbt's build server gets the problems again (12.4, E-C37).
    cdiValidation := {
      val s           = streams.value
      val c           = fileConverter.value
      val module      = name.value
      val application = cdiApplication.value
      val strict      = cdiStrict.value
      val classpath   = cdiRuntimeClasspath.value
      val validator   = cdiValidatorClasspath.value
      if validator.isEmpty then
        sys.error("cdiValidatorClasspath is empty: with cdiManagedDependencies := false the build must point it at scala-ee-cdi-validator")
      val args          = Vector("--level", if application then "application" else "library") ++ (if strict then Vector("--strict") else Vector.empty) ++
        reflectionArgs(cdiReflectionFindings.value)
      val t0            = System.nanoTime()
      val (code, lines) = CdiValidatorRunner.run((classpath ++ validator).map(c.toPath).distinct, args)
      val ms            = (System.nanoTime() - t0) / 1000000
      s.log.info(s"cdiValidate[$module]: forked JVM in $ms ms, exit $code")
      (code, lines)
    },
    cdiValidate := Def.uncached {
      val s             = streams.value
      val c             = fileConverter.value
      val module        = name.value
      val (code, lines) = cdiValidation.value
      val analysis      = (Compile / compile).value
      val reporter      = (Compile / compile / bspReporter).value
      val root          = (ThisBuild / baseDirectory).value.toPath
      CdiValidatorRunner.logAll(s.log, lines)
      val files = CdiBuildServer.publish(reporter, analysis, c, CdiBuildServer.locate(lines, analysis, c, root))
      if files > 0 then s.log.debug(s"cdiValidate[$module]: diagnostics published for $files source files")
      if code != 0 then
        // Each error with the position line that follows it (RR-12).
        val errors = lines.indices.filter(i => lines(i).contains(" error ") || lines(i).startsWith("crash")).flatMap { i =>
          lines(i) +: lines.lift(i + 1).filter(_.startsWith(CdiValidatorRunner.PositionPrefix)).toSeq
        }
        throw new MessageOnlyException(s"cdiValidate failed for $module:\n  " + (errors :+ lines.lastOption.getOrElse("")).mkString("\n  "))
      lines
    },
    cdiReport := Def.uncached {
      val s          = streams.value
      val c          = fileConverter.value
      val args       = Vector("--level", if cdiApplication.value then "application" else "library", "--report") ++ reflectionArgs(cdiReflectionFindings.value)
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
    Compile / run            := (Compile / run).dependsOn(validateBefore("run")).evaluated,
    // A build server client's compile of the module (BSP `buildTarget/compile`): validated only when cdiValidateOn
    // names bspCompile, since an IDE's edit-compile cycle should pay nothing either (Q-C3); its problems then fail the
    // target's compile and are published as diagnostics (12.4, E-C37). Nothing depends on this task, so it can depend on
    // the class path cdiValidate needs without a cycle.
    Compile / bspBuildTargetCompileItem := Def.uncached {
      val status = (Compile / bspBuildTargetCompileItem).value
      val valid  = validationFor("bspCompile").value
      if status == CdiBuildServer.StatusOk && !valid then CdiBuildServer.StatusError else status
    },
    // A build server client's run (BSP `buildTarget/run`) and the JVM environment an IDE runs a main class in
    // (`buildTarget/jvmRunEnvironment`): sbt computes both from `Compile / fullClasspath`, which lacks the container
    // (scala-ee-cdi-runtime is a Runtime dependency, 12.1), so the program failed with "No CDIProvider found" (E-C37).
    // sbt's own definitions, evaluated in Runtime, take `Runtime / fullClasspath`, as `run` does, and inherit everything
    // else from Compile; the run validates first, as `run` does.
    Compile / bspBuildTargetRun := (Runtime / bspBuildTargetRun).dependsOn(validateBefore("run")).evaluated,
    Compile / run / bspBuildTargetJvmEnvironmentItem := Def.uncached((Runtime / run / bspBuildTargetJvmEnvironmentItem).value)
  ) ++ bspRunInRuntime

  /** sbt's definitions of the BSP run and of the run's JVM environment, in Runtime (above). */
  private def bspRunInRuntime: Seq[Setting[?]] =
    val keys: Set[sbt.internal.util.AttributeKey[?]] = Set(bspBuildTargetRun.key, bspBuildTargetJvmEnvironmentItem.key)
    inConfig(Runtime)(sbt.internal.server.BuildServerProtocol.configSettings.filter(s => keys.contains(s.key.key)))

  /** The container of the plugin's version: api on the compile class path, runtime on the run-time class path, the
    * validator in `CdiTool` (12.1). On Scala.js and Scala Native the runtime goes on the compile class path: their
    * linkers link `Compile`'s class path, and a program linked without it finds no `CDIProvider` (Scala EE UI's
    * XR-UI9, its UI5 report F2).
    */
  private def dependencySettings: Seq[Setting[?]] = Seq(
    ivyConfigurations += CdiTool,
    cdiVersion             := PluginInfo.version,
    cdiManagedDependencies := true,
    libraryDependencies ++= {
      if !cdiManagedDependencies.value then Nil
      else
        val v       = cdiVersion.value
        val runtime = PluginInfo.organization %% "scala-ee-cdi-runtime" % v
        Seq(
          PluginInfo.organization %% "scala-ee-cdi-api" % v,
          if platform.value == Platform.jvm then runtime % Runtime else runtime,
          // The validator runs on the JVM whatever the project's platform: `_3`, not `%%`.
          PluginInfo.organization % "scala-ee-cdi-validator_3" % v % CdiTool
        )
    },
    cdiValidatorClasspath := Def.uncached {
      if !cdiManagedDependencies.value then Seq.empty[HashedVirtualFileRef]
      else Classpaths.managedJars(CdiTool, classpathTypes.value, update.value, fileConverter.value).map(_.data).toVector
    }
  )

  /** The validator's argument for Reflection's R117 lines (C134), when there are any. */
  private def reflectionArgs(findings: (String, Vector[String])): Vector[String] =
    if findings._2.isEmpty then Vector.empty else Vector("--reflection-diagnostics", findings._1)

  /** `cdiValidate` for an application module whose `cdiValidateOn` names `task`; nothing otherwise. */
  private def validateBefore(task: String): Def.Initialize[Task[Unit]] = Def.taskDyn {
    if cdiApplication.value && cdiValidateOn.value.contains(task) then Def.task { val _ = cdiValidate.value }
    else Def.task(())
  }

  /** Whether `cdiValidate` passes, for an application module whose `cdiValidateOn` names `task`; `true` otherwise. */
  private def validationFor(task: String): Def.Initialize[Task[Boolean]] = Def.taskDyn {
    if cdiApplication.value && cdiValidateOn.value.contains(task) then Def.task(cdiValidate.result.value match { case Result.Value(_) => true; case Result.Inc(_) => false })
    else Def.task(true)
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

  /** The validator's prefix of the line after a diagnostic that names its declaration's source position (RR-12). */
  final val PositionPrefix = "  at "

  def log(logger: Logger, line: String): Unit = logAt(logger, line, line)

  /** Every line at its level; a position line at the level of the diagnostic before it. */
  def logAll(logger: Logger, lines: Seq[String]): Unit =
    var previous = ""
    for line <- lines do
      if line.startsWith(PositionPrefix) then logAt(logger, line, previous)
      else
        logAt(logger, line, line)
        previous = line

  /** `line` at the level of `levelOf`. */
  private def logAt(logger: Logger, line: String, levelOf: String): Unit =
    if levelOf.contains(" error ") || levelOf.startsWith("crash") then logger.error(line)
    else if levelOf.contains(" warning ") then logger.warn(line)
    else logger.info(line)
