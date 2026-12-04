package com.anjunar.scalaee.cdi.interceptor

import scala.annotation.StaticAnnotation

import com.anjunar.scalaee.reflection.{Annotation, Constructor, Member}
import com.anjunar.scalaee.reflection.annotation.{notInherited, proxied, reflect}

// jakarta.interceptor in Scala types (architecture document 9, 11.2, 11.3). @AroundConstruct, @PostConstruct and
// @PreDestroy run around a bean's creation and destruction, and @AroundInvoke around the business methods the container
// calls itself (producers, disposers, observers), without a proxy (9.3); since phase C2 also around the business methods
// application code calls, through the intercepted subclass or the delegating proxy Reflection generates (9.1, 9.2).

/** Marks an interceptor class (Interceptors 2.2 §2.1); enabled by `@Priority` (9.1). Bean-defining (S §2.5.1).
  *
  * {{{
  * @Interceptor @Logged @Priority(Interceptor.Priority.Application)
  * class LoggingInterceptor(log: Logger):
  *   @AroundInvoke def around(ctx: InvocationContext): Any =
  *     log.info("enter " + ctx.member.map(_.name).getOrElse("?"))
  *     ctx.proceed()
  * }}}
  */
@reflect @notInherited
final class Interceptor extends StaticAnnotation

object Interceptor:

  /** The priority ranges of Interceptors 2.2 §5.2.1, smaller first; also the default priority of observers
    * (`Application + 500`, S §9.5.2). `final val`s, so that `@Priority(Interceptor.Priority.Application + 10)` folds
    * to a literal in the annotation argument (11.1).
    */
  object Priority:
    final val PlatformBefore = 0
    final val LibraryBefore  = 1000
    final val Application    = 2000
    final val LibraryAfter   = 3000
    final val PlatformAfter  = 4000

/** Marks an annotation class as an interceptor binding (Interceptors 2.2 §3). Through it every class that carries a
  * binding, on the class or on a member, also through a stereotype, requests its interception proxy at build time: the
  * intercepted subclass (Reflection's S4) where the class can be extended, else a delegating proxy over its traits
  * (9.1, 12.3). `optional`: a class Reflection cannot proxy gets an info, not an error; the container reports C125 only
  * when one of its business methods needs an interceptor.
  */
@reflect @notInherited @proxied(optional = true)
final class InterceptorBinding extends StaticAnnotation

/** A member of a qualifier or interceptor binding that is ignored when instances are compared (S §5.2.6, §8.4). */
@reflect @notInherited
final class Nonbinding extends StaticAnnotation

/** Marks the method of an interceptor class that interposes on business methods (Interceptors 2.2 §2.5): one parameter
  * of type [[InvocationContext]], result `Any`.
  */
@reflect @notInherited
final class AroundInvoke extends StaticAnnotation

/** Marks the method of an interceptor class that interposes on the construction of the target (Interceptors 2.2 §2.4):
  * one parameter of type [[InvocationContext]]; `proceed()` creates the target and returns it.
  */
@reflect @notInherited
final class AroundConstruct extends StaticAnnotation

/** The context of an interception (Interceptors 2.2 §2.4, 11.3), in Scala types. Each interceptor gets its own context
  * object; `proceed` passes on to the next interceptor, the last calls the target.
  */
trait InvocationContext:

  /** The target instance; `None` in `@AroundConstruct` before `proceed()`. */
  def target: Option[Any]

  /** The intercepted method or property: Reflection's member, never `java.lang.reflect.Method`. `None` for
    * `@AroundConstruct`, and for a lifecycle callback when the target class declares no callback method.
    */
  def member: Option[Member]

  /** The constructor, in `@AroundConstruct` only. */
  def constructor: Option[Constructor[?]]

  /** The arguments of the call: the constructor's for `@AroundConstruct`, empty for lifecycle callbacks. */
  def parameters: Seq[Any]

  /** Proceeds with the current arguments. */
  def proceed(): Any

  /** Proceeds with other arguments (Jakarta's `setParameters` followed by `proceed`): their number and run-time classes
    * are checked by Reflection's dispatcher when the target is called.
    */
  def proceedWith(parameters: Seq[Any]): Any

  /** Data shared by the interceptors of one call. */
  def contextData: scala.collection.concurrent.Map[String, Any]

  /** The interceptor bindings of the intercepted method and class (Interceptors 2.2 §2.4, CDI 4.0). */
  def interceptorBindings: Set[Annotation]
