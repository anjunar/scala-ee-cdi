package com.anjunar.scalaee.cdi.runtime

import com.anjunar.scalaee.cdi.inject.{IllegalProductException, Instance}
import com.anjunar.scalaee.cdi.spi.{Bean, CreationalContext, EventMetadata, InjectionPoint}
import com.anjunar.scalaee.reflection.*

/** What beans need from the container while they create and destroy instances. Every call into application code goes
  * through Reflection's dispatchers (`Constructor.newInstance`, `Property.setAny`, `Method.invoke`, ADR-C02).
  */
private[runtime] trait Host:

  /** The value for `ip`, whose dependent objects `cc` owns. `current` is the injection point of the instance being
    * created, which is what a built-in `InjectionPoint` injection receives (S §5.5.7).
    */
  def inject(ip: InjectionPointImpl, cc: CreationalContextImpl[?], current: InjectionPoint): Any

  /** The instance a producer, disposer or observer method of `bean` is called on, and how to release it afterwards (a
    * `@Dependent` receiver is destroyed when the call returns, S §6.4.2). `None` for a conditional observer whose bean
    * has no instance (S §9.4.4).
    */
  def receiver(bean: BeanImpl[?], conditional: Boolean): Option[Receiver]

  /** The `InjectionPoint` of an instance that is not created for an injection point (6.6). */
  def emptyInjectionPoint(tpe: Type): InjectionPoint

  /** An `Instance[Any]` whose dependent instances `cc` owns, for `produceWith` of synthetic beans. */
  def instanceOwnedBy(cc: CreationalContextImpl[?]): Instance[Any]

private[runtime] final class Receiver(val obj: AnyRef, val release: () => Unit)

/** What an injection point resolves to, decided once during validation (5.4). */
private[runtime] enum Target:
  case Unresolved
  case ToBean(bean: BeanImpl[?])
  case ToInstance(required: Type)
  case ToEvent(eventType: Type)
  case ToInjectionPoint
  case ToBeanManager
  case ToEventMetadata

/** An injection point of a bean, producer, disposer or observer (S §5.5.7, 6.6). */
private[runtime] final class InjectionPointImpl(
    val tpe: Type,
    val qualifierAnnotations: Seq[Annotation],
    val keys: Set[QualifierKey],
    val member: Option[Member],
    val annotated: Option[AnnotatedElement],
    val subject: String,
    val transientReference: Boolean,
    defaultQualifier: () => Annotation
) extends InjectionPoint:

  @volatile private var owner: Option[Bean[?]] = None
  @volatile var target: Target                 = Target.Unresolved

  /** Set when a definition error was reported for this injection point; validation then does not resolve it, so that
    * the error is not followed by an unsatisfied or undecidable dependency that only repeats it.
    */
  @volatile var invalid: Boolean = false

  def attach(bean: Bean[?]): Unit = owner = Some(bean)

  def bean: Option[Bean[?]] = owner

  /** The required qualifiers: the written ones, or `@Default` (S §2.3.4). */
  def requiredKeys: Set[QualifierKey] = if keys.isEmpty then Set(QualifierKey.Default) else keys

  def qualifiers: Set[Annotation] = if keys.isEmpty then Set(defaultQualifier()) else qualifierAnnotations.toSet

  def isDelegate: Boolean = false

  override def toString: String = subject + ": " + tpe.show + requiredKeys.toSeq.map(_.show).sorted.mkString(" ", " ", "")

/** An injection point the container makes for a lookup without one, or for `Instance.get` (6.6). */
private[runtime] final class SyntheticInjectionPoint(
    val tpe: Type,
    val qualifiers: Set[Annotation],
    val bean: Option[Bean[?]],
    val member: Option[Member],
    val annotated: Option[AnnotatedElement]
) extends InjectionPoint:
  def isDelegate: Boolean = false

/** The attributes of a bean, computed once (S §11.1.1). `keys` contains `@Qualifiers.Any` and, where it applies,
  * `@Default` (S §2.3.1).
  */
private[runtime] final case class Attributes(
    typeSeq: Seq[Type],
    keys: Set[QualifierKey],
    qualifiers: Seq[Annotation],
    scope: SymbolId,
    name: Option[String],
    stereotypes: Set[SymbolId],
    isAlternative: Boolean,
    priority: Option[Int]
)

