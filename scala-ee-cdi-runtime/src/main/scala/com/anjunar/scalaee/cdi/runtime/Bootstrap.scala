package com.anjunar.scalaee.cdi.runtime

import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer
import scala.util.control.NonFatal

import com.anjunar.scalaee.cdi.context.{ActivateRequestContext, NormalScope}
import com.anjunar.scalaee.cdi.decorator.Decorator
import com.anjunar.scalaee.cdi.event.TransactionPhase
import com.anjunar.scalaee.cdi.inject.{Scope, Stereotype}
import com.anjunar.scalaee.cdi.interceptor.{Interceptor, InterceptorBinding}
import com.anjunar.scalaee.cdi.spi.*
import com.anjunar.scalaee.reflection.*

/** Which checks a bootstrap makes (ADR-C03): `Definitions` for a library module, whose dependencies an application may
  * satisfy; `Deployment` for an application and at run time.
  */
enum Level:
  case Definitions, Deployment

/** The options of `SeContainerInitializer` (S §25.1): they narrow what the registry offers, never add to it. */
private[runtime] final case class Options(
    discovery: Boolean = true,
    beanClasses: Seq[ClassDescriptor[?]] = Seq.empty,
    packages: Seq[(String, Boolean)] = Seq.empty,
    extensions: Seq[Extension] = Seq.empty,
    properties: Map[String, Any] = Map.empty
)

/** The bootstrap (architecture document 3.6, Weld's `WeldStartup`; S §24.2): extensions, `BeforeBeanDiscovery`,
  * discovery as a registry query (4.4), `ProcessAnnotatedType`, `AfterTypeDiscovery`, bean definitions with their
  * definition errors and, per bean, `ProcessInjectionPoint` and `ProcessBeanAttributes`, then `ProcessBean`,
  * `ProcessObserverMethod`, `AfterBeanDiscovery` with synthetic beans, observers and contexts, validation,
  * `AfterDeploymentValidation`. Every annotation is read through the overlay extensions configure (10.2), never from a
  * descriptor directly. The same code runs at run time and, in mode `Validate`, at build time (ADR-C02, ADR-C03). It
  * fills `rt` and returns every diagnostic; the caller decides what to throw.
  */
/** `overlay` holds the annotations extensions change in `BeforeBeanDiscovery` and `ProcessAnnotatedType` (10.2), or
  * those an `InjectionTargetFactory` was configured with (S §23.3.13).
  */
