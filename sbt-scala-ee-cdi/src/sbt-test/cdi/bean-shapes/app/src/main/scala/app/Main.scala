package app

import java.nio.file.{Files, Path}

import com.anjunar.scalaee.cdi.context.ApplicationScoped
import com.anjunar.scalaee.cdi.inject.Singleton
import com.anjunar.scalaee.cdi.se.SeContainerInitializer

@Singleton class Clock:
  def now: Long = 42

/** Its dependency through the constructor, its logger in a private lazy val: construction is inert and every public
  * member a `def`, so its client proxy is its own class proxy (F-AS20, 7.2).
  */
@ApplicationScoped class Orders(clock: Clock):
  private lazy val log = java.util.logging.Logger.getLogger("app.Orders")
  def count(): String =
    log.fine("count")
    "orders at " + clock.now

@Singleton class Front(orders: Orders):
  def text: String = orders.count() + (if orders.getClass != classOf[Orders] then ", proxied" else ", not proxied")

object Main:
  def main(args: Array[String]): Unit =
    val container = SeContainerInitializer().initialize()
    try
      val _ = Files.writeString(Path.of(args(0)), container.select[Front].get.text)
    finally container.close()
