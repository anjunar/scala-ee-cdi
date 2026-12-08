package com.anjunar.scalaee.cdi.runtime

import scala.annotation.StaticAnnotation
import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer

import com.anjunar.scalaee.cdi.event.{Reception, TransactionPhase}
import com.anjunar.scalaee.cdi.inject.Instance
import com.anjunar.scalaee.cdi.spi.*
import com.anjunar.scalaee.reflection.{Annotation, ClassDescriptor, Executable, Member, Parameter, SymbolId, Type, TypeToken}

// The container lifecycle events of S §24.2 (architecture document 10.1, 10.2), their configurators, and the
// configurator of synthetic beans (10.3).

/** A container lifecycle event object (S §23.6): its methods may be called only while the container notifies one of
  * its observers. The bootstrap opens it around each notification; outside one, each method throws
  * `IllegalStateException`. A configurator an event returns is an object of its own and is not checked, as in Weld;
  * where the event is its own configurator (`ProcessInjectionPoint`, `ProcessBeanAttributes`), the configurator's
  * methods are the event's and are checked.
  */
private[runtime] trait Notified(event: String):
  @volatile private var open: Boolean = false

  private[runtime] final def notifying(value: Boolean): Unit = open = value

  protected final def check(): Unit =
    if !open then
      throw new IllegalStateException(event + " is used outside of the notification of its observer (S §23.6)")

// ---- the annotation overlay (10.2)

/** The annotations extensions changed through `AnnotatedTypeConfigurator` (S §11.5.6.1), per annotated type: the
  * type-level annotations (CDI's inherited ones included), and those of members and parameters as the type sees them.
  * The bootstrap reads every annotation through a [[View]] of this overlay, never from a descriptor directly; without a
  * change a view is the descriptor's own annotations. Written only during `BeforeBeanDiscovery` and
  * `ProcessAnnotatedType`, on the bootstrap's thread.
  */
private[runtime] final class Overlay:

  private val typeLevel = mutable.HashMap.empty[String, Seq[Annotation]]
  private val members   = mutable.HashMap.empty[(String, String), Seq[Annotation]]
  private val params    = mutable.HashMap.empty[(String, String, Int), Seq[Annotation]]
  private val changed   = mutable.HashSet.empty[String]

  // Without any change (every deployment without such an extension) nothing is looked up: the overlay costs nothing.
  def typeAnnotations(d: ClassDescriptor[?]): Option[Seq[Annotation]] = if typeLevel.isEmpty then None else typeLevel.get(d.id.value)

  def setTypeAnnotations(d: ClassDescriptor[?], anns: Seq[Annotation]): Unit =
    typeLevel(d.id.value) = anns
    changed += d.id.value

  def memberAnnotations(d: ClassDescriptor[?], m: Member): Seq[Annotation] =
    members.getOrElse((d.id.value, m.id.value), m.declaredAnnotations)

  def setMemberAnnotations(d: ClassDescriptor[?], m: Member, anns: Seq[Annotation]): Unit =
    members((d.id.value, m.id.value)) = anns
    changed += d.id.value

  def parameterAnnotations(d: ClassDescriptor[?], owner: Executable, p: Parameter): Seq[Annotation] =
    params.getOrElse((d.id.value, owner.id.value, p.index), p.declaredAnnotations)

  def setParameterAnnotations(d: ClassDescriptor[?], owner: Executable, p: Parameter, anns: Seq[Annotation]): Unit =
    params((d.id.value, owner.id.value, p.index)) = anns
    changed += d.id.value

  /** Whether an extension changed any annotation of `d`'s annotated type. */
  def isChanged(d: ClassDescriptor[?]): Boolean = changed.nonEmpty && changed.contains(d.id.value)

  /** How the bootstrap reads the annotations of `d`'s members and parameters. */
  def view(d: ClassDescriptor[?]): View = if isChanged(d) then View.Changed(this, d) else View.Plain

