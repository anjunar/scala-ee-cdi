//> using scala 3.9.0
// E-C2: language facts for the CDI design.
trait Greeter:
  def greet(n: String): String
  def bye(n: String): String
  def name: String

class SimpleGreeter extends Greeter:
  def greet(n: String) = "hi " + n
  def bye(n: String) = "bye " + n
  def name = "simple"

// A decorator written as a concrete class: overrides one member, forwards the rest with export.
class LoudGreeter(delegate: Greeter) extends Greeter:
  def greet(n: String) = delegate.greet(n).toUpperCase
  export delegate.{bye, name}

object Lang:
  private val Current: ScopedValue[String] = ScopedValue.newInstance()
  def main(args: Array[String]): Unit =
    val g: Greeter = LoudGreeter(SimpleGreeter())
    println("export decorator: " + g.greet("x") + " / " + g.bye("x") + " / " + g.name)
    ScopedValue.where(Current, "req-1").run(() => println("scoped value: " + Current.get()))
    val t = Thread.ofVirtual().start(() => println("child thread bound: " + Current.isBound))
    t.join()
    println("java " + System.getProperty("java.version"))
