package wbench

import jakarta.enterprise.context.control.RequestContextController
import org.jboss.weld.environment.se.{Weld, WeldContainer}

/** ap0/bench's measurement (bench/Bench.scala of the main build) with Weld SE: ns per call of `add`, the median of 15
  * measured rounds of 2,000,000 calls after 10 warm-up rounds, one container per form. The forms keep ap0/bench's
  * numbers; 3, 7 and 8 have no Weld counterpart. Output: `B <form> ns=<median> runs=[...]`.
  */
object Bench:

  private val Rounds = 15
  private val Warmup = 10
  private val Calls  = 2000000

  @volatile private var sink = 0

  private def deploy[A](classes: Class[?]*)(body: WeldContainer => A): A =
    val c = new Weld().disableDiscovery().addBeanClasses(classes*).initialize()
    try body(c)
    finally c.close()

  private def measure(form: String)(loop: Int => Int): Unit =
    for _ <- 1 to Warmup do sink += loop(Calls)
    val runs = (1 to Rounds).map { _ =>
      val t0 = System.nanoTime()
      sink += loop(Calls)
      (System.nanoTime() - t0).toDouble / Calls
    }.sorted
    val median = runs(Rounds / 2)
    println(f"B $form%-36s ns=$median%.2f runs=[" + runs.map(r => f"$r%.2f").mkString(" ") + "]")

  // One loop per static receiver type.
  private def plain(x: PlainAdder, n: Int): Int =
    var s = 0; var i = 0
    while i < n do { s += x.add(i, 1); i += 1 }
    s
  private def appClass(x: AppAdder, n: Int): Int =
    var s = 0; var i = 0
    while i < n do { s += x.add(i, 1); i += 1 }
    s
  private def requestClass(x: RequestAdder, n: Int): Int =
    var s = 0; var i = 0
    while i < n do { s += x.add(i, 1); i += 1 }
    s
  private def intercepted(x: InterceptedAdder, n: Int): Int =
    var s = 0; var i = 0
    while i < n do { s += x.add(i, 1); i += 1 }
    s
  private def appIntercepted(x: AppInterceptedAdder, n: Int): Int =
    var s = 0; var i = 0
    while i < n do { s += x.add(i, 1); i += 1 }
    s

  /** With an argument only the forms whose number it names, so that each runs in a fresh process, as in ap0/bench. */
  def main(args: Array[String]): Unit =
    val only = args.headOption.map(_.toSet).getOrElse(Set('1', '2', '4', '5', '6'))
    def run(n: Char)(body: => Unit): Unit = if only(n) then body
    println("B runtime " + sys.props.getOrElse("java.vm.name", "?") + ", Weld SE, rounds=" + Rounds + " warmup=" + Warmup + " calls=" + Calls)
    run('1') { val p = PlainAdder(); measure("plain instance")(n => plain(p, n)) }
    run('2') { deploy(classOf[AppAdder]) { c =>
      val x = c.select(classOf[AppAdder]).get()
      measure("client proxy, class (Weld subclass)")(n => appClass(x, n))
    } }
    run('4') { deploy(classOf[RequestAdder]) { c =>
      val x          = c.select(classOf[RequestAdder]).get()
      val controller = c.select(classOf[RequestContextController]).get()
      val _          = controller.activate()
      try measure("client proxy, class, @RequestScoped")(n => requestClass(x, n))
      finally controller.deactivate()
    } }
    run('5') { deploy(classOf[InterceptedAdder], classOf[FirstPass], classOf[SecondPass]) { c =>
      val x = c.select(classOf[InterceptedAdder]).get()
      measure("intercepted subclass, 2 interceptors")(n => intercepted(x, n))
    } }
    run('6') { deploy(classOf[AppInterceptedAdder], classOf[FirstPass], classOf[SecondPass]) { c =>
      val x = c.select(classOf[AppInterceptedAdder]).get()
      measure("client proxy to subclass, 2 interceptors")(n => appIntercepted(x, n))
    } }
    println("B sink " + (sink != 42))