/** The annotations of one annotated type's members and parameters (10.2). */
private[runtime] trait View:

  def of(m: Member): Seq[Annotation]

  def of(owner: Executable, p: Parameter): Seq[Annotation]

  final def has(m: Member, s: SymbolId): Boolean                                   = of(m).exists(_.annotationType == s)
  final def has(owner: Executable, p: Parameter, s: SymbolId): Boolean             = of(owner, p).exists(_.annotationType == s)
  final def find(owner: Executable, p: Parameter, s: SymbolId): Option[Annotation] = of(owner, p).find(_.annotationType == s)

  /** An `@Observes` or `@ObservesAsync` parameter. */
  final def isEvent(owner: Executable, p: Parameter): Boolean = has(owner, p, Sym.Observes) || has(owner, p, Sym.ObservesAsync)

private[runtime] object View:

  /** The view of a type no extension changed: the descriptors' own annotations. */
  object Plain extends View:
    def of(m: Member): Seq[Annotation]                       = m.declaredAnnotations
    def of(owner: Executable, p: Parameter): Seq[Annotation] = p.declaredAnnotations

  final class Changed(overlay: Overlay, d: ClassDescriptor[?]) extends View:
    def of(m: Member): Seq[Annotation]                       = overlay.memberAnnotations(d, m)
    def of(owner: Executable, p: Parameter): Seq[Annotation] = overlay.parameterAnnotations(d, owner, p)

// ---- annotated types and their configurators (S §11.4, §11.5.6)

/** `view` reads the members' annotations as extensions left them (10.2). */
private[runtime] final class AnnotatedTypeImpl[X](
    val descriptor: ClassDescriptor[X],
    val typeClosure: Set[Type],
    val annotations: Seq[Annotation],
    view: View = View.Plain
) extends AnnotatedType[X]:
  def baseType: Type = descriptor.tpe
  def isAnnotationPresent[A](using token: TypeToken[A]): Boolean =
    token.tpe.classSymbol.exists(s => annotations.exists(_.annotationType == s))

  def constructors: Seq[AnnotatedMember] = descriptor.constructors.map(annotated)
  def methods: Seq[AnnotatedMember]      = descriptor.methods.map(annotated)
  def properties: Seq[AnnotatedMember]   = descriptor.properties.map(annotated)

  private def annotated(m: Member): AnnotatedMember = AnnotatedMemberImpl(m, view.of(m), view)

/** Changes the annotations of one annotated type through the [[Overlay]]. `initial` are the type-level annotations
  * the container would read without the change.
  */
private[runtime] final class AnnotatedTypeConfiguratorImpl[X](
    overlay: Overlay,
    meta: Meta,
    d: ClassDescriptor[X],
    closure: Set[Type],
    initial: => Seq[Annotation]
) extends AnnotatedTypeConfigurator[X]:

  private def current: Seq[Annotation] = overlay.typeAnnotations(d).getOrElse(initial)

  def annotated: AnnotatedType[X] = AnnotatedTypeImpl(d, closure, current, overlay.view(d))

  def add(annotation: StaticAnnotation): AnnotatedTypeConfigurator[X] =
    overlay.setTypeAnnotations(d, current :+ meta.annotationOf(annotation))
    this

  def remove(test: Annotation => Boolean): AnnotatedTypeConfigurator[X] =
    overlay.setTypeAnnotations(d, current.filterNot(test))
    this

  def removeAll(): AnnotatedTypeConfigurator[X] =
    overlay.setTypeAnnotations(d, Seq.empty)
    this

  def constructors: Seq[AnnotatedMemberConfigurator] = d.constructors.map(c => AnnotatedMemberConfiguratorImpl(overlay, meta, d, c))
  def methods: Seq[AnnotatedMemberConfigurator]      = d.methods.map(m => AnnotatedMemberConfiguratorImpl(overlay, meta, d, m))
  def properties: Seq[AnnotatedMemberConfigurator]   = d.properties.map(p => AnnotatedMemberConfiguratorImpl(overlay, meta, d, p))

