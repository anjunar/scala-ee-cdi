package com.anjunar.scalaee.cdi.validator

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}

import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

import com.anjunar.scalaee.cdi.runtime.{Level, Validation}
import com.anjunar.scalaee.cdi.spi.Severity

/** The entry point of the build-time validation (architecture document 3.4, 12.5, ADR-C03): `cdiValidate` runs it in a
  * forked JVM over the run-time class path of a module. It bootstraps the container in validation mode, the same code as
  * at run time, and prints one line per diagnostic, then a summary line.
  *
  * Arguments: `--level application` (definition errors and deployment problems) or `--level library` (definition errors
  * only), `--strict` (warnings fail), `--report` (also one line per bean), `--classes a.B,c.D` (only these classes, by
  * full name, with discovery disabled, as `SeContainerInitializer.disableDiscovery().addBeanClasses`),
  * `--reflection-diagnostics <file>` (the diagnostics file of Scala EE Reflection's generator for the module: each
  * warning R117 about a member with a CDI annotation that Reflection does not describe is the definition error C134,
  * F-AS23; a file without such lines, or none, changes nothing). Exit code 0 when nothing fails, 1 when something does,
  * 2 when the bootstrap itself crashed.
  *
  * A diagnostic whose subject Reflection recorded a source position for is followed by a line `  at <file>:<line>:<col>`
  * (RR-12, [[Positions]]); the plugin places the diagnostic there in an IDE (12.4).
  */
object Main:

  def main(args: Array[String]): Unit =
    val level  = args.sliding(2).collectFirst { case Array("--level", l) => l }.getOrElse("application")
    val strict = args.contains("--strict")
    val report = args.contains("--report")
    val code =
      try
        val t0     = System.nanoTime()
        val lvl     = if level == "library" then Level.Definitions else Level.Deployment
        val classes = args.sliding(2).collectFirst { case Array("--classes", cs) => cs.split(',').toSeq.filter(_.nonEmpty) }
        val reflection = args.sliding(2).collectFirst { case Array("--reflection-diagnostics", f) => f }
        val hidden     = Validation.hiddenMembers(reflection.toSeq.flatMap(reflectionLines))
        val result = classes match
          case Some(names) =>
            val registry = com.anjunar.scalaee.reflection.Reflection.registry
            val selected = names.map(n => registry.find(n).getOrElse(throw new IllegalArgumentException("not described: " + n)))
            Validation.runSelected(lvl, selected, Seq.empty, hidden)
          case None => Validation.runWithReport(lvl, hidden)
        val ms     = (System.nanoTime() - t0) / 1000000
        val positions = Positions.load(com.anjunar.scalaee.reflection.Reflection.registry)
        // A member Reflection does not describe has no recorded position: C134 is placed where its R117 is.
        val hiddenAt = hidden.map(h => h.subject -> h.position).toMap
        val InlinePos = """([A-Za-z]:[^:\r\n]+|[^:\s\r\n]+\.scala):(\d+):(\d+):""".r.unanchored
        result.diagnostics.foreach { d =>
          println(d.render)
          if d.code == "C134" && hiddenAt.contains(d.subject) then println("  at " + hiddenAt(d.subject))
          else
            InlinePos.findFirstMatchIn(d.message) match
              case Some(m) => println(s"  at ${m.group(1)}:${m.group(2)}:${m.group(3)}")
              case None    => positions.of(d.subject).foreach(p => println(Positions.line(p)))
        }
        if report then result.beans.foreach(b => println("bean " + b))
        val errors   = result.diagnostics.count(_.severity == Severity.Error)
        val warnings = result.diagnostics.count(_.severity == Severity.Warning)
        println(
          "summary level=" + level + " beans=" + result.beans.size + " errors=" + errors + " warnings=" + warnings + " bootstrap-ms=" + ms
        )
        if errors > 0 || (strict && warnings > 0) then 1 else 0
      catch
        case NonFatal(e) =>
          println("crash " + e.getClass.getName + ": " + e.getMessage)
          e.printStackTrace(System.out)
          2
    System.out.flush()
    System.exit(code)

  /** The lines of Reflection's diagnostics file; none when it does not exist (a module without warnings). */
  private def reflectionLines(file: String): Seq[String] =
    val path = Paths.get(file)
    if Files.isRegularFile(path) then Files.readAllLines(path, StandardCharsets.UTF_8).asScala.toSeq
    else Seq.empty
