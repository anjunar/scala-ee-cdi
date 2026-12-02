package com.anjunar.scalaee.cdi.context

import scala.annotation.StaticAnnotation

import com.anjunar.scalaee.cdi.inject.{Inherited, Scope}
import com.anjunar.scalaee.reflection.annotation.{notInherited, reflect}

// The scopes of jakarta.enterprise.context (architecture document 4.4, 11.2). `@Dependent` and the normal scopes carry
// CDI's `@Inherited`, as in the CDI API, and therefore not Reflection's `@notInherited`: the container reads them along
// the superclass chain and ignores them on traits (4.8).

/** Marks an annotation class as a normal scope (S §2.4); normal-scoped beans are injected through a client proxy over
  * their traits (7.2, phase C2). Without `passivating` (11.4).
  */
@reflect @notInherited
final class NormalScope extends StaticAnnotation

/** The default scope: a new instance per injection point, owned by the bean it is injected into (S §2.4.1, 6.8). */
@reflect @Scope @Inherited
final class Dependent extends StaticAnnotation

/** One instance per container behind a client proxy (S §2.4.1). Needs Reflection phase 5: phase C2. */
@reflect @NormalScope @Inherited
final class ApplicationScoped extends StaticAnnotation

/** One instance per request context activation behind a client proxy (S §2.4.1). Needs Reflection phase 5: phase C2. */
@reflect @NormalScope @Inherited
final class RequestScoped extends StaticAnnotation

/** A problem with a context (S §6.2). */
class ContextException(message: String) extends RuntimeException(message)

/** The context of a scope is not active on the calling thread (S §6.2). */
final class ContextNotActiveException(message: String) extends ContextException(message)
