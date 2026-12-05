package com.acme.app

import java.util.UUID

import scala.util.{Failure, Success, Try}

import com.acme.lib.*
import com.anjunar.scalaee.cdi.event.ObserverException
import com.anjunar.scalaee.cdi.inject.*
import com.anjunar.scalaee.cdi.se.{SeContainer, SeContainerInitializer}
import com.anjunar.scalaee.cdi.spi.{Bean, CDI}
import com.anjunar.scalaee.reflection.{Reflection, Type}

/** The AP0 conformance program (architecture document 17.4): one line per finding, through the public API only, so
  * that the JVM, the native image, Node.js and Scala Native can be compared line by line (phase C6 M1). After check 9's
  * asynchronous event the checks continue in its future ([[Ap0Platform]]): Scala.js cannot block for it.
  */
object Conformance:

  private def out(line: String): Unit = println(line)

  private def drain(): Unit = Trace.drain().foreach(out)

  private def outcome[A](body: => A): String = Try(body) match
    case Success(v) => String.valueOf(v)
    case Failure(e) => e.getClass.getSimpleName

  private def describe(b: Bean[?]): String =
    b.beanClass.name + " types=" + b.types.map(_.show).toSeq.sorted.mkString("[", ", ", "]") +
      " qualifiers=" + b.qualifiers.map(_.toString).toSeq.sorted.mkString("[", ", ", "]") +
      " scope=" + b.scope.simpleName + (if b.isAlternative then " alternative" else "") + b.name.map(" name=" + _).getOrElse("")

  def main(args: Array[String]): Unit =
    val container = SeContainerInitializer().initialize()
    out("C0 bootstrap ok")
    drain()
    report(container)
    checks(container) { () =>
      container.close()
      drain()
      out("C0 shutdown done")
    }

  /** Check 1, 2 and 15: the deployment through `BeanManager`, in a stable order. */
  private def report(container: SeContainer): Unit =
    val bm    = container.beanManager
    val beans = bm.getBeans(Reflection.typeOf[Any], Qualifiers.Any()).toSeq.map(describe).sorted
    out("C1 beans " + beans.size)
    beans.foreach(b => out("C1 bean " + b))

  private def checks(container: SeContainer)(done: () => Unit): Unit =
    // check 2: bean types
    out("C2 Typed LoudSpeaker as Speaker resolvable=" + container.select[Speaker].isResolvable)
    out("C2 Typed LoudSpeaker as Loud unsatisfied=" + container.select[Loud].isUnsatisfied)
    out("C2 opaque DatabaseUrl=" + outcome(container.select[DatabaseUrl].get.value))
    out("C2 String beans=" + container.select[String].iterator.toSeq.mkString(",") + " (@Named(db) has @Default too, S §2.3.1; the opaque DatabaseUrl is not a String)")
    out("C2 generic MemoryStore as Store[String]=" + outcome(container.select[Store[String]].get.kind))

    // check 3: qualifiers
    out("C3 @Premium PaymentGateway=" + outcome(container.select[PaymentGateway].select(Premium()).get.charge(3)))
    out("C3 @Named(\"node\") UUID=" + outcome(container.select[UUID].select(Named("node")).get))
    out("C3 @Region(eu, note ignored)=" + outcome(container.select[Warehouse].select(Region("eu", "anything")).get.code))
    out("C3 @Region(us)=" + outcome(container.select[Warehouse].select(Region("us")).get.code))
    out("C3 @Region(asia) unsatisfied=" + container.select[Warehouse].select(Region("asia")).isUnsatisfied)
    out("C3 @Named default name journalOrders=" + container.select[OrderRepository].select(Named("journalOrders")).isResolvable)
    out("C3 @Qualifiers.Any PaymentGateway count=" + container.select[PaymentGateway].select(Qualifiers.Any()).iterator.size)

    // check 4, 5, 7, 8: a @Singleton with constructor, field, initializer injection and a disposed producer
    val service = container.select[OrderService].get
    drain()
    out("C8 same OrderService instance=" + (service eq container.select[OrderService].get))
    out("C4 secondary @Inject constructor=" + outcome(container.select[TwoConstructors].get.origin))

    // check 9: events
    out("C9 place=" + service.place(UUID.fromString("00000000-0000-0000-0000-000000000007"), 7))
    drain()
    container.beanManager.getEvent.select[String].fire("late")
    drain()
    val async = Ap0Platform.firing(service.fireAsync(OrderPlaced(UUID.fromString("00000000-0000-0000-0000-000000000008"), 8, "async")))
    Ap0Platform.continueWith(async) { result =>
      result match
        case Failure(e: ObserverException) => out("C9 async failed with ObserverException, suppressed=" + e.getSuppressed.length)
        case other                         => out("C9 async unexpected " + other)
      drain()
      afterAsync(container)
      done()
    }

  /** The checks after check 9's asynchronous event. */
  private def afterAsync(container: SeContainer): Unit =
    // check 6: Instance
    val orders = container.select[OrderRepository]
    out("C6 OrderRepository ambiguous=" + orders.isAmbiguous + " unsatisfied=" + orders.isUnsatisfied)
    out("C6 iteration=" + orders.iterator.map(_.getClass.getSimpleName).toSeq.sorted.mkString(","))
    drain()
    val handles = orders.handles.toSeq.sortBy(_.bean.beanClass.name)
    out("C6 handles=" + handles.map(_.bean.beanClass.name).mkString(","))
    handles.head.get.save("via handle")
    handles.head.close()
    drain()
    val audit = container.select[AuditLog].get
    drain()
    container.destroy(audit)
    drain()
    out("C6 get on ambiguous=" + outcome(orders.get))

    // check 10: alternatives
    out("C10 PaymentGateway=" + outcome(container.select[PaymentGateway].get.charge(1)))
    out("C10 Notifier with two alternatives of priority 5 ambiguous=" + container.select[Notifier].isAmbiguous)

    // check 13: the extension and its synthetic bean
    out("C13 synthetic Greeter=" + outcome(container.select[Greeter].select(Named("greeter")).get.greeting))
    out("C13 events " + container.beanManager.getExtension[Ap0Extension].events.mkString(", "))
    out("C13 CDI.current is this container=" + (CDI.current.beanManager eq container.beanManager))

    // check 1: what is not a bean
    for (name, tpe) <- Seq(
        "Ignored (@Vetoed)"                      -> Reflection.typeOf[Ignored],
        "VetoedByExtension"                      -> Reflection.typeOf[VetoedByExtension],
        "ImplementsScopedTrait (scope via trait)" -> Reflection.typeOf[ImplementsScopedTrait]
      )
    do out("C1 not a bean: " + name + " " + container.beanManager.getBeans(tpe, Qualifiers.Any()).isEmpty)
