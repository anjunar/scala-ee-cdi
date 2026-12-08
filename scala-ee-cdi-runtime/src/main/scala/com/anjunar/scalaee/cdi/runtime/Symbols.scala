package com.anjunar.scalaee.cdi.runtime

import com.anjunar.scalaee.annotation.{PostConstruct, PreDestroy, Priority}
import com.anjunar.scalaee.cdi.context.{
  ActivateRequestContext,
  ApplicationScoped,
  BeforeDestroyed,
  Dependent,
  Destroyed,
  Initialized,
  NormalScope,
  RequestContextController,
  RequestScoped,
  SessionContextController,
  SessionScoped,
  SessionState
}
import com.anjunar.scalaee.cdi.decorator.{Decorator, Delegate}
import com.anjunar.scalaee.cdi.event.{Event, Observes, ObservesAsync, Shutdown, Startup}
import com.anjunar.scalaee.cdi.inject.*
import com.anjunar.scalaee.cdi.interceptor.{AroundConstruct, AroundInvoke, Interceptor, InterceptorBinding, InvocationContext, Nonbinding}
import com.anjunar.scalaee.cdi.spi.{
  AfterBeanDiscovery,
  AfterDeploymentValidation,
  AfterTypeDiscovery,
  Bean,
  BeanContainer,
  BeanManager,
  BeforeBeanDiscovery,
  BeforeShutdown,
  EventMetadata,
  InterceptionFactory,
  ProcessBeanAttributes,
  ProcessInjectionPoint,
  ProcessInjectionTarget,
  ProcessManagedBean,
  ProcessObserverMethod,
  ProcessProducer,
  ProcessProducerField,
  ProcessProducerMethod,
  ProcessSyntheticBean,
  WithAnnotations,
  Extension,
  InjectionPoint,
  ProcessAnnotatedType,
  ProcessBean,
  TransactionServices
}
import com.anjunar.scalaee.reflection.{Reflection, SymbolId, Type}

/** The symbols the container recognises, taken from the classes themselves through Reflection's `TypeToken` macro, so
  * that no symbol is spelled as a string (architecture document 11.2).
  */
