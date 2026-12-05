package com.anjunar.scalaee.cdi.sbt

import java.nio.file.Files
import java.util.Optional
import java.util.regex.Pattern

import scala.jdk.CollectionConverters.*
import scala.jdk.OptionConverters.*
import scala.util.Try

import sbt.internal.inc.Analysis
import sbt.internal.server.{BuildServerForwarder, BuildServerReporter}
import sbt.util.InterfaceUtil
import xsbti.{CompileFailed, DiagnosticCode, FileConverter, Problem, Severity, VirtualFileRef}
import xsbti.compile.CompileAnalysis

/** The problems of `cdiValidate` as diagnostics of sbt's build server (architecture document 12.4, 18.7 M3, E-C37).
  *
  * A problem line of the validator names a subject (`com.acme.Car(engine)`, `com.acme.Factory.anything`). Since Reflection
  * records source positions (RR-12, its 1.0), the validator follows a problem line with `  at <file>:<line>:<col>`, the
  * declaration of the class, member or constructor the subject names, its file relative to the build root (part three of
  * phase C5, M11, E-C50); when that file is a source of this module, the diagnostic is placed there. Otherwise (a module
  * generated before Reflection 1.0, a subject without a recorded declaration) the longest prefix of the subject that the
  * module's Zinc analysis knows as a class gives the source file, and the diagnostic is placed on the line that declares
  * the class, found textually, or on the file's first line. Problems of classes of other modules stay in the log: the
  * next compile of this module clears only the documents of its own sources.
  *
  * The diagnostics go through the module's `Compile / compile / bspReporter` with `sendFailureReport`, which publishes
  * each file with `reset = true` and records it, so that the next compile's success report clears them again; the
  * compiler's own problems of the file are sent with them. Outside a build server sbt's reporter is a forwarder that
  * publishes nothing, and this does nothing.
  */
object CdiBuildServer:

  /** The status codes of BSP's `CompileResult`. */
  final val StatusOk    = 1
  final val StatusError = 2

  private val ProblemLine = """^(C\d+) (error|warning|info) (.+?): (.*)$""".r

  /** The line the validator prints after a problem whose declaration has a source position (RR-12). */
  private val PositionLine = """^  at (.+):(\d+):(\d+)$""".r

  /** A validator problem located in a source file of the module. */
  final case class Located(source: VirtualFileRef, problem: Problem)

  /** The problem lines located in the module's own sources, as positioned problems; `root` is the build root, to which
    * the validator's positions are relative.
    */
  def locate(lines: Seq[String], analysis: CompileAnalysis, converter: FileConverter, root: java.nio.file.Path): Vector[Located] =
    analysis match
      case a: Analysis =>
        val texts   = scala.collection.mutable.Map.empty[VirtualFileRef, Vector[String]]
        val sources = a.relations.allSources.toVector.map(s => converter.toPath(s).toAbsolutePath.normalize -> s).toMap
        def text(source: VirtualFileRef): Vector[String] =
          texts.getOrElseUpdate(source, Try(Files.readAllLines(converter.toPath(source)).asScala.toVector).getOrElse(Vector.empty))
        val all = lines.toVector
        all.indices.toVector.flatMap { i =>
          all(i) match
            case ProblemLine(code, severity, subject, message) =>
              val recorded = all.lift(i + 1).collect {
                case PositionLine(file, line, column) =>
                  sources.get(root.resolve(file).toAbsolutePath.normalize).map(s => (s, line.toInt, column.toInt))
              }.flatten
              recorded match
                case Some((source, line, column)) =>
                  Some(Located(source, problem(code, severity, subject, message, source, converter, text(source), Some((line, column)))))
                case None =>
                  classOf(subject, a).map { (cls, source) =>
                    val t     = text(source)
                    val found = declarationLine(cls, t).map(l => (l, t(l - 1).indexWhere(c => !c.isWhitespace).max(0) + 1))
                    Located(source, problem(code, severity, subject, message, source, converter, t, found))
                  }
            case _ => None
        }
      case _ => Vector.empty

  /** Publishes the located problems; returns how many files received diagnostics. */
  def publish(reporter: BuildServerReporter, analysis: CompileAnalysis, converter: FileConverter, located: Vector[Located]): Int =
    reporter match
      case _: BuildServerForwarder => 0
      case _ if located.isEmpty    => 0
      case _ =>
        val bySource = located.groupBy(_.source)
        // A file the compiler reported problems for in this execution is published from the problems the reporter
        // collected, not from the ones passed in: add the validator's to them.
        val reportedNow = reporter
          .problems()
          .toVector
          .flatMap(_.position.sourcePath.toScala)
          .map(id => converter.toPath(VirtualFileRef.of(id)))
          .toSet
        for (source, ls) <- bySource if reportedNow.contains(converter.toPath(source)); l <- ls do reporter.log(l.problem)
        val infos = analysis.readSourceInfos
        val all = bySource.toVector.flatMap { (source, ls) =>
          infos.get(source).getReportedProblems.toVector ++ ls.map(_.problem)
        }
        val failed = new CompileFailed:
          def arguments(): Array[String] = Array.empty
          def problems(): Array[Problem]  = all.toArray
        reporter.sendFailureReport(bySource.keys.toArray.map(s => converter.toVirtualFile(converter.toPath(s))), Some(failed))
        bySource.size

  private def classOf(subject: String, a: Analysis): Option[(String, VirtualFileRef)] =
    val name  = subject.takeWhile(c => c != '(' && c != ' ' && c != '[').stripSuffix("$")
    val parts = name.split('.').toVector
    (parts.length to 1 by -1).iterator
      .map(k => parts.take(k).mkString("."))
      .flatMap(n => a.relations.definesClass(n).headOption.map(n -> _))
      .nextOption()

  /** The 1-based line that declares class `cls` in `text`, found textually. */
  private def declarationLine(cls: String, text: Vector[String]): Option[Int] =
    val simple      = cls.substring(cls.lastIndexOf('.') + 1)
    val declaration = ("\\b(class|trait|object|enum)\\s+" + Pattern.quote(simple) + "\\b").r
    val index       = text.indexWhere(l => declaration.findFirstIn(l).isDefined)
    Option.when(index >= 0)(index + 1)

  /** A problem at `at`, a 1-based line and column, or at the file without a line. */
  private def problem(
      diagnostic: String,
      severity: String,
      subject: String,
      message: String,
      source: VirtualFileRef,
      converter: FileConverter,
      text: Vector[String],
      at: Option[(Int, Int)]
  ): Problem =
    val located     = at.filter((l, _) => l >= 1 && l <= text.length)
    val line        = located.map((l, _) => Integer.valueOf(l))
    val content     = located.fold("")((l, _) => text(l - 1))
    val start       = located.map((_, c) => Integer.valueOf((c - 1).max(0)))
    val end         = located.map(_ => Integer.valueOf(content.length))
    val position = InterfaceUtil.position(
      line, content, None, start, None, Some(source.id), Some(converter.toPath(source).toFile), None, None, line, start, line, end
    )
    val diagnosticCode = new DiagnosticCode:
      def code(): String                   = diagnostic
      def explanation(): Optional[String] = Optional.empty()
    val sev = severity match
      case "error"   => Severity.Error
      case "warning" => Severity.Warn
      case _         => Severity.Info
    InterfaceUtil.problem("cdi", position, subject + ": " + message, sev, None, Some(diagnosticCode), Nil, Nil)