private[runtime] final class Bootstrap(rt: Runtime, options: Options, level: Level, overlay: Overlay = Overlay()) extends InvokerSite:

  private val problems = Problems()
  private val meta     = rt.meta
  private val types    = rt.types
  private val registry = rt.registry

  // The classes the SE options name and the types extensions add; they are beans without a bean-defining annotation,
  // as in a synthetic archive.
  private var explicitIds: Set[String] = Set.empty

  /** Whether `d` carries `s`, a type-level annotation CDI does not inherit (`@Vetoed`, `@Interceptor`), as extensions
    * left it; without the cache of [[typeLevel]], since discovery asks it of every class.
    */
  private def declares(d: ClassDescriptor[?], s: SymbolId): Boolean =
    overlay.typeAnnotations(d).getOrElse(d.declaredAnnotations).exists(_.annotationType == s)

  private def view(d: ClassDescriptor[?]): View = overlay.view(d)

  // Phase timings for profiling (17.6): printed to standard error when the system property
  // com.anjunar.scalaee.cdi.timings is "true" (parseBoolean of the property: Boolean.getBoolean is JVM only).
  private val timed = java.lang.Boolean.parseBoolean(System.getProperty("com.anjunar.scalaee.cdi.timings"))
  private var last  = System.nanoTime()
  private var interceptNanos = 0L
  // Extension observers whose notification of a lifecycle event was not decidable, reported once each (5.3).
  private val undecidableLifecycle = mutable.HashSet.empty[String]
  // The log has them too, at the level of debugging (11.7).
  private def phase(name: String): Unit =
    val told = StartupLog.tellsDebug
    if timed || told then
      val now  = System.nanoTime()
      val took = name + " " + ((now - last) / 100000) / 10.0 + " ms"
      if timed then System.err.println("[scala-ee-cdi] timing " + took)
      if told then StartupLog.debug("bootstrap: " + took)
      last = now

  /** The whole bootstrap: the definitions, then `AfterDeploymentValidation`. */
  def run(): Problems =
    define()
    afterDeploymentValidation()

  /** Everything before `AfterDeploymentValidation`: the extensions, discovery, the definitions and their events,
    * `AfterBeanDiscovery`, validation. It creates no contextual instance and starts no context, so it may run while a
    * native image is built (Prepared, 13.1).
    */
  def define(): Problems =
    val extensions = discoverExtensions()
    rt.extensions = extensions
    phase("extensions")

    val lifecycle          = ArrayBuffer.empty[ObserverBase]
    val extensionObservers = ArrayBuffer.empty[ObserverBase]
    for e <- extensions; m <- observerMethods(e.descriptor) do
      val v              = view(e.descriptor)
      val lifecycleEvent = m.parameters.find(v.isEvent(m, _)).exists(p => types.key(p.tpe).exists(Sym.Lifecycle.contains))
      observer(e, m, lifecycleEvent).foreach(o => if lifecycleEvent then lifecycle += o else extensionObservers += o)
    rt.lifecycleResolver = ObserverResolver(types, lifecycle.toVector)
    lifecycleObservers = lifecycle.toVector
    observed = lifecycleObservers.flatMap(o => types.key(o.observedType)).toSet

    val added = ArrayBuffer.empty[ClassDescriptor[?]]
    fire(e => BeforeBeanDiscoveryImpl(e, meta, overlay, typeLevel, d => beanTypes(d).toSet, added), Type.Class(Sym.BeforeBeanDiscovery))
    phase("BeforeBeanDiscovery")

    // The annotated type is built only when an extension observes ProcessAnnotatedType (E-C14: without extensions it
    // cost a third of the discovery phase).
    val typesObserved = observes(Sym.ProcessAnnotatedType)
    val discovered = discover(added.toVector).filter { d =>
      !typesObserved || {
        val pat = ProcessAnnotatedTypeImpl(overlay, meta, d, beanTypes(d).toSet, typeLevel(d))
        fire(_ => pat, Type.Applied(Type.Class(Sym.ProcessAnnotatedType), Seq(d.tpe)), o => carriesAny(d, o.withAnnotations))
        !pat.vetoed
      }
    }
    phase("discovery and ProcessAnnotatedType (" + discovered.size + " types)")

    fire(_ => new AfterTypeDiscovery {}, Type.Class(Sym.AfterTypeDiscovery))

    val beans     = ArrayBuffer.empty[BeanImpl[?]]
    val disposers = ArrayBuffer.empty[Disposer]
    // Interceptors and decorators first: every bean's chains are resolved against the complete set of enabled
    // interceptors (S §9.5), and its decorators against the enabled decorators (S §20.3).
    val (interceptorClasses, others) = discovered.partition(isInterceptorClass)
    val (decoratorClasses, beanClasses) = others.partition(isDecoratorClass)
    interceptorClasses.foreach(defineInterceptor)
    decoratorClasses.foreach(defineDecorator)
    rt.decorators = decorators.toVector
    val checkBaseTraits = interceptors.nonEmpty || explicitIds.nonEmpty
    mayHaveClassBindings = extensions.nonEmpty || !options.discovery || hasBoundClassInIndex
    registerBuiltInInterceptors()
    rt.interceptors = interceptors.toVector
    val observers = ArrayBuffer.empty[ObserverBase]
    beanClasses.foreach { d =>
      // A description the class's own reaches, a supertype's or a member's, may name a missing class too (C135).
      try
        if checkBaseTraits then
          for t <- d.baseTypes.drop(1).flatMap(types.key).flatMap(registry.bySymbol) if t.kind == ClassKind.Trait do warnTrait(t)
        define(d, beans, observers, disposers)
      catch case e: LinkageError if !e.isInstanceOf[ExceptionInInitializerError] => cannotLoad(d.fullName, e)
    }
    // The extensions' own observer methods: ProcessObserverMethod after those of the beans.
    observers ++= extensionObservers.filter(processObserverMethod)
    phase("bean definitions and their events")
    if timed then System.err.println("[scala-ee-cdi] timing   of which interception wiring " + (interceptNanos / 100000) / 10.0 + " ms")

    val configurators      = ArrayBuffer.empty[BeanConfiguratorImpl[?]]
    val syntheticObservers = ArrayBuffer.empty[SyntheticObserver]
    val contexts           = ArrayBuffer.empty[(ExtensionBean[?], Context)]
    // S §23.3: from AfterBeanDiscovery on, BeanManager resolves; its observers see the beans and observers discovered
    // so far, those they add not yet. The index is built for them only when an extension observes the event.
    if observes(Sym.AfterBeanDiscovery) then
      rt.resolver = Resolver(types, (beans ++ extensions).toVector)
      rt.observerResolver = ObserverResolver(types, observers.toVector)
    rt.afterBeanDiscoveryFired = true
    fire(e => AfterBeanDiscoveryImpl(e, meta, problems, configurators, syntheticObservers, contexts), Type.Class(Sym.AfterBeanDiscovery))
    val synthetic = configurators.toVector.zipWithIndex.flatMap((c, i) => synthesize(c, i))
    synthetic.foreach(processBean)
    observers ++= syntheticObservers.toVector.filter(checkSynthetic).filter(processObserverMethod)
    contexts.foreach((e, c) => addContext(e, c))
    phase("AfterBeanDiscovery and synthetic beans")

    rt.beans = (beans ++ synthetic ++ extensions).toVector
    // The attributes are final now (S §11.5.9); an extension is injected directly whatever its scope. Decided once per
    // scope, not per bean (E-C29).
    val normalScopes = mutable.HashMap.empty[SymbolId, Boolean]
    for b <- beans ++ synthetic do b.normalScoped = normalScopes.getOrElseUpdate(b.scope, meta.isNormalScope(b.scope))
    rt.resolver = Resolver(types, rt.beans)
    phase("resolver index")
    val allObservers = observers.toVector
    validate(rt.beans, allObservers, disposers.toVector)
    phase("validation (injection points, cycles)")
    rt.observerResolver = ObserverResolver(types, allObservers)
    rt.hasContextLifecycleObservers = allObservers.exists { o =>
      !o.async && o.keys.forall(k =>
        k.annotationType == Sym.Initialized || k.annotationType == Sym.BeforeDestroyed || k.annotationType == Sym.Destroyed ||
          k.annotationType == Sym.AnyQualifier
      )
    }

    rt.diagnostics = problems.all
    problems

  /** `AfterDeploymentValidation` (S §11.5.4), fired only after validation found no problem; its observers may create
    * contextual instances, so it runs where the container starts, never at image build time.
    */
  def afterDeploymentValidation(): Problems =
    last = System.nanoTime() // the definitions may have run in another process (Prepared)
    rt.afterDeploymentValidationFired = !problems.hasErrors
    if !problems.hasErrors then fire(e => AfterDeploymentValidationImpl(e, problems), Type.Class(Sym.AfterDeploymentValidation))
    phase("AfterDeploymentValidation")
    rt.diagnostics = problems.all
    problems

  // ---- extensions and lifecycle events (10.1)

  // As Weld SE (Weld.getExtensions: ServiceLoader only `if (discoveryEnabled)`, E-C16): with discovery disabled only the
  // extensions given to the initializer are used, so that a test deployment contains nothing it did not name.
  private def discoverExtensions(): Seq[ExtensionBean[?]] =
    val found = if !options.discovery then Seq.empty else registry
      .subtypesOf[Extension]
      .filter(d => d.kind == ClassKind.Object || (d.kind == ClassKind.Class && !d.modifiers.isAbstract))
      .sortBy(_.id.value)
    val byClass = mutable.LinkedHashMap.empty[String, ExtensionBean[?]]
    for d <- found do
      try
        val instance: Any = d match
          case o: ObjectDescriptor[?] => o.instance
          case c =>
            c.primaryConstructor.filter(_.parameters.isEmpty) match
              case Some(k) => k.newInstance()
              case None    => throw new IllegalStateException("an extension class needs a public constructor without parameters")
        byClass(d.id.value) = extensionBean(d, instance)
      catch case NonFatal(t) => problems.error(Codes.ExtensionInstance, d.fullName, "cannot instantiate the extension: " + Lifecycle.describe(t))
    for e <- options.extensions do
      registry.forClass(e.getClass) match
        case Some(d) => byClass(d.id.value) = extensionBean(d, e)
        case None =>
          problems.error(Codes.ExtensionInstance, e.getClass.getName, "the extension's class is not described by Scala EE Reflection")
    byClass.values.toVector

  private def extensionBean(d: ClassDescriptor[?], instance: Any): ExtensionBean[?] =
    val attributes = Attributes(
      types.ofClass(d),
      Set(QualifierKey.AnyKey, QualifierKey.Default),
      Seq(meta.anyAnnotation, meta.defaultAnnotation),
      Sym.ApplicationScoped,
      None,
      Set.empty,
      isAlternative = false,
      priority = None
    )
    ExtensionBean[Any](rt, attributes, d.asInstanceOf[ClassDescriptor[Any]], instance)

  // The extensions' observers of container lifecycle events; few, so each event is resolved directly, without the
  // cache of ObserverResolver, which would grow by one entry per type for ProcessAnnotatedType and ProcessBean.
  private var lifecycleObservers: Vector[ObserverBase] = Vector.empty

  // The classes of the lifecycle events some extension observes.
  private var observed: Set[SymbolId] = Set.empty

  /** Whether an extension observes events of the lifecycle event class `event` (or `Any`). */
  private def observes(event: SymbolId): Boolean = observed.contains(event) || observed.contains(Type.AnySymbol)

  /** Notifies the extensions' observers of a lifecycle event that `accept`, each with the event `make` builds for its
    * notification. `also` are the event's supertypes among the lifecycle events (`ProcessBean[T]` for
    * `ProcessManagedBean[T]`), which the event classes, not described under `reflectionScope := Annotated`, cannot tell
    * Reflection. An observer's exception is a definition error (S §11.5). The event's methods work only during each
    * notification (S §23.6, [[Notified]]).
    */
  private def fire(make: ExtensionBean[?] => AnyRef, eventType: Type, accept: ObserverBase => Boolean = _ => true, also: Seq[Type] = Seq.empty): Unit =
    val metadata   = EventMetadataImpl(Set(meta.anyAnnotation), None, eventType)
    val eventKeys  = Set(QualifierKey.AnyKey, QualifierKey.Default)
    val eventTypes = eventType +: also
    val targets = lifecycleObservers
      .filter(o => o.keys.subsetOf(eventKeys) && observesLifecycle(o, eventTypes) && accept(o))
      .sortBy(o => (o.priority, o.id))
    for o <- targets do
      val event = make(o.declaring.asInstanceOf[ExtensionBean[?]])
      notifying(event, true)
      try o.notify(event, metadata)
      catch case NonFatal(t) => problems.error(Codes.ExtensionObserver, o.id, "threw on " + eventType.show + ": " + Lifecycle.describe(t))
      finally notifying(event, false)

  private def notifying(event: AnyRef, value: Boolean): Unit = event match
    case n: Notified => n.notifying(value)
    case _           => ()

  /** `@WithAnnotations` (S §11.5.6): whether the annotated type carries one of `wanted` on the type, a member or a
    * parameter, written or as a meta-annotation of an annotation there. Empty `wanted` accepts every type.
    */
  private def carriesAny(d: ClassDescriptor[?], wanted: Seq[SymbolId]): Boolean =
    wanted.isEmpty || {
      val v = view(d)
      def hit(anns: Seq[Annotation]): Boolean =
        anns.exists(a => wanted.contains(a.annotationType) || meta.metaOf(a).exists(m => wanted.contains(m.annotationType)))
      val executables: Seq[Executable] = d.constructors ++ d.methods
      hit(typeLevel(d)) || d.properties.exists(p => hit(v.of(p))) ||
      executables.exists(e => hit(v.of(e)) || e.parameters.exists(p => hit(v.of(e, p))))
    }

  /** `ProcessInjectionPoint` (S §11.5.10): an extension may change the type, the qualifiers and `@TransientReference`
    * of an injection point before validation resolves it.
    */
  private def processInjectionPoints(owner: BeanImpl[?], ips: Seq[InjectionPointImpl]): Unit =
    if observes(Sym.ProcessInjectionPoint) then
      for ip <- ips do
        val event = ProcessInjectionPointImpl[Any, Any](ip, meta, problems)
        fire(_ => event, Type.Applied(Type.Class(Sym.ProcessInjectionPoint), Seq(owner.beanClass.tpe, ip.tpe)))

  private def annotatedType(d: ClassDescriptor[?]): AnnotatedType[Any] =
    AnnotatedTypeImpl(d.asInstanceOf[ClassDescriptor[Any]], beanTypes(d).toSet, typeLevel(d), view(d))

  /** `ProcessInjectionTarget` (S §23.6.8): an extension may wrap or replace how a managed bean's instances are made. */
  private def processInjectionTarget(m: ManagedBean[?]): Unit =
    if observes(Sym.ProcessInjectionTarget) then
      val event = ProcessInjectionTargetImpl[Any](m.asInstanceOf[ManagedBean[Any]], annotatedType(m.descriptor), problems)
      fire(_ => event, Type.Applied(Type.Class(Sym.ProcessInjectionTarget), Seq(m.descriptor.tpe)))

  private def resultType(p: ProducerBean[?]): Type = p.resultType

  private def annotatedMember(p: ProducerBean[?]): AnnotatedMember =
    val v = view(p.declaring.beanClass)
    AnnotatedMemberImpl(p.member, v.of(p.member), v)

  /** `ProcessProducer` (S §23.6.11): an extension may wrap or replace a producer; one event per notification. */
  private def processProducer(p: ProducerBean[?]): Unit =
    if observes(Sym.ProcessProducer) then
      val member = annotatedMember(p)
      fire(
        _ => ProcessProducerImpl[Any, Any](p.asInstanceOf[ProducerBean[Any]], member, problems),
        Type.Applied(Type.Class(Sym.ProcessProducer), Seq(p.declaring.beanClass.tpe, resultType(p)))
      )

  /** `ProcessBeanAttributes` (S §11.5.9): `false` when an extension vetoed the bean. Changed attributes are checked
    * again.
    */
  private def processBeanAttributes(b: BeanImpl[?]): Boolean =
    !observes(Sym.ProcessBeanAttributes) || {
      val before = b.attributes
      val event  = ProcessBeanAttributesImpl[Any](b.asInstanceOf[BeanImpl[Any]], meta, types, problems)
      fire(_ => event, Type.Applied(Type.Class(Sym.ProcessBeanAttributes), Seq(before.typeSeq.headOption.getOrElse(Sym.AnyType))))
      if !event.vetoed && (b.attributes ne before) then recheck(b)
      !event.vetoed
    }

  /** The checks of 4.1 and 7 for attributes an extension changed. */
  private def recheck(b: BeanImpl[?]): Unit =
    val s = b.attributes.scope
    if !meta.isPseudoScope(s) && !meta.isNormalScope(s) then
      problems.error(Codes.ExtensionDefinition, b.id, "ProcessBeanAttributes set @" + s.simpleName + ", which is not a scope")
    else
      b match
        case _: ObjectBean[?] if s != Sym.Singleton =>
          problems.error(Codes.ObjectScope, b.id, "an object is a @Singleton bean; the scope @" + s.simpleName + " is not allowed (4.1)")
        case _ => ()

  private val processBeanEvents =
    Seq(Sym.ProcessBean, Sym.ProcessManagedBean, Sym.ProcessProducerMethod, Sym.ProcessProducerField, Sym.ProcessSyntheticBean)

  /** The subtype of `ProcessBean` for the kind of bean (S §23.6.10), observable as `ProcessBean[T]` too: a managed
    * bean, an object or an interceptor with its class, a producer with its member and disposed parameter, a synthetic
    * bean with its extension.
    */
  private def processBean(b: BeanImpl[?]): Unit =
    if processBeanEvents.exists(observes) then
      val bean = b.asInstanceOf[Bean[Any]]
      def asProcessBean(t: Type): Seq[Type] = Seq(Type.Applied(Type.Class(Sym.ProcessBean), Seq(t)))
      b match
        case p: ProducerBean[?] =>
          val v        = view(p.declaring.beanClass)
          val member   = annotatedMember(p)
          val disposed = p.disposer.map { x =>
            val dp = x.method.parameters(x.disposedIndex)
            AnnotatedParameterImpl(dp, v.of(x.method, dp), AnnotatedMemberImpl(x.method, v.of(x.method), v))
          }
          val result = resultType(p)
          val args   = Seq(result, p.declaring.beanClass.tpe)
          p.member match
            case _: Method[?] =>
              val event = ProcessProducerMethodImpl[Any, Any](bean, b.id, problems, member, disposed)
              fire(_ => event, Type.Applied(Type.Class(Sym.ProcessProducerMethod), args), also = asProcessBean(result))
            case _ =>
              val event = ProcessProducerFieldImpl[Any, Any](bean, b.id, problems, member, disposed)
              fire(_ => event, Type.Applied(Type.Class(Sym.ProcessProducerField), args), also = asProcessBean(result))
        case s: SyntheticBean[?] =>
          val tpe   = b.attributes.typeSeq.headOption.getOrElse(Sym.AnyType)
          val event = ProcessSyntheticBeanImpl[Any](bean, b.id, problems, s.extension.instance.asInstanceOf[Extension])
          fire(_ => event, Type.Applied(Type.Class(Sym.ProcessSyntheticBean), Seq(tpe)), also = asProcessBean(tpe))
        case _: ManagedBean[?] | _: ObjectBean[?] =>
          val d     = b.beanClass
          val event = ProcessManagedBeanImpl[Any](b.asInstanceOf[BeanImpl[Any]], b.id, problems, annotatedType(d), this)
          fire(_ => event, Type.Applied(Type.Class(Sym.ProcessManagedBean), Seq(d.tpe)), also = asProcessBean(d.tpe))
        case _ => ()

  /** Whether an extension's observer is notified of a lifecycle event (S §9.3.1): where Reflection cannot decide it, a
    * definition error with the reason, once per observer, and no notification (5.3, ADR-C07).
    */
  private def observesLifecycle(o: ObserverBase, eventTypes: Seq[Type]): Boolean =
    Assignable.any(eventTypes.map(types.observes(_, o.observedType))) match
      case Assignable.Yes => true
      case Assignable.No  => false
      case Assignable.Undecidable(reason) =>
        if undecidableLifecycle.add(o.id) then
          problems.error(Codes.Undecidable, o.id, "whether it observes " + eventTypes.head.show + " is not decidable: " + reason)
        false

  /** `ProcessObserverMethod` (S §11.5.12): `false` when an extension vetoed the observer. Changed attributes are checked
    * again.
    */
  private def processObserverMethod(o: ObserverBase): Boolean =
    !observes(Sym.ProcessObserverMethod) || {
      val event = ProcessObserverMethodImpl[Any, Any](o, meta, problems)
      fire(_ => event, Type.Applied(Type.Class(Sym.ProcessObserverMethod), Seq(o.observedType, o.declaring.beanClass.tpe)))
      if !event.vetoed then
        if o.conditional && o.declaring.isDependent then
          problems.error(Codes.ConditionalDependent, o.id, "a conditional observer (Reception.IfExists) cannot belong to a @Dependent bean (S §9.4.4)")
        if types.containsUnsupported(o.observedType) then
          problems.error(Codes.Undecidable, o.id, unsupportedObserved(o.observedType))
        if o.async && o.phase != TransactionPhase.InProgress then
          problems.error(Codes.TransactionalAsync, o.id, "an asynchronous observer cannot be transactional (S §9.4.5)")
      !event.vetoed
    }

  /** A synthetic observer method needs an observed type and a notification (S §11.5.3). */
  private def checkSynthetic(o: SyntheticObserver): Boolean =
    var ok = true
    if !o.observedTypeSet then
      problems.error(Codes.ExtensionDefinition, o.id, "a synthetic observer method needs observedType (S §11.5.3)")
      ok = false
    if o.replacement.isEmpty then
      problems.error(Codes.ExtensionDefinition, o.id, "a synthetic observer method needs notifyWith (S §11.5.3)")
      ok = false
    if o.async && o.phase != TransactionPhase.InProgress then
      problems.error(Codes.TransactionalAsync, o.id, "an asynchronous observer cannot be transactional (S §9.4.5)")
      ok = false
    if ok && types.containsUnsupported(o.observedType) then
      problems.error(Codes.Undecidable, o.id, unsupportedObserved(o.observedType))
      ok = false
    ok

  /** A context an extension adds (S §11.5.3, 7.3): for a scope without a context, pseudo or normal; the beans of a normal
    * scope reach it through their client proxies (7.2).
    */
  private def addContext(e: ExtensionBean[?], c: Context): Unit =
    val s       = c.scope
    val subject = e.id + ".addContext(@" + s.simpleName + ")"
    if !meta.isPseudoScope(s) && !meta.isNormalScope(s) then
      problems.error(Codes.ExtensionDefinition, subject, "@" + s.simpleName + " is not a scope: annotate it with @Scope or declare it with addScope")
    else if rt.contextOf(s).isDefined then
      problems.error(Codes.ExtensionDefinition, subject, "the scope @" + s.simpleName + " already has a context")
    else rt.contexts = rt.contexts + (s -> c)

  // ---- discovery (4.4)

  private val warnedTraits             = mutable.HashSet.empty[String]
  private var hasBoundClassInIndex     = false
  private var mayHaveClassBindings     = true

  private def discover(added: Seq[ClassDescriptor[?]]): Seq[ClassDescriptor[?]] =
    val found =
      if options.discovery then
        registry.metaAnnotatedWith[Scope] ++ registry.metaAnnotatedWith[NormalScope] ++ registry.metaAnnotatedWith[Stereotype] ++
          registry.annotatedWith[Interceptor] ++ registry.annotatedWith[Decorator]
      else Seq.empty
    val withBindings = if options.discovery then registry.metaAnnotatedWith[InterceptorBinding] else Seq.empty
    hasBoundClassInIndex = withBindings.exists(d => !isAnnotationClass(d))
    val bindingTraits = withBindings.filter(_.kind == ClassKind.Trait)
    for d <- added if loadable(d) && !isCandidate(d) do
      problems.error(Codes.ExtensionDefinition, d.fullName, "added by addAnnotatedType, but not a class or object that can be a bean (4.1)")
    val explicit = explicitClasses ++ added
    explicitIds = explicit.map(_.id.value).toSet
    val all = (found ++ explicit).distinctBy(_.id.value).sortBy(_.id.value).filter(loadable)
    // ADR-C09: no abstract decorators; discovery would pass over the class without a word.
    for d <- all if d.kind == ClassKind.Class && d.modifiers.isAbstract && declares(d, Sym.Decorator) do
      problems.error(
        Codes.DecoratorDefinition,
        d.fullName,
        "a decorator is a concrete class: forward what it does not decorate with `export delegate.{...}` (ADR-C09; abstract decorators are CDI legacy, 11.4)"
      )
    (all.filter(_.kind == ClassKind.Trait) ++ bindingTraits).distinctBy(_.id.value).sortBy(_.id.value).foreach(warnTrait)
    all.filter(isCandidate)

  // Per class, decided once: whether Reflection loads its description (C135).
  private val loadableCache = mutable.HashMap.empty[String, Boolean]

  /** Whether Reflection loads `d`'s description. One that names a class missing from the class path, as a library the
    * validator's class path lacks (12.5, Scala EE UI's XR-U1), is the definition error C135 naming the class and the
    * missing one, not an uncaught `NoClassDefFoundError`, and the class is no bean (1.1). Weld passes over such a class
    * with a message at level INFO (WELD-000119) and names it where an injection point is then unsatisfied.
    */
  private def loadable(d: ClassDescriptor[?]): Boolean =
    loadableCache.getOrElseUpdate(
      d.id.value,
      try
        d.modifiers
        true
      catch
        case e: LinkageError if !e.isInstanceOf[ExceptionInInitializerError] =>
          cannotLoad(d.fullName, e)
          false
    )

  /** C135 for `subject`, whose description, or one it reaches, Reflection could not load. */
  private def cannotLoad(subject: String, e: LinkageError): Unit =
    val cause = e match
      case _: NoClassDefFoundError =>
        "the class " + String.valueOf(e.getMessage).replace('/', '.') + ", which it names, is not on the class path"
      case _ => e.getClass.getName + ": " + e.getMessage
    problems.error(Codes.UnloadableClass, subject, "Scala EE Reflection cannot load its description: " + cause + " (12.5)")

  private def explicitClasses: Seq[ClassDescriptor[?]] =
    options.beanClasses ++ options.packages.flatMap { (p, recursively) =>
      if recursively then registry.classes.filter(c => c.packageName == p || c.packageName.startsWith(p + "."))
      else registry.packageOf(p)
    }

  private def isAnnotationClass(d: ClassDescriptor[?]): Boolean =
    d.baseTypes.exists(t => types.key(t).exists(Sym.AnnotationClasses.contains))

  private def isExtension(d: ClassDescriptor[?]): Boolean = d.baseTypes.exists(t => types.key(t).contains(Sym.Extension))

  private def isCandidate(d: ClassDescriptor[?]): Boolean =
    (d.kind == ClassKind.Class || d.kind == ClassKind.Object) &&
      !(d.kind == ClassKind.Class && d.modifiers.isAbstract) &&
      !isAnnotationClass(d) && !isExtension(d) && !declares(d, Sym.Vetoed)

  private def isCdiTypeLevel(a: Annotation): Boolean =
    meta.isScope(a) || meta.isStereotype(a) || meta.isQualifier(a) || meta.isInterceptorBinding(a) || Sym.TypeLevel.contains(a.annotationType)

  /** Whether a class that mixes the annotated trait in lacks something for want of `a` (4.8, C301). It does not where `a`
    * is an annotation of another framework that an extension made a stereotype (S §11.5.1) with the scope `@Dependent`
    * alone, as Scala EE JAX-RS does with the `@Path` of a contract: such a stereotype makes no class a bean by itself,
    * the extension adds the types, and `@Dependent` is what a class without a scope has.
    */
  private def isMissed(a: Annotation): Boolean =
    val declaredByExtension = meta.isStereotype(a) && !a.metaAnnotations.exists(_.annotationType == Sym.Stereotype)
    !declaredByExtension || meta.isScope(a) || meta.isQualifier(a) || meta.isInterceptorBinding(a) || {
      val s = meta.stereotype(a)
      s.scopes.exists(_.annotationType != Sym.Dependent) || s.named || s.alternative || s.priority.isDefined || s.bindings.nonEmpty
    }

  private def warnTrait(d: ClassDescriptor[?]): Unit =
    if warnedTraits.add(d.id.value) then
      val ignored = d.declaredAnnotations.filter(a => isCdiTypeLevel(a) && isMissed(a))
      if ignored.nonEmpty then
        problems.warning(
          Codes.TraitAnnotation,
          d.fullName,
          "CDI ignores type-level annotations on traits (S ch. 4): " + ignored.map("@" + _.annotationType.simpleName).mkString(", ") +
            "; classes that mix the trait in do not inherit them"
        )
      val v = view(d)
      for m <- d.declared.methods do
        val methodBindings = v.of(m).filter(meta.isInterceptorBinding)
        if methodBindings.nonEmpty then
          problems.warning(
            Codes.TraitAnnotation,
            d.fullName + "." + m.name,
            "CDI ignores interceptor bindings on trait methods (Q-C9, S ch. 4): " +
              methodBindings.map("@" + _.annotationType.simpleName).mkString(", ") + "; declare them on the bean class or its methods"
          )

  // Per class, computed once: discovery, ProcessAnnotatedType and the definition all need them (E-C14).
  private val typeLevelCache = mutable.HashMap.empty[String, Seq[Annotation]]
  private val beanTypesCache = mutable.HashMap.empty[String, Seq[Type]]

  private def beanTypes(d: ClassDescriptor[?]): Seq[Type] = beanTypesCache.getOrElseUpdate(d.id.value, types.ofClass(d))

  /** Type-level metadata by CDI's rules (4.8, ADR-C06, `Runtime.typeLevel`), as extensions left it (10.2). */
  private def typeLevel(d: ClassDescriptor[?]): Seq[Annotation] =
    overlay.typeAnnotations(d).getOrElse(typeLevelCache.getOrElseUpdate(d.id.value, rt.typeLevel(d)))

  // ---- bean definitions (4, 6)

  private def decapitalize(s: String): String = if s.isEmpty then s else s.substring(0, 1).toLowerCase + s.substring(1)

  private def define(d: ClassDescriptor[?], beans: ArrayBuffer[BeanImpl[?]], observers: ArrayBuffer[ObserverBase], disposers: ArrayBuffer[Disposer]): Unit =
    val anns = typeLevel(d)
    // A type whose annotations an extension replaced is a bean as discovered: the extension decided (10.2).
    val explicit     = explicitIds.contains(d.id.value) || overlay.typeAnnotations(d).isDefined
    val beanDefining = anns.exists(a => meta.isScope(a) || meta.isStereotype(a) || a.annotationType == Sym.Interceptor || a.annotationType == Sym.Decorator)
    if !beanDefining && !explicit then
      problems.warning(
        Codes.ScopeFromTraitOnly,
        d.fullName,
        "not a bean: it carries a bean-defining annotation only through a trait, which CDI does not inherit (4.8)"
      )
    else
      val isObject     = d.kind == ClassKind.Object
      val defaultScope = if isObject then Sym.Singleton else Sym.Dependent
      attributes(d.fullName, anns, beanTypes(d), decapitalize(d.name), defaultScope, None).foreach { attrs =>
        val bean = if isObject then objectBean(d, attrs) else managedBean(d, attrs)
        bean.foreach { b =>
          b.ips.foreach(_.attach(b))
          val produced = producers(b, d)
          produced.foreach(p => p.ips.foreach(_.attach(p)))
          val disposed  = disposersOf(b, d, produced)
          val observing = observerMethods(d).flatMap(m => observer(b, m, lifecycleEvent = false))
          // The order of S §24.4.4, per bean: the class's injection points, its injection target, its attributes,
          // ProcessBean; then each producer's injection points, ProcessProducer, attributes and ProcessBean; each
          // disposer's injection points; each observer's injection points and ProcessObserverMethod. A vetoed bean takes
          // its producers, disposers and observers with it.
          processInjectionPoints(b, b.ips)
          b match
            case m: ManagedBean[?] => processInjectionTarget(m)
            case _                 => ()
          if processBeanAttributes(b) then
            processBean(b)
            val kept = produced.filter { p =>
              processInjectionPoints(b, p.ips)
              processProducer(p)
              processBeanAttributes(p) && { processBean(p); true }
            }
            disposed.foreach(x => processInjectionPoints(b, x.ips))
            val registered = observing.filter { o =>
              processInjectionPoints(b, o.ips)
              processObserverMethod(o)
            }
            beans += b
            beans ++= kept
            disposers ++= disposed
            observers ++= registered
            val t0 = if timed then System.nanoTime() else 0L
            intercept(b, d, anns, kept, disposed, registered)
            if decorators.nonEmpty then decorate(b, d)
            if timed then interceptNanos += System.nanoTime() - t0
        }
      }

  // ---- interceptors (9.1 to 9.3, phase C1 M2)

  /** The enabled interceptors, known before any bean is defined. */
  private val interceptors     = ArrayBuffer.empty[InterceptorInfo]
  private val interceptorBeans = ArrayBuffer.empty[BeanImpl[?]]

  private def isInterceptorClass(d: ClassDescriptor[?]): Boolean = declares(d, Sym.Interceptor)

  /** An interceptor class (S §9.2, Interceptors 2.2 §2): its bindings, its priority (no priority: not enabled, S §9.4),
    * one interceptor method per kind, each with one `InvocationContext` parameter.
    */
  private def defineInterceptor(d: ClassDescriptor[?]): Unit =
    val subject  = d.fullName
    val v        = view(d)
    val anns     = typeLevel(d)
    val bindings = anns.filter(meta.isInterceptorBinding) ++ anns.filter(meta.isStereotype).flatMap(meta.stereotype(_).bindings)
    val priority = anns.find(_.annotationType == Sym.Priority).flatMap(Meta.intValue(_, "value"))
    var ok       = true
    if bindings.isEmpty then
      problems.error(Codes.InterceptorDefinition, subject, "an interceptor declares at least one interceptor binding (S §9.2)")
      ok = false
    if d.declared.methods.exists(m => v.has(m, Sym.Produces) || m.parameters.exists(v.isEvent(m, _))) ||
      d.declared.properties.exists(v.has(_, Sym.Produces))
    then
      problems.error(Codes.InterceptorDefinition, subject, "an interceptor declares no producer or observer (S §9.2)")
      ok = false
    def method(annotation: SymbolId): Option[Method[?]] =
      val found = d.methods.filter(v.has(_, annotation))
      if found.size > 1 then
        problems.error(Codes.InterceptorDefinition, subject, "more than one @" + annotation.simpleName + " method: " + found.map(_.name).mkString(", "))
        ok = false
      found.headOption.flatMap { m =>
        val s = subject + "." + m.name
        if m.parameters.size != 1 || !types.key(m.parameters.head.tpe).contains(Sym.InvocationContext) then
          problems.error(Codes.InterceptorMethod, s, "an interceptor method takes exactly one InvocationContext (Interceptors 2.2 §2.5)")
          ok = false
          None
        else if !invocable(s, m) then None
        else Some(m)
      }
    val aroundInvoke    = method(Sym.AroundInvoke)
    val aroundConstruct = method(Sym.AroundConstruct)
    val postConstruct   = method(Sym.PostConstruct)
    val preDestroy      = method(Sym.PreDestroy)
    if ok && priority.isDefined then
      attributes(subject, anns.filterNot(meta.isInterceptorBinding), beanTypes(d), decapitalize(d.name), Sym.Dependent, None).foreach { attrs =>
        managedBean(d, attrs, interceptorClass = true).foreach { b =>
          b.ips.foreach(_.attach(b))
          processInjectionPoints(b, b.ips)
          b match
            case m: ManagedBean[?] => processInjectionTarget(m)
            case _                 => ()
          if processBeanAttributes(b) then
            processBean(b)
            interceptorBeans += b
            interceptors += InterceptorInfo(
              b.asInstanceOf[ManagedBean[Any]],
              bindings.map(a => meta.key(a)).toSet,
              priority.get,
              InterceptorInfo.handler(aroundInvoke),
              InterceptorInfo.handler(aroundConstruct),
              InterceptorInfo.handler(postConstruct),
              InterceptorInfo.handler(preDestroy),
              bindingAnnotations = bindings.toSet
            )
        }
      }

  /** Built-in interceptors registered automatically by the container (S §6.5.2.1: `@ActivateRequestContext` at
    * `PlatformBefore + 100`).
    */
  private def registerBuiltInInterceptors(): Unit =
    registry.bySymbol(Sym.ActivateRequestContext).foreach { d =>
      val bean = BuiltInBean[Any](
        rt,
        Attributes(
          Seq(Sym.AnyRefType, Sym.AnyType),
          Set(QualifierKey.Default, QualifierKey.AnyKey),
          Seq(meta.defaultAnnotation, meta.anyAnnotation),
          Sym.Dependent,
          None,
          Set.empty,
          isAlternative = false,
          priority = Some(Interceptor.Priority.PlatformBefore + 100)
        ),
        "com.anjunar.scalaee.cdi.context.ActivateRequestContextInterceptor",
        "built-in interceptor",
        d,
        () => new AnyRef
      )
      interceptors += InterceptorInfo(
        bean,
        Set(QualifierKey(Sym.ActivateRequestContext, Map.empty)),
        Interceptor.Priority.PlatformBefore + 100,
        aroundInvoke = Some((_, ctx) => rt.withRequestContext(ctx.proceed())),
        aroundConstruct = None,
        postConstruct = None,
        preDestroy = None,
        needsInstance = false,
        bindingAnnotations = Set(meta.annotationOf(ActivateRequestContext()))
      )
    }

  // ---- decorators (9.4, S ch. 20, phase C3 M2)

  /** The enabled decorators, known before any bean is defined, and their beans. */
  private val decorators     = ArrayBuffer.empty[DecoratorInfo]
  private val decoratorBeans = ArrayBuffer.empty[BeanImpl[?]]

  private def isDecoratorClass(d: ClassDescriptor[?]): Boolean = declares(d, Sym.Decorator)

  /** Whether `t` is a trait, as Reflection describes it or records its type information (RR-8). */
  private def isTraitType(t: Type): Boolean =
    types.key(t).exists { s =>
      registry.bySymbol(s) match
        case Some(c) => c.kind == ClassKind.Trait
        case None =>
          registry.typeInfo(s) match
            case Some(c: TypeInfo.ClassInfo) => c.kind == ClassKind.Trait
            case _                           => false
    }

  /** A decorator class (S §20.1): a concrete class, `@Dependent`, without producers and observers; its decorated types
    * are the traits among its bean types (S §20.1.3); exactly one `@Delegate` injection point, a parameter of its bean
    * constructor (9.4), whose type is a trait that implements every decorated type (S §20.1.1) and whose proxy shape a
    * module registered (RR-22); its priority enables it (S §20.2). The members it implements of decorated types are
    * found once.
    */
  private def defineDecorator(d: ClassDescriptor[?]): Unit =
    val subject  = d.fullName
    val v        = view(d)
    val anns     = typeLevel(d)
    val priority = anns.find(_.annotationType == Sym.Priority).flatMap(Meta.intValue(_, "value"))
    var ok       = true
    def error(message: String): Unit =
      problems.error(Codes.DecoratorDefinition, subject, message)
      ok = false
    if d.kind == ClassKind.Object then
      error("a decorator is a class: the JVM constructs an object, which has no delegate (4.1, S §20.1)")
    if anns.exists(a => meta.isScope(a) && a.annotationType != Sym.Dependent) then error("a decorator is @Dependent (S §20.1)")
    if d.declared.methods.exists(m => v.has(m, Sym.Produces) || m.parameters.exists(v.isEvent(m, _))) ||
      d.declared.properties.exists(v.has(_, Sym.Produces))
    then error("a decorator declares no producer or observer (S §3.2, §9.4)")
    val decorated = beanTypes(d).filter(isTraitType)
    if decorated.isEmpty then error("a decorator implements at least one trait, its decorated types (S §20.1.3)")
    // A `val` parameter's annotation is also on its property in Reflection's view: that property is the parameter.
    val delegateNames = d.primaryConstructor.toSeq.flatMap(c => c.parameters.filter(p => v.has(c, p, Sym.Delegate)).map(_.name)).toSet
    val elsewhere = d.properties
      .filter(p => v.has(p, Sym.Delegate) && !(p.declaringClass.id == d.id && delegateNames.contains(p.name)))
      .map(_.name) ++
      d.methods.filter(m => m.parameters.exists(p => v.has(m, p, Sym.Delegate))).map(_.name)
    if elsewhere.nonEmpty then
      error("@Delegate marks a constructor parameter of a decorator, not " + elsewhere.mkString(", ") + " (9.4)")
    val delegates = d.constructors.flatMap(c => c.parameters.filter(p => v.has(c, p, Sym.Delegate)))
    if delegates.size != 1 then
      error("a decorator has exactly one @Delegate constructor parameter, not " + delegates.size + " (S §20.1.1)")
    // The delegate type: a trait the decorator's delegate proxy implements, and every decorated type among its own.
    val shape = if delegates.size != 1 then None else
      val t = types.normalize(delegates.head.tpe)
      types.key(t).flatMap(registry.bySymbol) match
        case Some(td) if td.kind == ClassKind.Trait =>
          val supers  = types.closure(t)
          val missing = decorated.filterNot(supers.contains)
          if missing.nonEmpty then
            error("the delegate type " + t.show + " does not implement the decorated types " + missing.map(_.show).mkString(", ") + " (S §20.1.1)")
          registry.proxies.proxyability(td) match
            case Right(s) => Some(s)
            case Left(reason) =>
              error("Scala EE Reflection registered no proxy shape for the delegate type " + t.show + ": " + reason + " (RR-22)")
              None
        case _ =>
          error("the delegate type " + t.show + " is not a trait: the delegate is a proxy over it (9.4)")
          None
    if ok && priority.isDefined then
      attributes(subject, anns, beanTypes(d), decapitalize(d.name), Sym.Dependent, None).foreach { attrs =>
        managedBean(d, attrs).foreach { b =>
          val m     = b.asInstanceOf[ManagedBean[Any]]
          val index = m.constructor.parameters.indexWhere(p => v.has(m.constructor, p, Sym.Delegate))
          if index < 0 then error("the @Delegate parameter belongs to a constructor the container does not call (S §20.1.1, 6.1)")
          else
            val delegate = m.constructorIps(index)
            delegate.delegate = true
            delegate.target = Target.ToDelegate
            b.ips.foreach(_.attach(b))
            processInjectionPoints(b, b.ips)
            processInjectionTarget(m)
            if processBeanAttributes(b) then
              processBean(b)
              decoratorBeans += b
              val (methods, defs) = implemented(d, decorated)
              decorators += DecoratorInfo(m, delegate, decorated, priority.get, shape.get, methods, defs)
        }
      }

  /** The members of a decorator class that implement members of its decorated types (S §20.4): its own public, concrete
    * methods by the ids of the trait methods they implement, and its parameterless `def`s by name. A trait's default body
    * is not the decorator's.
    */
  private def implemented(d: ClassDescriptor[?], decorated: Seq[Type]): (Map[SymbolId, Method[?]], Map[String, Property[?, ?]]) =
    val traits = decorated.flatMap(types.closure).flatMap(types.key).toSet
    def own(m: Member): Boolean = m.declaringClass.kind != ClassKind.Trait && m.visibility == Visibility.Public
    val methods = for
      m <- d.methods if own(m) && !m.modifiers.isAbstract && !Bootstrap.ObjectMethodNames(m.name)
      o <- m.overridden if traits.contains(o.declaringClass.id)
    yield o.id -> (m: Method[?])
    val traitDefs = traits.toSeq.flatMap(registry.bySymbol).flatMap(_.properties.filter(_.kind == PropertyKind.Def).map(_.name)).toSet
    val defs      = d.properties.filter(p => own(p) && p.kind == PropertyKind.Def && traitDefs.contains(p.name)).map(p => p.name -> (p: Property[?, ?]))
    (methods.toMap, defs.toMap)

  /** Binds the enabled decorators to a bean (S §20.3): those whose delegate injection point accepts one of its bean types
    * (S §20.3.1) and whose qualifiers it has, in order of priority. An object is not decorated (C304).
    */
  private def decorate(b: BeanImpl[?], d: ClassDescriptor[?]): Unit =
    val found = decorators.toVector.filter { i =>
      i.delegate.requiredKeys.subsetOf(b.attributes.keys) &&
      (Assignable.any(b.attributes.typeSeq.map(types.decorates(_, i.delegate.tpe))) match
        case Assignable.Yes => true
        case Assignable.No  => false
        case Assignable.Undecidable(reason) =>
          if level == Level.Deployment then
            problems.error(Codes.Undecidable, b.id, "whether the " + i + " applies to it is not decidable: " + reason + " (5.3, S §20.3.1)")
          false)
    }.sortBy(i => (i.priority, i.id))
    if found.nonEmpty then
      b match
        case m: ManagedBean[?] => bindDecorators(m, d, found)
        case _: ObjectBean[?] =>
          problems.warning(
            Codes.ObjectDecoration,
            b.id,
            "the decorators " + found.map(_.id).mkString(", ") + " match an object, which the JVM constructs: it is not decorated (4.1, 9.4)"
          )
        case _ => ()

  /** The decorators of a managed bean run through the form of interception its instances already have (9.1), else through
    * Reflection's intercepted subclass (S4) where the class can be extended, else through a delegating proxy over its
    * traits or, failing a registered shape for them, over the delegate types (9.4). On S4 a decorated method must not be
    * final (S §20.3); a delegating proxy must implement every delegate type. Otherwise C206.
    */
  private def bindDecorators(m: ManagedBean[?], d: ClassDescriptor[?], found: Vector[DecoratorInfo]): Unit =
    val current      = m.interception
    val delegateKeys = found.flatMap(i => types.key(i.delegate.tpe)).distinct
    def covers(plan: ProxyPlan): Boolean = delegateKeys.forall(plan.implemented.contains)
    def fail(reason: String): Unit =
      if level == Level.Deployment then
        problems.error(Codes.NotDecoratable, m.id, "it is decorated by " + found.map(_.id).mkString(", ") + ", but " + reason + " (9.4)")
    val mode: Option[BusinessMode] = current.mode match
      case BusinessMode.Subclass => Some(BusinessMode.Subclass)
      case delegating @ BusinessMode.Delegating(plan) =>
        if covers(plan) then Some(delegating)
        else
          fail("its delegating interception proxy, a " + plan.describe + ", does not implement every delegate type")
          None
      case BusinessMode.Unintercepted =>
        // Reflection's subclass constructs through the bean constructor, `@Inject` choosing it (RR-28).
        registry.proxies.interceptable(d) match
          case Right(_) => Some(BusinessMode.Subclass)
          case Left(r4) =>
            val ofTraits = rt.proxies.traitPlan(d).filterOrElse(covers, "its traits' proxy does not implement every delegate type")
            ofTraits.orElse(rt.proxies.combinedPlan(delegateKeys.flatMap(registry.bySymbol))) match
              case Right(plan) => Some(BusinessMode.Delegating(plan))
              case Left(reason) =>
                fail("Scala EE Reflection has no proxy for it: no intercepted subclass (" + r4 + ") and no proxy over its traits or its delegate types (" + reason + ")")
                None
    mode.foreach { md =>
      if md == BusinessMode.Subclass then
        val finals = d.methods.filter(x => x.modifiers.isFinal && found.exists(_.implementing(x).isDefined)).map(_.name).distinct
        if finals.nonEmpty then
          fail("its decorated methods " + finals.mkString(", ") + " are final: its intercepted subclass cannot override them (S §20.3)")
      md match
        case BusinessMode.Delegating(_) => m.delegatingInterception = true
        case _                          => ()
      m.interception = current.copy(mode = md, decorators = Some(Decorators(found)))
    }

  /** The interceptors bound by `bindings` (S §9.5): enabled, every binding of the interceptor among them, with equal
    * members but `@Nonbinding` ones; by priority, then by class.
    */
  private def chain(kind: InterceptionKind, bindings: Seq[Annotation]): Chain = Chain.matching(kind, bindings, interceptors, meta)

  /** Wires the interception of a bean (9.1 to 9.3): lifecycle chains from the class's bindings (its own, inherited by
    * CDI's rules, and its stereotypes'); `@AroundInvoke` chains for the methods the container calls itself (producers,
    * disposers, observers) and, for a managed bean, for the business methods application code calls, from the class's
    * and the method's bindings. Business methods are intercepted by Reflection's generated subclass (S4) where the class
    * can be extended through its bean constructor (RR-28), else by a delegating proxy over its traits; neither is C125, as is
    * a binding on a method that no form can intercept. An object (4.1) is constructed by the JVM: application calls of
    * its methods are not intercepted, warning C303 for a class-level `@AroundInvoke` binding.
    */
  private def intercept(
      b: BeanImpl[?],
      d: ClassDescriptor[?],
      anns: Seq[Annotation],
      produced: Seq[ProducerBean[?]],
      disposed: Seq[Disposer],
      observing: Seq[ObserverImpl]
  ): Unit =
    val v = view(d)
    def containerCalled(id: SymbolId): Boolean =
      produced.exists(p => p.member match
        case m: Method[?] => m.id == id
        case _            => false) || disposed.exists(_.method.id == id) || observing.exists(_.method.id == id)
    // CDI inherits no annotation from a trait (4.8): a binding on a trait member binds nothing (warning C301).
    def memberBindings(m: Member): Seq[Annotation] =
      if m.declaringClass.kind == ClassKind.Trait then Nil else v.of(m).filter(meta.isInterceptorBinding)
    def bound(m: Member): Boolean = m.declaringClass.kind != ClassKind.Trait && v.of(m).exists(meta.isInterceptorBinding)
    val managed = b match
      case m: ManagedBean[?] => Some(m)
      case _                 => None
    // The members application code can call on an instance and an interception proxy can reach: public, concrete, not
    // final methods and parameterless defs, neither lifecycle callbacks nor initializers (S §9.3, Interceptors 2.2 §2.3).
    def notBusiness(m: ManagedBean[?], id: SymbolId): Boolean =
      m.postConstruct.exists(_.id == id) || m.preDestroy.exists(_.id == id) ||
        m.steps.exists {
          case InjectionStep.Initializer(x, _) => x.id == id
          case _                               => false
        }
    def businessMethod(x: Method[?]): Boolean =
      managed.exists(m =>
        x.visibility == Visibility.Public && !x.modifiers.isAbstract && !x.modifiers.isFinal && !Bootstrap.ObjectMethodNames(x.name) &&
          !notBusiness(m, x.id))
    def businessDef(p: Property[?, ?]): Boolean =
      managed.isDefined && p.kind == PropertyKind.Def && p.visibility == Visibility.Public && !Bootstrap.ObjectMethodNames(p.name)
    val declaredBound: Seq[Member] = d.declared.methods.filter(bound) ++ d.declared.properties.filter(bound)
    def hasClassBindings =
      mayHaveClassBindings && anns.exists(a => meta.isInterceptorBinding(a) || (meta.isStereotype(a) && meta.stereotype(a).bindings.nonEmpty))
    // Only with an enabled interceptor (the built-in @ActivateRequestContext one is always enabled). An inherited member
    // binds only if a described superclass declares it, trait members bind nothing (4.8). The first declared parent
    // decides it with at most one lookup (a kind from Reflection's index): `AnyRef` or a trait means the superclass is
    // `AnyRef`; only an undescribed superclass needs the walk over the base classes. The class's inherited members
    // would decode every ancestor, traits included (E-C23, E-C29, bootstrap budget).
    def hasDescribedSuperclass = d.superTypes.headOption.flatMap(_.classSymbol) match
      case None                       => false
      case Some(s) if s == Sym.AnyRef => false
      case Some(s) =>
        registry.bySymbol(s) match
          case Some(p) => p.kind != ClassKind.Trait
          case None =>
            d.baseTypes.iterator.drop(1).flatMap(_.classSymbol).flatMap(registry.bySymbol).exists(_.kind != ClassKind.Trait)
    def hasMemberBindings = declaredBound.nonEmpty ||
      (managed.isDefined && hasDescribedSuperclass &&
        (d.methods.exists(m => m.isInherited && bound(m)) || d.properties.exists(p => p.isInherited && bound(p)))) ||
      observing.exists(o => o.method.declaringClass.id != d.id && bound(o.method))
    var mode: BusinessMode   = BusinessMode.Unintercepted
    var business             = BusinessChains.Empty
    var modeFailed           = false
    // Without bindings on the bean or its members, every chain stays empty: no allocation per bean (E-C23).
    if interceptors.nonEmpty && (hasClassBindings || hasMemberBindings) then
      val classBindings = anns.filter(meta.isInterceptorBinding) ++ anns.filter(meta.isStereotype).flatMap(meta.stereotype(_).bindings)
      def bindingsOf(m: Member): Seq[Annotation] = classBindings ++ memberBindings(m)
      def aroundInvoke(m: Member): Chain        = chain(InterceptionKind.AroundInvoke, bindingsOf(m))
      val methods = d.methods.filter(businessMethod)
      val defs    = d.properties.filter(businessDef)
      val methodChains = methods.map(m => m -> aroundInvoke(m)).filterNot(_._2.isEmpty)
      val defChains    = defs.map(p => p -> aroundInvoke(p)).filterNot(_._2.isEmpty)
      managed.foreach { m =>
        if methodChains.nonEmpty || defChains.nonEmpty then
          // Through the bean constructor: `@Inject` carries Reflection's `@proxiedConstructor` (RR-28).
          registry.proxies.interceptable(d) match
            case Right(_) => mode = BusinessMode.Subclass
            case Left(s4) =>
              rt.proxies.traitPlan(d) match
                case Right(plan) =>
                  mode = BusinessMode.Delegating(plan)
                  m.delegatingInterception = true
                case Left(traits) =>
                  modeFailed = true
                  problems.error(
                    Codes.BindingNotInterceptable,
                    b.id,
                    "its business methods " + (methodChains.map(_._1.name) ++ defChains.map(_._1.name)).distinct.mkString(", ") +
                      " have interceptors, but Scala EE Reflection has no proxy for it: no intercepted subclass (" + s4 +
                      ") and no proxy over its traits (" + traits + "); make the class extendable with a public bean " +
                      "constructor, or let it implement a trait (9.1)"
                  )
          mode match
            case BusinessMode.Subclass =>
              // Also by the ids of the trait methods a method implements: a decorator's delegate reports those (9.4).
              business = BusinessChains(
                methodChains.flatMap((x, c) => (x.id +: x.overridden.map(_.id)).map(_ -> (x: Member, c))).toMap,
                defChains.map((p, c) => p.name -> (p: Member, c)).toMap
              )
            case BusinessMode.Delegating(plan) =>
              // A delegating proxy reports the trait's declaration: a method is found by the ids of the trait methods it
              // implements too.
              business = BusinessChains(
                methodChains.flatMap((x, c) => (x.id +: x.overridden.map(_.id)).map(_ -> (x: Member, c))).toMap,
                defChains.map((p, c) => p.name -> (p: Member, c)).toMap
              )
            case BusinessMode.Unintercepted => ()
      }
      // The container calls producer, disposer and observer methods through their chains; on an S4 instance the
      // dispatcher's call reaches the generated override, which runs the same chain, so the container's stays empty.
      def containerChain(m: Method[?]): Chain =
        if mode == BusinessMode.Subclass && business.of(m).isDefined then Chain.empty(InterceptionKind.AroundInvoke)
        else aroundInvoke(m)
      for p <- produced do
        p.member match
          case m: Method[?] => p.chain = containerChain(m)
          case _            => ()
      for x <- disposed do x.chain = containerChain(x.method)
      for o <- observing do o.chain = containerChain(o.method)
      val calledChains = produced.map(_.chain) ++ disposed.map(_.chain) ++ observing.map(_.chain)
      b match
        case m: ManagedBean[?] =>
          val around = chain(InterceptionKind.AroundConstruct, classBindings)
          val post   = chain(InterceptionKind.PostConstruct, classBindings)
          val pre    = chain(InterceptionKind.PreDestroy, classBindings)
          val needed = (Seq(around, post, pre) ++ calledChains ++ business.chains).flatMap(_.interceptors).filter(_.needsInstance).distinct
          m.interception = BeanInterception(needed, around, post, pre, business, mode)
        case o: ObjectBean[?] =>
          if chain(InterceptionKind.AroundInvoke, classBindings).interceptors.nonEmpty then
            problems.warning(
              Codes.BusinessInterception,
              b.id,
              "@AroundInvoke interceptors bound to an object intercept the methods the container calls; the JVM constructs " +
                "an object, so calls from application code are not intercepted (4.1, 9.3)"
            )
          o.interception = BeanInterception.None.copy(needed = calledChains.flatMap(_.interceptors).filter(_.needsInstance).distinct)
        case _ => ()
    // A binding on a member no form of interception reaches (S §9.3; 9.5): neither called by the container, nor a
    // business method of an intercepted managed bean, nor one its delegating proxy exposes through a trait.
    if !modeFailed then
      def reached(x: Member): Boolean =
        containerCalled(x.id) || (x match
          case m: Method[?] if businessMethod(m) =>
            mode match
              case BusinessMode.Delegating(plan) => m.overridden.exists(o => plan.shape.interfaces.exists(_.methods.exists(_.id == o.id)))
              case _                             => true
          case p: Property[?, ?] if businessDef(p) =>
            mode match
              case BusinessMode.Delegating(plan) => plan.shape.interfaces.exists(_.properties.exists(_.name == p.name))
              case _                             => true
          case _ => false)
      for x <- declaredBound if !reached(x) do
        problems.error(
          Codes.BindingNotInterceptable,
          b.id + "." + x.name,
          (if managed.isEmpty then "an interceptor binding on a method of an object that the container does not call itself: the JVM constructs objects, so no proxy intercepts it (4.1, 9.5)"
           else
             mode match
               case BusinessMode.Delegating(_) =>
                 "an interceptor binding on a member that no trait of the class declares: the class is intercepted through a delegating proxy over its traits (9.1, 9.5)"
               case _ =>
                 "an interceptor binding on a member that cannot be intercepted: only public, concrete, not final methods and parameterless defs are, and lifecycle callbacks and initializers are not business methods (9.5)")
        )

  /** The attributes of a class or producer (S §2): scope, qualifiers with `@Qualifiers.Any` and `@Default`, name,
    * stereotypes, alternative and priority, bean types restricted by `@Typed`.
    */
  private def attributes(
      subject: String,
      anns: Seq[Annotation],
      beanTypes: Seq[Type],
      defaultName: String,
      defaultScope: SymbolId,
      declaringAlternative: Option[BeanImpl[?]]
  ): Option[Attributes] =
    val stereotypes    = anns.filter(meta.isStereotype).map(meta.stereotype)
    val declaredScopes = anns.filter(meta.isScope).map(_.annotationType).distinct
    val stereoScopes   = stereotypes.flatMap(_.scopes.map(_.annotationType)).distinct
    val scope: Option[SymbolId] =
      if declaredScopes.size > 1 then
        problems.error(Codes.ConflictingScopes, subject, "declares more than one scope: " + declaredScopes.map("@" + _.simpleName).mkString(", "))
        None
      else if declaredScopes.size == 1 then Some(declaredScopes.head)
      else if stereoScopes.size > 1 then
        problems.error(
          Codes.ConflictingScopes,
          subject,
          "its stereotypes declare different scopes (" + stereoScopes.map("@" + _.simpleName).mkString(", ") + ") and it declares none"
        )
        None
      else Some(stereoScopes.headOption.getOrElse(defaultScope))
    scope.map { s =>
      val qualifiers = anns.filter(meta.isQualifier)
      val named      = qualifiers.find(_.annotationType == Sym.Named)
      val name =
        named.map(a => meta.namedValue(a).getOrElse(defaultName)).orElse(if stereotypes.exists(_.named) then Some(defaultName) else None)
      val others       = qualifiers.filterNot(_.annotationType == Sym.Named)
      val needsDefault = others.forall(_.annotationType == Sym.AnyQualifier)
      val keys         = others.map(a => meta.key(a)).toSet ++ name.map(QualifierKey.named) + QualifierKey.AnyKey ++
        (if needsDefault then Some(QualifierKey.Default) else None)
      val qualifierAnnotations = others.filterNot(_.annotationType == Sym.AnyQualifier) ++ name.map(meta.namedAnnotation) ++
        Seq(meta.anyAnnotation) ++ (if needsDefault then Seq(meta.defaultAnnotation) else Nil)
      val inheritedAlternative = declaringAlternative.exists(_.isAlternative)
      val alternative          = anns.exists(_.annotationType == Sym.Alternative) || stereotypes.exists(_.alternative) || inheritedAlternative
      val priority = anns
        .find(_.annotationType == Sym.Priority)
        .flatMap(Meta.intValue(_, "value"))
        .orElse(stereotypes.flatMap(_.priority).headOption)
        .orElse(if inheritedAlternative then declaringAlternative.flatMap(_.priority) else None)
      Attributes(typed(subject, anns, beanTypes), keys, qualifierAnnotations, s, name, stereotypes.flatMap(_.ids).toSet, alternative, priority)
    }

  /** The classes an annotation lists in its member `value` (`@Typed`, `@WithAnnotations`). */
  private def classesOf(a: Annotation): Seq[SymbolId] = a.values.get("value") match
    case Some(AnnotationValue.Arr(es))     => es.collect { case AnnotationValue.ClassRef(t) => types.key(t) }.flatten
    case Some(AnnotationValue.ClassRef(t)) => types.key(t).toSeq
    case _                                 => Seq.empty

  /** `@Typed` (S §2.2.2): the listed classes, plus `Any` and `AnyRef`. */
  private def typed(subject: String, anns: Seq[Annotation], beanTypes: Seq[Type]): Seq[Type] =
    anns.find(_.annotationType == Sym.Typed) match
      case None => beanTypes
      case Some(a) =>
        val listed = classesOf(a)
        for s <- listed if !beanTypes.exists(t => types.key(t).contains(s)) do
          problems.error(Codes.TypedNotBeanType, subject, "@Typed lists " + s.fullName + ", which is not a bean type of it")
        beanTypes.filter(t => types.key(t).exists(k => listed.contains(k) || k == Type.AnySymbol || k == Sym.AnyRef))

  private def invocable(subject: String, e: Executable): Boolean = e.invocability match
    case Invocability.Invocable => true
    case Invocability.NotInvocable(reason) =>
      problems.error(Codes.NotInvocable, subject, "Reflection generated no dispatch case: " + reason)
      false

  private def objectBean(d: ClassDescriptor[?], attrs: Attributes): Option[BeanImpl[?]] =
    if attrs.scope != Sym.Singleton then
      problems.error(Codes.ObjectScope, d.fullName, "an object is a @Singleton bean; the scope @" + attrs.scope.simpleName + " is not allowed (4.1)")
      None
    else
      val v = view(d)
      // A member that also carries @Produces is reported once, by the producer rule (C118), not as injection here.
      val injected = d.properties.filter(p => v.has(p, Sym.Inject) && !v.has(p, Sym.Produces)).map(_.name) ++
        d.methods.filter(m => v.has(m, Sym.Inject) && !v.has(m, Sym.Produces)).map(_.name)
      val callbacks = d.methods.filter(m => v.has(m, Sym.PostConstruct) || v.has(m, Sym.PreDestroy)).map(_.name)
      if injected.nonEmpty then
        problems.error(Codes.ObjectCallback, d.fullName, "an object has no injection: the JVM initialises it (4.1): " + injected.mkString(", "))
      if callbacks.nonEmpty then
        problems.error(Codes.ObjectCallback, d.fullName, "an object has no lifecycle callbacks: the JVM initialises it (4.1): " + callbacks.mkString(", "))
      if injected.nonEmpty || callbacks.nonEmpty then None
      else Some(ObjectBean[Any](rt, attrs, d.asInstanceOf[ObjectDescriptor[Any]]))

  private def managedBean(d0: ClassDescriptor[?], attrs: Attributes, interceptorClass: Boolean = false): Option[BeanImpl[?]] =
    val d       = d0.asInstanceOf[ClassDescriptor[Any]]
    val subject = d.fullName
    val v       = view(d)
    // A bean with definition errors is still built when it has a usable constructor, so that its dependents resolve and
    // the report lists the real problems, not their consequences; the container does not start with errors.
    if d.typeParameters.nonEmpty && attrs.scope != Sym.Dependent then
      problems.error(Codes.GenericBeanScope, subject, "a generic class must be @Dependent (S §3.1)")
    val injectConstructors = d.constructors.filter(v.has(_, Sym.Inject))
    val constructor =
      if injectConstructors.size > 1 then
        problems.error(Codes.TwoInjectConstructors, subject, "has " + injectConstructors.size + " constructors annotated @Inject (S §3.1.1)")
        None
      else
        injectConstructors.headOption.orElse(d.primaryConstructor) match
          case None =>
            problems.error(
              Codes.NoBeanConstructor,
              subject,
              "no constructor is described: a private constructor needs `derives PrivateAccess` (6.2)"
            )
            None
          case some => some
    val constructorIps =
      constructor.toSeq.flatMap(c => if invocable(subject, c) then c.parameters.map(p => parameterIp(v, p, c, subject)) else Seq.empty)

    // fields and initializers of each class from the root class down, fields first (6.4)
    val depth = d.baseTypes.reverse.flatMap(types.key).map(_.value).zipWithIndex.toMap
    def depthOf(m: Member): Int = depth.getOrElse(m.declaringClass.id.value, Int.MaxValue)
    val fields = d.properties.filter(v.has(_, Sym.Inject)).flatMap { p =>
      if !p.isWritable then
        problems.error(Codes.InjectVal, subject + "." + p.name, "@Inject on a val or a def: only a var can be injected (S §3.6)")
        None
      else Some((depthOf(p), 0, InjectionStep.Field(p, ip(p.tpe, v.of(p), Some(p), Some(p), subject + "." + p.name, Some(p.name)))))
    }
    // A method with @Inject and @Produces is reported once, by the producer rule (C118).
    val initializers = d.methods.filter(m => v.has(m, Sym.Inject) && !m.modifiers.isAbstract && !v.has(m, Sym.Produces)).flatMap { m =>
      val s = subject + "." + m.name
      if m.typeParameters.nonEmpty || m.parameters.exists(p => v.isEvent(m, p) || v.has(m, p, Sym.Disposes)) then
        problems.error(Codes.InitializerParameters, s, "an initializer method must not be generic, a disposer or an observer (S §3.7)")
        None
      else if !invocable(s, m) then None
      else Some((depthOf(m), 1, InjectionStep.Initializer(m, m.parameters.map(p => parameterIp(v, p, m, s)))))
    }
    val steps = (fields ++ initializers).sortBy(t => (t._1, t._2)).map(_._3)

    def callbacks(annotation: SymbolId): Seq[Method[Any]] =
      // An interceptor's @PostConstruct and @PreDestroy methods take an InvocationContext and intercept its targets'
      // callbacks (Interceptors 2.2 §2.6); they are not callbacks of the interceptor instance.
      val found = if interceptorClass then Seq.empty else d.methods.filter(v.has(_, annotation))
      for (owner, ms) <- found.groupBy(_.declaringClass.fullName) if ms.size > 1 do
        problems.error(Codes.TwoCallbacks, owner, "more than one @" + annotation.simpleName + " method: " + ms.map(_.name).mkString(", "))
      for m <- found if m.parameters.nonEmpty do
        problems.error(Codes.TwoCallbacks, subject + "." + m.name, "a @" + annotation.simpleName + " method takes no parameters")
      found.filter(m => invocable(subject + "." + m.name, m)).sortBy(depthOf)

    val postConstruct = callbacks(Sym.PostConstruct)
    val preDestroy    = callbacks(Sym.PreDestroy)
    val complete      = constructor.isDefined && constructor.forall(_.invocability == Invocability.Invocable)
    if complete then
      Some(ManagedBean[Any](rt, attrs, d, constructor.get, constructorIps, steps, postConstruct, preDestroy))
    else None

  /** An injection point (S §5.5.7): its qualifiers, `@Named` without value named after the field (S §3.11). */
  private def ip(
      tpe: Type,
      anns: Seq[Annotation],
      member: Option[Member],
      annotated: Option[AnnotatedElement],
      subject: String,
      fieldName: Option[String]
  ): InjectionPointImpl =
    val qualifiers = anns.filter(meta.isQualifier)
    val namedWithoutValue = qualifiers.exists(a => a.annotationType == Sym.Named && meta.namedValue(a).isEmpty) && fieldName.isEmpty
    if namedWithoutValue then
      problems.error(Codes.NamedWithoutValue, subject, "@Named without a value is allowed on an injected field only (S §3.11)")
    val keys = qualifiers.map(a => meta.key(a, fieldName.getOrElse(""))).toSet
    val shown = qualifiers.map { a =>
      if a.annotationType == Sym.Named then meta.namedAnnotation(meta.namedValue(a).orElse(fieldName).getOrElse("")) else a
    }
    val variable = types.normalize(tpe).isInstanceOf[Type.Param]
    if variable then
      problems.error(Codes.InjectionPointVariable, subject, "the type of an injection point is a type variable, " + tpe.show + " (S §5.2.3)")
    val result =
      InjectionPointImpl(tpe, shown, keys, member, annotated, subject, anns.exists(_.annotationType == Sym.TransientReference), () => meta.defaultAnnotation)
    result.invalid = namedWithoutValue || variable
    result

  private def parameterIp(v: View, p: Parameter, owner: Executable, subject: String): InjectionPointImpl =
    val created = ip(p.tpe, v.of(owner, p), Some(owner), Some(p), subject + "(" + p.name + ")", None)
    if p.isByName then
      problems.error(Codes.ByNameParameter, subject + "(" + p.name + ")", "a by-name parameter is not an injection point; use Provider[T] (6.1)")
      created.invalid = true
    created

  // ---- producers and disposers (6.7)

  private def producers(declaring: BeanImpl[?], d: ClassDescriptor[?]): Seq[ProducerBean[?]] =
    val v = view(d)
    val methods = d.declared.methods.filter(v.has(_, Sym.Produces)).flatMap { m =>
      val subject = declaring.id + "." + m.name
      if v.has(m, Sym.Inject) || m.parameters.exists(p => v.has(m, p, Sym.Disposes) || v.isEvent(m, p)) then
        problems.error(Codes.ProducerAnnotations, subject, "a producer method must not be an initializer, a disposer or an observer (S §3.2)")
        None
      else if !invocable(subject, m) then None
      else producer(declaring, m, m.returnType, v.of(m), m.parameters.map(p => parameterIp(v, p, m, subject)), subject, m.name)
    }
    val properties = d.declared.properties.filter(v.has(_, Sym.Produces)).flatMap { p =>
      val subject = declaring.id + "." + p.name
      if !p.isReadable then
        problems.error(Codes.NotInvocable, subject, "Reflection generated no getter for the producer property")
        None
      else producer(declaring, p, p.tpe, v.of(p), Seq.empty, subject, p.name)
    }
    methods ++ properties

  private def producer(
      declaring: BeanImpl[?],
      member: Method[?] | Property[?, ?],
      result: Type,
      anns: Seq[Annotation],
      parameterIps: Seq[InjectionPointImpl],
      subject: String,
      name: String
  ): Option[ProducerBean[?]] =
    if types.containsWildcard(result) then
      problems.error(Codes.ProducerWildcard, subject, "the result type " + result.show + " contains a wildcard (S §3.2)")
      None
    else if result.isInstanceOf[Type.Param] then
      problems.error(Codes.ProducerTypeVariable, subject, "the result type is a type variable (S §3.2)")
      None
    else
      // The supertypes once: C129's test and the bean types (S §3.2.1) both need them (E-C34).
      val normalized = types.normalize(result)
      val supers     = types.supertypes(normalized)
      if supers.isEmpty && !anns.exists(_.annotationType == Sym.Typed) then
        problems.error(
          Codes.ProducerSupertypes,
          subject,
          "the supertypes of the result type " + result.show + " are unknown: Reflection has no type information for its class " +
            "(RR-8; build the module with sbt-scala-ee-cdi, which records it, or restrict the bean types with @Typed)"
        )
        None
      else
        val beanTypes = types.complete(normalized, supers.getOrElse(Seq(normalized))).filter(types.isLegal)
        attributes(subject, anns, beanTypes, name, Sym.Dependent, Some(declaring)).flatMap { attrs =>
          if types.containsParam(result) && attrs.scope != Sym.Dependent then
            problems.error(Codes.ProducerTypeVariable, subject, "a result type with a type variable requires @Dependent (S §3.2)")
            None
          else Some(ProducerBean[Any](rt, attrs, declaring, member, parameterIps))
        }

  private def disposersOf(declaring: BeanImpl[?], d: ClassDescriptor[?], produced: Seq[ProducerBean[?]]): Seq[Disposer] =
    val v = view(d)
    d.declared.methods.filter(m => m.parameters.exists(v.has(m, _, Sym.Disposes))).flatMap { m =>
      val subject  = declaring.id + "." + m.name
      val disposed = m.parameters.filter(v.has(m, _, Sym.Disposes)).map(_.index)
      if disposed.size != 1 || v.has(m, Sym.Produces) || v.has(m, Sym.Inject) || m.parameters.exists(v.isEvent(m, _)) then
        problems.error(Codes.DisposerParameters, subject, "a disposer method has exactly one @Disposes parameter and is no producer, initializer or observer (S §3.4)")
        None
      else if !invocable(subject, m) then None
      else
        val index    = disposed.head
        val dp       = m.parameters(index)
        val keys     = v.of(m, dp).filter(meta.isQualifier).map(a => meta.key(a)).toSet
        val params   = m.parameters.map(p => if p.index == index then None else Some(parameterIp(v, p, m, subject)))
        val disposer = Disposer(rt, declaring, m, index, dp.tpe, keys, params)
        val matched = produced.filter(pb =>
          pb.attributes.typeSeq.exists(t => types.assignable(t, dp.tpe).isYes) && rt.required(keys).subsetOf(pb.attributes.keys)
        )
        if matched.isEmpty then
          problems.error(Codes.DisposerWithoutProducer, subject, "no producer of " + declaring.id + " matches the disposed parameter " + dp.tpe.show)
        for pb <- matched do
          if pb.disposer.isDefined then problems.error(Codes.TwoDisposers, pb.id, "has more than one disposer method (S §3.4.2)")
          else pb.disposer = Some(disposer)
        Some(disposer)
    }

  // ---- observers (8)

  private def observerMethods(d: ClassDescriptor[?]): Seq[Method[?]] =
    val v = view(d)
    d.methods.filter(m => m.parameters.exists(v.isEvent(m, _)))

  /** An observed type with a match type or refinement, which the rules of S §9.3.1 cannot compare (5.3). */
  private def unsupportedObserved(t: Type): String =
    "the observed type " + t.show + " contains a type Reflection's conformance does not model (a match type or refinement)"

  private def observer(declaring: BeanImpl[?], m: Method[?], lifecycleEvent: Boolean): Option[ObserverImpl] =
    val subject = declaring.id + "." + m.name
    val v       = view(declaring.beanClass)
    val events  = m.parameters.filter(v.isEvent(m, _))
    if events.size != 1 || events.exists(p => v.has(m, p, Sym.Observes) && v.has(m, p, Sym.ObservesAsync)) || v.has(m, Sym.Produces) ||
      v.has(m, Sym.Inject) || m.parameters.exists(v.has(m, _, Sym.Disposes))
    then
      problems.error(
        Codes.ObserverParameters,
        subject,
        "an observer method has exactly one @Observes or @ObservesAsync parameter and is no producer, initializer or disposer (S §9.4)"
      )
      None
    else if !invocable(subject, m) then None
    else
      val event       = events.head
      val async       = v.has(m, event, Sym.ObservesAsync)
      val annotation  = v.find(m, event, Sym.Observes).orElse(v.find(m, event, Sym.ObservesAsync)).get
      val conditional = annotation.values.get("notifyObserver").exists {
        case AnnotationValue.EnumCase(_, name) => name == "IfExists"
        case _                                 => false
      }
      val phase = annotation.values.get("during") match
        case Some(AnnotationValue.EnumCase(_, name)) => TransactionPhase.values.find(_.toString == name).getOrElse(TransactionPhase.InProgress)
        case _                                       => TransactionPhase.InProgress
      val priority   = v.find(m, event, Sym.Priority).flatMap(Meta.intValue(_, "value")).getOrElse(Sym.DefaultObserverPriority)
      val qualifiers = v.of(m, event).filter(meta.isQualifier)
      val keys       = qualifiers.map(a => meta.key(a)).toSet
      val parameters = m.parameters.map { p =>
        if p.index == event.index then ObserverParameter.EventParameter
        else if types.key(p.tpe).contains(Sym.EventMetadata) then ObserverParameter.Metadata
        else ObserverParameter.Injected(parameterIp(v, p, m, subject))
      }
      val withAnnotations = v.find(m, event, Sym.WithAnnotations)
      var ok              = true
      if conditional && declaring.isDependent then
        problems.error(Codes.ConditionalDependent, subject, "a conditional observer (Reception.IfExists) cannot belong to a @Dependent bean (S §9.4.4)")
        ok = false
      if types.containsUnsupported(event.tpe) then
        problems.error(Codes.Undecidable, subject, unsupportedObserved(event.tpe))
        ok = false
      if withAnnotations.isDefined && !types.key(event.tpe).contains(Sym.ProcessAnnotatedType) then
        problems.error(Codes.ExtensionObserver, subject, "@WithAnnotations is allowed on a ProcessAnnotatedType observer only (S §11.5.6)")
        ok = false
      if lifecycleEvent then
        if async then
          problems.error(Codes.ExtensionObserver, subject, "container lifecycle events are observed synchronously (S §11.5)")
          ok = false
        parameters.foreach {
          case ObserverParameter.Injected(ip) if types.key(ip.tpe).exists(s => s == Sym.BeanManager || s == Sym.BeanContainer) =>
            ip.target = Target.ToBeanManager
          case ObserverParameter.Injected(ip) =>
            problems.error(Codes.ExtensionObserver, ip.subject, "an observer of a container lifecycle event can inject BeanManager only (S §11.5)")
            ok = false
          case _ => ()
        }
      if !ok then None
      else
        val o = ObserverImpl(rt, declaring, m, event.tpe, keys, qualifiers, async, conditional, priority, parameters, event.runtimeClass)
        o.withAnnotations = withAnnotations.toSeq.flatMap(classesOf)
        o.phase = phase
        Some(o)

  // ---- synthetic beans (10.3)

  private def synthesize(c: BeanConfiguratorImpl[?], index: Int): Option[BeanImpl[?]] =
    val subject = c.extension.id + ".addBean[" + index + "]"
    if c.creator.isEmpty then
      problems.error(Codes.ExtensionDefinition, subject, "a synthetic bean needs createWith or produceWith")
      None
    else
      try
        val qualifiers = c.qualifierValues.map(meta.ofInstance)
        val name = c.nameValue.orElse(qualifiers.collectFirst { case (k, _) if k.annotationType == Sym.Named => k.values.get("value") }.flatten.collect {
          case AnnotationValue.Str(s) => s
        })
        val others       = qualifiers.filterNot(_._1.annotationType == Sym.Named)
        val needsDefault = others.forall(_._1.annotationType == Sym.AnyQualifier)
        val keys = others.map(_._1).toSet ++ name.map(QualifierKey.named) + QualifierKey.AnyKey ++
          (if needsDefault then Some(QualifierKey.Default) else None)
        val anns = others.map(_._2).filterNot(_.annotationType == Sym.AnyQualifier) ++ name.map(meta.namedAnnotation) ++
          Seq(meta.anyAnnotation) ++ (if needsDefault then Seq(meta.defaultAnnotation) else Nil)
        val beanTypes = (c.typeValues.map(types.normalize) :+ Sym.AnyType).distinct
        val attrs     = Attributes(beanTypes, keys, anns, c.scopeValue, name, Set.empty, c.alternativeValue, c.priorityValue)
        Some(
          SyntheticBean[Any](
            rt,
            attrs,
            c.beanClassValue,
            index,
            c.extension,
            c.creator.get.asInstanceOf[Either[CreationalContext[Any] => Any, com.anjunar.scalaee.cdi.inject.Instance[Any] => Any]],
            c.destroyer
          )
        )
      catch
        case e: IllegalArgumentException =>
          problems.error(Codes.ExtensionDefinition, subject, e.getMessage)
          None

  // ---- injection targets at run time (S §23.3.13, phase C1 M3b)

  /** `InjectionTargetFactory.createInjectionTarget`: the injection target of a described class, built as a `@Dependent`
    * managed bean's, with the interceptors of the deployment and its injection points resolved against it; the
    * injection points belong to `bean`, or to no bean for a non-contextual target.
    * @throws IllegalArgumentException with every problem found, if there is one
    */
  def injectionTarget[T](d: ClassDescriptor[T], bean: Option[Bean[T]]): InjectionTarget[T] =
    interceptors ++= rt.interceptors
    val anns = typeLevel(d)
    val attrs = Attributes(
      beanTypes(d),
      Set(QualifierKey.AnyKey, QualifierKey.Default),
      Seq(meta.anyAnnotation, meta.defaultAnnotation),
      Sym.Dependent,
      None,
      Set.empty,
      isAlternative = false,
      priority = None
    )
    val built = managedBean(d, attrs).collect { case m: ManagedBean[?] =>
      val target = m.asInstanceOf[ManagedBean[T]]
      bean.foreach(b => target.ips.foreach(_.attach(b)))
      intercept(target, d, anns, Seq.empty, Seq.empty, Seq.empty)
      target.ips.foreach(resolveTarget(_, Some(target)))
      target
    }
    built match
      case Some(target) if !problems.hasErrors => target.injectionTarget
      case _ =>
        throw new IllegalArgumentException(
          "No injection target for " + d.fullName + ": " +
            problems.errors.map(e => e.code + " " + e.subject + ": " + e.message).mkString("; ")
        )


  // ---- producers and injection points at run time (S §23.3.14, §23.3.15, phase C5 M3)

  /** `ProducerFactory.createProducer` (S §23.3.14): the producer of a method or property of `declaring`'s class, built
    * as the bootstrap builds a producer method's or property's bean, with or without `@Produces`, from the annotations
    * of the overlay; its injection points belong to `bean` and are resolved against the deployment. A producer made
    * here has no `@AroundInvoke` chain of its own (9.3): its interceptors apply only where the declaring instance is
    * Reflection's intercepted subclass (9.1).
    * @throws IllegalArgumentException with every problem found, if there is one
    */
  def producerOf[T](declaring: BeanImpl[?], member: Member, bean: Option[Bean[T]]): Producer[T] =
    val d       = declaring.beanClass
    val v       = view(d)
    val subject = declaring.id + "." + member.name
    val built = member match
      case m: Method[?] =>
        if !invocable(subject, m) then None
        else producer(declaring, m, m.returnType, v.of(m), m.parameters.map(p => parameterIp(v, p, m, subject)), subject, m.name)
      case p: Property[?, ?] =>
        if !p.isReadable then
          problems.error(Codes.NotInvocable, subject, "Reflection generated no getter for the producer property")
          None
        else producer(declaring, p, p.tpe, v.of(p), Seq.empty, subject, p.name)
      case other =>
        throw new IllegalArgumentException("A producer is a method or a property, not " + other.name + " (S §23.3.14)")
    built.foreach { p =>
      bean.foreach(b => p.ips.foreach(_.attach(b)))
      p.ips.foreach(resolveTarget(_, Some(p)))
    }
    built match
      case Some(p) if !problems.hasErrors => p.producer.asInstanceOf[Producer[T]]
      case _ =>
        throw new IllegalArgumentException(
          "No producer for " + subject + ": " + problems.errors.map(e => e.code + " " + e.subject + ": " + e.message).mkString("; ")
        )

  /** `BeanManager.createInjectionPoint` (S §23.3.15): an injection point of no bean for a property (CDI's field) or a
    * parameter of a constructor or method, with the annotations given, resolved against the deployment. Only a
    * definition error is an `IllegalArgumentException`: an unsatisfied or ambiguous dependency is found when a
    * reference is obtained for it, as for `Instance` (this bootstrap runs at level `Definitions`).
    */
  def injectionPointOf(
      tpe: Type,
      anns: Seq[Annotation],
      member: Member,
      annotated: AnnotatedElement,
      subject: String,
      byName: Boolean,
      fieldName: Option[String]
  ): InjectionPoint =
    val created = ip(tpe, anns, Some(member), Some(annotated), subject, fieldName)
    if byName then
      problems.error(Codes.ByNameParameter, subject, "a by-name parameter is not an injection point; use Provider[T] (6.1)")
      created.invalid = true
    resolveTarget(created, None)
    if problems.hasErrors then
      throw new IllegalArgumentException(
        "No injection point for " + subject + ": " + problems.errors.map(e => e.code + " " + e.subject + ": " + e.message).mkString("; ")
      )
    created

  // ---- method invokers (S ch. 10 and 22, 10.6)

  // The invokers extensions built while the beans were processed; their lookups are resolved by validate().
  private val invokers = ArrayBuffer.empty[InvokerImpl]

  // Set when validation begins: from then on InvokerBuilder.build() is an IllegalStateException (S §10.3.1).
  private var invokersClosed = false

  /** `InvokerBuilder.build()` (S §10.2, §22.2): checks the target method and bean (C208, C111) and makes the looked-up
    * parameters injection points without a bean, which [[validate]] resolves with the deployment's others.
    */
  def buildInvoker(bean: BeanImpl[?], target: AnnotatedMember, instanceLookup: Boolean, argumentLookups: Set[Int]): InvokerImpl =
    if invokersClosed then
      throw new IllegalStateException(
        "InvokerBuilder.build() is called while the container processes the beans: the deployment is validated already (S §10.3.1, 10.6)"
      )
    val d       = bean.beanClass
    val member  = target.member
    val subject = bean.id + "." + member.name
    val reasons = ArrayBuffer.empty[String]
    def invalid(reason: String): Unit =
      reasons += reason
      problems.error(Codes.InvalidInvoker, subject, "no invoker: " + reason + " (S §10.1, §22.1, 10.6)")
    def isMember(m: Member): Boolean = m match
      case _: Method[?]      => d.methods.exists(_.id == m.id)
      case _: Property[?, ?] => d.properties.exists(_.id == m.id)
      case _                 => false
    if isInterceptorClass(d) then invalid("the target bean " + bean.id + " is an interceptor")
    else if isDecoratorClass(d) then invalid("the target bean " + bean.id + " is a decorator")
    else
      member match
        case _: Constructor[?] => invalid("a constructor is not a target method")
        case p: Property[?, ?] if p.kind != PropertyKind.Def =>
          val kind = if p.kind == PropertyKind.LazyVal then "lazy val" else p.kind.toString.toLowerCase
          invalid("the " + kind + " " + p.name + " is not a method; a parameterless def is")
        case m if m.visibility != Visibility.Public => invalid("the " + m.visibility.toString.toLowerCase + " member " + m.name + " is not a target method")
        case m if isObjectMethod(m) => invalid(m.name + " is a method of Any that an invoker does not call; toString is the only one")
        case m if !isMember(m) => invalid(m.declaringClass.fullName + "." + m.name + " is not a member of the bean class " + d.fullName)
        case m: Method[?] => if !invocable(subject, m) then reasons += "Reflection generated no dispatch case"
        case p: Property[?, ?] =>
          if !p.isReadable then
            problems.error(Codes.NotInvocable, subject, "Reflection generated no getter for the def")
            reasons += "Reflection generated no getter"
        case _ => ()
    val shape: (Int, Vector[Option[InjectionPointImpl]], Boolean, Vector[Member]) = member match
      case m: Method[?] if reasons.isEmpty =>
        val v   = view(d)
        val ips = m.parameters.map(p => if argumentLookups.contains(p.index) then Some(parameterIp(v, p, m, subject)) else None)
        (m.parameters.size, ips.toVector, types.key(m.returnType).contains(Sym.Future), (m +: m.overridden).toVector)
      case p: Property[?, ?] if reasons.isEmpty => (0, Vector.empty, types.key(p.tpe).contains(Sym.Future), p +: overriddenDefs(d, p))
      case other => (0, Vector.empty, false, Vector(other))
    val (arity, lookups, futureResult, candidates) = shape
    val invoker = InvokerImpl(rt, bean, subject, candidates, arity, instanceLookup, lookups, futureResult)
    if reasons.nonEmpty then invoker.failure = Some(reasons.mkString("; "))
    else invokers += invoker
    invoker

  /** `equals` and `hashCode`: the methods of `Any` (Java's `Object`) other than `toString` (S §10.1). */
  private def isObjectMethod(m: Member): Boolean = m match
    case x: Method[?]      => (x.name == "equals" && x.parameters.size == 1) || (x.name == "hashCode" && x.parameters.isEmpty)
    case p: Property[?, ?] => p.name == "hashCode"
    case _                 => false

  /** The declarations of the parameterless `def` `p` in the described base types of `d`, nearest first: Reflection has
    * no override chain for properties (8.7), and a client proxy implements the trait's declaration, not the class's.
    */
  private def overriddenDefs(d: ClassDescriptor[?], p: Property[?, ?]): Vector[Member] =
    d.baseTypes
      .drop(1)
      .flatMap(types.key)
      .flatMap(registry.bySymbol)
      .flatMap(_.declared.properties.find(q => q.name == p.name && q.kind == PropertyKind.Def && q.id != p.id))
      .toVector

  /** The type of the contextual reference an instance lookup asks for (10.6): a normal-scoped bean's client proxy, or
    * the delegating interception proxy of a bean intercepted through its traits, implements the bean's traits, so the
    * reference has the type of the first declaration of the target method that the proxy implements; none is C208.
    */
  private def referenceType(invoker: InvokerImpl): Unit =
    val b = invoker.bean
    val why: Option[Type => Option[String]] = b match
      case _ if b.normalScoped                           => Some(t => rt.proxies.unproxyable(b, t))
      case m: ManagedBean[?] if m.delegatingInterception => Some(t => rt.proxies.wrapperUnproxyable(m, t))
      case _                                             => None
    why.foreach { reason =>
      val declarations = invoker.candidates.map(_.declaringClass.tpe)
      declarations.find(t => reason(t).isEmpty) match
        case Some(t) => invoker.referenceType = t
        case None =>
          val message = "the instance lookup gets a reference of " + b.id + " through its proxy, which implements no declaration of " +
            invoker.candidates.head.name + ": " + reason(declarations.head).getOrElse("") + "; declare the method in a trait the bean implements"
          problems.error(Codes.InvalidInvoker, invoker.subject, "no invoker: " + message + " (S §10.1, 10.6)")
          invoker.failure = Some(message)
    }


  // ---- validation (S §5.2, 6.9, 12.5)

  private def validate(beans: Seq[BeanImpl[?]], observers: Seq[ObserverBase], disposers: Seq[Disposer]): Unit =
    invokersClosed = true
    for b <- beans ++ interceptorBeans ++ decoratorBeans; ip <- b.ips do resolveTarget(ip, Some(b))
    for o <- observers; ip <- o.ips if ip.target == Target.Unresolved do resolveTarget(ip, None)
    for d <- disposers; ip <- d.ips do resolveTarget(ip, None)
    for i <- invokers; ip <- i.lookups.flatten do resolveTarget(ip, None)
    if level == Level.Deployment then invokers.filter(_.instanceLookup).foreach(referenceType)
    if level == Level.Deployment then cycles(beans)
    if observers.exists(_.phase != TransactionPhase.InProgress) then transactionServices()

  /** The `TransactionServices` bean through which transactional observers wait (8.4): without one they are notified at
    * once; more than one is a deployment problem (C209).
    */
  private def transactionServices(): Unit =
    val subject = "TransactionServices"
    rt.resolver.resolve(Sym.TransactionServicesType, Set(QualifierKey.Default)) match
      case Resolution.Resolved(b) => rt.transactionServicesBean = Some(b)
      case Resolution.Unsatisfied => ()
      case Resolution.Ambiguous(bs) =>
        if level == Level.Deployment then
          problems.error(
            Codes.TransactionServicesAmbiguous,
            subject,
            "transactional observers wait through at most one TransactionServices bean, found " + bs.size + ": " +
              bs.map(_.toString).mkString(", ") + "; select one with @Alternative @Priority (S §9.4.5, 8.4)"
          )
      case Resolution.Undecidable(reasons) =>
        if level == Level.Deployment then problems.error(Codes.Undecidable, subject, "not decidable: " + reasons.mkString("; "))

  private def builtInArgument(ip: InjectionPointImpl, what: String)(found: Type => Target): Unit =
    ip.tpe.typeArguments.headOption match
      case Some(arg) if !arg.isInstanceOf[Type.Wildcard] && !types.containsParam(arg) => ip.target = found(arg)
      case _ =>
        problems.error(Codes.BuiltInTypeArgument, ip.subject, what + " needs an actual type argument, not " + ip.tpe.show + " (S §5.6)")

  private def resolveTarget(ip: InjectionPointImpl, owner: Option[BeanImpl[?]]): Unit =
    if !ip.invalid && !ip.isDelegate then resolveValid(ip, owner)

  /** The built-in `@Dependent` beans of S §5.5.8, `Bean[T]` with `@Default`, `@Intercepted` or `@Decorated`: where and
    * with which type argument they may be injected is [[MetadataRule.bean]]; anywhere else a definition error (C128).
    */
  private def beanMetadata(ip: InjectionPointImpl, owner: Option[BeanImpl[?]]): Unit =
    MetadataRule.bean(types, ip.tpe, ip.keys, ip.member, owner, interceptorBeans.contains, decoratorBeans.contains) match
      case Right(target) => ip.target = target
      case Left(reason)  => problems.error(Codes.BeanMetadata, ip.subject, reason + " (S §5.5.8)")

  /** The built-in `@Dependent` beans `Interceptor[T]` and `Decorator[T]` with `@Default` (S §5.5.8, §23.1): the
    * metadata of the interceptor or decorator that declares the injection point, `T` its class; anywhere else, or with
    * another type argument, a definition error (C128).
    */
  private def ownMetadata(ip: InjectionPointImpl, owner: Option[BeanImpl[?]], interceptor: Boolean): Unit =
    val metadataOf: BeanImpl[?] => Option[AnyRef] =
      if interceptor then b => interceptors.find(_.bean eq b).map(_.metadata)
      else b => decorators.find(_.bean eq b).map(_.metadata)
    MetadataRule.own(types, ip.tpe, owner, interceptor, metadataOf) match
      case Right(target) => ip.target = target
      case Left(reason)  => problems.error(Codes.BeanMetadata, ip.subject, reason + " (S §5.5.8)")

  /** The built-in `@Dependent` bean `InterceptionFactory[T]` with `@Default` (S §23.8, 9.6): into a producer method
    * parameter only, with a class or trait as `T`, else a definition error (C132; S §23.8 leaves another `T`
    * non-portable). In an application `T` needs a registered proxy that implements it (C207): Reflection generates its
    * proxies at build time, and nothing requests one for an `InterceptionFactory`'s type argument yet (RR-33).
    */
  private def interceptionFactory(ip: InjectionPointImpl, owner: Option[BeanImpl[?]]): Unit =
    def fail(message: String): Unit = problems.error(Codes.InterceptionFactoryUse, ip.subject, message + " (S §23.8)")
    owner match
      case Some(_: ProducerBean[?]) =>
        ip.tpe.typeArguments.headOption.map(types.normalize) match
          case Some(arg) if !arg.isInstanceOf[Type.Wildcard] && !types.containsParam(arg) && types.key(arg).isDefined =>
            val plan = rt.proxies.productPlan(arg)
            ip.target = Target.ToInterceptionFactory(arg, plan)
            if level == Level.Deployment then
              plan.left.foreach { reason =>
                problems.error(
                  Codes.NoProductProxy,
                  ip.subject,
                  "InterceptionFactory[" + arg.show + "] wraps its instances in a proxy of " + arg.show + ", but Scala EE Reflection " +
                    "has none: " + reason + "; a normal-scoped producer of " + arg.show + ", a decorator's @Delegate of it, a scope " +
                    "or interceptor binding on its class, or cdiProxyShapes registers one (9.6, RR-33)"
                )
              }
          case _ => fail("InterceptionFactory needs a class or trait as its type argument, not " + ip.tpe.show)
      case _ => fail("InterceptionFactory is injected into producer method parameters only")

  private def resolveValid(ip: InjectionPointImpl, owner: Option[BeanImpl[?]]): Unit =
    types.key(ip.tpe) match
      case Some(s) if s == Sym.Instance || s == Sym.Provider =>
        builtInArgument(ip, s.simpleName)(Target.ToInstance(_))
        ip.metadataOwner = owner
      case Some(s) if s == Sym.Event                         => builtInArgument(ip, "Event")(Target.ToEvent(_))
      case Some(s) if s == Sym.InjectionPoint =>
        owner match
          case Some(b) if b.isDependent => ip.target = Target.ToInjectionPoint
          case _ =>
            problems.error(Codes.InjectionPointScope, ip.subject, "InjectionPoint can be injected into @Dependent beans only (S §5.5.7)")
      case Some(s) if s == Sym.BeanManager || s == Sym.BeanContainer => ip.target = Target.ToBeanManager
      case Some(s)
          if s == Sym.RequestContextController &&
            ip.requiredKeys.subsetOf(Set(QualifierKey.Default, QualifierKey.AnyKey)) =>
        ip.target = Target.ToRequestContextController
      case Some(s)
          if s == Sym.SessionContextController &&
            ip.requiredKeys.subsetOf(Set(QualifierKey.Default, QualifierKey.AnyKey)) =>
        ip.target = Target.ToSessionContextController
      case Some(s) if s == Sym.Bean && MetadataRule.asksBean(ip.keys) => beanMetadata(ip, owner)
      case Some(s) if (s == Sym.InterceptorMetadata || s == Sym.DecoratorMetadata) && MetadataRule.asksOwn(ip.keys) =>
        ownMetadata(ip, owner, interceptor = s == Sym.InterceptorMetadata)
      case Some(s) if s == Sym.InterceptionFactory && ip.requiredKeys.subsetOf(Set(QualifierKey.Default, QualifierKey.AnyKey)) =>
        interceptionFactory(ip, owner)
      case _ =>
        rt.resolver.resolve(ip.tpe, ip.requiredKeys) match
          case Resolution.Resolved(b) =>
            ip.target = Target.ToBean(b)
            if level == Level.Deployment && b.normalScoped then
              rt.proxies.unproxyable(b, ip.tpe).foreach { reason =>
                // A bean wrapped in a delegating interception proxy has a client proxy over its traits only (9.1, 9.4).
                val advice = b match
                  case m: ManagedBean[?] if m.delegatingInterception =>
                    "; inject a trait it implements: it is decorated or intercepted through a proxy over its traits, so its " +
                      "client proxy is one too (S §3.10, 9.1, 9.4)"
                  case _ =>
                    // F-AS20: the shapes that rule a class proxy out most often are an @Inject var and a logger in a val.
                    "; inject a trait it implements, make it @Singleton, or keep its construction inert and its public members " +
                      "defs: take its dependencies through the constructor (`class A(b: B)`) instead of an @Inject var, " +
                      "and keep a logger in a lazy val or the companion object (S §3.10, 7.2)"
                problems.error(
                  Codes.Unproxyable,
                  ip.subject,
                  "the @" + b.scope.simpleName + " bean " + b.id + " is injected through its client proxy, which cannot be a " + ip.tpe.show +
                    ": " + reason + advice
                )
              }
            else if level == Level.Deployment then
              b match
                case m: ManagedBean[?] =>
                  rt.proxies.wrapperUnproxyable(m, ip.tpe).foreach { reason =>
                    problems.error(
                      Codes.Unproxyable,
                      ip.subject,
                      "the " + m + " is intercepted through a delegating proxy, which cannot be a " + ip.tpe.show + ": " + reason +
                        "; inject a trait it implements, or, if an interceptor binds it, make the class extendable with a public bean constructor (9.1, 9.4)"
                    )
                  }
                case _ => ()
          case Resolution.Unsatisfied =>
            if level == Level.Deployment then
              problems.error(Codes.Unsatisfied, ip.subject, "unsatisfied dependency: no bean has the type " + ip.tpe.show + " and the qualifiers " + shown(ip))
          case Resolution.Ambiguous(bs) =>
            if level == Level.Deployment then
              problems.error(
                Codes.Ambiguous,
                ip.subject,
                "ambiguous dependency: " + ip.tpe.show + " " + shown(ip) + " resolves to " + bs.map(_.toString).mkString(", ") +
                  "; add a qualifier, or select one with @Alternative @Priority"
              )
          case Resolution.Undecidable(reasons) =>
            if level == Level.Deployment then
              problems.error(Codes.Undecidable, ip.subject, "not decidable: " + reasons.mkString("; ") + "; use @Typed, a qualifier or a more specific type")

  private def shown(ip: InjectionPointImpl): String = ip.requiredKeys.toSeq.map(_.show).sorted.mkString(" ")

  /** Cycles of beans whose creation would need each other are deployment problems (6.9). Edges through `Instance` and
    * `Provider` are not edges, they resolve when called; nor is an injection point that receives a client proxy (7.2),
    * which creates nothing when it is injected. A producer needs its declaring bean's instance, whatever its scope.
    */
  private def cycles(beans: Seq[BeanImpl[?]]): Unit =
    def edges(b: BeanImpl[?]): Seq[BeanImpl[?]] =
      val viaIps = b.ips.flatMap(_.target match
        case Target.ToBean(t) if !t.normalScoped => Some(t)
        case _                                   => None)
      b match
        case p: ProducerBean[?] =>
          p.declaring match
            case _: ObjectBean[?] | _: ExtensionBean[?] => viaIps
            case declaring                              => declaring +: viaIps
        case _ => viaIps
    val state    = mutable.HashMap.empty[BeanImpl[?], Int]
    val stack    = ArrayBuffer.empty[BeanImpl[?]]
    val reported = mutable.HashSet.empty[Set[String]]
    def visit(b: BeanImpl[?]): Unit =
      state(b) = 1
      stack += b
      for n <- edges(b).distinct do
        state.get(n) match
          case Some(1) =>
            val cycle = stack.drop(stack.indexOf(n)).toVector
            if reported.add(cycle.map(_.id).toSet) then
              problems.error(
                Codes.Cycle,
                n.id,
                "circular dependency of beans that need each other's instance: " + (cycle :+ n).map(_.id).mkString(" -> ") +
                  "; break it with Instance[T], Provider[T] or a normal scope"
              )
          case Some(_) => ()
          case None    => visit(n)
      stack.remove(stack.size - 1)
      state(b) = 2
    beans.sortBy(_.id).foreach(b => if !state.contains(b) then visit(b))

private[runtime] object Bootstrap:

  /** Methods of `Any` a class may override: an intercepted instance keeps its own (Reflection's S4), and CDI intercepts
    * none of them.
    */
  val ObjectMethodNames: Set[String] = Set("toString", "equals", "hashCode")
