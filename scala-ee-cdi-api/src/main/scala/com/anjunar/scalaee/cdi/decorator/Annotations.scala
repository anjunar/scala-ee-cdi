package com.anjunar.scalaee.cdi.decorator

import scala.annotation.StaticAnnotation

import com.anjunar.scalaee.reflection.annotation.{notInherited, proxiedParameter, reflect}

// jakarta.decorator in Scala types (architecture document 9.4, 11.2). A decorator is a concrete class that implements
// the traits it decorates and receives the next decorator or the bean through its `@Delegate` constructor parameter; it
// forwards what it does not decorate with `export` (ADR-C09: no abstract decorators).

/** Marks a decorator class (S §20.1); enabled by `@Priority` (S §20.2). Bean-defining (S §2.5.1). Its decorated types
  * are the traits among its bean types; it is applied to every managed bean that has a bean type its delegate accepts
  * (S §20.3.1) and the delegate's qualifiers.
  *
  * {{{
  * @Decorator @Priority(Interceptor.Priority.Application)
  * final class Shouting(@Delegate greeting: Greeting) extends Greeting:
  *   export greeting.name
  *   def greet(who: String): String = greeting.greet(who).toUpperCase
  * }}}
  */
@reflect @notInherited
final class Decorator extends StaticAnnotation

/** Marks the delegate injection point of a decorator (S §20.1.1): one parameter of its constructor, of a trait type that
  * implements every decorated type. The container injects a proxy that calls the next decorator that implements the
  * called member, or else the bean instance (S §20.4). Through `@proxiedParameter` the parameter's trait requests its
  * proxy shape at build time (RR-22).
  */
@reflect @notInherited @proxiedParameter
final class Delegate extends StaticAnnotation
