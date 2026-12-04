package com.anjunar.scalaee.cdi.runtime

import com.anjunar.scalaee.cdi.interceptor.InvocationContext
import com.anjunar.scalaee.cdi.spi.{Bean, CreationalContext, Decorator, InjectionPoint, InterceptionType, Interceptor}
import com.anjunar.scalaee.reflection.{Annotation, ClassDescriptor, SymbolId, Type}

// The metadata of interceptors and decorators (S §23.1.1, §23.1.2; architecture document 10.4): what
// `BeanManager.resolveInterceptors` and `resolveDecorators` return, and what an interceptor or decorator receives as
// `Interceptor[T]` or `Decorator[T]` (S §5.5.8, §16.4.2). Each is a view of the bean the container defined for the
// interceptor or decorator class, one per enabled interceptor or decorator.

/** The `Bean` part of the metadata, delegated to the bean. */
private[runtime] abstract class BeanView[T](bean: BeanImpl[?]) extends Bean[T]:
  private def self: BeanImpl[T]                     = bean.asInstanceOf[BeanImpl[T]]
  def create(context: CreationalContext[T]): T     = self.create(context)
  def destroy(instance: T, context: CreationalContext[T]): Unit = self.destroy(instance, context)
  def types: Set[Type]                              = self.types
  def qualifiers: Set[Annotation]                   = self.qualifiers
  def scope: SymbolId                               = self.scope
  def name: Option[String]                          = self.name
  def stereotypes: Set[SymbolId]                    = self.stereotypes
  def isAlternative: Boolean                        = self.isAlternative
  def beanClass: ClassDescriptor[?]                 = self.beanClass
  def injectionPoints: Set[InjectionPoint]          = self.injectionPoints
  override def toString: String                     = bean.toString

/** An enabled interceptor's metadata (S §23.1.2). */
private[runtime] final class InterceptorMetadata(info: InterceptorInfo) extends BeanView[Any](info.bean), Interceptor[Any]:

  def interceptorBindings: Set[Annotation] = info.bindingAnnotations

  def intercepts(kind: InterceptionType): Boolean = InterceptionKind.of(kind).handlerOf(info).isDefined

  def intercept(kind: InterceptionType, instance: Any, context: InvocationContext): Any =
    InterceptionKind.of(kind).handlerOf(info) match
      case Some(handler) => handler(instance.asInstanceOf[AnyRef], context)
      case None => throw new IllegalArgumentException("The " + info + " does not intercept " + kind + " (S §23.1.2)")

/** An enabled decorator's metadata (S §23.1.1). */
private[runtime] final class DecoratorMetadata(info: DecoratorInfo) extends BeanView[Any](info.bean), Decorator[Any]:
  def decoratedTypes: Set[Type]           = info.decoratedTypes.toSet
  def delegateType: Type                  = info.delegate.tpe
  def delegateQualifiers: Set[Annotation] = info.delegate.qualifiers
