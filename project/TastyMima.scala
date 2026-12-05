import java.nio.file.{FileSystems, Path}

import scala.jdk.CollectionConverters.*

import sbt.*
import sbt.Keys.*
import sbt.librarymanagement.{RetrieveConfiguration, UnresolvedWarningConfiguration, UpdateConfiguration}

/** TASTy-MiMa in this build (architecture document 18.8, part three, M13; docs/compatibility.md): the TASTy compatibility
  * of a published library against earlier releases, beside MiMa's binary check.
  *
  * Scala EE Reflection's port of sbt-tasty-mima's task to sbt 2 (its project/TastyMima.scala at ac44447, taken over
  * unchanged but for this comment): sbt-tasty-mima exists for sbt 1 only. The analyser `ch.epfl.scala:tasty-mima_3` is
  * resolved into a class loader of its own through `tasty-mima-interface`, which the metabuild has (project/plugins.sbt),
  * and given the class paths of the previous artifact and of the current classes. Its TASTy reader, tasty-query, is
  * replaced by a release that reads the TASTy of the Scala versions this build compiles with.
  *
  * The previous artifacts are resolved like any dependency: from Maven Central once 1.0.0 is published, until then from
  * the local repository of the Ivy home that scripts/verify-compatibility.sh publishes the baseline into.
  */
object TastyMima {

  final val TastyMimaVersion  = "1.4.1"
  final val TastyQueryVersion = "1.10.0"

  val tastyMiMaPreviousArtifacts       = settingKey[Set[ModuleID]]("Earlier releases whose TASTy this project must stay compatible with.")
  val tastyMiMaArtifactPrivatePackages = settingKey[Seq[String]]("tasty-mima's artifact-private packages: `private[pkg]` members naming them are private to the artifact. Their public members are still checked: exclude a package with tastyMiMaProblemFilters (`pkg.*`).")
  val tastyMiMaProblemFilters          = settingKey[Seq[String]]("Path patterns of accepted problems (`*` matches anything), as tasty-mima's ProblemMatcher.make.")
  val tastyMiMaReportIssues            = taskKey[Unit]("Fails if the TASTy of this project is incompatible with tastyMiMaPreviousArtifacts.")
  val tastyMiMaPreviousWithProvided    = settingKey[Boolean]("Puts the current dependencies (but this project) on the previous artifact's class path too: for an artifact whose POM leaves its platform out, as an sbt plugin leaves out sbt.")

  def settings: Seq[Setting[?]] = Seq(
    tastyMiMaPreviousArtifacts       := Set.empty,
    tastyMiMaArtifactPrivatePackages := Nil,
    tastyMiMaProblemFilters          := Nil,
    tastyMiMaPreviousWithProvided    := false,
    tastyMiMaReportIssues := Def.uncached {
      val s          = streams.value
      val log        = s.log
      val lm         = dependencyResolution.value
      val converter  = fileConverter.value
      val label      = thisProject.value.id
      val scalaInfo  = scalaModuleInfo.value
      val previous   = tastyMiMaPreviousArtifacts.value.toList
      val filters    = tastyMiMaProblemFilters.value
      val privates   = tastyMiMaArtifactPrivatePackages.value
      val provided   = tastyMiMaPreviousWithProvided.value
      val classDir   = (Compile / classDirectory).value.toPath
      val jar        = converter.toPath((Compile / packageBin).value)
      val currentCp0 = (Compile / fullClasspath).value.map(e => converter.toPath(e.data))
      if previous.isEmpty then sys.error(s"$label: tastyMiMaPreviousArtifacts is empty")

      val javaBoot: Seq[Path] = Seq(FileSystems.getFileSystem(java.net.URI.create("jrt:/")).getPath("modules", "java.base"))

      // The analyser, with tasty-query replaced (sbt-tasty-mima's virtual combined module).
      val tool = {
        val tastyMima  = ("ch.epfl.scala" % "tasty-mima_3" % TastyMimaVersion).excludeAll(ExclusionRule("ch.epfl.scala", "tasty-query_3"))
        val tastyQuery = "ch.epfl.scala" % "tasty-query_3" % TastyQueryVersion
        val combined   = "ch.epfl.scala" % "tasty-mima-and-tasty-query" % (TastyMimaVersion + "-" + TastyQueryVersion)
        val module     = lm.moduleDescriptor(combined, Vector(tastyMima, tastyQuery), None)
        lm.retrieve(module, s.cacheDirectory / "tasty-mima-tool", log) match {
          case Left(w)      => throw w.resolveException
          case Right(files) => files
        }
      }

      val config = analyserConfig(filters, privates)
      val mima   = tastymima.intf.TastyMiMa.newInstance(tool.map(_.toURI.toURL).toArray, getClass.getClassLoader, config)

      // The current classes: the entry is what the class path holds of this project, its JAR (exportJars, the sbt 2
      // default) or its class directory.
      val (currentCp, currentEntry) = currentCp0.find(p => p == jar || p == classDir) match {
        case Some(entry) => (javaBoot ++ currentCp0, entry)
        case None        => (javaBoot ++ (classDir +: currentCp0), classDir)
      }

      var failed = false
      previous.foreach { id0 =>
        val id = scalaInfo match {
          case Some(info) => CrossVersion(info.scalaFullVersion, info.scalaBinaryVersion)(id0).withCrossVersion(CrossVersion.disabled)
          case None       => id0
        }
        val retrieveDir = s.cacheDirectory / "tasty-mima-previous" / (id.name + "-" + id.revision)
        val updateConfig = UpdateConfiguration().withRetrieveManaged(RetrieveConfiguration().withRetrieveDirectory(retrieveDir))
        val report = lm.update(lm.wrapDependencyInModule(id, scalaInfo), updateConfig, UnresolvedWarningConfiguration(), log) match {
          case Left(w)  => throw w.resolveException
          case Right(r) => r
        }
        val resolved: Seq[(ModuleID, Path)] =
          for {
            c        <- report.configurations
            m        <- c.modules
            (_, file) <- m.artifacts
          } yield m.module -> file.toPath
        val entry = resolved
          .find((m, _) => m.organization == id.organization && m.name == id.name)
          .map(_._2)
          .getOrElse(sys.error(s"$label: no artifact of $id among " + resolved.map(_._1).mkString(", ")))
        // An sbt plugin's POM has sbt as provided: the previous plugin's signatures name sbt's types, which the current
        // class path holds (review finding F11 of docs/phase6/freeze.md: TASTy-MiMa for the plugin).
        val previousCp = javaBoot ++ resolved.map(_._2).distinct ++ (if (provided) currentCp0.filterNot(p => p == currentEntry || p == jar || p == classDir) else Nil)
        val problems   = mima.analyze(previousCp.asJava, entry, currentCp.asJava, currentEntry).asScala
        if problems.isEmpty then log.info(s"tastyMiMaReportIssues[$label]: TASTy compatible with $id")
        else {
          failed = true
          log.error(s"tastyMiMaReportIssues[$label]: ${problems.size} TASTy incompatibilities with $id:")
          problems.foreach { p =>
            log.error("* " + p.getDescription)
            log.error("  filter with: " + p.getFilterIncantation)
          }
        }
      }
      if failed then sys.error(s"$label: TASTy compatibility check failed")
    }
  )

  private def analyserConfig(filters: Seq[String], privates: Seq[String]): tastymima.intf.Config =
    new tastymima.intf.Config()
      .withMoreProblemFilters(filters.map(f => tastymima.intf.ProblemMatcher.make(f)).asJava)
      .withMoreArtifactPrivatePackages(privates.asJava)
}
