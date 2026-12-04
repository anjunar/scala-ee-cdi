package com.anjunar.scalaee.cdi.tests.testkit

import java.util.concurrent.atomic.AtomicInteger

import scala.annotation.StaticAnnotation

import com.anjunar.scalaee.annotation.Priority
import com.anjunar.scalaee.cdi.context.{Dependent, RequestScoped, SessionScoped}
import com.anjunar.scalaee.cdi.inject.{Alternative, Qualifier, Singleton}

// The fixtures of TestKitSuite (18.7 M2): an application with a service, its repository, an alternative selected only
// by tests, an alternative enabled by priority, and a clock; a request-scoped and a session-scoped bean.

/** A qualifier of the tests: `@Named` alone would leave a bean `@Default` (S §2.3.1). */
@Qualifier final class Backup extends StaticAnnotation

trait Orders:
  def total: Int

trait Clock:
  def now: Long

@Dependent class JpaOrders extends Orders:
  def total: Int = 100

@Alternative @Dependent class InMemoryOrders extends Orders:
  def total: Int = 7

@Alternative @Priority(10) @Dependent class StagingOrders extends Orders:
  def total: Int = 50

@Singleton class SystemClock extends Clock:
  def now: Long = 1L

final class FixedClock(at: Long) extends Clock:
  def now: Long = at

final class FixedOrders(n: Int) extends Orders:
  def total: Int = n

@Dependent class OrderService(orders: Orders, clock: Clock):
  def report: String = orders.total.toString + "@" + clock.now

trait Ticket:
  def serial: Int

object Tickets:
  val next = new AtomicInteger(0)

@RequestScoped class RequestTicket extends Ticket:
  private val n   = Tickets.next.incrementAndGet()
  def serial: Int = n

trait Tally:
  def add(n: Int): Unit
  def sum: Int

@SessionScoped class SessionTally extends Tally:
  private val total      = new AtomicInteger(0)
  def add(n: Int): Unit  = { val _ = total.addAndGet(n) }
  def sum: Int           = total.get
