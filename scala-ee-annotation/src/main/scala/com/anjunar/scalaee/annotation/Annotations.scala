package com.anjunar.scalaee.annotation

import scala.annotation.StaticAnnotation

import com.anjunar.scalaee.reflection.annotation.{notInherited, reflect}

// The family's counterpart of Jakarta Annotations (architecture document 11.2, Q-C12): the annotations that CDI and
// later Scala EE modules (REST, validation) share. Each is a framework annotation for Reflection (`@reflect`: the
// generator enforces the argument subset of Refl. 8.6) and is `@notInherited`: an overriding method that does not carry
// it again is not a callback, as in Jakarta Interceptors 2.2 §2.4, and Reflection's effective view agrees (4.8).

/** The priority of an alternative, interceptor, decorator or observer (Jakarta Annotations' `Priority`). Smaller values
  * come first; CDI's ranges are the constants of `com.anjunar.scalaee.cdi.interceptor.Interceptor.Priority`.
  *
  * {{{
  * @Alternative @Priority(100) @Dependent
  * class FastGateway extends PaymentGateway
  * }}}
  */
@reflect @notInherited
final class Priority(val value: Int) extends StaticAnnotation

/** Marks the method called after injection and before the instance is used (Jakarta Annotations' `PostConstruct`). At
  * most one per class; it takes no parameters and returns `Unit`.
  */
@reflect @notInherited
final class PostConstruct extends StaticAnnotation

/** Marks the method called before the instance is destroyed (Jakarta Annotations' `PreDestroy`). At most one per class;
  * it takes no parameters and returns `Unit`.
  */
@reflect @notInherited
final class PreDestroy extends StaticAnnotation