private[runtime] object Sym:

  private def of(t: Type): SymbolId = t match
    case Type.Opaque(s, _) => s
    case other             => other.classSymbol.getOrElse(throw new IllegalStateException("no class symbol: " + other.show))

  // ---- annotations of scala-ee-cdi-api and scala-ee-annotation
  val Inject: SymbolId             = of(Reflection.typeOf[Inject])
  val Named: SymbolId              = of(Reflection.typeOf[Named])
  val Qualifier: SymbolId          = of(Reflection.typeOf[Qualifier])
  val Scope: SymbolId              = of(Reflection.typeOf[Scope])
  val Singleton: SymbolId          = of(Reflection.typeOf[Singleton])
  val Stereotype: SymbolId         = of(Reflection.typeOf[Stereotype])
  val Inherited: SymbolId          = of(Reflection.typeOf[Inherited])
  val Produces: SymbolId           = of(Reflection.typeOf[Produces])
  val Disposes: SymbolId           = of(Reflection.typeOf[Disposes])
  val TransientReference: SymbolId = of(Reflection.typeOf[TransientReference])
  val Alternative: SymbolId        = of(Reflection.typeOf[Alternative])
  val Typed: SymbolId              = of(Reflection.typeOf[Typed])
  val Vetoed: SymbolId             = of(Reflection.typeOf[Vetoed])
  val Default: SymbolId            = of(Reflection.typeOf[Default])
  val AnyQualifier: SymbolId       = of(Reflection.typeOf[Qualifiers.Any])
  val Intercepted: SymbolId        = of(Reflection.typeOf[Intercepted])
  val Decorated: SymbolId          = of(Reflection.typeOf[Decorated])
  val Decorator: SymbolId          = of(Reflection.typeOf[Decorator])
  val Delegate: SymbolId           = of(Reflection.typeOf[Delegate])
  val Dependent: SymbolId              = of(Reflection.typeOf[Dependent])
  val NormalScope: SymbolId            = of(Reflection.typeOf[NormalScope])
  val ApplicationScoped: SymbolId      = of(Reflection.typeOf[ApplicationScoped])
  val RequestScoped: SymbolId          = of(Reflection.typeOf[RequestScoped])
  val SessionScoped: SymbolId          = of(Reflection.typeOf[SessionScoped])
  val Initialized: SymbolId            = of(Reflection.typeOf[Initialized])
  val BeforeDestroyed: SymbolId        = of(Reflection.typeOf[BeforeDestroyed])
  val Destroyed: SymbolId              = of(Reflection.typeOf[Destroyed])
  val ActivateRequestContext: SymbolId = of(Reflection.typeOf[ActivateRequestContext])
  val Observes: SymbolId               = of(Reflection.typeOf[Observes])
  val ObservesAsync: SymbolId      = of(Reflection.typeOf[ObservesAsync])
  val Interceptor: SymbolId        = of(Reflection.typeOf[Interceptor])
  val InterceptorBinding: SymbolId = of(Reflection.typeOf[InterceptorBinding])
  val Nonbinding: SymbolId         = of(Reflection.typeOf[Nonbinding])
  val AroundInvoke: SymbolId       = of(Reflection.typeOf[AroundInvoke])
  val AroundConstruct: SymbolId    = of(Reflection.typeOf[AroundConstruct])
  val InvocationContext: SymbolId  = of(Reflection.typeOf[InvocationContext])
  val Priority: SymbolId           = of(Reflection.typeOf[Priority])
  val PostConstruct: SymbolId      = of(Reflection.typeOf[PostConstruct])
  val PreDestroy: SymbolId         = of(Reflection.typeOf[PreDestroy])

  /** The annotations whose occurrence on a trait CDI ignores (4.8): reported as warning C301. */
  val TypeLevel: Set[SymbolId] = Set(Singleton, Dependent, ApplicationScoped, RequestScoped, SessionScoped, Alternative, Typed, Vetoed, Named)

  // ---- built-in bean types (4.1)
  val Instance: SymbolId                 = of(Reflection.typeOf[Instance[?]])
  val Provider: SymbolId                 = of(Reflection.typeOf[Provider[?]])
  val Event: SymbolId                    = of(Reflection.typeOf[Event[?]])
  val InjectionPoint: SymbolId           = of(Reflection.typeOf[InjectionPoint])
  val BeanManager: SymbolId              = of(Reflection.typeOf[BeanManager])
  val BeanContainer: SymbolId            = of(Reflection.typeOf[BeanContainer])
  val RequestContextController: SymbolId = of(Reflection.typeOf[RequestContextController])
  val SessionContextController: SymbolId = of(Reflection.typeOf[SessionContextController])
  val EventMetadata: SymbolId            = of(Reflection.typeOf[EventMetadata])
  val Bean: SymbolId                     = of(Reflection.typeOf[Bean[?]])
  val InterceptionFactory: SymbolId      = of(Reflection.typeOf[InterceptionFactory[?]])
  val Future: SymbolId                   = of(Reflection.typeOf[scala.concurrent.Future[?]])
  val InterceptorMetadata: SymbolId      = of(Reflection.typeOf[com.anjunar.scalaee.cdi.spi.Interceptor[?]])
  val DecoratorMetadata: SymbolId        = of(Reflection.typeOf[com.anjunar.scalaee.cdi.spi.Decorator[?]])
  val Extension: SymbolId                = of(Reflection.typeOf[Extension])

  // ---- container lifecycle events (S §24.2)
  val BeforeBeanDiscovery: SymbolId       = of(Reflection.typeOf[BeforeBeanDiscovery])
  val ProcessAnnotatedType: SymbolId      = of(Reflection.typeOf[ProcessAnnotatedType[?]])
  val AfterTypeDiscovery: SymbolId        = of(Reflection.typeOf[AfterTypeDiscovery])
  val ProcessBean: SymbolId               = of(Reflection.typeOf[ProcessBean[?]])
  val ProcessInjectionPoint: SymbolId     = of(Reflection.typeOf[ProcessInjectionPoint[?, ?]])
  val ProcessBeanAttributes: SymbolId     = of(Reflection.typeOf[ProcessBeanAttributes[?]])
  val ProcessObserverMethod: SymbolId     = of(Reflection.typeOf[ProcessObserverMethod[?, ?]])
  val ProcessInjectionTarget: SymbolId    = of(Reflection.typeOf[ProcessInjectionTarget[?]])
  val ProcessProducer: SymbolId           = of(Reflection.typeOf[ProcessProducer[?, ?]])
  val ProcessManagedBean: SymbolId        = of(Reflection.typeOf[ProcessManagedBean[?]])
  val ProcessProducerMethod: SymbolId     = of(Reflection.typeOf[ProcessProducerMethod[?, ?]])
  val ProcessProducerField: SymbolId      = of(Reflection.typeOf[ProcessProducerField[?, ?]])
  val ProcessSyntheticBean: SymbolId      = of(Reflection.typeOf[ProcessSyntheticBean[?]])
  val WithAnnotations: SymbolId           = of(Reflection.typeOf[WithAnnotations])
  val AfterBeanDiscovery: SymbolId        = of(Reflection.typeOf[AfterBeanDiscovery])
  val AfterDeploymentValidation: SymbolId = of(Reflection.typeOf[AfterDeploymentValidation])
  val BeforeShutdown: SymbolId            = of(Reflection.typeOf[BeforeShutdown])

  val Lifecycle: Set[SymbolId] = Set(
    BeforeBeanDiscovery,
    ProcessAnnotatedType,
    AfterTypeDiscovery,
    ProcessInjectionPoint,
    ProcessInjectionTarget,
    ProcessProducer,
    ProcessBeanAttributes,
    ProcessBean,
    ProcessManagedBean,
    ProcessProducerMethod,
    ProcessProducerField,
    ProcessSyntheticBean,
    ProcessObserverMethod,
    AfterBeanDiscovery,
    AfterDeploymentValidation,
    BeforeShutdown
  )

  val StartupType: Type  = Reflection.typeOf[Startup]
  val ShutdownType: Type = Reflection.typeOf[Shutdown]
  /** The payload type of the session context's lifecycle events (7.6). */
  val SessionStateType: Type = Reflection.typeOf[SessionState]
  /** The SPI of transactional observers (8.4). */
  val TransactionServicesType: Type = Reflection.typeOf[TransactionServices]

  // ---- Scala and Java types
  val AnyType: Type    = Type.Class(Type.AnySymbol)
  val AnyRefType: Type = Reflection.typeOf[AnyRef]
  val AnyRef: SymbolId = of(AnyRefType)

  /** Compiler-added markers removed from bean types (4.2). */
  val Markers: Set[SymbolId] = Set(
    of(Reflection.typeOf[Matchable]),
    of(Reflection.typeOf[Product]),
    of(Reflection.typeOf[Equals]),
    of(Reflection.typeOf[java.io.Serializable])
  )

  /** The base classes that make a class an annotation class. */
  val AnnotationClasses: Set[SymbolId] =
    Set(of(Reflection.typeOf[scala.annotation.StaticAnnotation]), of(Reflection.typeOf[scala.annotation.Annotation]))

  /** Boxes normalised to their primitive types: `Int` and `java.lang.Integer` are one bean type (S §2.2.1, 4.2). */
  val Boxes: Map[SymbolId, SymbolId] = Map(
    of(Reflection.typeOf[java.lang.Integer])   -> of(Reflection.typeOf[Int]),
    of(Reflection.typeOf[java.lang.Long])      -> of(Reflection.typeOf[Long]),
    of(Reflection.typeOf[java.lang.Short])     -> of(Reflection.typeOf[Short]),
    of(Reflection.typeOf[java.lang.Byte])      -> of(Reflection.typeOf[Byte]),
    of(Reflection.typeOf[java.lang.Character]) -> of(Reflection.typeOf[Char]),
    of(Reflection.typeOf[java.lang.Float])     -> of(Reflection.typeOf[Float]),
    of(Reflection.typeOf[java.lang.Double])    -> of(Reflection.typeOf[Double]),
    of(Reflection.typeOf[java.lang.Boolean])   -> of(Reflection.typeOf[Boolean])
  )

  /** The wrapper class of each primitive type, for bounds that are Java types (5.3, E-C30 F6). */
  val Wrappers: Map[SymbolId, SymbolId] = Boxes.map(_.swap)

  /** The primitive types: no `AnyRef` among their bean types. */
  val Primitives: Set[SymbolId] = Boxes.values.toSet + of(Reflection.typeOf[Unit])

  /** The default priority of an observer method: `Interceptor.Priority.Application + 500` (S §9.5.2). */
  final val DefaultObserverPriority = com.anjunar.scalaee.cdi.interceptor.Interceptor.Priority.Application + 500
