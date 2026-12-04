package bench

import scala.annotation.StaticAnnotation

import com.anjunar.scalaee.annotation.Priority
import com.anjunar.scalaee.cdi.context.{ApplicationScoped, Dependent, RequestScoped}
import com.anjunar.scalaee.cdi.interceptor.{AroundInvoke, Interceptor, InterceptorBinding, InvocationContext}

// The beans of the per-call measurement of phase C2 M4 (architecture document 18.2, 18.5): one method `add` behind every
// form a call can take: a plain instance, client proxies (class proxy S5, trait proxy, a request-scoped one with its
// context lookup), the intercepted subclass (S4) and the delegating interception proxy, without and with two
// interceptors that only proceed.

trait Adder:
  def add(a: Int, b: Int): Int

/** The baseline: no container. */
class PlainAdder extends Adder:
  def add(a: Int, b: Int): Int = a + b

/** Client proxy: its own class proxy (S5), no interceptor. */
@ApplicationScoped class AppAdder:
  def add(a: Int, b: Int): Int = a + b

/** Client proxy over its trait, no interceptor. */
@ApplicationScoped final class AppTraitAdder extends Adder:
  def add(a: Int, b: Int): Int = a + b

/** Client proxy (S5) of a request-scoped bean: the context lookup on the calling thread. */
@RequestScoped class RequestAdder:
  def add(a: Int, b: Int): Int = a + b

@InterceptorBinding final class Two extends StaticAnnotation

@Interceptor @Two @Priority(Interceptor.Priority.Application)
class FirstPass:
  @AroundInvoke def around(ctx: InvocationContext): Any = ctx.proceed()

@Interceptor @Two @Priority(Interceptor.Priority.Application + 10)
class SecondPass:
  @AroundInvoke def around(ctx: InvocationContext): Any = ctx.proceed()

/** The intercepted subclass (S4), referenced directly, two interceptors. */
@Two @Dependent class InterceptedAdder:
  def add(a: Int, b: Int): Int = a + b

/** Client proxy (S5) of an S4 instance, two interceptors. */
@Two @ApplicationScoped class AppInterceptedAdder:
  def add(a: Int, b: Int): Int = a + b

/** The delegating interception proxy over the trait, referenced directly, two interceptors. */
@Two @Dependent final class DelegatedAdder extends Adder:
  def add(a: Int, b: Int): Int = a + b

/** Client proxy over the trait of a delegating interception proxy (two hops), two interceptors. */
@Two @ApplicationScoped final class AppDelegatedAdder extends Adder:
  def add(a: Int, b: Int): Int = a + b
