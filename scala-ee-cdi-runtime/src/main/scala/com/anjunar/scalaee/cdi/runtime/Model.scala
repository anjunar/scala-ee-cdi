package com.anjunar.scalaee.cdi.runtime

import com.anjunar.scalaee.cdi.inject.{CreationException, IllegalProductException, Instance}
import com.anjunar.scalaee.cdi.event.{Reception, TransactionPhase}
import com.anjunar.scalaee.cdi.spi.{Bean, CreationalContext, EventMetadata, InjectionPoint, InjectionTarget, ObserverMethod, Producer}
import com.anjunar.scalaee.reflection.*
import com.anjunar.scalaee.reflection.intercept.{ObjectMethods, ProxyFactory, TargetSource}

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

  /** The instance an observer method of `bean` is called on: as [[receiver]], but `None` when no context is active for
    * the scope of `bean`, so that the observer method is not called (S §9.5; for a conditional observer also S §5.5.6).
    */
  def observerReceiver(bean: BeanImpl[?], conditional: Boolean): Option[Receiver]

  /** The `InjectionPoint` of an instance that is not created for an injection point (6.6). */
  def emptyInjectionPoint(tpe: Type): InjectionPoint

  /** An `Instance[Any]` whose dependent instances `cc` owns, for `produceWith` of synthetic beans. */
  def instanceOwnedBy(cc: CreationalContextImpl[?]): Instance[Any]

  /** A new instance of an interceptor, a dependent object of the intercepted instance's context `cc` (ADR-C17). */
  def createInterceptor(info: InterceptorInfo, cc: CreationalContextImpl[?]): AnyRef

  /** The interceptor instances of an intercepted instance, by identity; empty when it has none. */
  def interceptorsOf(target: AnyRef): Map[InterceptorInfo, AnyRef]

  def registerInterceptors(target: AnyRef, instances: Map[InterceptorInfo, AnyRef]): Unit

  def unregisterInterceptors(target: AnyRef): Unit

  /** A new instance of a decorator whose delegate injection point receives `delegate`, a dependent object of the
    * decorated instance's context `cc` (9.4).
    */
  def createDecorator(info: DecoratorInfo, cc: CreationalContextImpl[?], delegate: AnyRef): AnyRef

  /** The decorators of a decorated instance, by identity; `None` when it has none. */
  def decorationOf(target: AnyRef): Option[Decoration]

  def registerDecoration(target: AnyRef, decoration: Decoration): Unit

  def unregisterDecoration(target: AnyRef): Unit

  /** Reflection's proxy factory: intercepted subclasses and delegating proxies of intercepted beans (9.1). */
  def proxyFactory: ProxyFactory

  /** Runs `body` with an active request context on the calling thread, activating a temporary one when none is active
    * yet (S §6.5.2.1, §6.6.1).
    */
  def withRequestContext[R](body: => R): R

private[runtime] final class Receiver(val obj: AnyRef, val release: () => Unit)

/** What an injection point resolves to, decided once during validation (5.4). */
private[runtime] enum Target:
  case Unresolved
  case ToBean(bean: BeanImpl[?])
  case ToInstance(required: Type)
  case ToEvent(eventType: Type)
  case ToInjectionPoint
  case ToBeanManager
  case ToRequestContextController
  case ToSessionContextController
  case ToEventMetadata

  /** `Bean[T]` with `@Default`: the metadata of the bean that declares the injection point (S §5.5.8). */
  case ToBeanMetadata

  /** `@Intercepted Bean[?]` in an interceptor: the bean whose instance the interceptor instance belongs to (S §5.5.8). */
  case ToInterceptedBean

  /** A value the bootstrap decided: the metadata `Interceptor[T]` or `Decorator[T]` of the interceptor or decorator
    * that declares the injection point (S §5.5.8).
    */
  case ToValue(value: Any)

  /** The `@Delegate` injection point of a decorator: the delegate proxy of the decorated instance (S §20.1.1, 9.4). */
  case ToDelegate

  /** `InterceptionFactory[T]` in a producer method (S §23.8, 9.6): `T` and the proxy that wraps its instances, or why
    * Scala EE Reflection has none (C207 in an application).
    */
  case ToInterceptionFactory(product: Type, plan: Either[String, (ClassDescriptor[?], ProxyPlan)])

