package com.anjunar.scalaee.cdi.spi

import scala.annotation.StaticAnnotation

import com.anjunar.scalaee.cdi.event.Event
import com.anjunar.scalaee.cdi.inject.Instance
import com.anjunar.scalaee.reflection.{Annotation, ClassDescriptor, SymbolId, Type, TypeToken}

/** How the container was bootstrapped (architecture document 12.5). In `Validate` no contextual instance is created, no
  * context is activated, no `Startup` event is fired, and `getReference`, `getInjectableReference` and `Instance.get`
  * are refused; an extension can ask for the mode to stay deterministic (10.1).
  */
enum BootstrapMode:
  case Run, Validate

/** CDI Lite's `BeanContainer` (S §11.1, 10.4) in Scala types. Qualifier arguments are Scala annotation instances
  * (`Named("orders")`); qualifiers in metadata are Reflection's structural [[Annotation]]s. Resolution is available
  * from `AfterBeanDiscovery` on, references and instances from `AfterDeploymentValidation` on (S §23.3).
  */
trait BeanContainer:

  /** The beans whose types and qualifiers match (S §5.2), before alternatives are applied. */
  def getBeans(tpe: Type, qualifiers: StaticAnnotation*): Set[Bean[?]]

  /** The beans with this name (S §5.3). */
  def getBeans(name: String): Set[Bean[?]]

  /** Applies alternative selection (S §5.2.2): the one bean that remains, or `None` for an empty set.
    * @throws com.anjunar.scalaee.cdi.inject.AmbiguousResolutionException if more than one remains
    */
  def resolve[X](beans: Set[Bean[? <: X]]): Option[Bean[? <: X]]

  /** A contextual reference of `bean` for `beanType` (S §11.3.2): the instance itself for pseudo-scopes. */
  def getReference(bean: Bean[?], beanType: Type, context: CreationalContext[?]): Any

  /** A new creational context; `None` for one that belongs to no contextual instance. */
  def createCreationalContext[T](contextual: Option[Contextual[T]]): CreationalContext[T]

  /** The active context of `scope`.
    * @throws com.anjunar.scalaee.cdi.context.ContextNotActiveException if none is active
    */
  def getContext(scope: SymbolId): Context

  /** Every context of `scope`, active or not (S §11.1.12); empty for a scope without one. */
  def getContexts(scope: SymbolId): Seq[Context]

  def getEvent: Event[Any]

  /** A new `Instance` for programmatic lookup outside any bean (S §11.3); its dependents live until `destroy`. */
  def createInstance(): Instance[Any]

  def isQualifier(annotationType: SymbolId): Boolean

  def isScope(annotationType: SymbolId): Boolean

  def isNormalScope(annotationType: SymbolId): Boolean

  def isStereotype(annotationType: SymbolId): Boolean

  def isInterceptorBinding(annotationType: SymbolId): Boolean

  /** CDI 4.1: whether a bean with these types and qualifiers matches the required type and qualifiers (S §5.2). */
  def isMatchingBean(beanTypes: Set[Type], beanQualifiers: Set[Annotation], requiredType: Type, requiredQualifiers: Set[Annotation]): Boolean

  /** CDI 4.1: whether an event of this type and these qualifiers is delivered to an observer of the observed type and
    * qualifiers (S §9.3).
    */
  def isMatchingEvent(eventType: Type, eventQualifiers: Set[Annotation], observedType: Type, observedQualifiers: Set[Annotation]): Boolean

/** CDI Full's `BeanManager` (S §23.3, 10.4) in Scala types. Not offered: what passivation and Expression Language need
  * (11.4), and `createBeanAttributes`, `createBean`, `getInterceptorBindingDefinition`, `getStereotypeDefinition` and
  * the equivalence and hash-code methods of qualifiers and interceptor bindings, which no Scala EE module needs yet.
  */
trait BeanManager extends BeanContainer:

  /** The injectable reference for an injection point (S §11.3.3). */
  def getInjectableReference(injectionPoint: InjectionPoint, context: CreationalContext[?]): Any

  /** Validates an injection point as the deployment does (S §11.3.4).
    * @throws DeploymentException if it is unsatisfied or ambiguous
    */
  def validate(injectionPoint: InjectionPoint): Unit

  /** The container's instance of an extension (S §23.6). */
  def getExtension[E <: Extension](using TypeToken[E]): E

  /** The observer methods an event with these qualifiers would notify, synchronous and asynchronous, in order
    * (S §11.3.10).
    */
  def resolveObserverMethods(event: Any, qualifiers: StaticAnnotation*): Seq[ObserverMethod[?]]

  /** The enabled interceptors bound by these interceptor bindings for the kind of interception, in order
    * (S §11.3.13).
    */
  def resolveInterceptors(kind: InterceptionType, bindings: StaticAnnotation*): Seq[Interceptor[?]]

  /** The enabled decorators that apply to a bean with these bean types and qualifiers, in order (S §11.3.12; 9.4). */
  def resolveDecorators(types: Set[Type], qualifiers: StaticAnnotation*): Seq[Decorator[?]]

  /** The annotated type of a described class, as extensions see it before any configurator changed it (S §11.3.20). */
  def createAnnotatedType[X](descriptor: ClassDescriptor[X]): AnnotatedType[X]

  /** A factory of container-provided injection targets for a described class (S §23.3.13). */
  def getInjectionTargetFactory[T](annotatedType: AnnotatedType[T]): InjectionTargetFactory[T]

  /** A factory of producers for a method or property of `declaringBean`'s class (S §23.3.14), whether or not it
    * carries `@Produces`, with the annotations `member` has. `declaringBean` is a bean of this container; `None` only
    * for a member of an object that is a bean, whose bean is then found.
    * @throws IllegalArgumentException if `declaringBean` is not a bean of this container, or its class has no such
    *   member
    */
  def getProducerFactory[X](member: AnnotatedMember, declaringBean: Option[Bean[X]]): ProducerFactory[X]

  /** An injection point of no bean for a property, CDI's field (S §23.3.15), with the annotations `field` has,
    * resolved against the deployment: an unsatisfied or ambiguous dependency is no definition error and is reported when
    * a reference is obtained for it.
    * @throws IllegalArgumentException if the injection point has a definition error
    */
  def createInjectionPoint(field: AnnotatedMember): InjectionPoint

  /** An injection point of no bean for a parameter of a constructor or method (S §23.3.15), as for a property.
    * @throws IllegalArgumentException if the injection point has a definition error
    */
  def createInjectionPoint(parameter: AnnotatedParameter): InjectionPoint

  /** An `InterceptionFactory` for a described class or trait (S §23.3.19, 9.6); the interceptor instances it creates
    * become dependent objects of `context`.
    */
  def createInterceptionFactory[T](context: CreationalContext[T], descriptor: ClassDescriptor[T]): InterceptionFactory[T]

  def bootstrapMode: BootstrapMode
