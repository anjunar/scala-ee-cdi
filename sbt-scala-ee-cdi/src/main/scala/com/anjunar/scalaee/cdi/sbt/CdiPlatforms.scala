package com.anjunar.scalaee.cdi.sbt

import sbt.*
import sbt.Keys.*
import sbt.librarymanagement.{DependencyResolution, ModuleID, UnresolvedWarningConfiguration, UpdateConfiguration}
import sbt.util.Logger
import xsbti.{FileConverter, HashedVirtualFileRef}

/** The validator's class path for a module on Scala.js or Scala Native (architecture document 12.5, 18.9 phase C6 M3).
  * The validator runs in a forked JVM whatever the module's platform (ADR-C03), so it takes:
  *
  *   - the class files of the module and of the modules of the build it depends on, which the Scala.js and Scala Native
  *     compilers write besides their IR; the validator loads the module's classes and descriptors and runs no platform
  *     code but a portable extension's observers;
  *   - the JVM variants of the libraries: the container's own and Scala EE Reflection's come with the validator's class
  *     path; a cross-built library's JVM artifact is resolved (same organisation and version, `_3` for `_sjs1_3` or
  *     `_native0.5_3`); a Java library is the same JAR on every platform; the platform's own Java and Scala libraries
  *     and its test runtimes are left out, the JVM has its own;
  *   - the platform's libraries that exist only for it, as they are: the Scala.js library and `scalajs-dom`, Scala
  *     Native's `nativelib`, `clib`, `posixlib` and `windowslib`. Their JARs carry class files, which a bean's description
  *     names when its signature names their types (Scala EE UI's XR-U1, 1.1);
  *   - for a library without a JVM artifact its platform JAR, whose class files the validator can load.
  *
  * The platform variants of the container cannot run on the JVM: Reflection finds its provider there through the linked
  * program's module list, not `ServiceLoader` (E-C57).
  */