/** An injection point of a bean, producer, disposer or observer (S §5.5.7, 6.6). */
private[runtime] final class InjectionPointImpl(
    @volatile var tpe: Type,
    @volatile var qualifierAnnotations: Seq[Annotation],
    @volatile var keys: Set[QualifierKey],
    val member: Option[Member],
    val annotated: Option[AnnotatedElement],
    val subject: String,
    @volatile var transientReference: Boolean,
    defaultQualifier: () => Annotation
) extends InjectionPoint:

  @volatile private var owner: Option[Bean[?]] = None
  @volatile var target: Target                 = Target.Unresolved

  /** Set when a definition error was reported for this injection point; validation then does not resolve it, so that
    * the error is not followed by an unsatisfied or undecidable dependency that only repeats it.
    */
  @volatile var invalid: Boolean = false

  /** For an `Instance` or `Provider`: the bean declaring the injection point, whose metadata a lookup through it may
    * obtain (S §5.5.8, [[MetadataRule]]); `None` for a parameter of a disposer or observer method.
    */
  @volatile var metadataOwner: Option[BeanImpl[?]] = None

  def attach(bean: Bean[?]): Unit = owner = Some(bean)

  def bean: Option[Bean[?]] = owner

  /** The required qualifiers: the written ones, or `@Default` (S §2.3.4). */
  def requiredKeys: Set[QualifierKey] = if keys.isEmpty then Set(QualifierKey.Default) else keys

  def qualifiers: Set[Annotation] = if keys.isEmpty then Set(defaultQualifier()) else qualifierAnnotations.toSet

  /** Set by the bootstrap for the `@Delegate` constructor parameter of a decorator (S §20.1.1). */
  @volatile var delegate: Boolean = false

  def isDelegate: Boolean = delegate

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
private[runtime] abstract class BeanImpl[T](val host: Host, initial: Attributes) extends Bean[T]:

  /** Changeable by `ProcessBeanAttributes` (S §11.5.9) until the bootstrap registers the bean. */
  @volatile var attributes: Attributes = initial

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

  /** Set by the bootstrap once the attributes are final: the scope is a normal scope, so references are client proxies
    * (7.2). Never set for an extension, which is injected directly.
    */
  @volatile var normalScoped: Boolean = false

  /** The client proxy of a normal-scoped bean (7.2): how it is made, or why it cannot be, decided on first use; and the
    * one proxy every reference shares, made on first use.
    */
  @volatile private[runtime] var proxyPlan: Option[Either[String, ProxyPlan]] = None
  @volatile private[runtime] var clientProxy: Option[AnyRef]                  = None

  final def create(cc: CreationalContext[T]): T =
    createIn(CreationalContextImpl.of(cc), host.emptyInjectionPoint(attributes.typeSeq.headOption.getOrElse(Sym.AnyType)))

  final def destroy(instance: T, cc: CreationalContext[T]): Unit = destroyIn(instance, CreationalContextImpl.of(cc))

  final def destroyAny(instance: Any, cc: CreationalContextImpl[?]): Unit =
    destroyIn(instance.asInstanceOf[T], cc.asInstanceOf[CreationalContextImpl[T]])

  /** Calls `f` with the values of `ips`; dependents of `@TransientReference` parameters are destroyed afterwards
    * (S §6.4.2).
    */
  private[runtime] final def call[R](ips: Seq[InjectionPointImpl], cc: CreationalContextImpl[?], current: InjectionPoint)(f: Seq[Any] => R): R =
    val transient = if ips.exists(_.transientReference) then Some(CreationalContextImpl.transientOf(cc)) else None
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
  * the root class down (6.4). Instances are made through its injection target, which `ProcessInjectionTarget` can wrap
  * or replace (S §23.6.8).
  */
