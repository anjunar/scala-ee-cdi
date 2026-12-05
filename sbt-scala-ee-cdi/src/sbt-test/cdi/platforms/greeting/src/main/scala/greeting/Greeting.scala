package greeting

import com.anjunar.scalaee.cdi.context.Dependent

/** A bean of a library cross-built for the JVM, Scala.js and Scala Native. */
@Dependent class Greeting:
  def text(name: String): String = "Hello, " + name + "!"
