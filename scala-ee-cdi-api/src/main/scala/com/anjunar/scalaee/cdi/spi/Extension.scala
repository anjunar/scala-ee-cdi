package com.anjunar.scalaee.cdi.spi

import scala.annotation.StaticAnnotation

import com.anjunar.scalaee.cdi.event.{Reception, TransactionPhase}
import com.anjunar.scalaee.cdi.inject.Instance
import com.anjunar.scalaee.reflection.{Annotation, ClassDescriptor, Member, Parameter, Type, TypeToken}
import com.anjunar.scalaee.reflection.annotation.{notInherited, reflect}

// Portable extensions (architecture document 10, ADR-C15): the lifecycle events of S ch. 11 and §24.2 with their
// configurators, in Scala types. Annotations that extensions add are Scala annotation instances; annotations they read
// are Reflection's structural view. Build compatible extensions are not supported (Q-C7).

/** A portable extension: a described class or object that implements this trait, found as
  * `registry.subtypesOf[Extension]` (10.1); no `META-INF/services` registration. One instance per container. Its
  * methods with an `@Observes` parameter of a lifecycle event type observe the bootstrap. Extensions also run in the
  * build-time validation, and where an application bootstraps at image build time their observers of the definition
  * events run in the image builder (ADR-C18), so they must not depend on anything but the class path and the system
  * properties the build passes.
  *
  * It carries Reflection's `@reflect`, which its implementations inherit: under `reflectionScope := Annotated` a class
  * that implements it is described although it carries no annotation of its own (RR-5).
  */
@reflect
trait Extension

/** Restricts a `ProcessAnnotatedType` observer to types that carry one of the listed annotations, on the type, a
  * member or a parameter, written or through a meta-annotation (S §11.5.6).
  */
@reflect @notInherited
final class WithAnnotations(val value: Class[?]*) extends StaticAnnotation

/** The view of a class that extensions read (S §11.4, 10.2): a Reflection descriptor plus the annotations extensions
  * added or removed.
  */
trait AnnotatedType[X]:
  def descriptor: ClassDescriptor[X]
  def baseType: Type
  def typeClosure: Set[Type]
  def annotations: Seq[Annotation]
  def isAnnotationPresent[A](using TypeToken[A]): Boolean

  /** The constructors of the class, with their annotations as extensions left them (S §11.4). */
  def constructors: Seq[AnnotatedMember]

  /** The methods, declared and inherited, with their annotations. */
  def methods: Seq[AnnotatedMember]

  /** The properties, CDI's fields (a `val`, `var`, `lazy val` or parameterless `def`), with their annotations. */
  def properties: Seq[AnnotatedMember]

/** Changes the annotations of a type and its members before the container reads them (S §11.5.6.1, 10.2). The
  * container reads every annotation through this overlay, never from the descriptor directly.
  */
trait AnnotatedTypeConfigurator[X]:
  def annotated: AnnotatedType[X]
  def add(annotation: StaticAnnotation): AnnotatedTypeConfigurator[X]
  def remove(test: Annotation => Boolean): AnnotatedTypeConfigurator[X]
  def removeAll(): AnnotatedTypeConfigurator[X]
  def constructors: Seq[AnnotatedMemberConfigurator]
  def methods: Seq[AnnotatedMemberConfigurator]

  /** The properties, CDI's fields (a `val`, `var`, `lazy val` or parameterless `def`). */
  def properties: Seq[AnnotatedMemberConfigurator]

/** A constructor, method or property as extensions see it (S §11.4): Reflection's member and its annotations. */
trait AnnotatedMember:
  def member: Member
  def annotations: Seq[Annotation]

  /** The parameters of a constructor or method, with their annotations; empty for a property. */
  def parameters: Seq[AnnotatedParameter]

/** A parameter as extensions see it (S §11.4). */
trait AnnotatedParameter:
  def parameter: Parameter
  def annotations: Seq[Annotation]

  /** The constructor or method that declares the parameter (S §11.4). */
  def declaringCallable: AnnotatedMember