private[runtime] final class ManagedBean[T](
    host: Host,
    attrs: Attributes,
    val descriptor: ClassDescriptor[T],
    val constructor: Constructor[T],
    val constructorIps: Seq[InjectionPointImpl],
    val steps: Seq[InjectionStep],
    val postConstruct: Seq[Method[T]],
    val preDestroy: Seq[Method[T]]
) extends BeanImpl[T](host, attrs):

  def id: String                         = descriptor.fullName
  def kind: String                       = "managed bean"
  def beanClass: ClassDescriptor[?]      = descriptor
  val ips: Seq[InjectionPointImpl]       = constructorIps ++ steps.flatMap(_.ips)

  /** Set by the bootstrap once the interceptors are known (M2, 9.3). */
  @volatile var interception: BeanInterception = BeanInterception.None

  /** Set by the bootstrap when the instances are wrapped in a delegating interception proxy over the class's traits
    * (9.1): the client proxy must then be a trait proxy too, since the context holds the wrapper, not the class.
    */
  @volatile var delegatingInterception: Boolean = false

  /** The injection target used to create and destroy instances; `ProcessInjectionTarget` may replace it. */
  @volatile var injectionTarget: InjectionTarget[T] = ManagedInjectionTarget(this, host)

  def createIn(cc: CreationalContextImpl[T], current: InjectionPoint): T =
    cc.injectionPoint = Some(current)
    val target   = injectionTarget
    val instance = target.produce(cc)
    target.inject(instance, cc)
    target.postConstruct(instance)
    wrap(instance)

  def destroyIn(instance: T, cc: CreationalContextImpl[T]): Unit =
    val real = unwrap(instance.asInstanceOf[AnyRef], remove = true).asInstanceOf[T]
    try
      val target = injectionTarget
      try target.preDestroy(real)
      finally target.dispose(real)
    finally
      host.unregisterInterceptors(real.asInstanceOf[AnyRef])
      if interception.decorators.isDefined then host.unregisterDecoration(real.asInstanceOf[AnyRef])
      cc.release()

  // The delegating interception proxies of this bean's instances and the instances they wrap, by identity (9.1).
  private val wrapped = new java.util.IdentityHashMap[AnyRef, AnyRef]()

  /** The instance as the container hands it out: in delegating mode a proxy over the class's traits with the instance as
    * its fixed target, whose calls run the business chains and the decorators (9.1, 9.4). An instance a replaced
    * `produce` made has neither interceptor instances nor decorators and stays unwrapped.
    */
  private def wrap(instance: T): T = interception.mode match
    case BusinessMode.Delegating(plan) =>
      val real         = instance.asInstanceOf[AnyRef]
      val interceptors = host.interceptorsOf(real)
      val decoration   = if interception.decorators.isDefined then host.decorationOf(real) else None
      if (interceptors.isEmpty && interception.needed.nonEmpty) || (decoration.isEmpty && interception.decorators.isDefined) then instance
      else
        val proxy = host.proxyFactory.newProxy(
          plan.shape,
          TargetSource.fixed(real),
          interception.perMember(interceptors, decoration),
          ObjectMethods.TargetToString
        )
        wrapped.synchronized { val _ = wrapped.put(proxy, real) }
        proxy.asInstanceOf[T]
    case _ => instance

  /** The instance a delegating interception proxy wraps, or `instance` itself: what producer, disposer and observer
    * methods, lifecycle callbacks and the interceptor registry work on.
    */
  def unwrap(instance: AnyRef, remove: Boolean = false): AnyRef =
    if !delegatingInterception then instance
    else
      wrapped.synchronized {
        val real = if remove then wrapped.remove(instance) else wrapped.get(instance)
        if real == null then instance else real
      }

/** The container's injection target of a managed bean or interceptor (S §23.2), also what
  * `BeanManager.getInjectionTargetFactory` creates: `produce` builds the instance's interceptors (ADR-C17) and calls the
  * bean constructor through its `@AroundConstruct` chain; `postConstruct` and `preDestroy` run the callbacks through
  * their chains when the instance has interceptors, which an instance made by a replaced `produce` has not.
  */
