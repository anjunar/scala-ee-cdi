package com.anjunar.scalaee.cdi.runtime

import scala.collection.mutable.ArrayBuffer
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

import com.anjunar.scalaee.cdi.context.{
  ApplicationScoped,
  BeforeDestroyed,
  ContextNotActiveException,
  Dependent,
  Destroyed,
  Initialized,
  RequestScoped
}
import com.anjunar.scalaee.cdi.event.{NotificationOptions, ObserverException, Shutdown, Startup, TransactionPhase}
import com.anjunar.scalaee.cdi.inject.{AmbiguousResolutionException, Instance, UnproxyableResolutionException, UnsatisfiedResolutionException}
import com.anjunar.scalaee.cdi.se.SeContainer
import com.anjunar.scalaee.cdi.spi.*
import com.anjunar.scalaee.reflection.*

/** One container: its beans, resolvers and contexts, and everything instances need at run time (architecture document
  * 3.6, Weld's `BeanManagerImpl` and contexts). The bootstrap fills it; afterwards it is read-only but for the contexts.
  */
private[runtime] final class Runtime(val registry: ClassRegistry, val mode: BootstrapMode) extends Host:

  val meta: Meta   = Meta(registry)
  val types: Types = Types(registry)

  val singletons         = SingletonContext()
  val dependentContext   = DependentContext()
  val applicationContext = ApplicationContext(this)
  val requestContext     = RequestContext(this)
  val sessionContext     = SessionContext(this)

  /** The dependents of lookups that belong to no bean: `SeContainer.select`, `BeanManager.createInstance`. */
  val rootContext: CreationalContextImpl[Any] = CreationalContextImpl[Any](None)

  @volatile var beans: Seq[BeanImpl[?]]                 = Seq.empty
  @volatile var resolver: Resolver                      = Resolver(types, Seq.empty)
  @volatile var observerResolver: ObserverResolver      = ObserverResolver(types, Seq.empty)
  @volatile var lifecycleResolver: ObserverResolver     = ObserverResolver(types, Seq.empty)
  @volatile var extensions: Seq[ExtensionBean[?]]       = Seq.empty
  @volatile var diagnostics: Seq[Diagnostic]            = Seq.empty
  @volatile var running: Boolean                        = false
  @volatile var hasContextLifecycleObservers: Boolean   = false

  /** The contexts extensions added for their pseudo-scopes (S §11.5.3), by scope. */
  @volatile var contexts: Map[SymbolId, Context] = Map.empty

  /** The enabled interceptors, for `BeanManager.resolveInterceptors` (S §11.3.13). */
  @volatile var interceptors: Seq[InterceptorInfo] = Seq.empty

  /** The enabled decorators, for `BeanManager.resolveDecorators` (S §11.3.12). */
  @volatile var decorators: Seq[DecoratorInfo] = Seq.empty

  /** Where the bootstrap stands, for the operations S §23.3 refuses before `AfterBeanDiscovery` or before
    * `AfterDeploymentValidation` is fired. No reference is created before `AfterDeploymentValidation`, which is what
    * lets the definitions run while a native image is built (Prepared, ADR-C18).
    */
  @volatile var afterBeanDiscoveryFired: Boolean         = false
  @volatile var afterDeploymentValidationFired: Boolean = false

  def requireAfterBeanDiscovery(operation: String): Unit =
    if !afterBeanDiscoveryFired then
      throw new IllegalStateException("BeanManager." + operation + " is called before AfterBeanDiscovery is fired (S §23.3)")

  def requireAfterDeploymentValidation(operation: String): Unit =
    if !afterDeploymentValidationFired then
      throw new IllegalStateException("BeanManager." + operation + " is called before AfterDeploymentValidation is fired (S §23.3)")

  val beanManager: BeanManagerImpl = BeanManagerImpl(this)

  // Asynchronous observers run on the platform's executor (Platform: virtual threads on the JVM, the event loop on
  // Scala.js) unless the caller passes an ExecutionContext (8.3). The executor is created on the first asynchronous
  // event, never while the bootstrap runs: a runtime prepared at image build time (Prepared) must hold no executor in
  // the image heap.
  @volatile private var asyncExecutor: Option[(ExecutionContext, () => Unit)] = None
  @volatile private var asyncClosed: Boolean                                 = false

  private def defaultAsync: Option[ExecutionContext] =
    if mode == BootstrapMode.Validate then None
    else
      asyncExecutor.orElse(synchronized {
        if asyncExecutor.isEmpty && !asyncClosed then asyncExecutor = Some(Platform.asyncExecutor())
        asyncExecutor
      }).map(_._1)

  def requireRun(what: String): Unit =
    if mode == BootstrapMode.Validate then
      throw new IllegalStateException(what + " is refused while the container runs in validation mode (12.5)")

  // ---- Host

  def inject(ip: InjectionPointImpl, cc: CreationalContextImpl[?], current: InjectionPoint): Any = ip.target match
    case Target.ToBean(bean)       => reference(bean, cc, ip)
    case Target.ToInstance(tpe)    => InstanceImpl[Any](this, tpe, ip.keys, ip.qualifierAnnotations, cc, Some(ip))
    case Target.ToEvent(tpe)       => EventImpl[Any](this, tpe, ip.keys, ip.qualifierAnnotations, Some(ip))
    case Target.ToInjectionPoint           => current
    case Target.ToBeanManager              => beanManager
    case Target.ToRequestContextController => RequestContextControllerImpl(this)
    case Target.ToSessionContextController => SessionContextControllerImpl(this)
    case Target.ToEventMetadata            => throw new IllegalStateException("EventMetadata is injected into observer methods only: " + ip)
    case Target.ToBeanMetadata =>
      ip.bean.getOrElse(throw new IllegalStateException("No bean metadata for " + ip + ": the instance is not contextual"))
    case Target.ToInterceptedBean =>
      cc.intercepted.getOrElse(throw new IllegalStateException("No intercepted bean for " + ip + ": the intercepted instance is not contextual"))
    case Target.ToDelegate =>
      cc.delegate.getOrElse(throw new IllegalStateException("No delegate for " + ip + ": a decorator is created by the container for the instance it decorates (9.4)"))
    case Target.ToInterceptionFactory(product, plan) => InterceptionFactoryImpl[Any](this, product, plan, cc)
    case Target.ToValue(value)     => value
    case Target.Unresolved         => throw new UnsatisfiedResolutionException("Unresolved injection point " + ip)

  // A delegating interception proxy (9.1) is unwrapped: the container calls the class's own methods on the instance.
  def receiver(bean: BeanImpl[?], conditional: Boolean): Option[Receiver] = bean match
    case m: ManagedBean[?] if m.delegatingInterception =>
      receiverOf(bean, conditional).map(r => Receiver(m.unwrap(r.obj), r.release))
    case _ => receiverOf(bean, conditional)

  // S §9.5: "If there is no context active for the scope to which the bean declaring the observer method belongs, then
  // the observer method should not be called." 1.0 threw ContextNotActiveException to the caller of fire, for a
  // conditional observer too (A-C3 of the Anjunar stack plan, 1.1).
  def observerReceiver(bean: BeanImpl[?], conditional: Boolean): Option[Receiver] =
    if scopeInactive(bean) then None else receiver(bean, conditional)

  private def scopeInactive(bean: BeanImpl[?]): Boolean = bean match
    case _: ExtensionBean[?] | _: ObjectBean[?]           => false
    case b if b.isDependent || b.scope == Sym.Singleton => false
    case b                                              => !contextOf(b.scope).exists(_.isActive)

  private def receiverOf(bean: BeanImpl[?], conditional: Boolean): Option[Receiver] = bean match
    case e: ExtensionBean[?] => Some(Receiver(e.instance.asInstanceOf[AnyRef], Runtime.Noop))
    // Through the singleton context, so that the object's interceptors are created once (ADR-C17).
    case o: ObjectBean[?]    => Some(Receiver(contextual(o).asInstanceOf[AnyRef], Runtime.Noop))
    case b if b.isDependent =>
      requireRun("Creating " + b)
      val cc       = CreationalContextImpl[Any](Some(b.asInstanceOf[Contextual[Any]]))
      val instance = b.asInstanceOf[BeanImpl[Any]].createIn(cc, emptyInjectionPoint(b.attributes.typeSeq.head))
      Some(Receiver(instance.asInstanceOf[AnyRef], () => b.destroyAny(instance, cc)))
    case b if b.scope == Sym.Singleton =>
      if conditional then singletons.get(b).map(i => Receiver(i.asInstanceOf[AnyRef], Runtime.Noop))
      else Some(Receiver(contextual(b).asInstanceOf[AnyRef], Runtime.Noop))
    case b =>
      val context = activeContext(b)
      val bean    = b.asInstanceOf[BeanImpl[Any]]
      if conditional then context.get(bean).map(i => Receiver(i.asInstanceOf[AnyRef], Runtime.Noop))
      else
        requireRun("Creating " + b)
        Some(Receiver(context.get(bean, CreationalContextImpl[Any](Some(bean))).asInstanceOf[AnyRef], Runtime.Noop))

  def emptyInjectionPoint(tpe: Type): InjectionPoint =
    SyntheticInjectionPoint(tpe, Set(meta.defaultAnnotation), None, None, None)

  // The interceptor instances of every intercepted instance, by identity (ADR-C17); removed when it is destroyed.
  private val interceptorRegistry = new java.util.IdentityHashMap[AnyRef, Map[InterceptorInfo, AnyRef]]()

  def createInterceptor(info: InterceptorInfo, cc: CreationalContextImpl[?]): AnyRef =
    val child    = CreationalContextImpl[Any](Some(info.bean.asInstanceOf[Contextual[Any]]))
    child.intercepted = cc.contextual.collect { case b: Bean[?] => b }
    val instance = info.bean.createIn(child, emptyInjectionPoint(info.bean.attributes.typeSeq.head))
    cc.addDependent(info.bean, instance, child)
    instance.asInstanceOf[AnyRef]

  def proxyFactory: com.anjunar.scalaee.reflection.intercept.ProxyFactory = registry.proxies

  def interceptorsOf(target: AnyRef): Map[InterceptorInfo, AnyRef] =
    interceptorRegistry.synchronized(Option(interceptorRegistry.get(target)).getOrElse(Map.empty))

  def registerInterceptors(target: AnyRef, instances: Map[InterceptorInfo, AnyRef]): Unit =
    interceptorRegistry.synchronized { val _ = interceptorRegistry.put(target, instances) }

  def unregisterInterceptors(target: AnyRef): Unit =
    interceptorRegistry.synchronized { val _ = interceptorRegistry.remove(target) }

  // The decorators of every decorated instance, by identity (9.4); removed when it is destroyed.
  private val decorationRegistry = new java.util.IdentityHashMap[AnyRef, Decoration]()

  def createDecorator(info: DecoratorInfo, cc: CreationalContextImpl[?], delegate: AnyRef): AnyRef =
    val child = CreationalContextImpl[Any](Some(info.bean.asInstanceOf[Contextual[Any]]))
    child.intercepted = cc.contextual.collect { case b: Bean[?] => b }
    child.delegate = Some(delegate)
    val instance = info.bean.createIn(child, emptyInjectionPoint(info.bean.attributes.typeSeq.head))
    cc.addDependent(info.bean, instance, child)
    instance.asInstanceOf[AnyRef]

  def decorationOf(target: AnyRef): Option[Decoration] =
    decorationRegistry.synchronized(Option(decorationRegistry.get(target)))

  def registerDecoration(target: AnyRef, decoration: Decoration): Unit =
    decorationRegistry.synchronized { val _ = decorationRegistry.put(target, decoration) }

  def unregisterDecoration(target: AnyRef): Unit =
    decorationRegistry.synchronized { val _ = decorationRegistry.remove(target) }

  def withRequestContext[R](body: => R): R =
    if requestContext.isActive then body
    else
      val _ = requestContext.activateFresh()
      try body
      finally requestContext.deactivateCurrent()

  private[runtime] def fireContextLifecycle(
      annSym: SymbolId,
      inst: => scala.annotation.StaticAnnotation,
      scopeSym: SymbolId,
      payload: Any = Runtime.ContextEventPayload,
      payloadType: Type = Sym.AnyRefType
  ): Unit =
    if mode == BootstrapMode.Run && hasContextLifecycleObservers then
      val values = Map("value" -> AnnotationValue.ClassRef(Type.Class(scopeSym)))
      val key    = QualifierKey(annSym, values)
      val ann    = meta.made(inst, annSym, values)
      fireSync(payload, payloadType, Set(key), Seq(ann), None)

  def instanceOwnedBy(cc: CreationalContextImpl[?]): Instance[Any] =
    InstanceImpl[Any](this, Sym.AnyType, Set.empty, Seq.empty, cc, None)

  // ---- type-level metadata

  /** Type-level metadata by CDI's rules (4.8, ADR-C06): the class's own annotations, then those of its superclasses
    * whose annotation class carries CDI's `@Inherited`, nearest first; a scope only if no class in between declares one.
    * Traits contribute nothing. What an extension changed is not included: that is the bootstrap's overlay (10.2).
    */
  def typeLevel(d: ClassDescriptor[?]): Seq[Annotation] =
    val result      = ArrayBuffer.from(d.declaredAnnotations)
    var scopeClosed = d.declaredAnnotations.exists(meta.isScope)
    val superclasses = d.baseTypes.drop(1).flatMap(types.key).flatMap(registry.bySymbol).filter(_.kind == ClassKind.Class)
    for s <- superclasses do
      val own = s.declaredAnnotations
      for a <- own if meta.isCdiInherited(a) && !meta.isScope(a) && !result.exists(_.annotationType == a.annotationType) do result += a
      if !scopeClosed && own.exists(meta.isScope) then
        own.filter(a => meta.isScope(a) && meta.isCdiInherited(a)).foreach(result += _)
        scopeClosed = true
    result.toVector

  // ---- references

  /** A contextual reference of `bean` (S §6.5.3): pseudo-scopes need no proxy (7.1); a normal-scoped bean's is its client
    * proxy (7.2), which must implement the type `ip` requires. A `@Dependent` instance becomes a dependent object of
    * `parent`; `ip` is what its own `InjectionPoint` injection receives.
    */
  def reference(bean: BeanImpl[?], parent: CreationalContextImpl[?], ip: InjectionPoint): Any = bean match
    case e: ExtensionBean[?] => e.instance
    case m: ManagedBean[?] if !m.normalScoped && proxies.wrapperUnproxyable(m, ip.tpe).isDefined =>
      throw new UnproxyableResolutionException(
        "The " + m + " is wrapped in a delegating interception proxy, which cannot be referenced as " + ip.tpe.show + ": " +
          proxies.wrapperUnproxyable(m, ip.tpe).getOrElse("") + " (S §3.10, 9.1)"
      )
    case b if b.isDependent =>
      requireRun("Creating " + b)
      val child    = CreationalContextImpl[Any](Some(b.asInstanceOf[Contextual[Any]]))
      val instance = b.asInstanceOf[BeanImpl[Any]].createIn(child, ip)
      parent.addDependent(b, instance, child)
      instance
    case b if b.scope == Sym.Singleton => contextual(b)
    case b if b.normalScoped           => clientReference(b, ip.tpe)
    case b =>
      requireRun("Creating " + b)
      val bean = b.asInstanceOf[BeanImpl[Any]]
      activeContext(b).get(bean, CreationalContextImpl[Any](Some(bean)))

  val proxies: ClientProxies = ClientProxies(this)

  /** The client proxy of a normal-scoped bean as a reference of type `required` (7.2): created without its context
    * being active, which only its calls need (S §6.5.3); `UnproxyableResolutionException` when the proxy does not
    * implement `required` (S §5.4.1, §5.6.1).
    */
  def clientReference(b: BeanImpl[?], required: Type): AnyRef =
    requireRun("Creating a client proxy of " + b)
    proxies.planOf(b) match
      case Right(plan) if proxies.implements(plan, required) => proxies.proxyOf(b, plan)
      case _ =>
        throw new UnproxyableResolutionException(
          "The @" + b.scope.simpleName + " bean " + b.id + " cannot be referenced as " + required.show + ": " +
            proxies.unproxyable(b, required).getOrElse("") + " (S §3.10)"
        )

  /** Destroys the contextual instance of the normal-scoped bean `b` in the active context of its scope (S §5.6.1, §6.2). */
  def destroyContextual(b: BeanImpl[?]): Unit = activeContext(b) match
    case a: AlterableContext => a.destroy(b)
    case other =>
      throw new UnsupportedOperationException("The context of @" + b.scope.simpleName + " is no AlterableContext: " + other)

  /** The active context of the scope of `b` (S §6.5.1). */
  private def activeContext(b: BeanImpl[?]): Context =
    contextOf(b.scope) match
      case Some(c) if c.isActive => c
      case _                     => throw new ContextNotActiveException("No active context for the scope @" + b.scope.simpleName + " of " + b)

  /** The context of `scope`, active or not; `None` for a scope without one. */
  def contextOf(scope: SymbolId): Option[Context] =
    if scope == Sym.Singleton then Some(singletons)
    else if scope == Sym.Dependent then Some(dependentContext)
    else if scope == Sym.ApplicationScoped then Some(applicationContext)
    else if scope == Sym.RequestScoped then Some(requestContext)
    else if scope == Sym.SessionScoped then Some(sessionContext)
    else contexts.get(scope)

  private def contextual(b: BeanImpl[?]): Any =
    requireRun("Creating " + b)
    val bean = b.asInstanceOf[BeanImpl[Any]]
    singletons.get(bean, CreationalContextImpl[Any](Some(bean)))

  /** Effective qualifiers of a lookup: the given ones, or `@Default` (S §2.3.4). */
  def required(keys: Set[QualifierKey]): Set[QualifierKey] = if keys.isEmpty then Set(QualifierKey.Default) else keys

  /** Qualifiers of an event (S §9.1): the given ones and `@Qualifiers.Any`; `@Default` when nothing but `@Named` is given. */
  def eventKeys(keys: Set[QualifierKey]): Set[QualifierKey] =
    val withAny = keys + QualifierKey.AnyKey
    if keys.forall(_.annotationType == Sym.Named) then withAny + QualifierKey.Default else withAny

  /** Converts qualifier instances (`select`) to keys and structural views, rejecting non-qualifiers and repetitions. */
  def qualifiersOf(qualifiers: Seq[scala.annotation.StaticAnnotation], existing: Set[QualifierKey]): Seq[(QualifierKey, Annotation)] =
    val converted = qualifiers.map(meta.ofInstance)
    val types     = converted.map(_._1.annotationType) ++ existing.map(_.annotationType)
    if types.distinct.size != types.size then
      throw new IllegalArgumentException("A qualifier is given twice: " + converted.map(_._1.show).mkString(", "))
    converted

  // ---- events (8)

  /** The event types of an event (8.1): the base types of its run-time class, with the type arguments of the specified
    * type where it names the same class; for a class without descriptor the specified type and its closure.
    */
  def eventTypes(event: Any, specified: Type): (Seq[Type], Option[Class[?]]) =
    val descriptor = event match
      case r: AnyRef => describe(r)
      case _         => None
    descriptor match
      case Some(d) =>
        val args = if types.key(specified).contains(d.id) then specified.typeArguments else Seq.empty
        val own  = types.ofClass(d).map(t => if args.isEmpty then t else t.substitute(d.id, args))
        ((own ++ types.closure(specified)).distinct, None)
      case None =>
        (types.closure(specified), event match
          case r: AnyRef => Some(r.getClass)
          case _         => None)

  private def describe(value: AnyRef): Option[ClassDescriptor[?]] =
    val cls = value.getClass
    registry.forClass(cls).orElse {
      val parent = cls.getSuperclass
      if parent == null then None else registry.forClass(parent).filter(d => d.kind == ClassKind.Enum || d.kind == ClassKind.JavaEnum)
    }

  def fireSync(event: Any, specified: Type, keys: Set[QualifierKey], anns: Seq[Annotation], ip: Option[InjectionPoint]): Unit =
    requireRun("Firing an event")
    val (eventTypes0, runtimeClass) = eventTypes(event, specified)
    val effective                   = eventKeys(keys)
    val metadata                    = EventMetadataImpl(eventQualifiers(keys, anns), ip, eventTypes0.head)
    val observers                   = observerResolver.resolve(eventTypes0, effective, async = false, runtimeClass)
    // A transactional observer (S §9.4.5, 8.4) waits for the transaction that is active when the event is fired, asked
    // once per event; without one it is notified with the others.
    var transaction: Option[TransactionServices] = None
    var asked                                    = false
    // The container's own two events say in the log who hears them (11.7).
    val told = (specified eq Sym.StartupType) || (specified eq Sym.ShutdownType)
    observers.foreach { o =>
      if o.phase == TransactionPhase.InProgress then
        if told then tellNotified(o, specified, o.notify(event, metadata)) else o.notify(event, metadata)
      else
        if !asked then
          asked = true
          transaction = transactionServices().filter(_.isActive)
        transaction match
          case None => o.notify(event, metadata)
          case Some(ts) =>
            val phase = o.phase
            ts.register(phase, () => notifyDeferred(o, phase, event, metadata))
    }

  /** The notification of an observer of `Startup` or `Shutdown`, with its name, its priority and how long it took in the
    * log (11.7), also where it fails.
    */
  private def tellNotified(o: ObserverBase, event: Type, notification: => Unit): Unit =
    val named = event.show + ": " + o.id + " (priority " + o.priority + ")"
    StartupLog.debug(named + " begins")
    val begun = System.nanoTime()
    try notification
    catch
      case t: Throwable =>
        StartupLog.info(named + " failed after " + Elapsed.since(begun))
        throw t
    StartupLog.info(named + " took " + Elapsed.since(begun))

  /** A transactional observer's notification in its phase (S §9.4.5): in a request context, which is activated for it
    * if none is active, as Weld does; its failure is caught and written to the standard error stream, and reaches neither
    * the transaction nor the other observers (S §9.5).
    */
  private def notifyDeferred(o: ObserverBase, phase: TransactionPhase, event: Any, metadata: EventMetadata): Unit =
    try withRequestContext(o.notify(event, metadata))
    catch
      case NonFatal(t) =>
        System.err.println("[scala-ee-cdi] the transactional observer " + o.id + " (" + phase + ") failed, which is ignored (S §9.5): " + t)

  // ---- transactional observers (8.4, ADR-C10)

  /** The `TransactionServices` bean, resolved by the bootstrap where transactional observers exist (C209). */
  @volatile var transactionServicesBean: Option[BeanImpl[?]] = None

  /** Its contextual reference, created on the first event that has a transactional observer. */
  @volatile private var transactionServicesReference: Option[TransactionServices] = None

  private def transactionServices(): Option[TransactionServices] =
    transactionServicesBean.map { b =>
      transactionServicesReference.getOrElse {
        val ts = reference(b, rootContext, emptyInjectionPoint(Sym.TransactionServicesType)).asInstanceOf[TransactionServices]
        transactionServicesReference = Some(ts)
        ts
      }
    }

  def fireAsync[U](event: U, specified: Type, keys: Set[QualifierKey], anns: Seq[Annotation], ip: Option[InjectionPoint], options: NotificationOptions): Future[U] =
    requireRun("Firing an event")
    val (eventTypes0, runtimeClass) = eventTypes(event, specified)
    val effective                   = eventKeys(keys)
    val metadata                    = EventMetadataImpl(eventQualifiers(keys, anns), ip, eventTypes0.head)
    val observers                   = observerResolver.resolve(eventTypes0, effective, async = true, runtimeClass)
    val ec = options.executionContext.orElse(defaultAsync).getOrElse(throw new IllegalStateException("No ExecutionContext"))
    Future {
      val failures = ArrayBuffer.empty[Throwable]
      observers.foreach { o =>
        try withRequestContext(o.notify(event, metadata))
        catch case NonFatal(t) => failures += t
      }
      if failures.nonEmpty then
        val e = ObserverException(failures.size.toString + " asynchronous observer(s) of " + eventTypes0.head.show + " failed")
        failures.foreach(e.addSuppressed)
        throw e
      event
    }(using ec)

  private def eventQualifiers(keys: Set[QualifierKey], anns: Seq[Annotation]): Set[Annotation] =
    val base = anns.toSet + meta.anyAnnotation
    if keys.forall(_.annotationType == Sym.Named) then base + meta.defaultAnnotation else base

  // ---- lifecycle

  def start(): Unit =
    running = true
    applicationContext.activate()
    fireSync(new Startup, Sym.StartupType, Set.empty, Seq.empty, None)

  /** `Shutdown`, then the contexts, then `BeforeShutdown` to the extensions (S §9.6.2, §11.5.5, §24.3). */
  def shutdown(): Unit =
    val wasRunning = synchronized {
      val r = running
      running = false
      r
    }
    if wasRunning then
      val begun = System.nanoTime()
      StartupLog.info("CDI stops")
      try fireSync(new Shutdown, Sym.ShutdownType, Set.empty, Seq.empty, None)
      finally
        try
          try requestContext.deactivateCurrent()
          finally sessionContext.destroyAll()
        finally
          try applicationContext.deactivate()
          finally
            rootContext.release()
            singletons.destroyAll()
            val event = new BeforeShutdown {}
            lifecycleResolver
              .resolve(Seq(Type.Class(Sym.BeforeShutdown), Sym.AnyType), Set(QualifierKey.AnyKey, QualifierKey.Default), async = false, None)
              .foreach(o => o.notify(event, EventMetadataImpl(Set(meta.anyAnnotation), None, Type.Class(Sym.BeforeShutdown))))
            closeAsync()
            StartupLog.info("CDI has stopped after " + Elapsed.since(begun))

  /** A container that does not start because `AfterDeploymentValidation` found a problem (F-C4-13): destroys what the
    * observers of `AfterDeploymentValidation` created, the application-scoped instances first, without the context
    * events and without `BeforeShutdown`, since neither `@Initialized` nor `Startup` was fired.
    */
  def discard(): Unit =
    try
      try requestContext.deactivateCurrent()
      finally applicationContext.close()
    finally
      rootContext.release()
      singletons.destroyAll()
      closeAsync()

  private def closeAsync(): Unit =
    synchronized {
      asyncClosed = true
      asyncExecutor
    }.foreach(_._2())

