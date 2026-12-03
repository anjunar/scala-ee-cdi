package app

import java.nio.file.{Files, Path}

import com.anjunar.scalaee.cdi.inject.Singleton
import com.anjunar.scalaee.cdi.se.SeContainerInitializer
import lib.Greeter

@Singleton class Hello(greeter: Greeter):
  def text: String = greeter.greet("CDI")

/** Starts the container through ServiceLoader and writes what a bean of the library says to the file named. */
object Main:
  def main(args: Array[String]): Unit =
    val container = SeContainerInitializer().initialize()
    try Files.writeString(Path.of(args(0)), container.select[Hello].get.text)
    finally container.close()