private[runtime] final class ManagedInjectionTarget[T](bean: ManagedBean[T], host: Host) extends InjectionTarget[T]:

  private def current(cc: CreationalContextImpl[?]): InjectionPoint =
    cc.injectionPoint.getOrElse(host.emptyInjectionPoint(bean.attributes.typeSeq.headOption.getOrElse(Sym.AnyType)))

  def produce(context: CreationalContext[T]): T =
    val cc           = CreationalContextImpl.of(context)
    val ip           = current(cc)
    val chains       = bean.interception
    val interceptors = chains.needed.map(i => i -> host.createInterceptor(i, cc)).toMap
    val decoration   = chains.decorators.map(ds => Decoration(ds, chains.mode == BusinessMode.Subclass, chains.intercepts))
    // S4 (9.1): the instance is Reflection's generated subclass, constructed through the bean constructor, and runs
    // the business chains bound to this instance's interceptors, and its decorators, itself.
    val construct: Seq[Any] => T = chains.mode match
      case BusinessMode.Subclass =>
        val perMember = chains.perMember(interceptors, decoration)
        args => host.proxyFactory.newIntercepted(bean.descriptor, args, perMember)
      case _ => args => bean.constructor.newInstance(args*)
    val instance: T =
      if chains.aroundConstruct.isEmpty then bean.call(bean.constructorIps, cc, ip)(construct)
      else
        bean.call(bean.constructorIps, cc, ip) { args =>
          val (_, target) =
            chains.aroundConstruct.run(interceptors, None, None, Some(bean.constructor), args)(a => construct(a))
          target.getOrElse(throw new CreationException("No @AroundConstruct interceptor of " + bean.id + " proceeded")).asInstanceOf[T]
        }
    if interceptors.nonEmpty then host.registerInterceptors(instance.asInstanceOf[AnyRef], interceptors)
    decoration.foreach(decorate(instance.asInstanceOf[AnyRef], _, cc))
    instance

  /** The decorators of a new instance (9.4, S §20.4), dependent objects of its context, created from the last to the
    * first, so that each one's delegate finds the decorators after it; each delegate is a target-less proxy over the
    * delegate type whose calls continue after its decorator.
    */
  private def decorate(instance: AnyRef, decoration: Decoration, cc: CreationalContextImpl[?]): Unit =
    decoration.target = instance
    val infos = decoration.decorators.infos
    var i     = infos.size - 1
    while i >= 0 do
      val delegate = host.proxyFactory.newTargetless(infos(i).delegateShape, decoration.handler(i))
      decoration.instances(i) = host.createDecorator(infos(i), cc, delegate)
      i -= 1
    host.registerDecoration(instance, decoration)

  def inject(instance: T, context: CreationalContext[T]): Unit =
    val cc = CreationalContextImpl.of(context)
    val ip = current(cc)
    bean.steps.foreach {
      case InjectionStep.Field(p, fip) =>
        p.asInstanceOf[Property[AnyRef, Any]].setAny(instance.asInstanceOf[AnyRef], host.inject(fip, cc, ip))
      case InjectionStep.Initializer(m, params) =>
        bean.call(params, cc, ip)(args => m.asInstanceOf[Method[AnyRef]].invoke(instance.asInstanceOf[AnyRef], args*))
    }

  // Interceptors 2.2 §2.6: the interceptors' @PostConstruct methods, then the target's own callbacks. S §6.6.1: a
  // request context is active during @PostConstruct and destroyed afterwards if none was active before.
  def postConstruct(instance: T): Unit =
    if bean.postConstruct.nonEmpty || !bean.interception.postConstruct.isEmpty then
      host.withRequestContext(callbacks(instance, bean.interception.postConstruct, bean.postConstruct))

  def preDestroy(instance: T): Unit = callbacks(instance, bean.interception.preDestroy, bean.preDestroy)

  private def callbacks(instance: T, chain: Chain, methods: Seq[Method[T]]): Unit =
    val interceptors = if chain.isEmpty then Map.empty[InterceptorInfo, AnyRef] else host.interceptorsOf(instance.asInstanceOf[AnyRef])
    if interceptors.isEmpty then methods.foreach(_.invoke(instance))
    else chain.run(interceptors, Some(instance), methods.lastOption, None, Seq.empty)(_ => methods.foreach(_.invoke(instance)))

  def dispose(instance: T): Unit = ()

  def injectionPoints: Set[InjectionPoint] = bean.ips.toSet

