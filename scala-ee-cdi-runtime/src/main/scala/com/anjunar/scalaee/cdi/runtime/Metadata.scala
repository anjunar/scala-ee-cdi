package com.anjunar.scalaee.cdi.runtime

import com.anjunar.scalaee.cdi.interceptor.InvocationContext
import com.anjunar.scalaee.cdi.spi.{Bean, CreationalContext, Decorator, InjectionPoint, InterceptionType, Interceptor}
import com.anjunar.scalaee.reflection.{Annotation, ClassDescriptor, Member, SymbolId, Type}

/** The restrictions of S §5.5.8 on the built-in `@Dependent` metadata beans, shared by an injection point (the bootstrap,
  * where a violation is the definition error C128) and a lookup through an `Instance` (where it leaves the lookup
  * unsatisfied, 6.6): which metadata `Bean[...]`, `Interceptor[T]` or `Decorator[T]` with the given written qualifiers
  * asks for, and whether `owner`, the bean that declares the injection point, may have it. `owner` is `None` for a
  * parameter of a disposer or observer method; `member` is the injection point's member.
  */
private[runtime] object MetadataRule:
  val InterceptedKey: QualifierKey = QualifierKey(Sym.Intercepted, Map.empty)
  val DecoratedKey: QualifierKey   = QualifierKey(Sym.Decorated, Map.empty)

  /** A `Bean` with `@Default` (or none), `@Intercepted` or `@Decorated` asks for bean metadata; with another qualifier it
    * is an ordinary bean type.
    */
  def asksBean(keys: Set[QualifierKey]): Boolean =
    keys.isEmpty || keys == Set(QualifierKey.Default) || keys == Set(InterceptedKey) || keys == Set(DecoratedKey)

  /** `Interceptor[T]` and `Decorator[T]` ask for the metadata of their interceptor or decorator with `@Default` only. */
  def asksOwn(keys: Set[QualifierKey]): Boolean = keys.isEmpty || keys == Set(QualifierKey.Default)

  /** `Bean[T]` with `@Default` into a bean constructor, field or initializer (`T` the class declaring the injection
    * point) or a producer method (`T` its result type); `@Intercepted Bean[?]` into an interceptor, `@Decorated Bean[?]`
    * into a decorator. `Left` is the reason, without the section.
    */
  def bean(
      types: Types,
      tpe: Type,
      keys: Set[QualifierKey],
      member: Option[Member],
      owner: Option[BeanImpl[?]],
      isInterceptor: BeanImpl[?] => Boolean,
      isDecorator: BeanImpl[?] => Boolean
  ): Either[String, Target] =
    val arg = tpe.typeArguments.headOption
    if keys.contains(InterceptedKey) then
      owner match
        case Some(b) if isInterceptor(b) =>
          if arg.contains(Type.unbounded) then Right(Target.ToInterceptedBean)
          else Left("@Intercepted Bean takes an unbounded wildcard, Bean[?], not " + tpe.show)
        case _ => Left("@Intercepted Bean is injected into interceptors only")
    else if keys.contains(DecoratedKey) then
      owner match
        case Some(b) if isDecorator(b) =>
          if arg.contains(Type.unbounded) then Right(Target.ToInterceptedBean)
          else Left("@Decorated Bean takes an unbounded wildcard, Bean[?], not " + tpe.show)
        case _ => Left("@Decorated Bean is injected into decorators only")
    else
      owner match
        case None =>
          Left("bean metadata is injected into bean constructors, fields, initializer methods and producer methods, not into a disposer or observer method")
        case Some(p: ProducerBean[?]) =>
          val result = p.resultType
          if arg.exists(a => types.normalize(a) == types.normalize(result)) then Right(Target.ToBeanMetadata)
          else Left("a producer method injects Bean[" + result.show + "] of its result type, not " + tpe.show)
        case Some(b) =>
          val declaring = member.map(_.declaringClass.id).toSet + b.beanClass.id
          if arg.exists(a => types.key(a).exists(declaring.contains)) then Right(Target.ToBeanMetadata)
          else Left("the type argument of Bean is the class declaring the injection point, " + b.beanClass.name + ", not " + tpe.show)

  /** `Interceptor[T]` or `Decorator[T]` with `@Default` (S §5.5.8, §23.1): the metadata of the interceptor or decorator
    * that declares the injection point, `T` its class; `metadataOf` finds it for a bean.
    */
  def own(types: Types, tpe: Type, owner: Option[BeanImpl[?]], interceptor: Boolean, metadataOf: BeanImpl[?] => Option[AnyRef]): Either[String, Target] =
    val what = if interceptor then "Interceptor" else "Decorator"
    owner.flatMap(b => metadataOf(b).map((b, _))) match
      case None =>
        Left(what + "[T] with @Default is injected into " + (if interceptor then "an interceptor" else "a decorator") + " only")
      case Some((b, metadata)) =>
        if tpe.typeArguments.headOption.exists(a => types.key(a).contains(b.beanClass.id)) then Right(Target.ToValue(metadata))
        else Left(what + "[T] takes the class of the " + what.toLowerCase + ", " + b.beanClass.name + ", not " + tpe.show)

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