private[runtime] final class AnnotatedMemberConfiguratorImpl(overlay: Overlay, meta: Meta, d: ClassDescriptor[?], val member: Member)
    extends AnnotatedMemberConfigurator:

  def annotations: Seq[Annotation] = overlay.memberAnnotations(d, member)

  def add(annotation: StaticAnnotation): AnnotatedMemberConfigurator =
    overlay.setMemberAnnotations(d, member, annotations :+ meta.annotationOf(annotation))
    this

  def remove(test: Annotation => Boolean): AnnotatedMemberConfigurator =
    overlay.setMemberAnnotations(d, member, annotations.filterNot(test))
    this

  def removeAll(): AnnotatedMemberConfigurator =
    overlay.setMemberAnnotations(d, member, Seq.empty)
    this

  def parameters: Seq[AnnotatedParameterConfigurator] = member match
    case e: Executable => e.parameters.map(p => AnnotatedParameterConfiguratorImpl(overlay, meta, d, e, p))
    case _             => Seq.empty

private[runtime] final class AnnotatedParameterConfiguratorImpl(
    overlay: Overlay,
    meta: Meta,
    d: ClassDescriptor[?],
    owner: Executable,
    val parameter: Parameter
) extends AnnotatedParameterConfigurator:

  def annotations: Seq[Annotation] = overlay.parameterAnnotations(d, owner, parameter)

  def declaringCallable: AnnotatedMember = AnnotatedMemberConfiguratorImpl(overlay, meta, d, owner)

  def add(annotation: StaticAnnotation): AnnotatedParameterConfigurator =
    overlay.setParameterAnnotations(d, owner, parameter, annotations :+ meta.annotationOf(annotation))
    this

  def remove(test: Annotation => Boolean): AnnotatedParameterConfigurator =
    overlay.setParameterAnnotations(d, owner, parameter, annotations.filterNot(test))
    this

  def removeAll(): AnnotatedParameterConfigurator =
    overlay.setParameterAnnotations(d, owner, parameter, Seq.empty)
    this

// ---- the events

/** `BeforeBeanDiscovery` (S §11.5.1). What it declares takes effect at once: the annotation model reports the added
  * meta-annotations, and the added types join discovery.
  */
private[runtime] final class BeforeBeanDiscoveryImpl(
    extension: ExtensionBean[?],
    meta: Meta,
    overlay: Overlay,
    typeLevel: ClassDescriptor[?] => Seq[Annotation],
    closure: ClassDescriptor[?] => Set[Type],
    added: ArrayBuffer[ClassDescriptor[?]]
) extends BeforeBeanDiscovery, Notified("BeforeBeanDiscovery"):

  private def symbol(token: TypeToken[?], what: String): SymbolId =
    check()
    token.tpe.classSymbol.getOrElse(throw new IllegalArgumentException("Not an annotation class for " + what + ": " + token.tpe.show))

  def addQualifier[A <: StaticAnnotation](using token: TypeToken[A]): Unit = meta.addQualifier(symbol(token, "addQualifier"))

  def addScope[A <: StaticAnnotation](normal: Boolean)(using token: TypeToken[A]): Unit = meta.addScope(symbol(token, "addScope"), normal)

  def addStereotype[A <: StaticAnnotation](definition: StaticAnnotation*)(using token: TypeToken[A]): Unit =
    meta.addStereotype(symbol(token, "addStereotype"), definition.map(meta.annotationOf))

  def addInterceptorBinding[A <: StaticAnnotation](using token: TypeToken[A]): Unit =
    meta.addInterceptorBinding(symbol(token, "addInterceptorBinding"))

  def addAnnotatedType[X](descriptor: ClassDescriptor[X]): AnnotatedTypeConfigurator[X] =
    check()
    added += descriptor
    AnnotatedTypeConfiguratorImpl(overlay, meta, descriptor, closure(descriptor), typeLevel(descriptor))

  override def toString: String = "BeforeBeanDiscovery of " + extension.id

