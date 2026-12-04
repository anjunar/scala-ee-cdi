package plain

import java.nio.file.{Files, Path}
import java.time.{Clock, Instant, InstantSource, ZoneOffset}

import com.anjunar.scalaee.cdi.inject.{Produces, Singleton}
import com.anjunar.scalaee.cdi.se.SeContainerInitializer

/** A producer of a JDK class: its bean types are Clock, InstantSource, AnyRef and Any (S §3.2.1, 4.2). */
@Singleton object Clocks:
  @Produces def clock: Clock = Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)

/** Injects the produced clock through its supertype. */
@Singleton class Stamper(source: InstantSource):
  def stamp: String = "stamp " + source.instant()

object Main:
  def main(args: Array[String]): Unit =
    val container = SeContainerInitializer().initialize()
    try Files.writeString(Path.of(args(0)), container.select[Stamper].get.stamp)
    finally container.close()
