import sbt.*

/** Writes the sources of `ap0/synth` (architecture document 17.5): 1,000 bean classes in 10 packages, 3,000 injection
  * points, 100 producers, 100 observers. Deterministic: the same files on every build.
  *
  *  - `synth.values`: 100 case classes `V0` to `V99`; 10 `@Singleton` objects `Producers0` to `Producers9` with 10
  *    producer methods each (`@Produces def v<k>: V<k>`), and the event class `SynthEvent`.
  *  - `synth.p0` to `synth.p9`: for each `i` of the package's 100 indices a trait `T<i>` and a bean `B<i> extends T<i>`.
  *    Every tenth bean is `@Singleton`, injects three products and observes `SynthEvent`; the others are `@Dependent`
  *    and inject three singletons (so creating one bean creates at most three singletons and their products).
  */
object SynthGen:

  final val Beans    = 1000
  final val Packages = 10
  final val Values   = 100

  def generate(dir: File): Seq[File] =
    val values = dir / "synth" / "values" / "Values.scala"
    IO.write(
      values,
      (Seq(
        "package synth.values",
        "",
        "import com.anjunar.scalaee.cdi.inject.{Produces, Singleton}",
        "",
        "final case class SynthEvent(n: Int)",
        ""
      ) ++ (0 until Values).map(k => s"final case class V$k(n: Int)") ++
        (0 until Values / 10).flatMap { p =>
          Seq("", s"@Singleton object Producers$p:") ++
            (0 until 10).map { j =>
              val k = p * 10 + j
              s"  @Produces def v$k: V$k = V$k($k)"
            }
        }).mkString("\n") + "\n"
    )
    val packages = (0 until Packages).map { p =>
      val file = dir / "synth" / s"p$p" / "Beans.scala"
      val lines = Seq(
        s"package synth.p$p",
        "",
        "import com.anjunar.scalaee.cdi.context.Dependent",
        "import com.anjunar.scalaee.cdi.event.Observes",
        "import com.anjunar.scalaee.cdi.inject.Singleton",
        "import synth.values.*",
        ""
      ) ++ (p * 100 until p * 100 + 100).flatMap { i =>
        val decade = i / 10
        if i % 10 == 0 then
          Seq(
            s"trait T$i",
            s"@Singleton class B$i(val a: V${decade % Values}, val b: V${(decade + 1) % Values}, val c: V${(decade + 2) % Values}) extends T$i:",
            "  def on(@Observes event: SynthEvent): Unit = ()"
          )
        else
          def singleton(d: Int): String =
            val s = (d % 100) * 10
            s"synth.p${s / 100}.T$s"
          Seq(
            s"trait T$i",
            s"@Dependent class B$i(val a: ${singleton(decade)}, val b: ${singleton(decade + 7)}, val c: ${singleton(decade + 13)}) extends T$i"
          )
      }
      IO.write(file, lines.mkString("\n") + "\n")
      file
    }
    values +: packages
