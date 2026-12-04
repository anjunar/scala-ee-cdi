package com.anjunar.scalaee.cdi.tests

import scala.util.Try

import com.anjunar.scalaee.cdi.testkit.CdiTestKit
import com.anjunar.scalaee.cdi.tests.testkit.*
import com.anjunar.scalaee.reflection.Reflection

/** The checks of `scala-ee-cdi-testkit` (architecture document 12.1, 18.7 M2): one line per check,
  * `K <rule> ok|FAIL: <observed>`, on the JVM and in the native image of the test program.
  */
object TestKitSuite:

  private def attempt(body: => Any): String = Try(body).fold(e => e.getClass.getSimpleName, String.valueOf)

  def run(): Seq[(Boolean, String)] =
    val results = Vector.newBuilder[(Boolean, String)]
    def check(rule: String, observed: Any, expected: Any): Unit =
      val ok = observed == expected
      results += ((ok, "K " + (if ok then "ok" else "FAIL") + " " + rule + ": " + observed + (if ok then "" else " (expected " + expected + ")")))

    val service = Reflection.of[OrderService]
    val jpa     = Reflection.of[JpaOrders]
    val memory  = Reflection.of[InMemoryOrders]
    val staging = Reflection.of[StagingOrders]
    val clock   = Reflection.of[SystemClock]

    check(
      "CdiTestKit.of deploys exactly the classes given",
      CdiTestKit.of(service, jpa, clock).run(c => (c.select[OrderService].get.report, c.beanManager.getBeans(Reflection.typeOf[Orders]).size)),
      ("100@1", 1)
    )

    val all = CdiTestKit.of(service, jpa, memory, staging, clock)
    check(
      "an alternative selected for one container wins over the application's beans and its @Priority alternatives, there only",
      (
        all.run(_.select[OrderService].get.report),
        all.alternatives(memory).run(_.select[OrderService].get.report),
        all.run(_.select[OrderService].get.report)
      ),
      ("50@1", "7@1", "50@1")
    )

    check(
      "a mock replaces the beans of its type and qualifiers, also over a selected alternative; a qualified mock leaves @Default alone",
      (
        all.mock[Clock](FixedClock(42)).run(_.select[OrderService].get.report),
        all.alternatives(memory).mock[Orders](FixedOrders(3)).run(_.select[OrderService].get.report),
        all.mock[Orders](FixedOrders(9), Backup()).run(c => (c.select[OrderService].get.report, c.select[Orders].select(Backup()).get.total))
      ),
      ("50@42", "3@1", ("50@1", 9))
    )

    check(
      "selecting a class that is not an alternative fails before the test runs",
      attempt(all.alternatives(jpa).run(_ => "ran")),
      "IllegalArgumentException"
    )

    check(
      "inRequest and inSession activate the request and the session context for the test's body",
      CdiTestKit.of(Reflection.of[RequestTicket], Reflection.of[SessionTally]).run { c =>
        (
          attempt(c.select[Ticket].get.serial),
          c.inRequest((c.select[Ticket].get.serial, c.select[Ticket].get.serial)),
          c.inSession { c.select[Tally].get.add(2); c.select[Tally].get.add(3); c.select[Tally].get.sum },
          attempt(c.select[Tally].get.sum)
        )
      },
      ("ContextNotActiveException", (1, 1), 5, "ContextNotActiveException")
    )

    results.result()