/** A Scala `object` with `@Singleton` (4.1): the object is the instance; the JVM initialises it, not the container. */
private[runtime] final class ObjectBean[T](host: Host, attrs: Attributes, val descriptor: ObjectDescriptor[T])
    extends BeanImpl[T](host, attrs):
  def id: String                                                          = descriptor.fullName
  def kind: String                                                        = "object"
  def beanClass: ClassDescriptor[?]                                       = descriptor
  def ips: Seq[InjectionPointImpl]                                        = Seq.empty
  /** Set by the bootstrap: the interceptors of the object's producer, disposer and observer methods. */
  @volatile var interception: BeanInterception = BeanInterception.None

  def createIn(cc: CreationalContextImpl[T], current: InjectionPoint): T =
    val instance     = descriptor.instance
    val interceptors = interception.needed.map(i => i -> host.createInterceptor(i, cc)).toMap
    if interceptors.nonEmpty then host.registerInterceptors(instance.asInstanceOf[AnyRef], interceptors)
    instance

  def destroyIn(instance: T, cc: CreationalContextImpl[T]): Unit =
    host.unregisterInterceptors(instance.asInstanceOf[AnyRef])
    cc.release()

/** A producer method or property (S §3.2, §3.3, 6.7). Instances are made through its producer, which
  * `ProcessProducer` can wrap or replace (S §23.6.11).
  */
private[runtime] final class ProducerBean[T](
    host: Host,
    attrs: Attributes,
    val declaring: BeanImpl[?],
    val member: Method[?] | Property[?, ?],
    val parameterIps: Seq[InjectionPointImpl]
) extends BeanImpl[T](host, attrs):

  @volatile var disposer: Option[Disposer] = None

  /** The @AroundInvoke chain of a producer method (9.3), set by the bootstrap. */
  @volatile var chain: Chain = Chain.empty(InterceptionKind.AroundInvoke)

  /** The producer used to create and destroy instances; `ProcessProducer` may replace it. */
  @volatile var producer: Producer[T] = MemberProducer(this, host)

  def id: String = declaring.id + "." + memberName

  def memberName: String = member match
    case m: Method[?]      => m.name
    case p: Property[?, ?] => p.name

  /** The declared result type of the producer method or the type of the producer property. */
  def resultType: Type = member match
    case m: Method[?]      => m.returnType
    case p: Property[?, ?] => p.tpe

  def kind: String = member match
    case _: Method[?] => "producer method"
    case _            => "producer property"

  def beanClass: ClassDescriptor[?] = declaring.beanClass

  def ips: Seq[InjectionPointImpl] = parameterIps

  def createIn(cc: CreationalContextImpl[T], current: InjectionPoint): T =
    cc.injectionPoint = Some(current)
    val result = producer.produce(cc)
    if result == null && !isDependent then
      throw new IllegalProductException("The " + kind + " " + id + " returned null for a bean that is not @Dependent")
    result

  def destroyIn(instance: T, cc: CreationalContextImpl[T]): Unit =
    try producer.dispose(instance)
    finally cc.release()

/** The container's producer of a producer method or property (S §23.2): the member called on a contextual instance of
  * its bean, a `@Dependent` one destroyed afterwards (S §6.4.2); `dispose` calls the disposer method, if any.
  */