private[runtime] final class ProcessAnnotatedTypeImpl[X](
    overlay: Overlay,
    meta: Meta,
    d: ClassDescriptor[X],
    closure: Set[Type],
    initial: => Seq[Annotation]
) extends ProcessAnnotatedType[X], Notified("ProcessAnnotatedType"):
  @volatile var vetoed: Boolean = false

  private val configurator = AnnotatedTypeConfiguratorImpl(overlay, meta, d, closure, initial)

  def annotatedType: AnnotatedType[X]                  = { check(); configurator.annotated }
  def configureAnnotatedType(): AnnotatedTypeConfigurator[X] = { check(); configurator }
  def veto(): Unit                                     = { check(); vetoed = true }

private[runtime] final class ProcessInjectionPointImpl[T, X](ip: InjectionPointImpl, meta: Meta, problems: Problems)
    extends ProcessInjectionPoint[T, X], InjectionPointConfigurator, Notified("ProcessInjectionPoint"):

  def injectionPoint: InjectionPoint                       = { check(); ip }
  def configureInjectionPoint(): InjectionPointConfigurator = { check(); this }

  def addDefinitionError(t: Throwable): Unit =
    check()
    problems.error(Codes.ExtensionDefinition, ip.subject, "added by an extension in ProcessInjectionPoint: " + Lifecycle.describe(t))

  def tpe(tpe: Type): InjectionPointConfigurator =
    check()
    ip.tpe = tpe
    this

  def addQualifier(qualifier: StaticAnnotation): InjectionPointConfigurator =
    check()
    val (key, ann) = meta.ofInstance(qualifier)
    ip.keys = ip.keys + key
    ip.qualifierAnnotations = ip.qualifierAnnotations :+ ann
    this

  def qualifiers(qualifiers: StaticAnnotation*): InjectionPointConfigurator =
    check()
    val converted = qualifiers.map(meta.ofInstance)
    ip.keys = converted.map(_._1).toSet
    ip.qualifierAnnotations = converted.map(_._2)
    this

  def transientReference(value: Boolean): InjectionPointConfigurator =
    check()
    ip.transientReference = value
    this

/** `ProcessBeanAttributes` (S §11.5.9): the configurator replaces the bean's attributes; the bootstrap checks them again
  * afterwards.
  */