/** Changes the annotations of a constructor, method or property. */
trait AnnotatedMemberConfigurator extends AnnotatedMember:
  def add(annotation: StaticAnnotation): AnnotatedMemberConfigurator
  def remove(test: Annotation => Boolean): AnnotatedMemberConfigurator
  def removeAll(): AnnotatedMemberConfigurator

  /** Empty for a property. */
  def parameters: Seq[AnnotatedParameterConfigurator]

/** Changes the annotations of a parameter. */
trait AnnotatedParameterConfigurator extends AnnotatedParameter:
  def add(annotation: StaticAnnotation): AnnotatedParameterConfigurator
  def remove(test: Annotation => Boolean): AnnotatedParameterConfigurator
  def removeAll(): AnnotatedParameterConfigurator

/** First event of the bootstrap (S §11.5.1): declares annotation classes as CDI annotations without their
  * meta-annotation, and adds types to discovery.
  */
trait BeforeBeanDiscovery:
  def addQualifier[A <: StaticAnnotation](using TypeToken[A]): Unit

  /** A pseudo-scope, or a normal scope (`normal = true`). A normal scope declared here and not with `@NormalScope` on
    * its annotation class requests no client proxies at build time: its beans need shapes registered otherwise, by a
    * trait's own request or with `cdiProxyShapes` (7.2).
    */
  def addScope[A <: StaticAnnotation](normal: Boolean)(using TypeToken[A]): Unit

  /** A stereotype with the annotations it declares (scope, `@Named`, `@Alternative`, `@Priority`, bindings). */
  def addStereotype[A <: StaticAnnotation](definition: StaticAnnotation*)(using TypeToken[A]): Unit

  def addInterceptorBinding[A <: StaticAnnotation](using TypeToken[A]): Unit

  /** A described class to discover, as if it carried a bean-defining annotation; its annotations can be changed. A
    * class the registry does not describe cannot be added: the world is closed (10.2).
    */
  def addAnnotatedType[X](descriptor: ClassDescriptor[X]): AnnotatedTypeConfigurator[X]

/** Fired for every discovered type before it is read as a bean (S §11.5.6). */
trait ProcessAnnotatedType[X]:
  def annotatedType: AnnotatedType[X]

  /** The annotations of the type and its members, to change. */
  def configureAnnotatedType(): AnnotatedTypeConfigurator[X]

  /** The type is not considered further: no bean, no observer, no producer. */
  def veto(): Unit

/** Fired after type discovery (S §11.5.2). */
trait AfterTypeDiscovery

/** Fired for every injection point of every bean and interceptor (S §11.5.10). `T` is the bean class, `X` the type
  * required.
  */
trait ProcessInjectionPoint[T, X]:
  def injectionPoint: InjectionPoint
  def configureInjectionPoint(): InjectionPointConfigurator
  def addDefinitionError(t: Throwable): Unit

/** Changes an injection point (S §11.5.10.1). */
trait InjectionPointConfigurator:
  def tpe(tpe: Type): InjectionPointConfigurator
  def addQualifier(qualifier: StaticAnnotation): InjectionPointConfigurator
  def qualifiers(qualifiers: StaticAnnotation*): InjectionPointConfigurator
  def transientReference(value: Boolean): InjectionPointConfigurator

/** Produces the instances of a class, a producer method or a producer property (S §23.2). For a class `produce` calls
  * the bean constructor and builds the instance's interceptors, `dispose` does nothing; for a producer `produce` calls
  * the producer on a contextual instance of its bean and `dispose` its disposer method, if any.
  */
trait Producer[T]:
  def produce(context: CreationalContext[T]): T
  def dispose(instance: T): Unit

  /** The injection points `produce` (and, for a class, `inject`) injects. */
  def injectionPoints: Set[InjectionPoint]

/** Injection and lifecycle callbacks on an instance of a class (S §23.2): `inject` sets the injected properties and
  * calls the initializer methods; `postConstruct` and `preDestroy` call the callbacks through their interceptors.
  */
trait InjectionTarget[T] extends Producer[T]:
  def inject(instance: T, context: CreationalContext[T]): Unit
  def postConstruct(instance: T): Unit
  def preDestroy(instance: T): Unit

/** Fired for every managed bean and interceptor after its `ProcessInjectionPoint` events (S §23.6.8, §24.4.4). `X` is
  * the bean class. An observer may wrap or replace the injection target; the container uses the last one whenever it
  * creates or destroys an instance. A Scala `object` has none: the JVM initialises it (4.1).
  */