private[runtime] object Runtime:
  val Noop: () => Unit           = () => ()
  val ContextEventPayload: AnyRef = new AnyRef { override def toString: String = "context" }

private[runtime] final class EventMetadataImpl(val qualifiers: Set[Annotation], val injectionPoint: Option[InjectionPoint], val tpe: Type)
    extends EventMetadata

/** Programmatic lookup (S §5.6, 6.5). Dependent instances are dependent objects of `owner`: the bean that holds this
  * `Instance`, or the container for `SeContainer.select`.
  */
private[runtime] final class InstanceImpl[T](
    rt: Runtime,
    requiredType: Type,
    keys: Set[QualifierKey],
    anns: Seq[Annotation],
    owner: CreationalContextImpl[?],
    ip: Option[InjectionPointImpl]
) extends Instance[T]:

  private def effective = rt.required(keys)

  /** A built-in `@Dependent` bean this lookup resolves to, instead of the application's beans: `Left` with the reason
    * when the lookup asks for one that it may not have, which leaves it unsatisfied.
    */
  private def builtIn: Option[Either[String, BuiltInBean[Any]]] = rt.types.key(requiredType) match
    case Some(s) if s == Sym.Bean && MetadataRule.asksBean(keys) =>
      Some(metadata(declaring => MetadataRule.bean(rt.types, requiredType, keys, ip.flatMap(_.member), declaring, isInterceptor, isDecorator)))
    case Some(s) if (s == Sym.InterceptorMetadata || s == Sym.DecoratorMetadata) && MetadataRule.asksOwn(keys) =>
      val interceptor = s == Sym.InterceptorMetadata
      val metadataOf: BeanImpl[?] => Option[AnyRef] =
        if interceptor then b => rt.interceptors.find(_.bean eq b).map(_.metadata)
        else b => rt.decorators.find(_.bean eq b).map(_.metadata)
      Some(metadata(declaring => MetadataRule.own(rt.types, requiredType, declaring, interceptor, metadataOf)))
    case Some(s) if s == Sym.RequestContextController || s == Sym.SessionContextController => builtInController(s).map(Right(_))
    case _                                                                               => None

  private def isInterceptor(b: BeanImpl[?]): Boolean = rt.interceptors.exists(_.bean eq b)
  private def isDecorator(b: BeanImpl[?]): Boolean   = rt.decorators.exists(_.bean eq b)

  /** Bean metadata (S §5.5.8) through an `Instance`: what the `Instance`'s injection point could inject as the required
    * type with these qualifiers, under the same restrictions, decided by `rule` for the bean that declares it (6.5). An
    * `Instance` that is not injected belongs to no bean and has no metadata.
    */
  private def metadata(rule: Option[BeanImpl[?]] => Either[String, Target]): Either[String, BuiltInBean[Any]] =
    ip match
      case None => Left("this Instance is not injected into a bean, so it has no bean metadata to obtain")
      case Some(point) =>
        rule(point.metadataOwner).flatMap {
          case Target.ToBeanMetadata    => point.bean.toRight("the Instance's injection point belongs to no bean")
          case Target.ToInterceptedBean => owner.intercepted.toRight("the intercepted instance is not contextual")
          case Target.ToValue(value)    => Right(value)
          case other                    => Left("not bean metadata: " + other)
        }.flatMap(value => builtInBean(requiredType.show, Seq(requiredType), metadataQualifiers, () => value).toRight("no descriptor for @Dependent"))

  /** The qualifiers of a metadata bean as this lookup asks for it: `@Default` unless `@Intercepted` or `@Decorated`. */
  private def metadataQualifiers: (Set[QualifierKey], Seq[Annotation]) =
    if keys.isEmpty then (Set(QualifierKey.Default, QualifierKey.AnyKey), Seq(rt.meta.defaultAnnotation, rt.meta.anyAnnotation))
    else (keys + QualifierKey.AnyKey, anns :+ rt.meta.anyAnnotation)

  /** The built-in `@Dependent` controllers of the request and the session context (7.4, 7.6), for a lookup of their
    * type with `@Default` that no application bean satisfies.
    */
  private def builtInController(s: SymbolId): Option[BuiltInBean[Any]] =
    val controller: (String, () => Any) =
      if s == Sym.RequestContextController then ("com.anjunar.scalaee.cdi.context.RequestContextController", () => RequestContextControllerImpl(rt))
      else ("com.anjunar.scalaee.cdi.context.SessionContextController", () => SessionContextControllerImpl(rt))
    if effective.subsetOf(Set(QualifierKey.Default, QualifierKey.AnyKey)) && rt.resolver.matching(requiredType, effective).beans.isEmpty then
      builtInBean(
        controller._1,
        Seq(Type.Class(s)),
        (Set(QualifierKey.Default, QualifierKey.AnyKey), Seq(rt.meta.defaultAnnotation, rt.meta.anyAnnotation)),
        controller._2
      )
    else None

  private def builtInBean(id: String, types: Seq[Type], qualifiers: (Set[QualifierKey], Seq[Annotation]), create: () => Any): Option[BuiltInBean[Any]] =
    rt.registry.bySymbol(Sym.Dependent).map { d =>
      BuiltInBean[Any](
        rt,
        Attributes(types ++ Seq(Sym.AnyRefType, Sym.AnyType), qualifiers._1, qualifiers._2, Sym.Dependent, None, Set.empty, isAlternative = false, priority = None),
        id,
        "built-in bean",
        d,
        create
      )
    }

  private def resolution(found: Option[Either[String, BuiltInBean[Any]]]): Resolution = found match
    case Some(Right(b)) => Resolution.Resolved(b)
    case Some(Left(_))  => Resolution.Unsatisfied
    case None           => rt.resolver.resolve(requiredType, effective)

  /** The injection point a bean created here sees (6.6): this `Instance`'s, with the required type and qualifiers of
    * the `select`.
    */
  private def injectionPoint: InjectionPoint =
    SyntheticInjectionPoint(
      requiredType,
      if keys.isEmpty then Set(rt.meta.defaultAnnotation) else anns.toSet,
      ip.flatMap(_.bean),
      ip.flatMap(_.member),
      ip.flatMap(_.annotated)
    )

  private def describe: String =
    requiredType.show + effective.toSeq.map(_.show).sorted.mkString(" ", " ", "")

  def get: T =
    val found = builtIn
    resolution(found) match
      case Resolution.Resolved(b) => rt.reference(b, owner, injectionPoint).asInstanceOf[T]
      case Resolution.Unsatisfied =>
        found match
          case Some(Left(reason)) => throw new UnsatisfiedResolutionException("No bean metadata for " + describe + ": " + reason + " (S §5.5.8)")
          case _                  => throw new UnsatisfiedResolutionException("No bean resolves for " + describe)
      case Resolution.Ambiguous(bs) => throw new AmbiguousResolutionException("Ambiguous: " + describe + " resolves to " + bs.map(_.toString).mkString(", "))
      case Resolution.Undecidable(rs) =>
        throw new UnsatisfiedResolutionException("Not decidable (5.3): " + describe + ": " + rs.mkString("; "))

  def select(qualifiers: scala.annotation.StaticAnnotation*): Instance[T] =
    val added = rt.qualifiersOf(qualifiers, keys)
    InstanceImpl[T](rt, requiredType, keys ++ added.map(_._1), anns ++ added.map(_._2), owner, ip)

  def select[U <: T](using token: TypeToken[U]): Instance[U] = InstanceImpl[U](rt, token.tpe, keys, anns, owner, ip)

  private def resolvable: Seq[BeanImpl[?]] = builtIn match
    case Some(Right(b)) => Seq(b)
    case Some(Left(_))  => Seq.empty
    case None           => rt.resolver.matching(requiredType, effective).beans

  def iterator: Iterator[T] = resolvable.iterator.map(b => rt.reference(b, owner, injectionPoint).asInstanceOf[T])

  def foreach[U](f: T => U): Unit = iterator.foreach(f)

  def isUnsatisfied: Boolean = resolution(builtIn) match
    case Resolution.Unsatisfied | Resolution.Undecidable(_) => true
    case _                                                    => false

  def isAmbiguous: Boolean = resolution(builtIn).isInstanceOf[Resolution.Ambiguous]

  /** A `@Dependent` instance obtained from this `Instance` is destroyed; for a client proxy, the contextual instance it
    * refers to is destroyed in its context (S §5.6.1).
    */
  def destroy(instance: T): Unit =
    if !owner.destroyDependent(instance) then
      val ref = instance.asInstanceOf[AnyRef]
      resolvable.find(b => b.normalScoped && b.clientProxy.exists(_ eq ref)) match
        case Some(b) => rt.destroyContextual(b)
        case None    => throw new UnsupportedOperationException("Not a @Dependent instance or client proxy obtained from this Instance: " + instance)

  def handle: Instance.Handle[T] = resolution(builtIn) match
    case Resolution.Resolved(b) => HandleImpl[T](b.asInstanceOf[BeanImpl[T]])
    case _                      => get; throw new IllegalStateException("unreachable")

  def handles: Iterator[Instance.Handle[T]] = resolvable.iterator.map(b => HandleImpl[T](b.asInstanceOf[BeanImpl[T]]))

  private final class HandleImpl[H](b: BeanImpl[H]) extends Instance.Handle[H]:
    @volatile private var value: Option[H] = None
    def bean: Bean[H] = b
    def get: H = synchronized {
      value.getOrElse {
        val v = rt.reference(b, owner, injectionPoint).asInstanceOf[H]
        value = Some(v)
        v
      }
    }
    // S §5.6.2: a dependent instance is destroyed; a normal-scoped bean's contextual instance is destroyed in its
    // context when that is active and alterable, as Weld's handle does.
    def destroy(): Unit = synchronized {
      value.foreach { v =>
        if b.isDependent then owner.destroyDependent(v)
        else if b.normalScoped then
          rt.contextOf(b.scope) match
            case Some(a: AlterableContext) if a.isActive => a.destroy(b)
            case _                                     => ()
      }
      value = None
    }

  override def toString: String = "Instance[" + describe + "]"

