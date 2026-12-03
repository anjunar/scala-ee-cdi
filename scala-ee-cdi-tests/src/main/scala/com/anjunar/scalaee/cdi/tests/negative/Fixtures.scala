package com.anjunar.scalaee.cdi.tests.negative

import com.anjunar.scalaee.annotation.PostConstruct
import com.anjunar.scalaee.cdi.context.{ApplicationScoped, Dependent}
import com.anjunar.scalaee.cdi.event.{Observes, Reception}
import com.anjunar.scalaee.cdi.inject.*
import com.anjunar.scalaee.annotation.Priority
import com.anjunar.scalaee.cdi.interceptor.{AroundInvoke, Interceptor, InterceptorBinding, InvocationContext}
import com.anjunar.scalaee.cdi.spi.*

import scala.annotation.StaticAnnotation

// The fixtures of the negative suite (architecture document 18.3, 18.4 M1): for each code of the diagnostic catalogue
// (17.9) the smallest deployment that has that problem and no other. Each case selects its classes explicitly
// (discovery disabled), so the problems of one case never reach another.

trait Service
@Dependent class ServiceImpl extends Service

// C101: two @Inject constructors (S §3.1.1)
@Dependent class C101TwoInjectConstructors(val n: Int):
  @Inject def this(s: Service) = this(1)
  @Inject def this(s: Service, flag: Boolean) = this(2)

// C102: a producer whose result type contains a wildcard (S §3.2)
@Singleton object C102Factory:
  @Produces def anything: List[?] = Nil

// C103: @Inject on a val (S §3.6)
@Dependent class C103InjectVal:
  @Inject val service: Service = ServiceImpl()

// C104: a type variable in the result of a producer that is not @Dependent (S §3.2)
@Singleton object C104Factory:
  @Produces @Singleton def list[T]: List[T] = Nil

// C105: a disposer with two @Disposes parameters (S §3.4)
@Singleton object C105Factory:
  @Produces def text: String                                         = "x"
  def dispose(@Disposes a: String, @Disposes b: String): Unit        = ()

// C106: a disposer without a producer (S §3.4.2)
@Singleton object C106Disposer:
  def dispose(@Disposes service: Service): Unit = ()

// C107: two scopes on one class (S §2.4.3)
@Dependent @Singleton class C107TwoScopes

// C108: an object with another scope than @Singleton (4.1)
@Dependent object C108DependentObject

// C109: InjectionPoint injected into a bean that is not @Dependent (S §5.5.7)
@Singleton class C109SingletonWithInjectionPoint(val ip: InjectionPoint)

// C110: a by-name constructor parameter (6.1)
@Dependent class C110ByName(service: => Service):
  def get: Service = service

// C111: a constructor Reflection cannot dispatch: a parameter of opaque type (E-C8, RR-20)
object C111Types:
  opaque type Url = String
  def url(s: String): Url = s
@Dependent class C111OpaqueParameter(val url: C111Types.Url)

// C112: two @PostConstruct methods in one class (Interceptors 2.2 §2.7)
@Dependent class C112TwoPostConstructs:
  @PostConstruct def first(): Unit  = ()
  @PostConstruct def second(): Unit = ()

// C113: an observer method with two event parameters (S §9.4)
@Dependent class C113TwoEventParameters:
  def on(@Observes a: String, @Observes b: String): Unit = ()

// C114: a conditional observer of a @Dependent bean (S §9.4.4)
@Dependent class C114ConditionalDependent:
  def on(@Observes(notifyObserver = Reception.IfExists) event: String): Unit = ()

// C115: no described constructor: a private one without `derives PrivateAccess` (6.2)
@Dependent class C115PrivateConstructor private ()

// C116: a lifecycle callback on an object (4.1)
@Singleton object C116ObjectCallback:
  @PostConstruct def init(): Unit = ()

// C117: a generic class that is not @Dependent (S §3.1)
@Singleton class C117Generic[T]

// C118: a producer method that is also an initializer (S §3.2)
@Singleton object C118Factory:
  @Produces @Inject def text(service: Service): String = "x"
@Singleton class C118ClassFactory:
  @Produces @Inject def text(service: Service): String = "x"

// C120: Instance without an actual type argument (S §5.6)
@Dependent class C120RawInstance(val all: Instance[?])

// C121: @Named without a value on a constructor parameter (S §3.11)
@Dependent class C121NamedParameter(@Named service: Service)

// C122: two disposers for one producer (S §3.4.2)
@Singleton object C122Factory:
  @Produces def text: String                    = "x"
  def first(@Disposes text: String): Unit       = ()
  def second(@Disposes text: String): Unit      = ()

// C123: a generic initializer method (S §3.7)
@Dependent class C123GenericInitializer:
  @Inject def init[T](value: T): Unit = ()

// C124: @Typed naming a class that is not a bean type (S §2.2.2)
@Typed(classOf[Service]) @Dependent class C124TypedForeign

// C190: a feature of a later phase: a normal scope
@ApplicationScoped class C190NormalScoped

// C192: lifecycle observers: one that injects something else than BeanManager, one that throws (S §11.5)
final class C192InjectingExtension extends Extension:
  def on(@Observes event: BeforeBeanDiscovery, text: String): Unit = ()
final class C192ThrowingExtension extends Extension:
  def on(@Observes event: AfterTypeDiscovery): Unit = throw new IllegalStateException("boom")

