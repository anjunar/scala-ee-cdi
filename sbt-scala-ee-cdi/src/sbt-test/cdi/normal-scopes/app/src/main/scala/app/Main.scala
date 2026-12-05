package app

import java.nio.file.{Files, Path}

import com.anjunar.scalaee.cdi.context.{RequestContextController, RequestScoped}
import com.anjunar.scalaee.cdi.inject.Singleton
import com.anjunar.scalaee.cdi.se.SeContainerInitializer
import lib.{Clock, Pricer, Timed}

trait Audit:
  def entries: Int

/** Inert construction, public members `def`s: its client proxy is its own class proxy. */
@RequestScoped class Stats:
  private val calls = java.util.concurrent.atomic.AtomicInteger()
  def call(): Int   = calls.incrementAndGet()

/** Intercepted by the library's interceptor: Reflection's intercepted subclass (S4) generated in this module. */
@Timed @Singleton class Billing:
  def total(n: Int): String = "total " + n

/** Decorated by the library's decorator through a delegating proxy over [lib.Pricer] (9.4). */
@Singleton class ListPricer extends Pricer:
  def price(n: Int): Int = n * 10

/** Request-scoped, its superclass of the library (RR-29): its client proxy is its own class proxy, generated here. */
@RequestScoped class Account extends lib.Ledger:
  def entry(n: Int): String = label() + " " + n

/** Intercepted by its subclass, generated here over a superclass of the library (RR-29): the inherited method is
  * intercepted too, and so is the call of it through `this` (Q-C15).
  */
@Timed @Singleton class AuditedLedger extends lib.Ledger:
  def audit(): String = "audit " + label()

@Singleton class Report(clock: Clock, stats: Stats, billing: Billing, pricer: Pricer, account: Account, audited: AuditedLedger):
  def text: String =
    "now=" + clock.now + " calls=" + stats.call() + "," + stats.call() + " " + billing.total(3) + " price " + pricer.price(2) +
      " " + account.entry(1) + " " + audited.audit()

object Main:
  def main(args: Array[String]): Unit =
    val container = SeContainerInitializer().initialize()
    try
      val controller = container.select[RequestContextController].get
      val _          = controller.activate()
      try Files.writeString(Path.of(args(0)), container.select[Report].get.text)
      finally controller.deactivate()
    finally container.close()
