package injectvar

import com.anjunar.scalaee.cdi.context.ApplicationScoped
import com.anjunar.scalaee.cdi.inject.{Inject, Singleton}

@Singleton class Clock:
  def now: Long = 42

/** A concrete public var rules the class proxy out (F-AS20, 7.2): no proxy can stand for it. */
@ApplicationScoped class Orders:
  @Inject var clock: Clock = scala.compiletime.uninitialized
  def count(): String = "orders at " + clock.now

/** Injects Orders through its class, which its client proxy cannot be: C205. */
@Singleton class Front(val orders: Orders)
