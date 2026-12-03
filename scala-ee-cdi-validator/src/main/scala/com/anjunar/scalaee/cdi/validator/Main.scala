package com.anjunar.scalaee.cdi.validator

import scala.util.control.NonFatal

import com.anjunar.scalaee.cdi.runtime.{Level, Validation}
import com.anjunar.scalaee.cdi.spi.Severity

/** The entry point of the build-time validation (architecture document 3.4, 12.5, ADR-C03): `cdiValidate` runs it in a
  * forked JVM over the run-time class path of a module. It bootstraps the container in validation mode, the same code as
  * at run time, and prints one line per diagnostic, then a summary line.
  *
  * Arguments: `--level application` (definition errors and deployment problems) or `--level library` (definition errors
  * only), `--strict` (warnings fail), `--report` (also one line per bean), `--classes a.B,c.D` (only these classes, by
  * full name, with discovery disabled, as `SeContainerInitializer.disableDiscovery().addBeanClasses`). Exit code 0 when
  * nothing fails, 1 when something does, 2 when the bootstrap itself crashed.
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
        val result = classes match
          case Some(names) =>
            val registry = com.anjunar.scalaee.reflection.Reflection.registry
            val selected = names.map(n => registry.find(n).getOrElse(throw new IllegalArgumentException("not described: " + n)))
            Validation.runSelected(lvl, selected, Seq.empty)
          case None => Validation.runWithReport(lvl)
        val ms     = (System.nanoTime() - t0) / 1000000
        result.diagnostics.foreach(d => println(d.render))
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
