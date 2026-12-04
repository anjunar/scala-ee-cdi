import sbt.*

/** Writes the Weld side of `ap0/synth` (architecture document 17.5, 18.8 M4): the same 1,000 bean classes in 10
  * packages, 3,000 injection points, 100 producers and 100 observers as the main build's `project/SynthGen.scala`, with
  * Jakarta's annotations. Two differences, both forced by Weld: the producers' holders are `@Singleton` classes, since
  * Weld has no Scala objects, and every bean class has an `@Inject` constructor. `wsynth.Classes.all` lists the 1,010
  * bean classes for `Weld.addBeanClasses`. Deterministic: the same files on every build.
  */
object WeldSynthGen:

  final val Beans    = 1000
  final val Packages = 10
  final val Values   = 100

  def generate(dir: File): Seq[File] =
    val values = dir / "wsynth" / "values" / "Values.scala"
    IO.write(
      values,
      (Seq(
        "package wsynth.values",
        "",
        "import jakarta.enterprise.inject.Produces",
        "import jakarta.inject.Singleton",
        "",
        "final case class SynthEvent(n: Int)",
        ""
      ) ++ (0 until Values).map(k => s"final case class V$k(n: Int)") ++
        (0 until Values / 10).flatMap { p =>
          Seq("", s"@Singleton class Producers$p:") ++
            (0 until 10).map { j =>
              val k = p * 10 + j
              s"  @Produces def v$k: V$k = V$k($k)"
            }
        }).mkString("\n") + "\n"
    )
    val packages = (0 until Packages).map { p =>
      val file = dir / "wsynth" / s"p$p" / "Beans.scala"
      val lines = Seq(
        s"package wsynth.p$p",
        "",
        "import jakarta.enterprise.context.Dependent",
        "import jakarta.enterprise.event.Observes",
        "import jakarta.inject.{Inject, Singleton}",
        "import wsynth.values.*",
        ""
      ) ++ (p * 100 until p * 100 + 100).flatMap { i =>
        val decade = i / 10
        if i % 10 == 0 then
          Seq(
            s"trait T$i",
            s"@Singleton class B$i @Inject() (val a: V${decade % Values}, val b: V${(decade + 1) % Values}, val c: V${(decade + 2) % Values}) extends T$i:",
            "  def on(@Observes event: SynthEvent): Unit = ()"
          )
        else
          def singleton(d: Int): String =
            val s = (d % 100) * 10
            s"wsynth.p${s / 100}.T$s"
          Seq(
            s"trait T$i",
            s"@Dependent class B$i @Inject() (val a: ${singleton(decade)}, val b: ${singleton(decade + 7)}, val c: ${singleton(decade + 13)}) extends T$i"
          )
      }
      IO.write(file, lines.mkString("\n") + "\n")
      file
    }
    val classes = dir / "wsynth" / "Classes.scala"
    IO.write(
      classes,
      (Seq(
        "package wsynth",
        "",
        "/** The bean classes of the generated module, for `Weld.addBeanClasses`. */",
        "object Classes:",
        "  def all: Seq[Class[?]] = Seq("
      ) ++ (0 until Values / 10).map(p => s"    classOf[wsynth.values.Producers$p],") ++
        (0 until Beans).map(i => s"    classOf[wsynth.p${i / 100}.B$i],") ++
        Seq("  )")).mkString("\n") + "\n"
    )
    values +: classes +: packages
