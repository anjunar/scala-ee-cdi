package wsynth

import jakarta.enterprise.inject.Any as AnyQualifier
import org.jboss.weld.bootstrap.spi.BeanDiscoveryMode
import org.jboss.weld.environment.se.Weld

/** ap0/synth's measurements (synth/Measure.scala of the main build) with Weld SE over the same 1,000 beans: one cold
  * bootstrap per process (run the program several times for the median), then warm bootstraps in the same process.
  * One line per number, prefix `M`, with ap0/synth's keys: `registry-ms` is here the time to list the 1,010 bean
  * classes, which loads them, the part of Weld's work that Scala EE CDI's registry stands for.
  *
  * Weld runs without class-path scanning (`disableDiscovery`, the classes given), its fastest Java SE form, and with the
  * discovery mode `all` for them, since `@Singleton` is no bean-defining annotation (S §2.5.1).
  */
object Measure:

  private def ms(nanos: Long): String = String.format(java.util.Locale.ROOT, "%.1f", nanos / 1e6)

  private def usedHeap(): Long =
    val rt = java.lang.Runtime.getRuntime
    System.gc()
    rt.totalMemory() - rt.freeMemory()

  private def weld(classes: Seq[Class[?]]): Weld =
    new Weld().disableDiscovery().setBeanDiscoveryMode(BeanDiscoveryMode.ALL).addBeanClasses(classes*)

  def main(args: Array[String]): Unit =
    val heapBefore = usedHeap()
    val t0         = System.nanoTime()
    val classes    = Classes.all
    val t1         = System.nanoTime()
    val container  = weld(classes).initialize()
    val t2         = System.nanoTime()
    val bean       = container.select(classOf[wsynth.p9.T999]).get()
    val t3         = System.nanoTime()
    val heapAfter  = usedHeap()
    container.getBeanManager.getEvent.select(classOf[wsynth.values.SynthEvent]).fire(wsynth.values.SynthEvent(1))
    val t4    = System.nanoTime()
    val beans = container.getBeanManager.getBeans(classOf[Object], AnyQualifier.Literal.INSTANCE).size
    container.close()

    println("M classes-listed=" + classes.size + " beans=" + beans + " bean=" + bean.getClass.getSimpleName)
    println("M registry-ms=" + ms(t1 - t0) + " (listing the bean classes, which loads them)")
    println("M bootstrap-cold-ms=" + ms(t2 - t1) + " (classes already listed)")
    println("M bootstrap-cold-incl-registry-ms=" + ms(t2 - t0))
    println("M first-get-ms=" + ms(t3 - t2))
    println("M first-event-to-100-observers-ms=" + ms(t4 - t3))
    println("M heap-after-bootstrap-mb=" + String.format(java.util.Locale.ROOT, "%.1f", (heapAfter - heapBefore) / 1048576.0))

    val rounds = args.sliding(2).collectFirst { case Array("--warm", n) => n.toInt }.getOrElse(10)
    val warm = (1 to rounds).map { _ =>
      val s = System.nanoTime()
      val c = weld(classes).initialize()
      val e = System.nanoTime()
      c.close()
      e - s
    }
    val last = warm.drop(rounds / 2).sorted
    println("M bootstrap-warm-median-ms=" + ms(last(last.size / 2)) + " (median of the second half of " + rounds + " runs in one process)")