private[runtime] final class MemberProducer[T](bean: ProducerBean[T], host: Host) extends Producer[T]:

  def produce(context: CreationalContext[T]): T =
    val cc       = CreationalContextImpl.of(context)
    val ip       = cc.injectionPoint.getOrElse(host.emptyInjectionPoint(bean.attributes.typeSeq.headOption.getOrElse(Sym.AnyType)))
    val receiver = host.receiver(bean.declaring, conditional = false).get
    try
      val result = bean.member match
        case m: Method[?] =>
          bean.call(bean.parameterIps, cc, ip)(args => Chain.invoke(bean.chain, host, receiver.obj, m, args))
        case p: Property[?, ?] => p.asInstanceOf[Property[AnyRef, Any]].get(receiver.obj)
      result.asInstanceOf[T]
    finally receiver.release()

  def dispose(instance: T): Unit = bean.disposer.foreach(_.dispose(instance))

  def injectionPoints: Set[InjectionPoint] = bean.ips.toSet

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

  /** The @AroundInvoke chain of the disposer method (9.3), set by the bootstrap. */
  @volatile var chain: Chain = Chain.empty(InterceptionKind.AroundInvoke)

  def ips: Seq[InjectionPointImpl] = parameters.flatten

  def dispose(instance: Any): Unit =
    val receiver = host.receiver(declaring, conditional = false).get
    val temp     = CreationalContextImpl[Any](None)
    try
      val args = parameters.map {
        case None     => instance
        case Some(ip) => host.inject(ip, temp, host.emptyInjectionPoint(ip.tpe))
      }
      Chain.invoke(chain, host, receiver.obj, method, args)
    finally
      temp.release()
      receiver.release()

/** A synthetic bean added by an extension (10.3). */
private[runtime] final class SyntheticBean[T](
    host: Host,
    attrs: Attributes,
    val beanClass: ClassDescriptor[?],
    val index: Int,
    val extension: ExtensionBean[?],
    creator: Either[CreationalContext[T] => T, Instance[Any] => T],
    destroyer: Option[(T, CreationalContext[T]) => Unit]
) extends BeanImpl[T](host, attrs):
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
private[runtime] final class ExtensionBean[T](host: Host, attrs: Attributes, val descriptor: ClassDescriptor[T], val instance: T)
    extends BeanImpl[T](host, attrs):
  def id: String                                                          = descriptor.fullName
  def kind: String                                                        = "extension"
  def beanClass: ClassDescriptor[?]                                       = descriptor
  def ips: Seq[InjectionPointImpl]                                        = Seq.empty
  def createIn(cc: CreationalContextImpl[T], current: InjectionPoint): T = instance
  def destroyIn(instance: T, cc: CreationalContextImpl[T]): Unit          = cc.release()

/** A built-in `@Dependent` bean or built-in interceptor bean (`RequestContextController`, `@ActivateRequestContext`,
  * S §6.5.2.1).
  */
private[runtime] final class BuiltInBean[T](
    host: Host,
    attrs: Attributes,
    val id: String,
    val kind: String,
    val beanClass: ClassDescriptor[?],
    factory: () => T
) extends BeanImpl[T](host, attrs):
  def ips: Seq[InjectionPointImpl]                                        = Seq.empty
  def createIn(cc: CreationalContextImpl[T], current: InjectionPoint): T = factory()
  def destroyIn(instance: T, cc: CreationalContextImpl[T]): Unit          = cc.release()

/** A parameter of an observer method. */
private[runtime] enum ObserverParameter:
  case EventParameter
  case Metadata
  case Injected(ip: InjectionPointImpl)

/** An observer method, declared by a bean or added by an extension (S §9.4, §11.1.3, 8.1). Its attributes can be changed
  * by `ProcessObserverMethod` (or, for a synthetic one, set in `AfterBeanDiscovery`) until the bootstrap registers it;
  * `notifyWith` replaces its notification.
  */
