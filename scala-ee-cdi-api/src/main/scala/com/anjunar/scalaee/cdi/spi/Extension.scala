package com.anjunar.scalaee.cdi.spi

import scala.annotation.StaticAnnotation

import com.anjunar.scalaee.cdi.inject.Instance
import com.anjunar.scalaee.reflection.{Annotation, ClassDescriptor, Type, TypeToken}

// Portable extensions (architecture document 10, ADR-C15), the AP0 subset of S ch. 23 and §24.2: the lifecycle events
// and operations the AP0 extension uses. Build compatible extensions are not supported (Q-C7).

/** A portable extension: a described class or object that implements this trait, found as
  * `registry.subtypesOf[Extension]` (10.1); no `META-INF/services` registration. One instance per container. Its
  * methods with an `@Observes` parameter of a lifecycle event type observe the bootstrap. Extensions also run in the
  * build-time validation, so they must not depend on anything but the class path and the system properties the build
  * passes.
  */
trait Extension

/** The view of a class that extensions read (S §11.4, 10.2): a Reflection descriptor plus the annotations extensions
  * added or removed.
  */
trait AnnotatedType[X]:
  def descriptor: ClassDescriptor[X]
  def baseType: Type
  def typeClosure: Set[Type]
  def annotations: Seq[Annotation]
  def isAnnotationPresent[A](using TypeToken[A]): Boolean

/** First event of the bootstrap (S §11.5.1). */
trait BeforeBeanDiscovery

/** Fired for every discovered type before it is read as a bean (S §11.5.6). */
trait ProcessAnnotatedType[X]:
  def annotatedType: AnnotatedType[X]

  /** The type is not considered further: no bean, no observer, no producer. */
  def veto(): Unit

/** Fired after type discovery (S §11.5.2). */
trait AfterTypeDiscovery

/** Fired for every bean, synthetic beans included, before validation (S §11.5.11). */
trait ProcessBean[X]:
  def bean: Bean[X]
  def addDefinitionError(t: Throwable): Unit

/** Fired after all beans are discovered (S §11.5.3). */
trait AfterBeanDiscovery:

  /** A synthetic bean, configured through the returned configurator (S §11.5.3, 10.3). */
  def addBean[T](): BeanConfigurator[T]

  def addDefinitionError(t: Throwable): Unit

/** Fired after validation, before any instance is used (S §11.5.4). */
trait AfterDeploymentValidation:
  def addDeploymentProblem(t: Throwable): Unit

/** Fired when the container shuts down, after every context is destroyed (S §11.5.5). */
trait BeforeShutdown

/** Configures a synthetic bean (S §11.5.3.1, 10.3). The callbacks are Scala functions, because extensions run in the
  * same process as the deployment, at run time and in the validation run.
  */
trait BeanConfigurator[T]:

  /** The bean class; by default the extension's class. */
  def beanClass(descriptor: ClassDescriptor[?]): BeanConfigurator[T]

  def addType(tpe: Type): BeanConfigurator[T]

  def addTypes(types: Type*): BeanConfigurator[T]

  /** Replaces the bean types. */
  def types(types: Type*): BeanConfigurator[T]

  def addQualifier(qualifier: StaticAnnotation): BeanConfigurator[T]

  /** Replaces the qualifiers. */
  def qualifiers(qualifiers: StaticAnnotation*): BeanConfigurator[T]

  /** The scope, by its annotation class: `.scope[Singleton]`; `@Dependent` by default. */
  def scope[S <: StaticAnnotation](using TypeToken[S]): BeanConfigurator[T]

  def name(name: String): BeanConfigurator[T]

  def alternative(value: Boolean): BeanConfigurator[T]

  def priority(priority: Int): BeanConfigurator[T]

  /** Creates the instance. */
  def createWith[U <: T](callback: CreationalContext[U] => U): BeanConfigurator[U]

  /** Creates the instance from other beans. */
  def produceWith[U <: T](callback: Instance[Any] => U): BeanConfigurator[U]

  def destroyWith(callback: (T, CreationalContext[T]) => Unit): BeanConfigurator[T]