private[runtime] final class ProcessBeanAttributesImpl[T](bean: BeanImpl[T], meta: Meta, typeModel: Types, problems: Problems)
    extends ProcessBeanAttributes[T], BeanAttributesConfigurator[T], Notified("ProcessBeanAttributes"):

  @volatile var vetoed: Boolean = false

  def beanAttributes: BeanAttributes[T]                        = { check(); bean }
  def configureBeanAttributes(): BeanAttributesConfigurator[T] = { check(); this }
  def veto(): Unit                                             = { check(); vetoed = true }

  def addDefinitionError(t: Throwable): Unit =
    check()
    problems.error(Codes.ExtensionDefinition, bean.id, "added by an extension in ProcessBeanAttributes: " + Lifecycle.describe(t))

  private def update(f: Attributes => Attributes): BeanAttributesConfigurator[T] =
    bean.attributes = f(bean.attributes)
    this

  /** The qualifiers as written: without `@Qualifiers.Any` and `@Default`, which [[Lifecycle.qualify]] adds again. */
  private def written(a: Attributes): Seq[Annotation] =
    a.qualifiers.filterNot(q => q.annotationType == Sym.AnyQualifier || q.annotationType == Sym.Default)

  def addType(tpe: Type): BeanAttributesConfigurator[T] =
    check()
    update(a => a.copy(typeSeq = (a.typeSeq :+ typeModel.normalize(tpe)).distinct))

  def types(types: Type*): BeanAttributesConfigurator[T] =
    check()
    update(_.copy(typeSeq = types.map(typeModel.normalize).distinct))

  def addQualifier(qualifier: StaticAnnotation): BeanAttributesConfigurator[T] =
    check()
    val (_, ann) = meta.ofInstance(qualifier)
    update(a => Lifecycle.qualify(meta, a, written(a) :+ ann))

  def qualifiers(qualifiers: StaticAnnotation*): BeanAttributesConfigurator[T] =
    check()
    val converted = qualifiers.map(q => meta.ofInstance(q)._2)
    update(a => Lifecycle.qualify(meta, a, converted))

  def scope[S <: StaticAnnotation](using token: TypeToken[S]): BeanAttributesConfigurator[T] =
    check()
    val s = token.tpe.classSymbol.getOrElse(throw new IllegalArgumentException("Not a scope: " + token.tpe.show))
    update(_.copy(scope = s))

  def name(name: String): BeanAttributesConfigurator[T] =
    check()
    update(a => Lifecycle.qualify(meta, a.copy(name = Some(name)), written(a).filterNot(_.annotationType == Sym.Named)))

  def alternative(value: Boolean): BeanAttributesConfigurator[T] =
    check()
    update(_.copy(isAlternative = value))

// ---- how instances are made: ProcessInjectionTarget, ProcessProducer, InjectionTargetFactory (S §23.2, §23.3.13,
// §23.6.8, §23.6.11; phase C1 M3b)

/** `view` reads the parameters' annotations as extensions left them (10.2). */
private[runtime] final class AnnotatedMemberImpl(val member: Member, val annotations: Seq[Annotation], view: View = View.Plain)
    extends AnnotatedMember:
  def parameters: Seq[AnnotatedParameter] = member match
    case e: Executable => e.parameters.map(p => AnnotatedParameterImpl(p, view.of(e, p), this))
    case _             => Seq.empty

private[runtime] final class AnnotatedParameterImpl(val parameter: Parameter, val annotations: Seq[Annotation], val declaringCallable: AnnotatedMember)
    extends AnnotatedParameter

/** `ProcessInjectionTarget` (S §23.6.8): replaces the bean's injection target in place. */
private[runtime] final class ProcessInjectionTargetImpl[X](bean: ManagedBean[X], annotated: AnnotatedType[X], problems: Problems)
    extends ProcessInjectionTarget[X], Notified("ProcessInjectionTarget"):

  def annotatedType: AnnotatedType[X] = { check(); annotated }

  def injectionTarget: InjectionTarget[X] = { check(); bean.injectionTarget }

  def setInjectionTarget(target: InjectionTarget[X]): Unit = { check(); bean.injectionTarget = target }

  def addDefinitionError(t: Throwable): Unit =
    check()
    problems.error(Codes.ExtensionDefinition, bean.id, "added by an extension in ProcessInjectionTarget: " + Lifecycle.describe(t))

/** One notification of `ProcessProducer` (S §23.6.11): the bootstrap makes one per observer, because `setProducer` and
  * `configureProducer` exclude each other within a notification and `configureProducer` returns the same configurator
  * within it.
  */
private[runtime] final class ProcessProducerImpl[T, X](bean: ProducerBean[X], member: AnnotatedMember, problems: Problems)
    extends ProcessProducer[T, X], Notified("ProcessProducer"):

  private var replaced                                        = false
  private var configurator: Option[ProducerConfiguratorImpl[X]] = None

  def annotatedMember: AnnotatedMember = { check(); member }

  def producer: Producer[X] = { check(); bean.producer }

  def setProducer(producer: Producer[X]): Unit =
    check()
    if configurator.isDefined then throw new IllegalStateException("setProducer after configureProducer in one notification (S §23.6.11)")
    replaced = true
    bean.producer = producer

  def configureProducer(): ProducerConfigurator[X] =
    check()
    if replaced then throw new IllegalStateException("configureProducer after setProducer in one notification (S §23.6.11)")
    configurator.getOrElse {
      val c = ProducerConfiguratorImpl[X](bean.producer)
      bean.producer = c
      configurator = Some(c)
      c
    }

  def addDefinitionError(t: Throwable): Unit =
    check()
    problems.error(Codes.ExtensionDefinition, bean.id, "added by an extension in ProcessProducer: " + Lifecycle.describe(t))