trait ProcessInjectionTarget[X]:
  def annotatedType: AnnotatedType[X]
  def injectionTarget: InjectionTarget[X]
  def setInjectionTarget(target: InjectionTarget[X]): Unit
  def addDefinitionError(t: Throwable): Unit

/** Creates container-provided injection targets for a described class (S §23.3.13), contextual for a bean or
  * non-contextual (`None`). Its injection points are resolved against the deployment when the target is created: a
  * definition error or an unsatisfied, ambiguous or undecidable dependency is an `IllegalArgumentException` there.
  */
trait InjectionTargetFactory[T]:
  def createInjectionTarget(bean: Option[Bean[T]]): InjectionTarget[T]

  /** The annotations the target is built from, to change before `createInjectionTarget`; always the same configurator.
    * @throws IllegalStateException once `createInjectionTarget` was called
    */
  def configure(): AnnotatedTypeConfigurator[T]

/** Creates container-provided producers for a method or property of a bean class (S §23.3.14), whether or not it
  * carries `@Produces`, with the annotations of the member it was obtained for.
  */
trait ProducerFactory[X]:

  /** A producer of the member; its injection points belong to `bean`, `None` for a non-contextual producer, and are
    * resolved against the deployment. A definition error or an unsatisfied, ambiguous or undecidable dependency is an
    * `IllegalArgumentException`, as for `InjectionTargetFactory`.
    */
  def createProducer[T](bean: Option[Bean[T]]): Producer[T]

/** Fired for every bean before it is registered (S §11.5.9): its attributes can be changed, or the bean vetoed. */
trait ProcessBeanAttributes[T]:
  def beanAttributes: BeanAttributes[T]
  def configureBeanAttributes(): BeanAttributesConfigurator[T]

  /** The bean is not registered; for a managed bean, its producers, disposers and observers neither. */
  def veto(): Unit

  def addDefinitionError(t: Throwable): Unit

/** Changes the attributes of a bean (S §11.5.9.1). */
trait BeanAttributesConfigurator[T]:
  def addType(tpe: Type): BeanAttributesConfigurator[T]
  def types(types: Type*): BeanAttributesConfigurator[T]
  def addQualifier(qualifier: StaticAnnotation): BeanAttributesConfigurator[T]
  def qualifiers(qualifiers: StaticAnnotation*): BeanAttributesConfigurator[T]
  def scope[S <: StaticAnnotation](using TypeToken[S]): BeanAttributesConfigurator[T]
  def name(name: String): BeanAttributesConfigurator[T]
  def alternative(value: Boolean): BeanAttributesConfigurator[T]

/** Fired for every bean, synthetic beans included, before validation (S §11.5.11). */
trait ProcessBean[X]:
  def bean: Bean[X]
  def addDefinitionError(t: Throwable): Unit

/** `ProcessBean` for a managed bean, an object or an interceptor (S §23.6.10); `X` is the bean class. */
trait ProcessManagedBean[X] extends ProcessBean[X]:
  def annotatedBeanClass: AnnotatedType[X]

  /** A builder of an invoker for `method` (S §22.2, 10.6): a method of the bean class as `annotatedBeanClass.methods`
    * lists it, or a parameterless `def` of `annotatedBeanClass.properties`. A method that is no valid target method, or
    * a bean that is no valid target bean (an interceptor or a decorator), is a deployment problem (C208, S §10.1).
    */
  def createInvoker(method: AnnotatedMember): InvokerBuilder[Invoker[X, ?]]

/** `ProcessBean` for a producer method (S §23.6.10): `T` its result type, `X` the class of the bean that declares it.
  * Unlike Jakarta's `ProcessProducerMethod<T, X> extends ProcessBean<X>`, this event is a `ProcessBean[T]`: its bean is
  * the producer, a `Bean[T]`.
  */
trait ProcessProducerMethod[T, X] extends ProcessBean[T]:
  def annotatedProducerMethod: AnnotatedMember
  def annotatedDisposedParameter: Option[AnnotatedParameter]

