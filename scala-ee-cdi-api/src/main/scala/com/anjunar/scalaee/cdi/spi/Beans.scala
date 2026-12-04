package com.anjunar.scalaee.cdi.spi

import com.anjunar.scalaee.cdi.interceptor.InvocationContext
import com.anjunar.scalaee.reflection.{AnnotatedElement, Annotation, ClassDescriptor, Member, SymbolId, Type}

// The bean metadata of jakarta.enterprise.inject.spi and jakarta.enterprise.context.spi in Scala types (architecture
// document 11.1, 11.3): Reflection's `Type`, `Annotation`, `Member` and `ClassDescriptor` instead of `java.lang.reflect`,
// `Option` instead of `null`, Scala collections.

/** Creates and destroys contextual instances (S §6.1). */
trait Contextual[T]:
  def create(context: CreationalContext[T]): T
  def destroy(instance: T, context: CreationalContext[T]): Unit

/** The dependent objects of one contextual instance (S §6.1, 6.8). Incomplete instances (`push`) are not needed: a cycle
  * is legal only through a client proxy, which creates nothing when it is injected (6.9).
  */
trait CreationalContext[T]:

  /** Destroys every dependent object of the instance. */
  def release(): Unit

/** The attributes of a bean (S §11.1.1). */
trait BeanAttributes[T]:

  /** The bean types (4.2). */
  def types: Set[Type]

  /** The qualifiers, `@Qualifiers.Any` and `@Default` included where they apply (4.3). */
  def qualifiers: Set[Annotation]

  /** The scope annotation class. */
  def scope: SymbolId

  def name: Option[String]

  /** The stereotype annotation classes, transitively. */
  def stereotypes: Set[SymbolId]

  def isAlternative: Boolean

/** A bean (S §11.1.1). */
trait Bean[T] extends Contextual[T], BeanAttributes[T]:

  /** The class that declares the bean: the managed bean's class, the producer's declaring class, an extension's class
    * for a synthetic bean.
    */
  def beanClass: ClassDescriptor[?]

  def injectionPoints: Set[InjectionPoint]

/** An injection point (S §11.1.6, 6.6). Without an injection point (`SeContainer.select`, `CDI.current`, a `@Dependent`
  * bean instantiated to receive an observer call) `bean`, `member` and `annotated` are empty.
  */
trait InjectionPoint:

  /** The required type. */
  def tpe: Type

  def qualifiers: Set[Annotation]

  /** The bean that declares the injection point. */
  def bean: Option[Bean[?]]

  /** The constructor, method or property: Reflection's member, never `java.lang.reflect.Member`. */
  def member: Option[Member]

  /** The parameter or property that is injected. */
  def annotated: Option[AnnotatedElement]

  def isDelegate: Boolean

/** A context of one scope (S §6.2). */
trait Context:

  /** The scope annotation class. */
  def scope: SymbolId

  /** The instance of `contextual`, created through `creationalContext` if there is none.
    * @throws com.anjunar.scalaee.cdi.context.ContextNotActiveException if the context is not active
    */
  def get[T](contextual: Contextual[T], creationalContext: CreationalContext[T]): T

  /** The existing instance of `contextual`, if any.
    * @throws com.anjunar.scalaee.cdi.context.ContextNotActiveException if the context is not active
    */
  def get[T](contextual: Contextual[T]): Option[T]

  def isActive: Boolean

/** A context whose instances can be destroyed one by one (S §6.2). */
trait AlterableContext extends Context:
  def destroy(contextual: Contextual[?]): Unit

/** What an observer method can learn about the event it receives (S §9.4.3). */
trait EventMetadata:

  /** The event qualifiers, `@Qualifiers.Any` included. */
  def qualifiers: Set[Annotation]

  /** The injection point of the `Event` that fired it, if any. */
  def injectionPoint: Option[InjectionPoint]

  /** The type the event was fired with. */
  def tpe: Type

/** The metadata of an enabled interceptor (S §23.1.2): what `BeanManager.resolveInterceptors` returns, and what an
  * interceptor receives as `Interceptor[T]` with `@Default` (S §5.5.8), `T` its class. Named as Jakarta's
  * `jakarta.enterprise.inject.spi.Interceptor`, as the annotation `cdi.interceptor.Interceptor` is as
  * `jakarta.interceptor.Interceptor`.
  */
trait Interceptor[T] extends Bean[T]:

  /** The interceptor bindings the interceptor declares, through stereotypes included. */
  def interceptorBindings: Set[Annotation]

  /** Whether the interceptor has an interceptor method of this kind. */
  def intercepts(kind: InterceptionType): Boolean

  /** Calls the interceptor method of this kind on an instance of the interceptor, with `context` as its
    * `InvocationContext`, and returns its result.
    * @throws IllegalArgumentException if the interceptor has no interceptor method of this kind
    */
  def intercept(kind: InterceptionType, instance: T, context: InvocationContext): Any

/** The metadata of an enabled decorator (S §23.1.1): what `BeanManager.resolveDecorators` returns, and what a
  * decorator receives as `Decorator[T]` with `@Default` (S §5.5.8), `T` its class.
  */
trait Decorator[T] extends Bean[T]:

  /** The decorated types: the decorator's bean types that are traits (S §20.1, 9.4). */
  def decoratedTypes: Set[Type]

  /** The type of the delegate injection point. */
  def delegateType: Type

  /** The qualifiers of the delegate injection point. */
  def delegateQualifiers: Set[Annotation]