// C199 and C299: problems added by an extension (S §11.5.3, §11.5.4)
final class C199Extension extends Extension:
  def on(@Observes event: AfterBeanDiscovery): Unit = event.addDefinitionError(new IllegalArgumentException("added C199"))
final class C299Extension extends Extension:
  def on(@Observes event: AfterDeploymentValidation): Unit = event.addDeploymentProblem(new IllegalStateException("added C299"))

// C190, C192, C199 from extensions that change the deployment (phase C1 M3a)
final class Conversation extends StaticAnnotation
final class NormalContext extends Context:
  def scope: com.anjunar.scalaee.reflection.SymbolId = com.anjunar.scalaee.reflection.Reflection.typeOf[Conversation].classSymbol.get
  def get[T](contextual: Contextual[T], creationalContext: CreationalContext[T]): T = contextual.create(creationalContext)
  def get[T](contextual: Contextual[T]): Option[T]                                    = None
  def isActive: Boolean                                                               = true
final class C190NormalContextExtension extends Extension:
  def bbd(@Observes event: BeforeBeanDiscovery): Unit = event.addScope[Conversation](normal = true)
  def abd(@Observes event: AfterBeanDiscovery): Unit  = event.addContext(NormalContext())
final class C192WithAnnotationsExtension extends Extension:
  def on(@Observes @WithAnnotations(classOf[Named]) event: BeforeBeanDiscovery): Unit = ()
final class C199SyntheticObserverExtension extends Extension:
  def on(@Observes event: AfterBeanDiscovery): Unit =
    event.addObserverMethod[String]().observedType(com.anjunar.scalaee.reflection.Reflection.typeOf[String])
final class NotAScope extends StaticAnnotation
@Dependent class C199Rescoped
final class C199RescopingExtension extends Extension:
  def on(@Observes event: ProcessBeanAttributes[C199Rescoped]): Unit = event.configureBeanAttributes().scope[NotAScope]

// C201: an unsatisfied dependency (S §5.2.2)
trait Engine
@Dependent class C201Car(val engine: Engine)

// C202: an ambiguous dependency (S §5.2.2)
trait Wheel
@Dependent class FrontWheel extends Wheel
@Dependent class BackWheel  extends Wheel
@Dependent class C202Axle(val wheel: Wheel)

// C203: a cycle of pseudo-scoped beans (6.9)
@Singleton class C203Chicken(val egg: C203Egg)
@Dependent class C203Egg(val chicken: C203Chicken)

// C204: an injection point with a bounded wildcard, not decidable before Reflection phase 4 (5.3, ADR-C07)
trait Animal
final class Dog extends Animal
trait Box[T]
@Dependent class DogBox extends Box[Dog]
@Dependent class C204BoundedWildcard(val box: Box[? <: Animal])

// C301: a CDI annotation on a trait (4.8), warning
@Dependent trait C301AnnotatedTrait
@Dependent class C301Implementation extends C301AnnotatedTrait

// Interceptors (9.1 to 9.5, phase C1 M2)
@InterceptorBinding final class Bound extends scala.annotation.StaticAnnotation
@Interceptor @Bound @Priority(Interceptor.Priority.Application) class BoundInterceptor:
  @AroundInvoke def around(ctx: InvocationContext): Any = ctx.proceed()

// C125: a binding on a method the container does not call: it needs a proxy (9.5, phase C2)
@Dependent class C125BindingOnBusinessMethod:
  @Bound def work(): Unit = ()

// C126: an interceptor method without an InvocationContext parameter (Interceptors 2.2 §2.5)
@Interceptor @Bound @Priority(Interceptor.Priority.Application) class C126BadSignature:
  @AroundInvoke def around(): Any = ()

// C127: an interceptor without an interceptor binding (S §9.2)
@Interceptor @Priority(Interceptor.Priority.Application) class C127NoBinding:
  @AroundInvoke def around(ctx: InvocationContext): Any = ctx.proceed()

// C303: @AroundInvoke bound to a class: before phase C2 only the container's own calls are intercepted, warning
@Bound @Dependent class C303ClassBound:
  def work(): Unit = ()

// C192 and C199 from extensions that change how instances are made (phase C1 M3b)
final class C192Product
@Dependent class C192Producing:
  @Produces def product(s: Service): C192Product = C192Product()
final class C192ProducerExtension extends Extension:
  def on(@Observes event: ProcessProducer[C192Producing, C192Product]): Unit =
    event.configureProducer()
    event.setProducer(event.producer)
@Dependent class C199Targeted
final class C199InjectionTargetExtension extends Extension:
  def on(@Observes event: ProcessInjectionTarget[C199Targeted]): Unit =
    event.addDefinitionError(new IllegalStateException("added C199 in ProcessInjectionTarget"))

// C201 with a default value: still an injection point, never the default (Q-C10, 6.1)
final class Timeout(val seconds: Int)
@Dependent class C201WithDefault(val timeout: Timeout = Timeout(5))

// C128: bean metadata where S §5.5.8 forbids it
@Dependent class C128WrongTypeArgument(val bean: Bean[ServiceImpl])
@Dependent class C128InterceptedInBean(@Intercepted val bean: Bean[?])
@Singleton class C128InObserver:
  def on(@Observes event: com.anjunar.scalaee.cdi.event.Startup, bean: Bean[C128InObserver]): Unit = ()
