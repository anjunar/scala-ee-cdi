package synth

import com.anjunar.scalaee.cdi.se.SeContainerInitializer
import com.anjunar.scalaee.reflection.Reflection

/** The measurements of 17.5 over the generated module (project/SynthGen.scala): one cold bootstrap per process (run the
  * program five times for the median), then warm bootstraps in the same process. One line per number, prefix `M`. The
  * same program on the JVM, in a native image, on Node.js and with Scala Native (phase C6 M4); `SynthPlatform` measures
  * the heap.
  */
object Measure:

  // One decimal on every platform (String.format with a Locale is not portable to Scala.js).
  private def oneDecimal(x: Double): String = BigDecimal(x).setScale(1, BigDecimal.RoundingMode.HALF_UP).toString

  private def ms(nanos: Long): String = oneDecimal(nanos / 1e6)

  private def usedHeap(): Long = SynthPlatform.usedHeap()

  def main(args: Array[String]): Unit =
    val heapBefore = usedHeap()
    val t0         = System.nanoTime()
    val registry   = Reflection.registry
    // --predecode: Reflection decodes every class specification the bootstrap reads before the bootstrap is timed, to
    // separate Reflection's first decoding from the container's own work (17.6, profiling).
    if args.contains("--predecode") then
      val p0 = System.nanoTime()
      var n  = 0
      for d <- registry.classes if d.packageName.startsWith("synth") do
        n += d.declaredAnnotations.size + d.baseTypes.size + d.constructors.flatMap(_.parameters).map(_.declaredAnnotations.size).sum +
          d.properties.map(_.declaredAnnotations.size).sum + d.methods.flatMap(m => m.declaredAnnotations ++ m.parameters.flatMap(_.declaredAnnotations)).size +
          d.declared.methods.size + d.declared.properties.size
      println("M predecode-ms=" + ms(System.nanoTime() - p0) + " (" + n + " elements)")
    val t1 = System.nanoTime()
    val container  = SeContainerInitializer().initialize()
    val t2         = System.nanoTime()
    val bean       = container.select[synth.p9.T999].get
    val t3         = System.nanoTime()
    val heapAfter  = usedHeap()
    container.beanManager.getEvent.select[synth.values.SynthEvent].fire(synth.values.SynthEvent(1))
    val t4    = System.nanoTime()
    val beans = container.beanManager.getBeans(Reflection.typeOf[Any], com.anjunar.scalaee.cdi.inject.Qualifiers.Any()).size
    container.close()

    println("M classes-in-registry=" + registry.classes.size + " beans=" + beans + " bean=" + bean.getClass.getSimpleName)
    println("M registry-ms=" + ms(t1 - t0))
    println("M bootstrap-cold-ms=" + ms(t2 - t1) + " (registry already assembled)")
    println("M bootstrap-cold-incl-registry-ms=" + ms(t2 - t0))
    println("M first-get-ms=" + ms(t3 - t2))
    println("M first-event-to-100-observers-ms=" + ms(t4 - t3))
    println("M heap-after-bootstrap-mb=" + oneDecimal((heapAfter - heapBefore) / 1048576.0))

    // --warm <n>: more warm bootstraps, for sampling with Java Flight Recorder (E-C14); 10 by default.
    val rounds = args.sliding(2).collectFirst { case Array("--warm", n) => n.toInt }.getOrElse(10)
    val warm = (1 to rounds).map { _ =>
      val s = System.nanoTime()
      val c = SeContainerInitializer().initialize()
      val e = System.nanoTime()
      c.close()
      e - s
    }
    val last = warm.drop(rounds / 2).sorted
    println("M bootstrap-warm-median-ms=" + ms(last(last.size / 2)) + " (median of the second half of " + rounds + " runs in one process)")