/** Every bean of the deployment. */
private[runtime] abstract class BeanImpl[T](val host: Host, val attributes: Attributes) extends Bean[T]:

  /** The subject in diagnostics and in the deployment report. */
  def id: String

  def kind: String

  def ips: Seq[InjectionPointImpl]

  def createIn(cc: CreationalContextImpl[T], current: InjectionPoint): T

  def destroyIn(instance: T, cc: CreationalContextImpl[T]): Unit

  final def types: Set[Type]                       = attributes.typeSeq.toSet
  final def qualifiers: Set[Annotation]            = attributes.qualifiers.toSet
  final def scope: SymbolId                        = attributes.scope
  final def name: Option[String]                   = attributes.name
  final def stereotypes: Set[SymbolId]             = attributes.stereotypes
  final def isAlternative: Boolean                 = attributes.isAlternative
  final def priority: Option[Int]                  = attributes.priority
  final def injectionPoints: Set[InjectionPoint]   = ips.toSet

  /** An alternative is available only when it has a priority (S §5.1.2, 4.6). */
  final def isEnabled: Boolean = !isAlternative || priority.isDefined

  final def isDependent: Boolean = scope == Sym.Dependent

  final def create(cc: CreationalContext[T]): T =
    createIn(CreationalContextImpl.of(cc), host.emptyInjectionPoint(attributes.typeSeq.headOption.getOrElse(Sym.AnyType)))

  final def destroy(instance: T, cc: CreationalContext[T]): Unit = destroyIn(instance, CreationalContextImpl.of(cc))

  final def destroyAny(instance: Any, cc: CreationalContextImpl[?]): Unit =
    destroyIn(instance.asInstanceOf[T], cc.asInstanceOf[CreationalContextImpl[T]])

  /** Calls `f` with the values of `ips`; dependents of `@TransientReference` parameters are destroyed afterwards
    * (S §6.4.2).
    */
  protected final def call[R](ips: Seq[InjectionPointImpl], cc: CreationalContextImpl[?], current: InjectionPoint)(f: Seq[Any] => R): R =
    val transient = if ips.exists(_.transientReference) then Some(CreationalContextImpl[Any](None)) else None
    try f(ips.map(ip => host.inject(ip, if ip.transientReference then transient.get else cc, current)))
    finally transient.foreach(_.release())

  override def toString: String = kind + " " + id

/** One step of field and initializer injection (S §5.5.2), in the order of 6.4. */
private[runtime] enum InjectionStep:
  case Field(property: Property[?, ?], ip: InjectionPointImpl)
  case Initializer(method: Method[?], parameters: Seq[InjectionPointImpl])

  def ips: Seq[InjectionPointImpl] = this match
    case Field(_, ip)           => Seq(ip)
    case Initializer(_, params) => params

/** A managed bean (S §3.1, 4.1): constructor, fields and initializers from the root class down, `@PostConstruct` from
  * the root class down (6.4).
  */
private[runtime] final class ManagedBean[T](
    host: Host,
    attributes: Attributes,
    val descriptor: ClassDescriptor[T],
    val constructor: Constructor[T],
    val constructorIps: Seq[InjectionPointImpl],
    val steps: Seq[InjectionStep],
    val postConstruct: Seq[Method[T]],
    val preDestroy: Seq[Method[T]]
) extends BeanImpl[T](host, attributes):

  def id: String                         = descriptor.fullName
  def kind: String                       = "managed bean"
  def beanClass: ClassDescriptor[?]      = descriptor
  val ips: Seq[InjectionPointImpl]       = constructorIps ++ steps.flatMap(_.ips)

  def createIn(cc: CreationalContextImpl[T], current: InjectionPoint): T =
    val instance = call(constructorIps, cc, current)(args => constructor.newInstance(args*))
    steps.foreach {
      case InjectionStep.Field(p, ip) =>
        p.asInstanceOf[Property[AnyRef, Any]].setAny(instance.asInstanceOf[AnyRef], host.inject(ip, cc, current))
      case InjectionStep.Initializer(m, params) =>
        call(params, cc, current)(args => m.asInstanceOf[Method[AnyRef]].invoke(instance.asInstanceOf[AnyRef], args*))
    }
    postConstruct.foreach(_.invoke(instance))
    instance

  def destroyIn(instance: T, cc: CreationalContextImpl[T]): Unit =
    try preDestroy.foreach(_.invoke(instance))
    finally cc.release()

/** A Scala `object` with `@Singleton` (4.1): the object is the instance; the JVM initialises it, not the container. */
private[runtime] final class ObjectBean[T](host: Host, attributes: Attributes, val descriptor: ObjectDescriptor[T])
    extends BeanImpl[T](host, attributes):
  def id: String                                                          = descriptor.fullName
  def kind: String                                                        = "object"
  def beanClass: ClassDescriptor[?]                                       = descriptor
  def ips: Seq[InjectionPointImpl]                                        = Seq.empty
  def createIn(cc: CreationalContextImpl[T], current: InjectionPoint): T = descriptor.instance
  def destroyIn(instance: T, cc: CreationalContextImpl[T]): Unit          = cc.release()

