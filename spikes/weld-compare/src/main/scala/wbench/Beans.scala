package wbench

import jakarta.annotation.Priority
import jakarta.enterprise.context.{ApplicationScoped, Dependent, RequestScoped}
import jakarta.interceptor.{AroundInvoke, Interceptor, InvocationContext}

// The beans of ap0/bench (bench/Beans.scala of the main build) in the forms Weld has: Weld's client proxy and its
// intercepted subclass are generated subclasses of the bean class. The trait forms of ap0/bench (3, 7, 8: a client
// proxy over a trait, the delegating interception proxy) have no Weld counterpart: Weld cannot proxy a final class.

/** The baseline: no container. */
class PlainAdder:
  def add(a: Int, b: Int): Int = a + b

/** Client proxy, no interceptor. */
@ApplicationScoped class AppAdder:
  def add(a: Int, b: Int): Int = a + b

/** Client proxy of a request-scoped bean: the context lookup on the calling thread. */
@RequestScoped class RequestAdder:
  def add(a: Int, b: Int): Int = a + b

// Interceptor.Priority.APPLICATION is 2000.
@Interceptor @Two @Priority(2000)
class FirstPass:
  @AroundInvoke def around(ctx: InvocationContext): AnyRef = ctx.proceed()

@Interceptor @Two @Priority(2010)
class SecondPass:
  @AroundInvoke def around(ctx: InvocationContext): AnyRef = ctx.proceed()

/** Weld's intercepted subclass, referenced directly, two interceptors. */
@Two @Dependent class InterceptedAdder:
  def add(a: Int, b: Int): Int = a + b

/** Client proxy of an intercepted subclass, two interceptors. */
@Two @ApplicationScoped class AppInterceptedAdder:
  def add(a: Int, b: Int): Int = a + b