/** A producer configured in place of `original` (S §23.6.11.1): what is not configured, `original` does. */
private[runtime] final class ProducerConfiguratorImpl[T](original: Producer[T]) extends ProducerConfigurator[T], Producer[T]:

  @volatile private var producing: Option[CreationalContext[T] => T] = None
  @volatile private var disposing: Option[T => Unit]                 = None

  def produceWith[U <: T](callback: CreationalContext[U] => U): ProducerConfigurator[T] =
    producing = Some(callback.asInstanceOf[CreationalContext[T] => T])
    this

  def disposeWith(callback: T => Unit): ProducerConfigurator[T] =
    disposing = Some(callback)
    this

  def produce(context: CreationalContext[T]): T = producing match
    case Some(f) => f(context)
    case None    => original.produce(context)

  def dispose(instance: T): Unit = disposing match
    case Some(f) => f(instance)
    case None    => original.dispose(instance)

  def injectionPoints: Set[InjectionPoint] = original.injectionPoints

/** `BeanManager.getInjectionTargetFactory` (S §23.3.13): the annotated type's annotations, changeable through
  * `configure()` until the first target is created; each target is built by a bootstrap of its own over the running
  * deployment.
  */
private[runtime] final class InjectionTargetFactoryImpl[T](rt: Runtime, annotatedType: AnnotatedType[T]) extends InjectionTargetFactory[T]:

  private val overlay = Overlay()
  overlay.setTypeAnnotations(annotatedType.descriptor, annotatedType.annotations)

  private var configurator: Option[AnnotatedTypeConfigurator[T]] = None
  private var created                                           = false

  def configure(): AnnotatedTypeConfigurator[T] = synchronized {
    if created then throw new IllegalStateException("configure() after createInjectionTarget (S §23.3.13)")
    configurator.getOrElse {
      val c = AnnotatedTypeConfiguratorImpl(overlay, rt.meta, annotatedType.descriptor, annotatedType.typeClosure, annotatedType.annotations)
      configurator = Some(c)
      c
    }
  }

  def createInjectionTarget(bean: Option[Bean[T]]): InjectionTarget[T] = synchronized {
    created = true
    Bootstrap(rt, Options(discovery = false), Level.Deployment, overlay).injectionTarget(annotatedType.descriptor, bean)
  }

/** `BeanManager.getProducerFactory` (S §23.3.14): the producers of a method or property of `declaring`'s class, built
  * by a bootstrap of their own over the running container, as `InjectionTargetFactoryImpl` builds injection targets;
  * the member's and its parameters' annotations are those of `member`, in an overlay.
  */
private[runtime] final class ProducerFactoryImpl[X](rt: Runtime, member: AnnotatedMember, declaring: BeanImpl[?]) extends ProducerFactory[X]:

  private val overlay = Overlay()
  overlay.setMemberAnnotations(declaring.beanClass, member.member, member.annotations)
  member.member match
    case e: Executable =>
      member.parameters.foreach(p => overlay.setParameterAnnotations(declaring.beanClass, e, p.parameter, p.annotations))
    case _ => ()

  def createProducer[T](bean: Option[Bean[T]]): Producer[T] =
    Bootstrap(rt, Options(discovery = false), Level.Deployment, overlay).producerOf(declaring, member.member, bean)