/** `ProcessBean` for a producer property, CDI's producer field (S §23.6.10): `T` its type, `X` the declaring bean's
  * class; a `ProcessBean[T]`, as [[ProcessProducerMethod]].
  */
trait ProcessProducerField[T, X] extends ProcessBean[T]:
  def annotatedProducerField: AnnotatedMember
  def annotatedDisposedParameter: Option[AnnotatedParameter]

/** `ProcessBean` for a synthetic bean (S §23.6.10): `source` is the extension that added it. */
trait ProcessSyntheticBean[X] extends ProcessBean[X]:
  def source: Extension

/** Fired for every producer method and property of every bean before its `ProcessBeanAttributes` (S §23.6.11,
  * §24.4.4). `T` is the class of the declaring bean, `X` the result type. An observer may wrap or replace the producer,
  * with `setProducer` or `configureProducer` but not both in one notification.
  */
trait ProcessProducer[T, X]:
  def annotatedMember: AnnotatedMember
  def producer: Producer[X]
  def setProducer(producer: Producer[X]): Unit

  /** Configures a producer that replaces the current one; the same configurator for one notification. */
  def configureProducer(): ProducerConfigurator[X]

  def addDefinitionError(t: Throwable): Unit

/** Configures a producer (S §23.6.11.1). What is not configured is done by the producer it replaces. */
trait ProducerConfigurator[T]:
  def produceWith[U <: T](callback: CreationalContext[U] => U): ProducerConfigurator[T]
  def disposeWith(callback: T => Unit): ProducerConfigurator[T]

/** An observer method, declared or synthetic (S §11.1.3). */
trait ObserverMethod[T]:
  def beanClass: ClassDescriptor[?]
  def observedType: Type
  def observedQualifiers: Set[Annotation]
  def reception: Reception
  def transactionPhase: TransactionPhase
  def priority: Int
  def isAsync: Boolean

/** Fired for every observer method of every bean (S §11.5.12). `T` is the observed type, `X` the bean class. */
trait ProcessObserverMethod[T, X]:
  def observerMethod: ObserverMethod[T]
  def configureObserverMethod(): ObserverMethodConfigurator[T]
  def veto(): Unit
  def addDefinitionError(t: Throwable): Unit

/** Configures an observer method (S §11.5.12.1): one added in `AfterBeanDiscovery`, or one declared by a bean. */
trait ObserverMethodConfigurator[T]:
  def beanClass(descriptor: ClassDescriptor[?]): ObserverMethodConfigurator[T]
  def observedType(tpe: Type): ObserverMethodConfigurator[T]
  def addQualifier(qualifier: StaticAnnotation): ObserverMethodConfigurator[T]
  def qualifiers(qualifiers: StaticAnnotation*): ObserverMethodConfigurator[T]
  def priority(priority: Int): ObserverMethodConfigurator[T]
  def async(value: Boolean): ObserverMethodConfigurator[T]
  def reception(reception: Reception): ObserverMethodConfigurator[T]

  /** When the observer is notified (S §9.4.5, 8.4): through [[TransactionServices]] for a phase other than
    * `InProgress`. An asynchronous observer cannot be transactional (C133). Added in 1.1: the container implements
    * this trait, an application does not.
    */
  def transactionPhase(phase: TransactionPhase): ObserverMethodConfigurator[T]

  /** What a notification does: a Scala function, called with the event and its metadata. */
  def notifyWith(callback: (T, EventMetadata) => Unit): ObserverMethodConfigurator[T]

/** Fired after all beans are discovered (S §11.5.3). */
trait AfterBeanDiscovery:

  /** A synthetic bean, configured through the returned configurator (S §11.5.3, 10.3). */
  def addBean[T](): BeanConfigurator[T]

  /** A synthetic observer method (S §11.5.3). */
  def addObserverMethod[T](): ObserverMethodConfigurator[T]

  /** A context for a scope without one (S §11.5.3, 7.3); a normal scope's beans reach it through their client proxies
    * (7.2).
    */
  def addContext(context: Context): Unit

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

/** The kinds of interception, for `BeanManager.resolveInterceptors` (S §11.3.13). */
enum InterceptionType:
  case AroundInvoke, AroundConstruct, PostConstruct, PreDestroy
