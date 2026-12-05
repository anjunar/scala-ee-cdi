package com.anjunar.scalaee.cdi.inject

import scala.annotation.StaticAnnotation

import com.anjunar.scalaee.reflection.annotation.{notInherited, proxiedConstructor, reflect}

// The annotations of jakarta.inject (JSR 330) and jakarta.enterprise.inject in one package (architecture document 11.2,
// ADR-C11). Every class carries Reflection's `@reflect` (the argument subset is enforced at build time, 12.3).
//
// Inheritance (4.8, ADR-C06): an annotation that CDI does not mark `@Inherited` carries Reflection's `@notInherited`, so
// that Reflection's effective view and its index queries agree with CDI: never inherited from a superclass, a trait or
// an overridden member. The scopes that CDI marks `@Inherited` (`@Dependent` and the normal scopes) do not; the container
// applies CDI's superclass-only rule to them itself.

// ---- meta-annotations, written on annotation classes ------------------------------------------------------------------

/** Marks an annotation class as a qualifier (S §2.3). */
@reflect @notInherited
final class Qualifier extends StaticAnnotation

/** Marks an annotation class as a pseudo-scope (S §2.4); every scope annotation is bean-defining (4.4, ADR-C04). */
@reflect @notInherited
final class Scope extends StaticAnnotation

/** Marks an annotation class as a stereotype (S §2.8). */
@reflect @notInherited
final class Stereotype extends StaticAnnotation

/** CDI's own `@Inherited` (4.8): a scope, qualifier, stereotype or interceptor binding whose annotation class carries it
  * is inherited from superclasses, never from traits (S §4.1). Scala annotation classes cannot carry
  * `java.lang.annotation.Inherited`.
  */
@reflect @notInherited
final class Inherited extends StaticAnnotation

// ---- scopes and bean definition ---------------------------------------------------------------------------------------

/** One instance per container, injected directly, without a proxy (7.1). Bean-defining, unlike JSR 330's `@Singleton`
  * in CDI (4.4, ADR-C04); on a Scala `object` it makes the object a bean.
  */
@reflect @notInherited @Scope
final class Singleton extends StaticAnnotation

/** Marks the bean constructor (a secondary one; the primary constructor needs none, ADR-C16), an injected `var`, or an
  * initializer method (S §3.5 to §3.7).
  *
  * Through Reflection's `@proxiedConstructor` the class proxies Reflection generates at build time construct through the
  * constructor that carries it, as the container does: a bean whose bean constructor is a secondary one is intercepted
  * by its subclass too (9.1, RR-28).
  */
@reflect @notInherited @proxiedConstructor
final class Inject extends StaticAnnotation

/** Marks a producer method or property (S §3.2, §3.3, 6.7). A `given` is a bean only with it (Q-C8). */
@reflect @notInherited
final class Produces extends StaticAnnotation

/** Marks the disposed parameter of a disposer method (S §3.4). */
@reflect @notInherited
final class Disposes extends StaticAnnotation

/** A dependent instance injected into a constructor or initializer parameter that carries it is destroyed when the call
  * returns (S §6.4.2).
  */
@reflect @notInherited
final class TransientReference extends StaticAnnotation

/** Marks an alternative (S §2.7); selected by `@Priority` only (4.6). */
@reflect @notInherited
final class Alternative extends StaticAnnotation

/** Restricts the bean types to the listed classes, plus `Any` and `AnyRef` (S §2.2.2, 4.2): `@Typed(classOf[A])`. */
@reflect @notInherited
final class Typed(val value: Class[?]*) extends StaticAnnotation

/** Excludes a class from discovery (S §2.12.2). */
@reflect @notInherited
final class Vetoed extends StaticAnnotation

// ---- built-in qualifiers ----------------------------------------------------------------------------------------------

/** The qualifier of a bean or injection point that declares no other (S §2.3.1). */
@reflect @notInherited @Qualifier
final class Default extends StaticAnnotation

/** Qualifies the `Bean[?]` an interceptor injects: the metadata of the bean whose instance it intercepts (S §5.5.8). */
@reflect @notInherited @Qualifier
final class Intercepted extends StaticAnnotation

/** Qualifies the `Bean[?]` a decorator injects: the metadata of the bean whose instance it decorates (S §5.5.8). */
@reflect @notInherited @Qualifier
final class Decorated extends StaticAnnotation

/** A bean name and qualifier (S §3.9); the empty value means the default name (4.7). */
@reflect @notInherited @Qualifier
final class Named(val value: String = "") extends StaticAnnotation

/** Holds the qualifier `@Any`, which at top level would shadow `scala.Any` under a wildcard import of this package
  * (Q-C5, decided: `@Qualifiers.Any`).
  */
object Qualifiers:

  /** The qualifier every bean has (S §2.3.1); written `@Qualifiers.Any`. */
  @reflect @notInherited @Qualifier
  final class Any extends StaticAnnotation