/** A producer method or property (S §3.2, §3.3, 6.7). */
private[runtime] final class ProducerBean[T](
    host: Host,
    attributes: Attributes,
    val declaring: BeanImpl[?],
    val member: Method[?] | Property[?, ?],
    val parameterIps: Seq[InjectionPointImpl]
) extends BeanImpl[T](host, attributes):

  @volatile var disposer: Option[Disposer] = None

  def id: String = declaring.id + "." + memberName

  def memberName: String = member match
    case m: Method[?]      => m.name
    case p: Property[?, ?] => p.name

  def kind: String = member match
    case _: Method[?] => "producer method"
    case _            => "producer property"

  def beanClass: ClassDescriptor[?] = declaring.beanClass

  def ips: Seq[InjectionPointImpl] = parameterIps

  def createIn(cc: CreationalContextImpl[T], current: InjectionPoint): T =
    val receiver = host.receiver(declaring, conditional = false).get
    try
      val result = member match
        case m: Method[?]      => call(parameterIps, cc, current)(args => m.asInstanceOf[Method[AnyRef]].invoke(receiver.obj, args*))
        case p: Property[?, ?] => p.asInstanceOf[Property[AnyRef, Any]].get(receiver.obj)
      if result == null && !isDependent then
        throw new IllegalProductException("The " + kind + " " + id + " returned null for a bean that is not @Dependent")
      result.asInstanceOf[T]
    finally receiver.release()

  def destroyIn(instance: T, cc: CreationalContextImpl[T]): Unit =
    try disposer.foreach(_.dispose(instance))
    finally cc.release()

/** A disposer method (S §3.4): called with the product; its other parameters are injection points, whose dependents
  * are destroyed when it returns.
  */
private[runtime] final class Disposer(
    host: Host,
    val declaring: BeanImpl[?],
    val method: Method[?],
    val disposedIndex: Int,
    val disposedType: Type,
    val disposedKeys: Set[QualifierKey],
    val parameters: Seq[Option[InjectionPointImpl]]
):
  def id: String = declaring.id + "." + method.name

  def ips: Seq[InjectionPointImpl] = parameters.flatten

  def dispose(instance: Any): Unit =
    val receiver = host.receiver(declaring, conditional = false).get
    val temp     = CreationalContextImpl[Any](None)
    try
      val args = parameters.map {
        case None     => instance
        case Some(ip) => host.inject(ip, temp, host.emptyInjectionPoint(ip.tpe))
      }
      method.asInstanceOf[Method[AnyRef]].invoke(receiver.obj, args*)
    finally
      temp.release()
      receiver.release()

/** A synthetic bean added by an extension (10.3). */
private[runtime] final class SyntheticBean[T](
    host: Host,
    attributes: Attributes,
    val beanClass: ClassDescriptor[?],
    val index: Int,
    creator: Either[CreationalContext[T] => T, Instance[Any] => T],
    destroyer: Option[(T, CreationalContext[T]) => Unit]
) extends BeanImpl[T](host, attributes):
  def id: String                   = beanClass.fullName + ".synthetic[" + index + "]"
  def kind: String                 = "synthetic bean"
  def ips: Seq[InjectionPointImpl] = Seq.empty

  def createIn(cc: CreationalContextImpl[T], current: InjectionPoint): T = creator match
    case Left(f)  => f(cc)
    case Right(f) => f(host.instanceOwnedBy(cc))

  def destroyIn(instance: T, cc: CreationalContextImpl[T]): Unit =
    try destroyer.foreach(_(instance, cc))
    finally cc.release()

/** A portable extension as a bean (S §23.6): its one instance, injected directly. */
private[runtime] final class ExtensionBean[T](host: Host, attributes: Attributes, val descriptor: ClassDescriptor[T], val instance: T)
    extends BeanImpl[T](host, attributes):
  def id: String                                                          = descriptor.fullName
  def kind: String                                                        = "extension"
  def beanClass: ClassDescriptor[?]                                       = descriptor
  def ips: Seq[InjectionPointImpl]                                        = Seq.empty
  def createIn(cc: CreationalContextImpl[T], current: InjectionPoint): T = instance
  def destroyIn(instance: T, cc: CreationalContextImpl[T]): Unit          = cc.release()

/** A parameter of an observer method. */
private[runtime] enum ObserverParameter:
  case EventParameter
  case Metadata
  case Injected(ip: InjectionPointImpl)

/** An observer method (S §9.4, 8.1). Its call is a business method invocation of its bean (S §7.2); the receiver and
  * the dependents injected into its parameters are destroyed when it returns.
  */
private[runtime] final class ObserverImpl(
    host: Host,
    val declaring: BeanImpl[?],
    val method: Method[?],
    val observedType: Type,
    val keys: Set[QualifierKey],
    val async: Boolean,
    val conditional: Boolean,
    val priority: Int,
    val parameters: Seq[ObserverParameter],
    val eventClass: Class[?]
):
  def id: String = declaring.id + "." + method.name

  def ips: Seq[InjectionPointImpl] = parameters.collect { case ObserverParameter.Injected(ip) => ip }

  def notify(event: Any, metadata: EventMetadata): Unit =
    host.receiver(declaring, conditional) match
      case None => ()
      case Some(receiver) =>
        val temp = CreationalContextImpl[Any](None)
        try
          val args = parameters.map {
            case ObserverParameter.EventParameter => event
            case ObserverParameter.Metadata       => metadata
            case ObserverParameter.Injected(ip)   => host.inject(ip, temp, host.emptyInjectionPoint(ip.tpe))
          }
          method.asInstanceOf[Method[AnyRef]].invoke(receiver.obj, args*)
        finally
          temp.release()
          receiver.release()

  override def toString: String = "observer " + id + "(" + observedType.show + ")"