private[sbt] object CdiPlatforms:

  /** The platform segment of a cross-built artifact's name: `_sjs1_` or `_native0.5_` before the Scala version. */
  private val PlatformSegment = "_(sjs1|native0\\.[0-9]+)_".r

  /** Artifacts that come with the validator, in their JVM variants: the container, its annotations and Reflection. */
  private val ContainerName = "scala-ee-(annotation|cdi-(api|runtime|testkit|validator)|reflection-(api|runtime))(_.*)?".r

  private def isContainer(m: ModuleID): Boolean = m.organization == "com.anjunar" && ContainerName.matches(m.name)

  /** The platforms' own Java and Scala libraries and test runtimes: the JVM has the first two, and their JARs carry no
    * class files the validator could use; the test runtimes run only in a linked program.
    */
  private val PlatformRuntime =
    "(scalajs-(javalib|scalalib|test-interface|test-bridge|junit-test-runtime)|javalib|scalalib|scala3lib|auxlib|test-interface(-sbt-defs)?|junit-runtime)(_.*)?".r

  /** The platform's own libraries and its Scala library, whose JVM counterparts the validator brings. */
  private def isPlatformOwn(m: ModuleID): Boolean = m.organization match
    case "org.scala-lang"                  => true
    case "org.scala-js" | "org.scala-native" => PlatformRuntime.matches(m.name)
    case _                                 => false

  /** A library of the platforms' own organisations that exists for its platform only (`scalajs-dom`, `nativelib`): no
    * JVM variant is looked for, its JAR is taken as it is.
    */
  private def isPlatformLibrary(m: ModuleID): Boolean =
    (m.organization == "org.scala-js" || m.organization == "org.scala-native") && !isPlatformOwn(m)

  private def moduleOf(entry: Attributed[HashedVirtualFileRef]): Option[ModuleID] =
    entry.get(Keys.moduleIDStr).map(Classpaths.moduleIdJsonKeyFormat.read)

  /** The class path of the validation run of a Scala.js or Scala Native module, without the validator's own. */
  def validationClasspath(
      full: Seq[Attributed[HashedVirtualFileRef]],
      external: Seq[Attributed[HashedVirtualFileRef]],
      resolution: DependencyResolution,
      updateConfiguration: UpdateConfiguration,
      warnings: UnresolvedWarningConfiguration,
      converter: FileConverter,
      log: Logger
  ): Vector[HashedVirtualFileRef] =
    // The module's own products and those of the modules it depends on: what is not a library.
    val libraries = external.map(_.data.id).toSet
    val classes   = full.filterNot(e => libraries.contains(e.data.id) || moduleOf(e).exists(isContainer)).map(_.data)
    val (crossBuilt, platformIndependent) = external
      .filterNot(e => moduleOf(e).exists(m => isContainer(m) || isPlatformOwn(m)))
      .partition(e => moduleOf(e).exists(m => !isPlatformLibrary(m) && PlatformSegment.findFirstIn(m.name).isDefined))
    val variants = crossBuilt.flatMap(e => moduleOf(e).map(m => jvmVariant(m) -> e.data)).toMap
    val resolved = resolve(variants.keys.toVector, resolution, updateConfiguration, warnings, log)
    val fallback = variants.collect { case (m, platformJar) if !resolved.resolved.contains(key(m)) => platformJar }
    if fallback.nonEmpty then
      log.warn(s"cdiValidate: no JVM artifact of ${resolved.missing.map(key).mkString(", ")}: validating with the platform JARs")
    (classes ++ platformIndependent.map(_.data) ++ resolved.files.map(f => converter.toVirtualFile(f.toPath): HashedVirtualFileRef) ++ fallback)
      .distinctBy(_.id)
      .toVector

  private def jvmVariant(m: ModuleID): ModuleID =
    ModuleID(m.organization, PlatformSegment.replaceFirstIn(m.name, "_"), m.revision)
      .withCrossVersion(CrossVersion.disabled)
      .withPlatformOpt(Some(Platform.jvm))

  private def key(m: ModuleID): String = m.organization + ":" + m.name

  private final case class Resolved(files: Vector[File], resolved: Set[String], missing: Vector[ModuleID])

  /** Resolves the JVM variants with their dependencies; one whose resolution fails is left out, and the rest resolved. */
  private def resolve(
      modules: Vector[ModuleID],
      resolution: DependencyResolution,
      updateConfiguration: UpdateConfiguration,
      warnings: UnresolvedWarningConfiguration,
      log: Logger
  ): Resolved =
    def attempt(remaining: Vector[ModuleID], missing: Vector[ModuleID]): Resolved =
      if remaining.isEmpty then Resolved(Vector.empty, Set.empty, missing)
      else
        val descriptor = resolution.moduleDescriptor(ModuleID("com.anjunar", "cdi-validation-jvm-variants", "0"), remaining, None)
        resolution.update(descriptor, updateConfiguration, warnings, log) match
          case Right(report) =>
            // Their dependencies without the container and the Scala library, whose JVM variants the validator brings in
            // the plugin's version, the version of the container the module itself runs with.
            val files = report.configurations
              .flatMap(_.modules)
              .filterNot(r => isContainer(r.module) || isPlatformOwn(r.module))
              .flatMap(_.artifacts.collect { case (a, f) if a.`type` == "jar" || a.`type` == "bundle" => f })
              .distinct
            Resolved(files, remaining.map(key).toSet, missing)
          case Left(warning) =>
            val failed = warning.resolveException.failed.map(key).toSet
            val (gone, left) = remaining.partition(m => failed.contains(key(m)))
            // A failure that names none of the requested modules (a transitive one) leaves them all out.
            if gone.isEmpty then Resolved(Vector.empty, Set.empty, missing ++ remaining)
            else attempt(left, missing ++ gone)
    attempt(modules, Vector.empty)