// ---- ProcessBean and its subtypes (S §23.6.10)

private[runtime] abstract class ProcessBeanBase[X](target: Bean[X], subject: String, problems: Problems, event: String)
    extends ProcessBean[X], Notified(event):
  def bean: Bean[X] = { check(); target }

  def addDefinitionError(t: Throwable): Unit =
    check()
    problems.error(Codes.ExtensionDefinition, subject, "added by an extension in ProcessBean: " + Lifecycle.describe(t))

/** `site` builds the invokers (S §22.2, 10.6): the bootstrap, which resolves their lookups with the deployment. */
private[runtime] final class ProcessManagedBeanImpl[X](
    target: BeanImpl[X],
    subject: String,
    problems: Problems,
    annotatedClass: AnnotatedType[X],
    site: InvokerSite
) extends ProcessBeanBase[X](target, subject, problems, "ProcessManagedBean"), ProcessManagedBean[X]:

  def annotatedBeanClass: AnnotatedType[X] = { check(); annotatedClass }

  def createInvoker(method: AnnotatedMember): InvokerBuilder[Invoker[X, ?]] = { check(); InvokerBuilderImpl[X](site, target, method) }

private[runtime] final class ProcessProducerMethodImpl[T, X](
    target: Bean[T],
    subject: String,
    problems: Problems,
    member: AnnotatedMember,
    disposed: Option[AnnotatedParameter]
) extends ProcessBeanBase[T](target, subject, problems, "ProcessProducerMethod"), ProcessProducerMethod[T, X]:
  def annotatedProducerMethod: AnnotatedMember                = { check(); member }
  def annotatedDisposedParameter: Option[AnnotatedParameter] = { check(); disposed }

private[runtime] final class ProcessProducerFieldImpl[T, X](
    target: Bean[T],
    subject: String,
    problems: Problems,
    member: AnnotatedMember,
    disposed: Option[AnnotatedParameter]
) extends ProcessBeanBase[T](target, subject, problems, "ProcessProducerField"), ProcessProducerField[T, X]:
  def annotatedProducerField: AnnotatedMember                 = { check(); member }
  def annotatedDisposedParameter: Option[AnnotatedParameter] = { check(); disposed }

private[runtime] final class ProcessSyntheticBeanImpl[X](target: Bean[X], subject: String, problems: Problems, extension: Extension)
    extends ProcessBeanBase[X](target, subject, problems, "ProcessSyntheticBean"), ProcessSyntheticBean[X]:
  def source: Extension = { check(); extension }

private[runtime] final class ProcessObserverMethodImpl[T, X](observer: ObserverBase, meta: Meta, problems: Problems)
    extends ProcessObserverMethod[T, X], Notified("ProcessObserverMethod"):

  @volatile var vetoed: Boolean = false

  def observerMethod: ObserverMethod[T]                      = { check(); observer.asInstanceOf[ObserverMethod[T]] }
  def configureObserverMethod(): ObserverMethodConfigurator[T] = { check(); ObserverMethodConfiguratorImpl[T](observer, meta) }
  def veto(): Unit                                           = { check(); vetoed = true }

  def addDefinitionError(t: Throwable): Unit =
    check()
    problems.error(Codes.ExtensionDefinition, observer.id, "added by an extension in ProcessObserverMethod: " + Lifecycle.describe(t))

/** Configures a declared observer method (`ProcessObserverMethod`) or a synthetic one (`AfterBeanDiscovery`) in place
  * (S §11.5.12.1).
  */
