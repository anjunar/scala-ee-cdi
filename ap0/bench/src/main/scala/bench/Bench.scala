package bench

import com.anjunar.scalaee.cdi.context.RequestContextController
import com.anjunar.scalaee.cdi.se.{SeContainer, SeContainerInitializer}
import com.anjunar.scalaee.reflection.{ClassDescriptor, Reflection}

/** The per-call overhead of phase C2 (architecture document 18.2, 18.5 M4): ns per call of `add` in each form, the
  * median of 15 measured rounds of 2,000,000 calls after 10 warm-up rounds, one container per form. Each form has a
  * loop of its own, so that each call site sees one receiver class. Output: `B <form> ns=<median> runs=[...]`.
  */
object Bench:

  private val Rounds = 15
  private val Warmup = 10
  private val Calls  = 2000000

  @volatile private var sink = 0

  private def descriptor(name: String): ClassDescriptor[?] =
    Reflection.registry.find("bench." + name).getOrElse(throw new IllegalStateException("not described: " + name))

  private def deploy[A](classes: String*)(body: SeContainer => A): A =
    val c = SeContainerInitializer().disableDiscovery().addBeanClasses(classes.map(descriptor)*).initialize()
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
  // Trait-typed receivers: each form gets its own copy, so that its call site stays monomorphic.
  private def traitApp(x: Adder, n: Int): Int =
    var s = 0; var i = 0
    while i < n do { s += x.add(i, 1); i += 1 }
    s
  private def traitDelegated(x: Adder, n: Int): Int =
    var s = 0; var i = 0
    while i < n do { s += x.add(i, 1); i += 1 }
    s
  private def traitAppDelegated(x: Adder, n: Int): Int =
    var s = 0; var i = 0
    while i < n do { s += x.add(i, 1); i += 1 }
    s

  /** With an argument only the forms whose number (1 to 9) it names, so that each runs in a fresh process: in one JVM
    * the call sites of the chain see every form and the JIT's profile of the later forms is polluted.
    */
  def main(args: Array[String]): Unit =
    val only = args.headOption.map(_.toSet).getOrElse(Set('1', '2', '3', '4', '5', '6', '7', '8', '9'))
    def run(n: Char)(body: => Unit): Unit = if only(n) then body
    println("B runtime " + sys.props.getOrElse("java.vm.name", "?") + ", rounds=" + Rounds + " warmup=" + Warmup + " calls=" + Calls)
    run('1') { val p = PlainAdder(); measure("plain instance")(n => plain(p, n)) }
    run('2') { deploy("AppAdder") { c =>
      val x = c.select[AppAdder].get
      measure("client proxy, class (S5)")(n => appClass(x, n))
    } }
    run('3') { deploy("AppTraitAdder") { c =>
      val x = c.select[Adder].get
      measure("client proxy, trait")(n => traitApp(x, n))
    } }
    run('4') { deploy("RequestAdder") { c =>
      val x          = c.select[RequestAdder].get
      val controller = c.select[RequestContextController].get
      val _          = controller.activate()
      try measure("client proxy, class, @RequestScoped")(n => requestClass(x, n))
      finally controller.deactivate()
    } }
    run('5') { deploy("InterceptedAdder", "FirstPass", "SecondPass") { c =>
      val x = c.select[InterceptedAdder].get
      measure("S4 instance, 2 interceptors")(n => intercepted(x, n))
    } }
    run('6') { deploy("AppInterceptedAdder", "FirstPass", "SecondPass") { c =>
      val x = c.select[AppInterceptedAdder].get
      measure("client proxy (S5) to S4, 2 interceptors")(n => appIntercepted(x, n))
    } }
    run('7') { deploy("DelegatedAdder", "FirstPass", "SecondPass") { c =>
      val x = c.select[Adder].get
      measure("delegating proxy, 2 interceptors")(n => traitDelegated(x, n))
    } }
    run('8') { deploy("AppDelegatedAdder", "FirstPass", "SecondPass") { c =>
      val x = c.select[Adder].get
      measure("client proxy to delegating, 2 interceptors")(n => traitAppDelegated(x, n))
    } }
    println("B sink " + (sink != 42))
