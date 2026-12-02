package com.anjunar.scalaee.cdi.runtime

import scala.annotation.StaticAnnotation
import scala.collection.mutable.ArrayBuffer

import com.anjunar.scalaee.cdi.inject.Instance
import com.anjunar.scalaee.cdi.spi.*
import com.anjunar.scalaee.reflection.{Annotation, ClassDescriptor, SymbolId, Type, TypeToken}

// The container lifecycle events of S §24.2 that AP0 fires (architecture document 10.1), and the configurator of
// synthetic beans (10.3).

private[runtime] final class AnnotatedTypeImpl[X](val descriptor: ClassDescriptor[X], val typeClosure: Set[Type], val annotations: Seq[Annotation])
    extends AnnotatedType[X]:
  def baseType: Type = descriptor.tpe
  def isAnnotationPresent[A](using token: TypeToken[A]): Boolean =
    token.tpe.classSymbol.exists(s => annotations.exists(_.annotationType == s))

private[runtime] final class ProcessAnnotatedTypeImpl[X](val annotatedType: AnnotatedType[X]) extends ProcessAnnotatedType[X]:
  @volatile var vetoed: Boolean = false
  def veto(): Unit              = vetoed = true

private[runtime] final class ProcessBeanImpl[X](val bean: Bean[X], subject: String, problems: Problems) extends ProcessBean[X]:
  def addDefinitionError(t: Throwable): Unit =
    problems.error(Codes.ExtensionDefinition, subject, "added by an extension in ProcessBean: " + Lifecycle.describe(t))

private[runtime] final class AfterBeanDiscoveryImpl(extension: ExtensionBean[?], problems: Problems, configurators: ArrayBuffer[BeanConfiguratorImpl[?]])
    extends AfterBeanDiscovery:
  def addBean[T](): BeanConfigurator[T] =
    val c = BeanConfiguratorImpl[T](extension)
    configurators.synchronized(configurators += c)
    c
  def addDefinitionError(t: Throwable): Unit =
    problems.error(Codes.ExtensionDefinition, extension.id, "added in AfterBeanDiscovery: " + Lifecycle.describe(t))

private[runtime] final class AfterDeploymentValidationImpl(extension: ExtensionBean[?], problems: Problems) extends AfterDeploymentValidation:
  def addDeploymentProblem(t: Throwable): Unit =
    problems.error(Codes.ExtensionDeployment, extension.id, "added in AfterDeploymentValidation: " + Lifecycle.describe(t))

/** Collects what an extension configures for a synthetic bean (S §11.5.3.1); the bootstrap builds the bean from it after
  * `AfterBeanDiscovery`.
  */
private[runtime] final class BeanConfiguratorImpl[T](val extension: ExtensionBean[?]) extends BeanConfigurator[T]:

  @volatile var beanClassValue: ClassDescriptor[?]                                       = extension.descriptor
  @volatile var typeValues: Vector[Type]                                                 = Vector.empty
  @volatile var qualifierValues: Vector[StaticAnnotation]                                = Vector.empty
  @volatile var scopeValue: SymbolId                                                     = Sym.Dependent
  @volatile var nameValue: Option[String]                                                = None
  @volatile var alternativeValue: Boolean                                                = false
  @volatile var priorityValue: Option[Int]                                               = None
  @volatile var creator: Option[Either[CreationalContext[Any] => Any, Instance[Any] => Any]] = None
  @volatile var destroyer: Option[(Any, CreationalContext[Any]) => Unit]                 = None

  def beanClass(descriptor: ClassDescriptor[?]): BeanConfigurator[T] = { beanClassValue = descriptor; this }
  def addType(tpe: Type): BeanConfigurator[T]                         = { typeValues = typeValues :+ tpe; this }
  def addTypes(types: Type*): BeanConfigurator[T]                     = { typeValues = typeValues ++ types; this }
  def types(types: Type*): BeanConfigurator[T]                        = { typeValues = types.toVector; this }
  def addQualifier(qualifier: StaticAnnotation): BeanConfigurator[T]  = { qualifierValues = qualifierValues :+ qualifier; this }
  def qualifiers(qualifiers: StaticAnnotation*): BeanConfigurator[T]  = { qualifierValues = qualifiers.toVector; this }
  def name(name: String): BeanConfigurator[T]                         = { nameValue = Some(name); this }
  def alternative(value: Boolean): BeanConfigurator[T]                = { alternativeValue = value; this }
  def priority(priority: Int): BeanConfigurator[T]                    = { priorityValue = Some(priority); this }

  def scope[S <: StaticAnnotation](using token: TypeToken[S]): BeanConfigurator[T] =
    scopeValue = token.tpe.classSymbol.getOrElse(throw new IllegalArgumentException("Not a scope: " + token.tpe.show))
    this

  def createWith[U <: T](callback: CreationalContext[U] => U): BeanConfigurator[U] =
    creator = Some(Left(callback.asInstanceOf[CreationalContext[Any] => Any]))
    this.asInstanceOf[BeanConfigurator[U]]

  def produceWith[U <: T](callback: Instance[Any] => U): BeanConfigurator[U] =
    creator = Some(Right(callback))
    this.asInstanceOf[BeanConfigurator[U]]

  def destroyWith(callback: (T, CreationalContext[T]) => Unit): BeanConfigurator[T] =
    destroyer = Some(callback.asInstanceOf[(Any, CreationalContext[Any]) => Unit])
    this

private[runtime] object Lifecycle:
  def describe(t: Throwable): String = t.getClass.getName + (if t.getMessage == null then "" else ": " + t.getMessage)