private[runtime] final class ObserverMethodConfiguratorImpl[T](o: ObserverBase, meta: Meta) extends ObserverMethodConfigurator[T]:

  def beanClass(descriptor: ClassDescriptor[?]): ObserverMethodConfigurator[T] =
    o.beanClassOverride = Some(descriptor)
    this

  def observedType(tpe: Type): ObserverMethodConfigurator[T] =
    o.observedType = tpe
    o.observedTypeSet = true
    this

  def addQualifier(qualifier: StaticAnnotation): ObserverMethodConfigurator[T] =
    val (key, ann) = meta.ofInstance(qualifier)
    o.keys = o.keys + key
    o.qualifierAnnotations = o.qualifierAnnotations :+ ann
    this

  def qualifiers(qualifiers: StaticAnnotation*): ObserverMethodConfigurator[T] =
    val converted = qualifiers.map(meta.ofInstance)
    o.keys = converted.map(_._1).toSet
    o.qualifierAnnotations = converted.map(_._2)
    this

  def priority(priority: Int): ObserverMethodConfigurator[T] =
    o.priority = priority
    this

  def async(value: Boolean): ObserverMethodConfigurator[T] =
    o.async = value
    this

  def reception(reception: Reception): ObserverMethodConfigurator[T] =
    o.conditional = reception == Reception.IfExists
    this

  def transactionPhase(phase: TransactionPhase): ObserverMethodConfigurator[T] =
    o.phase = phase
    this

  def notifyWith(callback: (T, EventMetadata) => Unit): ObserverMethodConfigurator[T] =
    o.replacement = Some(callback.asInstanceOf[(Any, EventMetadata) => Unit])
    this

private[runtime] final class AfterBeanDiscoveryImpl(
    extension: ExtensionBean[?],
    meta: Meta,
    problems: Problems,
    configurators: ArrayBuffer[BeanConfiguratorImpl[?]],
    observers: ArrayBuffer[SyntheticObserver],
    contexts: ArrayBuffer[(ExtensionBean[?], Context)]
) extends AfterBeanDiscovery, Notified("AfterBeanDiscovery"):

  def addBean[T](): BeanConfigurator[T] =
    check()
    val c = BeanConfiguratorImpl[T](extension)
    configurators.synchronized(configurators += c)
    c

  def addObserverMethod[T](): ObserverMethodConfigurator[T] =
    check()
    val o = observers.synchronized {
      val created = SyntheticObserver(extension, observers.size)
      observers += created
      created
    }
    ObserverMethodConfiguratorImpl[T](o, meta)

  def addContext(context: Context): Unit =
    check()
    contexts.synchronized(contexts += ((extension, context)))

  def addDefinitionError(t: Throwable): Unit =
    check()
    problems.error(Codes.ExtensionDefinition, extension.id, "added in AfterBeanDiscovery: " + Lifecycle.describe(t))

private[runtime] final class AfterDeploymentValidationImpl(extension: ExtensionBean[?], problems: Problems)
    extends AfterDeploymentValidation, Notified("AfterDeploymentValidation"):
  def addDeploymentProblem(t: Throwable): Unit =
    check()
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

  /** `a` with the qualifiers `written` and their name: `@Qualifiers.Any` always, `@Default` when it is written or no
    * qualifier but `@Named` is (S §2.3.1). A written `@Named` sets the name; otherwise `a`'s name is kept.
    */
  def qualify(meta: Meta, a: Attributes, written: Seq[Annotation]): Attributes =
    val name         = written.find(_.annotationType == Sym.Named).flatMap(meta.namedValue).orElse(a.name)
    val others       = written.filterNot(q => q.annotationType == Sym.Named || q.annotationType == Sym.AnyQualifier || q.annotationType == Sym.Default)
    val needsDefault = others.isEmpty || written.exists(_.annotationType == Sym.Default)
    val keys = others.map(q => meta.key(q)).toSet ++ name.map(QualifierKey.named) + QualifierKey.AnyKey ++
      (if needsDefault then Some(QualifierKey.Default) else None)
    val anns = others ++ name.map(meta.namedAnnotation) ++ Seq(meta.anyAnnotation) ++ (if needsDefault then Seq(meta.defaultAnnotation) else Nil)
    a.copy(keys = keys, qualifiers = anns, name = name)
