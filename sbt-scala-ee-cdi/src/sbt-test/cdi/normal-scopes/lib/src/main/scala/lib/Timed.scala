package lib

import com.anjunar.scalaee.annotation.Priority
import com.anjunar.scalaee.cdi.interceptor.{AroundInvoke, Interceptor, InterceptorBinding, InvocationContext}

/** An interceptor binding of this library: a class of another module that carries it requests its intercepted
  * subclass there, through `@InterceptorBinding`'s request (architecture document 9.1, 12.3).
  */
@InterceptorBinding final class Timed extends scala.annotation.StaticAnnotation

@Interceptor @Timed @Priority(Interceptor.Priority.Application)
class TimedInterceptor:
  @AroundInvoke def around(ctx: InvocationContext): Any = "[timed " + ctx.member.map(_.name).getOrElse("-") + "] " + ctx.proceed()
