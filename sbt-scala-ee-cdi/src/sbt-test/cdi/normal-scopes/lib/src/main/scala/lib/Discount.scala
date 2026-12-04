package lib

import com.anjunar.scalaee.annotation.Priority
import com.anjunar.scalaee.cdi.decorator.{Decorator, Delegate}
import com.anjunar.scalaee.cdi.interceptor.Interceptor

trait Pricer:
  def price(n: Int): Int

/** A decorator of this library: its `@Delegate` registers the shape [Pricer] here, over which a bean of another module
  * that requests no proxy of its own is decorated (architecture document 9.4).
  */
@Decorator @Priority(Interceptor.Priority.Application)
final class Discount(@Delegate pricer: Pricer) extends Pricer:
  def price(n: Int): Int = pricer.price(n) - 1
