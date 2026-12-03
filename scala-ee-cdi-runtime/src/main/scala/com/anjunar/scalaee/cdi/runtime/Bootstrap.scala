package com.anjunar.scalaee.cdi.runtime

import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer
import scala.util.control.NonFatal

import com.anjunar.scalaee.cdi.context.NormalScope
import com.anjunar.scalaee.cdi.inject.{Scope, Stereotype}
import com.anjunar.scalaee.cdi.interceptor.Interceptor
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
  * definition errors, `ProcessBean`, `AfterBeanDiscovery` and synthetic beans, validation, `AfterDeploymentValidation`.
  * The same code runs at run time and, in mode `Validate`, at build time (ADR-C02, ADR-C03). It fills `rt` and returns
  * every diagnostic; the caller decides what to throw.
  */
private[runtime] final class Bootstrap(rt: Runtime, options: Options, level: Level):

  private val problems = Problems()
  private val meta     = rt.meta
  private val types    = rt.types
  private val registry = rt.registry

  // The classes the SE options name; they are beans without a bean-defining annotation, as in a synthetic archive.
  private var explicitIds: Set[String] = Set.empty

  private def has(e: AnnotatedElement, s: SymbolId): Boolean            = e.declaredAnnotations.exists(_.annotationType == s)
  private def find(e: AnnotatedElement, s: SymbolId): Option[Annotation] = e.declaredAnnotations.find(_.annotationType == s)

  // Phase timings for profiling (17.6): printed to standard error when the system property
  // com.anjunar.scalaee.cdi.timings is "true".
  private val timed = java.lang.Boolean.getBoolean("com.anjunar.scalaee.cdi.timings")
  private var last  = System.nanoTime()
  private def phase(name: String): Unit =
    if timed then
      val now = System.nanoTime()
      System.err.println("[scala-ee-cdi] timing " + name + " " + ((now - last) / 100000) / 10.0 + " ms")
      last = now

  def run(): Problems =
    val extensions = discoverExtensions()
    rt.extensions = extensions
    phase("extensions")

    val lifecycle         = ArrayBuffer.empty[ObserverImpl]
    val observers         = ArrayBuffer.empty[ObserverImpl]
    for e <- extensions; m <- observerMethods(e.descriptor) do
      val lifecycleEvent = m.parameters.find(isEventParameter).exists(p => types.key(p.tpe).exists(Sym.Lifecycle.contains))
      observer(e, m, lifecycleEvent).foreach(o => if lifecycleEvent then lifecycle += o else observers += o)
    rt.lifecycleResolver = ObserverResolver(types, lifecycle.toVector)
    lifecycleObservers = lifecycle.toVector

    fire(_ => new BeforeBeanDiscovery {}, Type.Class(Sym.BeforeBeanDiscovery))
    phase("BeforeBeanDiscovery")

    // The annotated type is built only when an extension observes ProcessAnnotatedType (E-C14: without extensions it
    // cost a third of the discovery phase).
    val typesObserved = observes(Sym.ProcessAnnotatedType)
    val discovered = discover().filter { d =>
      !typesObserved || {
        val pat = ProcessAnnotatedTypeImpl(AnnotatedTypeImpl(d, beanTypes(d).toSet, typeLevel(d)))
        fire(_ => pat, Type.Applied(Type.Class(Sym.ProcessAnnotatedType), Seq(d.tpe)))
        !pat.vetoed
      }
    }
    phase("discovery and ProcessAnnotatedType (" + discovered.size + " types)")

    fire(_ => new AfterTypeDiscovery {}, Type.Class(Sym.AfterTypeDiscovery))

    val beans     = ArrayBuffer.empty[BeanImpl[?]]
    val disposers = ArrayBuffer.empty[Disposer]
    // Interceptors first: every bean's chains are resolved against the complete set of enabled interceptors (S §9.5).
    val (interceptorClasses, beanClasses) = discovered.partition(isInterceptorClass)
    interceptorClasses.foreach(defineInterceptor)
    beanClasses.foreach(d => define(d, beans, observers, disposers))
    phase("bean definitions")
    if observes(Sym.ProcessBean) then beans.toVector.foreach(processBean)
    phase("ProcessBean")

    val configurators = ArrayBuffer.empty[BeanConfiguratorImpl[?]]
    fire(e => AfterBeanDiscoveryImpl(e, problems, configurators), Type.Class(Sym.AfterBeanDiscovery))
    val synthetic = configurators.toVector.zipWithIndex.flatMap((c, i) => synthesize(c, i))
    if observes(Sym.ProcessBean) then synthetic.foreach(processBean)
    phase("AfterBeanDiscovery and synthetic beans")

    rt.beans = (beans ++ synthetic ++ extensions).toVector
    rt.resolver = Resolver(types, rt.beans)
    phase("resolver index")
    validate(rt.beans, observers.toVector, disposers.toVector)
    phase("validation (injection points, cycles)")
    rt.observerResolver = ObserverResolver(types, observers.toVector)

    // S §11.5.4: fired only after validation found no problem.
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
  private var lifecycleObservers: Vector[ObserverImpl] = Vector.empty

  /** Whether an extension observes events of the lifecycle event class `event` (or `Any`). */
  private def observes(event: SymbolId): Boolean =
    lifecycleObservers.exists(o => types.key(o.observedType).exists(k => k == event || k == Type.AnySymbol))

  /** Notifies the extensions' observers of a lifecycle event, each with the event `make` builds for its extension. An
    * observer's exception is a definition error (S §11.5).
    */
  private def fire(make: ExtensionBean[?] => AnyRef, eventType: Type): Unit =
    val metadata = EventMetadataImpl(Set(meta.anyAnnotation), None, eventType)
    val eventKeys = Set(QualifierKey.AnyKey, QualifierKey.Default)
    val targets = lifecycleObservers
      .filter(o => o.keys.subsetOf(eventKeys) && (types.assignable(eventType, o.observedType).isYes || o.observedType == Sym.AnyType))
      .sortBy(o => (o.priority, o.id))
    for o <- targets do
      try o.notify(make(o.declaring.asInstanceOf[ExtensionBean[?]]), metadata)
      catch case NonFatal(t) => problems.error(Codes.ExtensionObserver, o.id, "threw on " + eventType.show + ": " + Lifecycle.describe(t))

  private def processBean(b: BeanImpl[?]): Unit =
    val tpe = b.attributes.typeSeq.headOption.getOrElse(Sym.AnyType)
    fire(_ => ProcessBeanImpl[Any](b.asInstanceOf[Bean[Any]], b.id, problems), Type.Applied(Type.Class(Sym.ProcessBean), Seq(tpe)))

  // ---- discovery (4.4)

  private def discover(): Seq[ClassDescriptor[?]] =
    val found =
      if options.discovery then
        registry.metaAnnotatedWith[Scope] ++ registry.metaAnnotatedWith[NormalScope] ++ registry.metaAnnotatedWith[Stereotype] ++
          registry.annotatedWith[Interceptor]
      else Seq.empty
    val explicit = explicitClasses
    explicitIds = explicit.map(_.id.value).toSet
    val all = (found ++ explicit).distinctBy(_.id.value).sortBy(_.id.value)
    all.filter(_.kind == ClassKind.Trait).foreach(warnTrait)
    all.filter(isCandidate)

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
      !isAnnotationClass(d) && !isExtension(d) && !has(d, Sym.Vetoed)

  private def isCdiTypeLevel(a: Annotation): Boolean =
    meta.isScope(a) || meta.isStereotype(a) || meta.isQualifier(a) || Sym.TypeLevel.contains(a.annotationType)

  private def warnTrait(d: ClassDescriptor[?]): Unit =
    val ignored = d.declaredAnnotations.filter(isCdiTypeLevel)
    if ignored.nonEmpty then
      problems.warning(
        Codes.TraitAnnotation,
        d.fullName,
        "CDI ignores type-level annotations on traits (S ch. 4): " + ignored.map("@" + _.annotationType.simpleName).mkString(", ") +
          "; classes that mix the trait in do not inherit them"
      )

  /** Type-level metadata by CDI's rules (4.8, ADR-C06): the class's own annotations, then those of its superclasses
    * whose annotation class carries CDI's `@Inherited`, nearest first; a scope only if no class in between declares one.
    * Traits contribute nothing.
    */
  // Per class, computed once: discovery, ProcessAnnotatedType and the definition all need them (E-C14).
  private val typeLevelCache = mutable.HashMap.empty[String, Seq[Annotation]]
  private val beanTypesCache = mutable.HashMap.empty[String, Seq[Type]]

  private def beanTypes(d: ClassDescriptor[?]): Seq[Type] = beanTypesCache.getOrElseUpdate(d.id.value, types.ofClass(d))

  private def typeLevel(d: ClassDescriptor[?]): Seq[Annotation] = typeLevelCache.getOrElseUpdate(d.id.value, computeTypeLevel(d))

  private def computeTypeLevel(d: ClassDescriptor[?]): Seq[Annotation] =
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

  // ---- bean definitions (4, 6)

  private def decapitalize(s: String): String = if s.isEmpty then s else s.substring(0, 1).toLowerCase + s.substring(1)

  private def define(d: ClassDescriptor[?], beans: ArrayBuffer[BeanImpl[?]], observers: ArrayBuffer[ObserverImpl], disposers: ArrayBuffer[Disposer]): Unit =
    val anns         = typeLevel(d)
    val explicit     = explicitIds.contains(d.id.value)
    val beanDefining = anns.exists(a => meta.isScope(a) || meta.isStereotype(a) || a.annotationType == Sym.Interceptor)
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
          beans += b
          val produced = producers(b, d)
          produced.foreach(p => p.ips.foreach(_.attach(p)))
          beans ++= produced
          val disposed = disposersOf(b, d, produced)
          disposers ++= disposed
          val observing = observerMethods(d).flatMap(m => observer(b, m, lifecycleEvent = false))
          observers ++= observing
          intercept(b, d, anns, produced, disposed, observing)
        }
      }

  // ---- interceptors (9.1 to 9.3, phase C1 M2)

  /** The enabled interceptors, known before any bean is defined. */
  private val interceptors     = ArrayBuffer.empty[InterceptorInfo]
  private val interceptorBeans = ArrayBuffer.empty[BeanImpl[?]]

  private def isInterceptorClass(d: ClassDescriptor[?]): Boolean = has(d, Sym.Interceptor)

  /** An interceptor class (S §9.2, Interceptors 2.2 §2): its bindings, its priority (no priority: not enabled, S §9.4),
    * one interceptor method per kind, each with one `InvocationContext` parameter.
    */
  private def defineInterceptor(d: ClassDescriptor[?]): Unit =
    val subject  = d.fullName
    val anns     = typeLevel(d)
    val bindings = anns.filter(meta.isInterceptorBinding) ++ anns.filter(meta.isStereotype).flatMap(meta.stereotype(_).bindings)
    val priority = anns.find(_.annotationType == Sym.Priority).flatMap(Meta.intValue(_, "value"))
    var ok       = true
    if bindings.isEmpty then
      problems.error(Codes.InterceptorDefinition, subject, "an interceptor declares at least one interceptor binding (S §9.2)")
      ok = false
    if d.declared.methods.exists(m => has(m, Sym.Produces) || m.parameters.exists(isEventParameter)) ||
      d.declared.properties.exists(has(_, Sym.Produces))
    then
      problems.error(Codes.InterceptorDefinition, subject, "an interceptor declares no producer or observer (S §9.2)")
      ok = false
    def method(annotation: SymbolId): Option[Method[?]] =
      val found = d.methods.filter(has(_, annotation))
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
          interceptorBeans += b
          interceptors += InterceptorInfo(
            b.asInstanceOf[ManagedBean[Any]],
            bindings.map(a => meta.key(a)).toSet,
            priority.get,
            aroundInvoke,
            aroundConstruct,
            postConstruct,
            preDestroy
          )
        }
      }

  /** The interceptors bound by `bindings` (S §9.5): enabled, every binding of the interceptor among them, with equal
    * members but `@Nonbinding` ones; by priority, then by class.
    */
  private def chain(kind: InterceptionKind, bindings: Seq[Annotation]): Chain =
    val keys    = bindings.map(a => meta.key(a)).toSet
    val matched = interceptors.filter(i => kind.methodOf(i).isDefined && i.bindings.subsetOf(keys)).sortBy(i => (i.priority, i.id))
    Chain(kind, matched.toVector, bindings.toSet)

  /** Wires the interception of a bean (9.3): lifecycle chains from the class's bindings (its own, inherited by CDI's
    * rules, and its stereotypes'), `@AroundInvoke` chains for the business methods the container calls itself from the
    * class's and the method's bindings. A binding on any other method needs a proxy (phase C2): C125; class-level
    * `@AroundInvoke` interceptors reach application calls only with proxies: warning C303.
    */
  private def intercept(
      b: BeanImpl[?],
      d: ClassDescriptor[?],
      anns: Seq[Annotation],
      produced: Seq[ProducerBean[?]],
      disposed: Seq[Disposer],
      observing: Seq[ObserverImpl]
  ): Unit =
    val classBindings = anns.filter(meta.isInterceptorBinding) ++ anns.filter(meta.isStereotype).flatMap(meta.stereotype(_).bindings)
    def bindingsOf(m: Method[?]): Seq[Annotation] = classBindings ++ m.declaredAnnotations.filter(meta.isInterceptorBinding)
    for p <- produced do
      p.member match
        case m: Method[?] => p.chain = chain(InterceptionKind.AroundInvoke, bindingsOf(m))
        case _            => ()
    for x <- disposed do x.chain = chain(InterceptionKind.AroundInvoke, bindingsOf(x.method))
    for o <- observing do o.chain = chain(InterceptionKind.AroundInvoke, bindingsOf(o.method))
    val containerCalled =
      produced.map(_.member).collect { case m: Method[?] => m.name } ++ disposed.map(_.method.name) ++ observing.map(_.method.name)
    for m <- d.declared.methods if m.declaredAnnotations.exists(meta.isInterceptorBinding) && !containerCalled.contains(m.name) do
      problems.error(
        Codes.BindingNotInterceptable,
        b.id + "." + m.name,
        "an interceptor binding on a method the container does not call itself needs a proxy over a trait that declares it (9.5, phase C2)"
      )
    val methodChains = produced.map(_.chain) ++ disposed.map(_.chain) ++ observing.map(_.chain)
    if chain(InterceptionKind.AroundInvoke, classBindings).interceptors.nonEmpty then
      problems.warning(
        Codes.BusinessInterception,
        b.id,
        "@AroundInvoke interceptors bound to the class intercept the methods the container calls; calls from application code need proxies (phase C2)"
      )
    b match
      case m: ManagedBean[?] =>
        val around = chain(InterceptionKind.AroundConstruct, classBindings)
        val post   = chain(InterceptionKind.PostConstruct, classBindings)
        val pre    = chain(InterceptionKind.PreDestroy, classBindings)
        val needed = (Seq(around, post, pre) ++ methodChains).flatMap(_.interceptors).distinct
        m.interception = BeanInterception(needed, around, post, pre)
      case o: ObjectBean[?] =>
        o.interception = BeanInterception.None.copy(needed = methodChains.flatMap(_.interceptors).distinct)
      case _ => ()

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

  /** `@Typed` (S §2.2.2): the listed classes, plus `Any` and `AnyRef`. */
  private def typed(subject: String, anns: Seq[Annotation], beanTypes: Seq[Type]): Seq[Type] =
    anns.find(_.annotationType == Sym.Typed) match
      case None => beanTypes
      case Some(a) =>
        val listed: Seq[SymbolId] = a.values.get("value") match
          case Some(AnnotationValue.Arr(es))    => es.collect { case AnnotationValue.ClassRef(t) => types.key(t) }.flatten
          case Some(AnnotationValue.ClassRef(t)) => types.key(t).toSeq
          case _                                 => Seq.empty
        for s <- listed if !beanTypes.exists(t => types.key(t).contains(s)) do
          problems.error(Codes.TypedNotBeanType, subject, "@Typed lists " + s.fullName + ", which is not a bean type of it")
        beanTypes.filter(t => types.key(t).exists(k => listed.contains(k) || k == Type.AnySymbol || k == Sym.AnyRef))

  private def rejectNormalScope(subject: String, attrs: Attributes): Boolean =
    if meta.isNormalScope(attrs.scope) then
      problems.error(
        Codes.NotSupportedYet,
        subject,
        "the normal scope @" + attrs.scope.simpleName + " needs client proxies (Reflection phase 5, CDI phase C2); use @Singleton or @Dependent"
      )
      true
    else false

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
      // A member that also carries @Produces is reported once, by the producer rule (C118), not as injection here.
      val injected  = d.properties.filter(p => has(p, Sym.Inject) && !has(p, Sym.Produces)).map(_.name) ++
        d.methods.filter(m => has(m, Sym.Inject) && !has(m, Sym.Produces)).map(_.name)
      val callbacks = d.methods.filter(m => has(m, Sym.PostConstruct) || has(m, Sym.PreDestroy)).map(_.name)
      if injected.nonEmpty then
        problems.error(Codes.ObjectCallback, d.fullName, "an object has no injection: the JVM initialises it (4.1): " + injected.mkString(", "))
      if callbacks.nonEmpty then
        problems.error(Codes.ObjectCallback, d.fullName, "an object has no lifecycle callbacks: the JVM initialises it (4.1): " + callbacks.mkString(", "))
      if injected.nonEmpty || callbacks.nonEmpty then None
      else Some(ObjectBean[Any](rt, attrs, d.asInstanceOf[ObjectDescriptor[Any]]))

  private def managedBean(d0: ClassDescriptor[?], attrs: Attributes, interceptorClass: Boolean = false): Option[BeanImpl[?]] =
    val d       = d0.asInstanceOf[ClassDescriptor[Any]]
    val subject = d.fullName
    // A bean with definition errors is still built when it has a usable constructor, so that its dependents resolve and
    // the report lists the real problems, not their consequences; the container does not start with errors.
    rejectNormalScope(subject, attrs)
    if d.typeParameters.nonEmpty && attrs.scope != Sym.Dependent then
      problems.error(Codes.GenericBeanScope, subject, "a generic class must be @Dependent (S §3.1)")
    val injectConstructors = d.constructors.filter(has(_, Sym.Inject))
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
    val constructorIps = constructor.toSeq.flatMap(c => if invocable(subject, c) then c.parameters.map(p => parameterIp(p, c, subject)) else Seq.empty)

    // fields and initializers of each class from the root class down, fields first (6.4)
    val depth = d.baseTypes.reverse.flatMap(types.key).map(_.value).zipWithIndex.toMap
    def depthOf(m: Member): Int = depth.getOrElse(m.declaringClass.id.value, Int.MaxValue)
    val fields = d.properties.filter(has(_, Sym.Inject)).flatMap { p =>
      if !p.isWritable then
        problems.error(Codes.InjectVal, subject + "." + p.name, "@Inject on a val or a def: only a var can be injected (S §3.6)")
        None
      else Some((depthOf(p), 0, InjectionStep.Field(p, ip(p.tpe, p.declaredAnnotations, Some(p), Some(p), subject + "." + p.name, Some(p.name)))))
    }
    // A method with @Inject and @Produces is reported once, by the producer rule (C118).
    val initializers = d.methods.filter(m => has(m, Sym.Inject) && !m.modifiers.isAbstract && !has(m, Sym.Produces)).flatMap { m =>
      val s = subject + "." + m.name
      if m.typeParameters.nonEmpty || m.parameters.exists(p => isEventParameter(p) || has(p, Sym.Disposes)) then
        problems.error(Codes.InitializerParameters, s, "an initializer method must not be generic, a disposer or an observer (S §3.7)")
        None
      else if !invocable(s, m) then None
      else Some((depthOf(m), 1, InjectionStep.Initializer(m, m.parameters.map(p => parameterIp(p, m, s)))))
    }
    val steps = (fields ++ initializers).sortBy(t => (t._1, t._2)).map(_._3)

    def callbacks(annotation: SymbolId): Seq[Method[Any]] =
      // An interceptor's @PostConstruct and @PreDestroy methods take an InvocationContext and intercept its targets'
      // callbacks (Interceptors 2.2 §2.6); they are not callbacks of the interceptor instance.
      val found = if interceptorClass then Seq.empty else d.methods.filter(has(_, annotation))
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
    val result =
      InjectionPointImpl(tpe, shown, keys, member, annotated, subject, anns.exists(_.annotationType == Sym.TransientReference), () => meta.defaultAnnotation)
    result.invalid = namedWithoutValue
    result

  private def parameterIp(p: Parameter, owner: Executable, subject: String): InjectionPointImpl =
    val created = ip(p.tpe, p.declaredAnnotations, Some(owner), Some(p), subject + "(" + p.name + ")", None)
    if p.isByName then
      problems.error(Codes.ByNameParameter, subject + "(" + p.name + ")", "a by-name parameter is not an injection point; use Provider[T] (6.1)")
      created.invalid = true
    created

  // ---- producers and disposers (6.7)

  private def producers(declaring: BeanImpl[?], d: ClassDescriptor[?]): Seq[ProducerBean[?]] =
    val methods = d.declared.methods.filter(has(_, Sym.Produces)).flatMap { m =>
      val subject = declaring.id + "." + m.name
      if has(m, Sym.Inject) || m.parameters.exists(p => has(p, Sym.Disposes) || isEventParameter(p)) then
        problems.error(Codes.ProducerAnnotations, subject, "a producer method must not be an initializer, a disposer or an observer (S §3.2)")
        None
      else if !invocable(subject, m) then None
      else producer(declaring, m, m.returnType, m.declaredAnnotations, m.parameters.map(p => parameterIp(p, m, subject)), subject, m.name)
    }
    val properties = d.declared.properties.filter(has(_, Sym.Produces)).flatMap { p =>
      val subject = declaring.id + "." + p.name
      if !p.isReadable then
        problems.error(Codes.NotInvocable, subject, "Reflection generated no getter for the producer property")
        None
      else producer(declaring, p, p.tpe, p.declaredAnnotations, Seq.empty, subject, p.name)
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
      attributes(subject, anns, types.closure(result).filter(types.isLegal), name, Sym.Dependent, Some(declaring)).flatMap { attrs =>
        if types.containsParam(result) && attrs.scope != Sym.Dependent then
          problems.error(Codes.ProducerTypeVariable, subject, "a result type with a type variable requires @Dependent (S §3.2)")
          None
        else if rejectNormalScope(subject, attrs) then None
        else Some(ProducerBean[Any](rt, attrs, declaring, member, parameterIps))
      }

  private def disposersOf(declaring: BeanImpl[?], d: ClassDescriptor[?], produced: Seq[ProducerBean[?]]): Seq[Disposer] =
    d.declared.methods.filter(_.parameters.exists(has(_, Sym.Disposes))).flatMap { m =>
      val subject  = declaring.id + "." + m.name
      val disposed = m.parameters.indices.filter(i => has(m.parameters(i), Sym.Disposes))
      if disposed.size != 1 || has(m, Sym.Produces) || has(m, Sym.Inject) || m.parameters.exists(isEventParameter) then
        problems.error(Codes.DisposerParameters, subject, "a disposer method has exactly one @Disposes parameter and is no producer, initializer or observer (S §3.4)")
        None
      else if !invocable(subject, m) then None
      else
        val index  = disposed.head
        val dp     = m.parameters(index)
        val keys   = dp.declaredAnnotations.filter(meta.isQualifier).map(a => meta.key(a)).toSet
        val params = m.parameters.map(p => if p.index == index then None else Some(parameterIp(p, m, subject)))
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

  private def isEventParameter(p: Parameter): Boolean = has(p, Sym.Observes) || has(p, Sym.ObservesAsync)

  private def observerMethods(d: ClassDescriptor[?]): Seq[Method[?]] = d.methods.filter(_.parameters.exists(isEventParameter))

  private def undecidable(t: Type): Boolean = t match
    case w: Type.Wildcard        => w != Type.unbounded
    case Type.Param(_, _)        => true
    case Type.Applied(c, args)   => undecidable(c) || args.exists(undecidable)
    case _                       => false

  private def observer(declaring: BeanImpl[?], m: Method[?], lifecycleEvent: Boolean): Option[ObserverImpl] =
    val subject = declaring.id + "." + m.name
    val events  = m.parameters.filter(isEventParameter)
    if events.size != 1 || events.exists(p => has(p, Sym.Observes) && has(p, Sym.ObservesAsync)) || has(m, Sym.Produces) || has(m, Sym.Inject) ||
      m.parameters.exists(has(_, Sym.Disposes)) || m.typeParameters.nonEmpty
    then
      problems.error(
        Codes.ObserverParameters,
        subject,
        "an observer method has exactly one @Observes or @ObservesAsync parameter, no type parameters, and is no producer, initializer or disposer (S §9.4)"
      )
      None
    else if !invocable(subject, m) then None
    else
      val event       = events.head
      val async       = has(event, Sym.ObservesAsync)
      val annotation  = find(event, Sym.Observes).orElse(find(event, Sym.ObservesAsync)).get
      val conditional = annotation.values.get("notifyObserver").exists {
        case AnnotationValue.EnumCase(_, name) => name == "IfExists"
        case _                                 => false
      }
      val priority = find(event, Sym.Priority).flatMap(Meta.intValue(_, "value")).getOrElse(Sym.DefaultObserverPriority)
      val keys     = event.declaredAnnotations.filter(meta.isQualifier).map(a => meta.key(a)).toSet
      val parameters = m.parameters.map { p =>
        if p.index == event.index then ObserverParameter.EventParameter
        else if types.key(p.tpe).contains(Sym.EventMetadata) then ObserverParameter.Metadata
        else ObserverParameter.Injected(parameterIp(p, m, subject))
      }
      var ok = true
      if conditional && declaring.isDependent then
        problems.error(Codes.ConditionalDependent, subject, "a conditional observer (Reception.IfExists) cannot belong to a @Dependent bean (S §9.4.4)")
        ok = false
      if undecidable(event.tpe) then
        problems.error(Codes.Undecidable, subject, "the observed type " + event.tpe.show + " needs Reflection's conformance (phase 4)")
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
      if ok then Some(ObserverImpl(rt, declaring, m, event.tpe, keys, async, conditional, priority, parameters, event.runtimeClass))
      else None

  // ---- synthetic beans (10.3)

  private def synthesize(c: BeanConfiguratorImpl[?], index: Int): Option[BeanImpl[?]] =
    val subject = c.extension.id + ".addBean[" + index + "]"
    if c.creator.isEmpty then
      problems.error(Codes.ExtensionDefinition, subject, "a synthetic bean needs createWith or produceWith")
      None
    else
      try
        val qualifiers   = c.qualifierValues.map(meta.ofInstance)
        val name         = c.nameValue.orElse(qualifiers.collectFirst { case (k, _) if k.annotationType == Sym.Named => k.values.get("value") }.flatten.collect {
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
        if rejectNormalScope(subject, attrs) then None
        else
          Some(
            SyntheticBean[Any](
              rt,
              attrs,
              c.beanClassValue,
              index,
              c.creator.get.asInstanceOf[Either[CreationalContext[Any] => Any, com.anjunar.scalaee.cdi.inject.Instance[Any] => Any]],
              c.destroyer
            )
          )
      catch
        case e: IllegalArgumentException =>
          problems.error(Codes.ExtensionDefinition, subject, e.getMessage)
          None

  // ---- validation (S §5.2, 6.9, 12.5)

  private def validate(beans: Seq[BeanImpl[?]], observers: Seq[ObserverImpl], disposers: Seq[Disposer]): Unit =
    for b <- beans ++ interceptorBeans; ip <- b.ips do resolveTarget(ip, Some(b))
    for o <- observers; ip <- o.ips if ip.target == Target.Unresolved do resolveTarget(ip, None)
    for d <- disposers; ip <- d.ips do resolveTarget(ip, None)
    if level == Level.Deployment then cycles(beans)

  private def builtInArgument(ip: InjectionPointImpl, what: String)(found: Type => Target): Unit =
    ip.tpe.typeArguments.headOption match
      case Some(arg) if !arg.isInstanceOf[Type.Wildcard] && !types.containsParam(arg) => ip.target = found(arg)
      case _ =>
        problems.error(Codes.BuiltInTypeArgument, ip.subject, what + " needs an actual type argument, not " + ip.tpe.show + " (S §5.6)")

  private def resolveTarget(ip: InjectionPointImpl, owner: Option[BeanImpl[?]]): Unit =
    if !ip.invalid then resolveValid(ip, owner)

  private def resolveValid(ip: InjectionPointImpl, owner: Option[BeanImpl[?]]): Unit =
    types.key(ip.tpe) match
      case Some(s) if s == Sym.Instance || s == Sym.Provider => builtInArgument(ip, s.simpleName)(Target.ToInstance(_))
      case Some(s) if s == Sym.Event                         => builtInArgument(ip, "Event")(Target.ToEvent(_))
      case Some(s) if s == Sym.InjectionPoint =>
        owner match
          case Some(b) if b.isDependent => ip.target = Target.ToInjectionPoint
          case _ =>
            problems.error(Codes.InjectionPointScope, ip.subject, "InjectionPoint can be injected into @Dependent beans only (S §5.5.7)")
      case Some(s) if s == Sym.BeanManager || s == Sym.BeanContainer => ip.target = Target.ToBeanManager
      case _ =>
        rt.resolver.resolve(ip.tpe, ip.requiredKeys) match
          case Resolution.Resolved(b) => ip.target = Target.ToBean(b)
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
              problems.error(Codes.Undecidable, ip.subject, "not decidable before Reflection phase 4: " + reasons.mkString("; ") + "; use @Typed, a qualifier or a more specific type")

  private def shown(ip: InjectionPointImpl): String = ip.requiredKeys.toSeq.map(_.show).sorted.mkString(" ")

  /** Cycles of pseudo-scoped beans are deployment problems (6.9). Every bean of AP0 is pseudo-scoped; edges through
    * `Instance` and `Provider` are not edges, they resolve when called.
    */
  private def cycles(beans: Seq[BeanImpl[?]]): Unit =
    def edges(b: BeanImpl[?]): Seq[BeanImpl[?]] =
      val viaIps = b.ips.flatMap(_.target match
        case Target.ToBean(t) => Some(t)
        case _                => None)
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
                "circular dependency of pseudo-scoped beans: " + (cycle :+ n).map(_.id).mkString(" -> ") +
                  "; break it with Instance[T] or Provider[T]"
              )
          case Some(_) => ()
          case None    => visit(n)
      stack.remove(stack.size - 1)
      state(b) = 2
    beans.sortBy(_.id).foreach(b => if !state.contains(b) then visit(b))
