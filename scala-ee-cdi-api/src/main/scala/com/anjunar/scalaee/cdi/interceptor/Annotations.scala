package com.anjunar.scalaee.cdi.interceptor

import scala.annotation.StaticAnnotation

import com.anjunar.scalaee.reflection.annotation.{notInherited, reflect}

// jakarta.interceptor in Scala types (architecture document 9, 11.2), the part AP0 needs: `@Nonbinding` for qualifier
// members and the priority constants. Interceptors themselves are phase C1 (lifecycle, @AroundConstruct) and C2
// (@AroundInvoke, which needs Reflection phase 5); AP0 reports an `@Interceptor` class as not supported yet.

/** Marks an interceptor class (Interceptors 2.2 §2.1); enabled by `@Priority` (9.1). Bean-defining (S §2.5.1). */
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

/** Marks an annotation class as an interceptor binding (Interceptors 2.2 §3). */
@reflect @notInherited
final class InterceptorBinding extends StaticAnnotation

/** A member of a qualifier or interceptor binding that is ignored when instances are compared (S §5.2.6, §8.4). */
@reflect @notInherited
final class Nonbinding extends StaticAnnotation
