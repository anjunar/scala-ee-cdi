package hello

import com.anjunar.scalaee.cdi.context.{ApplicationScoped, Dependent}
import com.anjunar.scalaee.cdi.inject.{Named, Produces, Singleton}
import com.anjunar.scalaee.cdi.se.SeContainerInitializer

trait Greeting:
  def text(name: String): String

@ApplicationScoped class FriendlyGreeting extends Greeting:
  def text(name: String): String = "Hello, " + name + "!"

@Singleton object Settings:
  @Produces @Named("audience") val audience: String = "Scala EE CDI"

@Dependent class Greeter(greeting: Greeting, @Named("audience") audience: String):
  def greet(): String = greeting.text(audience)

object Main:
  def main(args: Array[String]): Unit =
    val container = SeContainerInitializer().initialize()
    try println(container.select[Greeter].get.greet())
    finally container.close()

// E-C37: a deployment problem only the application's deployment shows (C201, unsatisfied): nothing produces a Clock.
trait Clock:
  def now: Long

@Dependent class Stamp(clock: Clock):
  def at: Long = clock.now