/** Fires events of type `T` (S §9.2). */
private[runtime] final class EventImpl[T](rt: Runtime, specified: Type, keys: Set[QualifierKey], anns: Seq[Annotation], ip: Option[InjectionPoint])
    extends com.anjunar.scalaee.cdi.event.Event[T]:

  def fire(event: T): Unit = rt.fireSync(event, specified, keys, anns, ip)

  def fireAsync[U <: T](event: U, options: NotificationOptions): Future[U] = rt.fireAsync(event, specified, keys, anns, ip, options)

  def select(qualifiers: scala.annotation.StaticAnnotation*): com.anjunar.scalaee.cdi.event.Event[T] =
    val added = rt.qualifiersOf(qualifiers, keys)
    EventImpl[T](rt, specified, keys ++ added.map(_._1), anns ++ added.map(_._2), ip)

  def select[U <: T](using token: TypeToken[U]): com.anjunar.scalaee.cdi.event.Event[U] = EventImpl[U](rt, token.tpe, keys, anns, ip)

/** CDI's `BeanManager` over one container (10.4), the AP0 subset. */
private[runtime] final class BeanManagerImpl(rt: Runtime) extends BeanManager:

  private def impl(b: Bean[?]): BeanImpl[?] = b match
    case i: BeanImpl[?] => i
    case other          => throw new IllegalArgumentException("Not a bean of this container: " + other)

  private def keysOf(qualifiers: Set[Annotation]): Set[QualifierKey] = qualifiers.map(a => rt.meta.key(a))

  def getBeans(tpe: Type, qualifiers: scala.annotation.StaticAnnotation*): Set[Bean[?]] =
    rt.requireAfterBeanDiscovery("getBeans")
    val keys = rt.qualifiersOf(qualifiers, Set.empty).map(_._1).toSet
    rt.resolver.matching(tpe, rt.required(keys)).beans.toSet

  def getBeans(name: String): Set[Bean[?]] =
    rt.requireAfterBeanDiscovery("getBeans")
    rt.resolver.byName(name).toSet

  def resolve[X](beans: Set[Bean[? <: X]]): Option[Bean[? <: X]] =
    rt.requireAfterBeanDiscovery("resolve")
    rt.resolver.select(beans.toSeq.map(impl).sortBy(_.id)) match
      case Resolution.Resolved(b)   => Some(b.asInstanceOf[Bean[? <: X]])
      case Resolution.Ambiguous(bs) => throw new AmbiguousResolutionException("Ambiguous: " + bs.map(_.toString).mkString(", "))
      case _                        => None

  def getReference(bean: Bean[?], beanType: Type, context: CreationalContext[?]): Any =
    rt.requireAfterDeploymentValidation("getReference")
    rt.reference(impl(bean), CreationalContextImpl.of(context), rt.emptyInjectionPoint(beanType))

  def createCreationalContext[T](contextual: Option[Contextual[T]]): CreationalContext[T] = CreationalContextImpl[T](contextual)

  def getContext(scope: SymbolId): Context =
    rt.contextOf(scope) match
      case Some(c) if c.isActive => c
      case _                     => throw new ContextNotActiveException("No active context for " + scope.fullName)

  def getContexts(scope: SymbolId): Seq[Context] = rt.contextOf(scope).toSeq

  def getEvent: com.anjunar.scalaee.cdi.event.Event[Any] = EventImpl[Any](rt, Sym.AnyType, Set.empty, Seq.empty, None)

  def createInstance(): Instance[Any] =
    rt.requireAfterDeploymentValidation("createInstance")
    InstanceImpl[Any](rt, Sym.AnyType, Set.empty, Seq.empty, rt.rootContext, None)

  def isQualifier(annotationType: SymbolId): Boolean          = rt.meta.isQualifier(annotationType)
  def isScope(annotationType: SymbolId): Boolean              = rt.meta.isPseudoScope(annotationType)
  def isNormalScope(annotationType: SymbolId): Boolean        = rt.meta.isNormalScope(annotationType)
  def isStereotype(annotationType: SymbolId): Boolean         = rt.meta.isStereotype(annotationType)
  def isInterceptorBinding(annotationType: SymbolId): Boolean = rt.meta.isInterceptorBinding(annotationType)

  def isMatchingBean(beanTypes: Set[Type], beanQualifiers: Set[Annotation], requiredType: Type, requiredQualifiers: Set[Annotation]): Boolean =
    beanTypes.exists(t => rt.types.assignable(t, requiredType).isYes) &&
      rt.required(keysOf(requiredQualifiers)).subsetOf(keysOf(beanQualifiers))

  def isMatchingEvent(eventType: Type, eventQualifiers: Set[Annotation], observedType: Type, observedQualifiers: Set[Annotation]): Boolean =
    Assignable.any(rt.types.closure(eventType).map(rt.types.observes(_, observedType))).isYes && keysOf(observedQualifiers).subsetOf(rt.eventKeys(keysOf(eventQualifiers)))

  /** An injection point whose dependency was not resolved, one of `createInjectionPoint` (S §23.3.15) or another
    * implementation's, is resolved here: an unsatisfied or ambiguous dependency fails now.
    */
  def getInjectableReference(injectionPoint: InjectionPoint, context: CreationalContext[?]): Any =
    rt.requireAfterDeploymentValidation("getInjectableReference")
    injectionPoint match
      case ip: InjectionPointImpl if ip.target != Target.Unresolved => rt.inject(ip, CreationalContextImpl.of(context), rt.emptyInjectionPoint(ip.tpe))
      case other =>
        val required = other match
          case ip: InjectionPointImpl => ip.requiredKeys
          case _                      => rt.required(keysOf(other.qualifiers))
        rt.resolver.resolve(other.tpe, required) match
          case Resolution.Resolved(b) => rt.reference(b, CreationalContextImpl.of(context), other)
          case Resolution.Ambiguous(bs) =>
            throw new AmbiguousResolutionException("Cannot inject " + other.tpe.show + ": ambiguous, " + bs.map(_.toString).mkString(", "))
          case r => throw new UnsatisfiedResolutionException("Cannot inject " + other.tpe.show + ": " + r)

  def validate(injectionPoint: InjectionPoint): Unit =
    rt.requireAfterBeanDiscovery("validate")
    rt.resolver.resolve(injectionPoint.tpe, rt.required(keysOf(injectionPoint.qualifiers))) match
      case Resolution.Resolved(_) => ()
      case r =>
        throw new DeploymentException(Seq(Diagnostic(Codes.Unsatisfied, Severity.Error, injectionPoint.tpe.show, r.toString)))

  def getExtension[E <: Extension](using token: TypeToken[E]): E =
    rt.extensions
      .find(e => token.tpe.classSymbol.contains(e.descriptor.id))
      .map(_.instance.asInstanceOf[E])
      .getOrElse(throw new IllegalArgumentException("No extension " + token.tpe.show + " in this container"))

  def resolveObserverMethods(event: Any, qualifiers: scala.annotation.StaticAnnotation*): Seq[ObserverMethod[?]] =
    rt.requireAfterBeanDiscovery("resolveObserverMethods")
    val keys                       = rt.eventKeys(rt.qualifiersOf(qualifiers, Set.empty).map(_._1).toSet)
    val (eventTypes, runtimeClass) = rt.eventTypes(event, Sym.AnyType)
    rt.observerResolver.resolve(eventTypes, keys, async = false, runtimeClass) ++
      rt.observerResolver.resolve(eventTypes, keys, async = true, runtimeClass)

  def resolveInterceptors(kind: InterceptionType, bindings: scala.annotation.StaticAnnotation*): Seq[Interceptor[?]] =
    rt.requireAfterBeanDiscovery("resolveInterceptors")
    if bindings.isEmpty then throw new IllegalArgumentException("resolveInterceptors needs at least one interceptor binding (S §11.3.13)")
    val annotations = bindings.map(rt.meta.annotationOf)
    for a <- annotations if !rt.meta.isInterceptorBinding(a) do
      throw new IllegalArgumentException(a.annotationType.fullName + " is not an interceptor binding")
    val keys = annotations.map(a => rt.meta.key(a)).toSet
    val interception = InterceptionKind.of(kind)
    rt.interceptors
      .filter(i => interception.handlerOf(i).isDefined && i.bindings.subsetOf(keys))
      .sortBy(i => (i.priority, i.id))
      .map(_.metadata)

  def resolveDecorators(types: Set[Type], qualifiers: scala.annotation.StaticAnnotation*): Seq[Decorator[?]] =
    rt.requireAfterBeanDiscovery("resolveDecorators")
    if types.isEmpty then throw new IllegalArgumentException("resolveDecorators needs at least one bean type (S §11.3.12)")
    val keys = rt.qualifiersOf(qualifiers, Set.empty).map(_._1).toSet ++ Set(QualifierKey.AnyKey) ++ (if qualifiers.isEmpty then Set(QualifierKey.Default) else Set.empty)
    rt.decorators
      .filter(i => i.delegate.requiredKeys.subsetOf(keys) && Assignable.any(types.toSeq.map(rt.types.decorates(_, i.delegate.tpe))).isYes)
      .sortBy(i => (i.priority, i.id))
      .map(_.metadata)

  def createAnnotatedType[X](descriptor: ClassDescriptor[X]): AnnotatedType[X] =
    AnnotatedTypeImpl(descriptor, rt.types.ofClass(descriptor).toSet, rt.typeLevel(descriptor))

  def getInjectionTargetFactory[T](annotatedType: AnnotatedType[T]): InjectionTargetFactory[T] = InjectionTargetFactoryImpl[T](rt, annotatedType)

  /** A producer's declaring bean (S §23.3.14): a managed bean, an object or an extension of this container whose class
    * has the member; `None` for a member of an object that is a bean, Scala's static member.
    */
  def getProducerFactory[X](member: AnnotatedMember, declaringBean: Option[Bean[X]]): ProducerFactory[X] =
    val m = member.member
    def declares(d: ClassDescriptor[?]): Boolean = m match
      case _: Method[?]      => d.methods.exists(_.id == m.id)
      case _: Property[?, ?] => d.properties.exists(_.id == m.id)
      case _                 => throw new IllegalArgumentException("A producer is a method or a property, not " + m.name + " (S §23.3.14)")
    val declaring: BeanImpl[?] = declaringBean match
      case Some(b: (ManagedBean[?] | ObjectBean[?] | ExtensionBean[?])) if rt.beans.exists(_ eq b) || b.isInstanceOf[ExtensionBean[?]] => b
      case Some(other) =>
        throw new IllegalArgumentException("Not a managed bean, object or extension of this container: " + other + " (S §23.3.14)")
      case None =>
        rt.beans.collect { case o: ObjectBean[?] if declares(o.beanClass) => o } match
          case Seq(o) => o
          case _ =>
            throw new IllegalArgumentException(
              m.declaringClass.fullName + "." + m.name + " is no member of an object that is a bean: a member of a class needs its declaring bean (S §23.3.14)"
            )
    if !declares(declaring.beanClass) then
      throw new IllegalArgumentException(declaring.beanClass.fullName + " has no member " + m.name + " (S §23.3.14)")
    ProducerFactoryImpl[X](rt, member, declaring)

  def createInjectionPoint(field: AnnotatedMember): InjectionPoint = field.member match
    case p: Property[?, ?] =>
      Bootstrap(rt, Options(discovery = false), Level.Definitions)
        .injectionPointOf(p.tpe, field.annotations, p, p, p.declaringClass.fullName + "." + p.name, false, Some(p.name))
    case other => throw new IllegalArgumentException("An injection point of a field is a property, not " + other.name + " (S §23.3.15)")

  def createInjectionPoint(parameter: AnnotatedParameter): InjectionPoint = parameter.declaringCallable.member match
    case owner: Executable =>
      val p = parameter.parameter
      Bootstrap(rt, Options(discovery = false), Level.Definitions).injectionPointOf(
        p.tpe,
        parameter.annotations,
        owner,
        p,
        owner.declaringClass.fullName + "." + owner.name + "(" + p.name + ")",
        p.isByName,
        None
      )
    case other => throw new IllegalArgumentException("A parameter belongs to a constructor or method, not " + other.name + " (S §23.3.15)")

  def createInterceptionFactory[T](context: CreationalContext[T], descriptor: ClassDescriptor[T]): InterceptionFactory[T] =
    InterceptionFactoryImpl[T](rt, descriptor.tpe, rt.proxies.productPlan(descriptor.tpe), CreationalContextImpl.of(context))

  def bootstrapMode: BootstrapMode = rt.mode

/** The running container (S §25.2, 11.5): `SeContainer` and `CDI.current`. */
private[runtime] final class Container(val rt: Runtime) extends SeContainer, CDI:

  private val root: Instance[Any] = rt.beanManager.createInstance()

  def get: Any                                                                                          = root.get
  def select(qualifiers: scala.annotation.StaticAnnotation*): Instance[Any]                                  = root.select(qualifiers*)
  def select[U](using token: TypeToken[U]): Instance[U]                                                     = root.select[U]
  def iterator: Iterator[Any]                                                                           = root.iterator
  def foreach[U](f: Any => U): Unit                                                                     = root.foreach(f)
  def isUnsatisfied: Boolean                                                                            = root.isUnsatisfied
  def isAmbiguous: Boolean                                                                              = root.isAmbiguous
  def destroy(instance: Any): Unit                                                                      = root.destroy(instance)
  def handle: Instance.Handle[Any]                                                                      = root.handle
  def handles: Iterator[Instance.Handle[Any]]                                                           = root.handles
  def isRunning: Boolean                                                                                = rt.running
  def beanManager: BeanManager                                                                          = rt.beanManager

  def close(): Unit =
    try rt.shutdown()
    finally RuntimeCDIProvider.unregister(this)
