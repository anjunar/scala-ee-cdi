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
  * A problem line of the validator names a subject (`com.acme.Car(engine)`, `com.acme.Factory.anything`); the longest
  * prefix of it that the module's Zinc analysis knows as a class gives the source file. Reflection gives no source
  * positions yet (RR-12), so the diagnostic is placed on the line that declares the class, found textually, or on the
  * file's first line. Problems of classes of other modules stay in the log: the next compile of this module clears only
  * the documents of its own sources.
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

  /** A validator problem located in a source file of the module. */
  final case class Located(source: VirtualFileRef, problem: Problem)

  /** The problem lines that name a class defined in the module's own sources, as positioned problems. */
  def locate(lines: Seq[String], analysis: CompileAnalysis, converter: FileConverter): Vector[Located] =
    analysis match
      case a: Analysis =>
        val texts = scala.collection.mutable.Map.empty[VirtualFileRef, Vector[String]]
        lines.toVector.flatMap {
          case ProblemLine(code, severity, subject, message) =>
            classOf(subject, a).map { (cls, source) =>
              val text = texts.getOrElseUpdate(
                source,
                Try(Files.readAllLines(converter.toPath(source)).asScala.toVector).getOrElse(Vector.empty)
              )
              Located(source, problem(code, severity, subject, message, cls, source, converter, text))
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

  private def problem(
      diagnostic: String,
      severity: String,
      subject: String,
      message: String,
      cls: String,
      source: VirtualFileRef,
      converter: FileConverter,
      text: Vector[String]
  ): Problem =
    val simple      = cls.substring(cls.lastIndexOf('.') + 1)
    val declaration = ("\\b(class|trait|object|enum)\\s+" + Pattern.quote(simple) + "\\b").r
    val index       = text.indexWhere(l => declaration.findFirstIn(l).isDefined)
    val line        = Option.when(index >= 0)(Integer.valueOf(index + 1))
    val content     = if index >= 0 then text(index) else ""
    val start       = line.map(_ => Integer.valueOf(content.indexWhere(c => !c.isWhitespace).max(0)))
    val end         = line.map(_ => Integer.valueOf(content.length))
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
