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
  * build-time validation, so they must not depend on anything but the class path and the system properties the build
  * passes.
  */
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

/** Changes the annotations of a constructor, method or property. */
trait AnnotatedMemberConfigurator:
  def member: Member
  def annotations: Seq[Annotation]
  def add(annotation: StaticAnnotation): AnnotatedMemberConfigurator
  def remove(test: Annotation => Boolean): AnnotatedMemberConfigurator
  def removeAll(): AnnotatedMemberConfigurator

  /** Empty for a property. */
  def parameters: Seq[AnnotatedParameterConfigurator]

/** Changes the annotations of a parameter. */
trait AnnotatedParameterConfigurator:
  def parameter: Parameter
  def annotations: Seq[Annotation]
  def add(annotation: StaticAnnotation): AnnotatedParameterConfigurator
  def remove(test: Annotation => Boolean): AnnotatedParameterConfigurator
  def removeAll(): AnnotatedParameterConfigurator

/** First event of the bootstrap (S §11.5.1): declares annotation classes as CDI annotations without their
  * meta-annotation, and adds types to discovery.
  */
trait BeforeBeanDiscovery:
  def addQualifier[A <: StaticAnnotation](using TypeToken[A]): Unit

  /** A pseudo-scope, or a normal scope (`normal = true`), which needs client proxies (phase C2). */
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

  /** What a notification does: a Scala function, called with the event and its metadata. */
  def notifyWith(callback: (T, EventMetadata) => Unit): ObserverMethodConfigurator[T]

/** Fired after all beans are discovered (S §11.5.3). */
trait AfterBeanDiscovery:

  /** A synthetic bean, configured through the returned configurator (S §11.5.3, 10.3). */
  def addBean[T](): BeanConfigurator[T]

  /** A synthetic observer method (S §11.5.3). */
  def addObserverMethod[T](): ObserverMethodConfigurator[T]

  /** A context for a scope the extension declares (S §11.5.3, 7.3). A normal scope's context needs client proxies
    * (phase C2).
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
