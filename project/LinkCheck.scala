import java.nio.charset.StandardCharsets.UTF_8

import scala.sys.process.*

import sbt.*
import sbt.util.Logger

/** Phase C1 M5 (architecture document 13.3, 18.4): the link check of `scala-ee-annotation` and `scala-ee-cdi-api`, as
  * Reflection's (Refl. 13.7). The program of `platforms/link-check` is linked with fastLinkJS and nativeLink, which fail
  * if anything it reaches is missing on a platform, and run on the JVM, on Node.js and natively; its lines must be
  * equal on all three. Outputs and a summary in `target/link-check/`. Phase C6 M1 (18.9): the same for the AP0 program
  * with the container, `ap0App` against `ap0PlatformsJS` and `ap0PlatformsNative`, in `target/ap0-platforms/`.
  */
object LinkCheck:

  @transient val linkCheck =
    taskKey[Unit]("Links the API's link-check program for Scala.js and Scala Native, runs it on the JVM, Node.js and natively, and compares the lines.")

  @transient val ap0Platforms =
    taskKey[Unit]("Links the AP0 program with the container for Scala.js and Scala Native, runs it on the JVM, Node.js and natively, and compares the lines.")

  private def exec(check: String, label: String, command: Seq[String], out: File, log: Logger): Vector[String] =
    val stdout = new StringBuilder
    val stderr = new StringBuilder
    val t0     = System.nanoTime()
    val code   = Process(command).!(ProcessLogger(l => stdout ++= l ++= "\n", l => stderr ++= l ++= "\n"))
    val ms     = (System.nanoTime() - t0) / 1000000
    IO.write(out / s"$label.txt", stdout.toString, UTF_8)
    IO.write(out / s"$label-stderr.txt", stderr.toString, UTF_8)
    log.info(s"[$check] $label: exit $code, ${stdout.count(_ == '\n')} lines, $ms ms")
    if code != 0 then sys.error(s"$check: $label exited with $code; see ${out / s"$label-stderr.txt"}")
    stdout.toString.linesIterator.toVector

  def run(jvmClasspath: Seq[File], mainClass: String, jsMain: File, nativeExecutable: File, out: File, log: Logger, check: String = "link-check"): Unit =
    IO.createDirectory(out)
    val javaExe = file(sys.props("java.home")) / "bin" / "java"
    val argFile = out / "jvm.args"
    IO.write(
      argFile,
      Seq("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-cp", jvmClasspath.map(_.getAbsolutePath).mkString(java.io.File.pathSeparator), mainClass)
        .map(a => "\"" + a.replace("\\", "\\\\") + "\"")
        .mkString("\n")
    )
    val jvm    = exec(check, "jvm", Seq(javaExe.getAbsolutePath, "@" + argFile.getAbsolutePath), out, log)
    val js     = exec(check, "js", Seq("node", jsMain.getAbsolutePath), out, log)
    val native = exec(check, "native", Seq(nativeExecutable.getAbsolutePath), out, log)
    def diff(label: String, other: Vector[String]): Seq[String] =
      (0 until math.max(jvm.size, other.size)).collect {
        case i if jvm.lift(i) != other.lift(i) =>
          s"$label line ${i + 1}: jvm ${jvm.lift(i).getOrElse("<none>")} | $label ${other.lift(i).getOrElse("<none>")}"
      }
    val differences = diff("js", js) ++ diff("native", native)
    val summary = Seq(
      s"$check (13.3): ${jsMain.getName} (fastLinkJS) on Node.js, ${nativeExecutable.getName} (nativeLink), JVM",
      s"lines: jvm ${jvm.size}, js ${js.size}, native ${native.size}",
      if differences.isEmpty then "identical on the three platforms" else s"${differences.size} differences:"
    ) ++ differences
    IO.writeLines(out / "summary.txt", summary)
    if differences.nonEmpty then sys.error(s"$check: the platforms differ\n" + differences.mkString("\n"))
    log.info(s"[$check] ${jvm.size} lines identical on the JVM, Node.js and natively")