private[runtime] abstract class ObserverBase(
    val declaring: BeanImpl[?],
    initialType: Type,
    initialKeys: Set[QualifierKey],
    initialQualifiers: Seq[Annotation],
    initialAsync: Boolean,
    initialConditional: Boolean,
    initialPriority: Int
) extends ObserverMethod[Any]:

  @volatile var observedType: Type                    = initialType
  @volatile var keys: Set[QualifierKey]               = initialKeys
  @volatile var qualifierAnnotations: Seq[Annotation] = initialQualifiers
  @volatile var async: Boolean                        = initialAsync
  @volatile var conditional: Boolean                  = initialConditional
  @volatile var priority: Int                         = initialPriority

  /** `during` of `@Observes`, or what a configurator set (S §9.4.5, 8.4): a phase other than `InProgress` waits for the
    * transaction through `TransactionServices`.
    */
  @volatile var phase: TransactionPhase = TransactionPhase.InProgress

  /** Whether a configurator set the observed type; a synthetic observer needs it (S §11.5.3). */
  @volatile var observedTypeSet: Boolean = false

  @volatile var beanClassOverride: Option[ClassDescriptor[?]] = None

  /** `@WithAnnotations` on a `ProcessAnnotatedType` observer: the annotation classes a type must carry (S §11.5.6). */
  @volatile var withAnnotations: Seq[SymbolId] = Seq.empty

  /** Set by `ObserverMethodConfigurator.notifyWith`. */
  @volatile var replacement: Option[(Any, EventMetadata) => Unit] = None

  def id: String

  /** For an observed type without type arguments: the class of the event parameter, to match events whose class has no
    * descriptor (8.1). `None` for a synthetic observer.
    */
  def eventClass: Option[Class[?]]

  def ips: Seq[InjectionPointImpl]

  final def notify(event: Any, metadata: EventMetadata): Unit = replacement match
    case Some(f) => f(event, metadata)
    case None    => notifyDeclared(event, metadata)

  protected def notifyDeclared(event: Any, metadata: EventMetadata): Unit

  // ---- ObserverMethod (S §11.1.3)
  final def beanClass: ClassDescriptor[?]       = beanClassOverride.getOrElse(declaring.beanClass)
  final def observedQualifiers: Set[Annotation] = qualifierAnnotations.toSet
  final def reception: Reception                = if conditional then Reception.IfExists else Reception.Always
  final def transactionPhase: TransactionPhase  = phase
  final def isAsync: Boolean                    = async

  override def toString: String = "observer " + id + "(" + observedType.show + ")"

/** An observer method of a bean (S §9.4). Its call is a business method invocation of its bean (S §7.2); the receiver
  * and the dependents injected into its parameters are destroyed when it returns.
  */
private[runtime] final class ObserverImpl(
    host: Host,
    declaring: BeanImpl[?],
    val method: Method[?],
    observedType0: Type,
    keys0: Set[QualifierKey],
    qualifiers0: Seq[Annotation],
    async0: Boolean,
    conditional0: Boolean,
    priority0: Int,
    val parameters: Seq[ObserverParameter],
    eventClass0: Class[?]
) extends ObserverBase(declaring, observedType0, keys0, qualifiers0, async0, conditional0, priority0):

  def id: String = declaring.id + "." + method.name

  def eventClass: Option[Class[?]] = Some(eventClass0)

  /** The @AroundInvoke chain of the observer method (9.3), set by the bootstrap. */
  @volatile var chain: Chain = Chain.empty(InterceptionKind.AroundInvoke)

  def ips: Seq[InjectionPointImpl] = parameters.collect { case ObserverParameter.Injected(ip) => ip }

  protected def notifyDeclared(event: Any, metadata: EventMetadata): Unit =
    host.observerReceiver(declaring, conditional) match
      case None => ()
      case Some(receiver) =>
        val temp = CreationalContextImpl[Any](None)
        try
          val args = parameters.map {
            case ObserverParameter.EventParameter => event
            case ObserverParameter.Metadata       => metadata
            case ObserverParameter.Injected(ip)   => host.inject(ip, temp, host.emptyInjectionPoint(ip.tpe))
          }
          Chain.invoke(chain, host, receiver.obj, method, args)
        finally
          temp.release()
          receiver.release()

/** An observer method added by an extension in `AfterBeanDiscovery` (S §11.5.3): its observed type and its notification
  * (`notifyWith`, a Scala function) are set through the configurator; the bootstrap rejects it without either.
  */
private[runtime] final class SyntheticObserver(declaring: ExtensionBean[?], val index: Int)
    extends ObserverBase(declaring, Sym.AnyType, Set.empty, Seq.empty, false, false, Sym.DefaultObserverPriority):
  def id: String                   = declaring.id + ".addObserverMethod[" + index + "]"
  def eventClass: Option[Class[?]] = None
  def ips: Seq[InjectionPointImpl] = Seq.empty
  protected def notifyDeclared(event: Any, metadata: EventMetadata): Unit =
    throw new IllegalStateException("The synthetic observer " + id + " has no notifyWith")
