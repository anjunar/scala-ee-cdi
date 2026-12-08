package hidden

import com.anjunar.scalaee.cdi.inject.{Inject, Singleton}

@Singleton class Clock:
  def now: Long = 42

/** A private member of a class without `derives PrivateAccess` is not described (Reflection's ADR-027): the container
  * would never see the @Inject and leave the field unset. Reflection warns (R117), cdiValidate fails (C134, F-AS23).
  */
@Singleton class Orders:
  @Inject private var clock: Clock = scala.compiletime.uninitialized
  def count(): String = "orders at " + clock.now
