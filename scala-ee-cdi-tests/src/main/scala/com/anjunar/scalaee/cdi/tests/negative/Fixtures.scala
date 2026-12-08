package com.anjunar.scalaee.cdi.tests.negative

import com.anjunar.scalaee.annotation.PostConstruct
import com.anjunar.scalaee.cdi.context.{ApplicationScoped, Dependent, RequestScoped}
import com.anjunar.scalaee.cdi.decorator.{Decorator, Delegate}
import com.anjunar.scalaee.cdi.event.{Observes, Reception, TransactionPhase}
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

// C111: a constructor Reflection cannot dispatch: a parameter of a refinement type, which Reflection leaves unsupported
// (Refl. 16.6; until its phase 6a-T an opaque-typed parameter, E-C8, RR-20)
@Dependent class C111RefinedParameter(val named: AnyRef { def name: String })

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

// C205: an injection point whose type the client proxy of a normal-scoped bean does not implement (S §3.10, 7.2): a
// final class proxied through its trait, injected through its class; a class with neither a trait nor a class proxy.
trait C205Store:
  def lookup(key: String): String
@ApplicationScoped final class C205FinalStore extends C205Store:
  def lookup(key: String): String = key
@Dependent class C205ClassClient(val store: C205FinalStore)

@RequestScoped class C205Unproxyable:
  val data: String = "public val"
@Dependent class C205UnproxyableClient(val u: C205Unproxyable)

// C205: the shape most applications write (F-AS20): an @Inject var is a concrete public var, which rules the class
// proxy out; injected through its class, the message names constructor injection.
@ApplicationScoped class C205InjectVar:
  @Inject var service: Service = scala.compiletime.uninitialized
  def current: Service         = service
@Dependent class C205InjectVarClient(val shared: C205InjectVar)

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

// C192, C199 from extensions that change the deployment (phase C1 M3a)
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

// C204: an injection point whose assignability Reflection's conformance cannot decide: a bean type argument that is a
// refinement, against a bounded wildcard (5.3, ADR-C07)
trait Animal
trait Box[T]
@Dependent class RefinedBox extends Box[Animal { def name: String }]
@Dependent class C204BoundedWildcard(val box: Box[? <: Animal])

// C130: an injection point whose type is a type variable (S §5.2.3)
@Dependent class C130Variable[T](val value: T)

// C301: a CDI annotation on a trait, or an interceptor binding on a trait method (4.8, Q-C9), warning
@Dependent trait C301AnnotatedTrait
@Dependent class C301Implementation extends C301AnnotatedTrait

trait C301TraitMethodBinding:
  @Bound def run(): Unit = ()
@Dependent class C301TraitMethodImpl extends C301TraitMethodBinding

// Interceptors (9.1 to 9.5, phase C1 M2)
@InterceptorBinding final class Bound extends scala.annotation.StaticAnnotation
@Interceptor @Bound @Priority(Interceptor.Priority.Application) class BoundInterceptor:
  @AroundInvoke def around(ctx: InvocationContext): Any = ctx.proceed()

// C125: a binding no interception reaches (9.1, 9.5): on a final method; on a class Reflection has no proxy for (final,
// no trait); on a member no trait declares, when the class is intercepted through a delegating proxy over its traits.
@Dependent class C125BindingOnBusinessMethod:
  @Bound final def work(): Unit = ()
@Bound @Dependent final class C125NoProxy:
  def work(): Unit = ()
trait C125Port:
  def open(): Unit
@Dependent final class C125OffTrait extends C125Port:
  @Bound def open(): Unit  = ()
  @Bound def extra(): Unit = ()

// C205: a @Dependent final class intercepted through a delegating proxy over its trait, injected through its class (9.1)
@Bound @Dependent final class C205Wrapped extends C125Port:
  def open(): Unit = ()
@Dependent class C205WrappedClient(val w: C205Wrapped)

// C126: an interceptor method without an InvocationContext parameter (Interceptors 2.2 §2.5)
@Interceptor @Bound @Priority(Interceptor.Priority.Application) class C126BadSignature:
  @AroundInvoke def around(): Any = ()

// C127: an interceptor without an interceptor binding (S §9.2)
@Interceptor @Priority(Interceptor.Priority.Application) class C127NoBinding:
  @AroundInvoke def around(ctx: InvocationContext): Any = ctx.proceed()

// C303: @AroundInvoke bound to an object: the JVM constructs it, so only the container's own calls are intercepted
// (4.1, 9.3), warning
@Bound @Singleton object C303ObjectBound:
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

// Decorators (9.4, S ch. 20): one trait, one plain bean of it, one decorator of it.
trait Decorable:
  def act(): String

@Dependent class DecorableImpl extends Decorable:
  def act(): String = "act"

@Decorator @Priority(Interceptor.Priority.Application)
final class DecorableDecorator(@Delegate inner: Decorable) extends Decorable:
  def act(): String = "decorated " + inner.act()

// C205: a normal-scoped class that no interceptor binds asks for no intercepted subclass (RR-30); decorated, it is wrapped
// in a proxy over its trait, so its client proxy is a trait proxy too, which cannot be injected through the class (9.4)
@ApplicationScoped class C205DecoratedShared extends Decorable:
  def act(): String = "shared"
@Dependent class C205DecoratedClient(val shared: C205DecoratedShared)

// C131: a decorator without a @Delegate injection point (S §20.1.1)
@Decorator @Priority(Interceptor.Priority.Application)
final class C131NoDelegate(inner: Decorable) extends Decorable:
  def act(): String = inner.act()

// C131: an abstract decorator (ADR-C09: forward with export instead)
@Decorator @Priority(Interceptor.Priority.Application)
abstract class C131AbstractDecorator(@Delegate inner: Decorable) extends Decorable

// C131: @Delegate on a method parameter of a decorator, outside its bean constructor (9.4)
@Decorator @Priority(Interceptor.Priority.Application)
final class C131DelegateElsewhere(@Delegate inner: Decorable) extends Decorable:
  def act(): String                            = inner.act()
  def replace(@Delegate other: Decorable): Unit = ()

// C206: a decorated method that is final in a class decorated through its intercepted subclass (S §20.3), which its
// interceptor binding requests (RR-30)
@Bound @Dependent class C206FinalDecorated extends Decorable:
  final def act(): String = "final"

// C304: a decorator that matches an object, which the JVM constructs: not decorated (4.1, 9.4)
@Singleton object C304DecoratedObject extends Decorable:
  def act(): String = "object"

// C132: InterceptionFactory outside a producer method parameter (S §23.8)
@Dependent class C132Constructor(val factory: InterceptionFactory[Decorable])

// C132: InterceptionFactory without a class or trait as its type argument (S §23.8)
@Singleton object C132Wildcard:
  @Produces def make(factory: InterceptionFactory[?]): Decorable = DecorableImpl()

// C133: an asynchronous observer made transactional by a configurator (S §9.4.5)
final class C133AsyncTransactionalExtension extends Extension:
  def on(@Observes event: AfterBeanDiscovery): Unit =
    val _ = event
      .addObserverMethod[String]()
      .observedType(com.anjunar.scalaee.reflection.Reflection.typeOf[String])
      .async(true)
      .transactionPhase(TransactionPhase.AfterSuccess)
      .notifyWith((_, _) => ())

// C209: two TransactionServices beans where a transactional observer waits through one (S §9.4.5, 8.4)
@Singleton class C209Observer:
  def on(@Observes(during = TransactionPhase.AfterSuccess) s: String): Unit = ()
@Singleton class C209One extends TransactionServices:
  def isActive: Boolean                                          = false
  def register(phase: TransactionPhase, notify: () => Unit): Unit = ()
@Singleton class C209Two extends TransactionServices:
  def isActive: Boolean                                          = false
  def register(phase: TransactionPhase, notify: () => Unit): Unit = ()
// C134: @Inject on a private member of a class without `derives PrivateAccess`, which Reflection does not describe
// (F-AS23). Reflection 1.0.2 warns about it (R117); the validation run reads that warning, the container cannot see the
// member at all. The suite passes the warning as the generator writes it (NegativeSuite.C134Warning).
@Dependent class C134HiddenInject:
  @Inject private var service: Service = scala.compiletime.uninitialized
  def current: Service                 = service

// C207: InterceptionFactory[T] where no module registered a proxy of T (9.6, RR-33)
trait Unshaped:
  def size: Int

final class PlainUnshaped extends Unshaped:
  def size: Int = 1

@Singleton object C207NoShape:
  @Produces def make(factory: InterceptionFactory[Unshaped]): Unshaped = factory.createInterceptedInstance(PlainUnshaped())

// C208, C201, C202: invokers an extension cannot build, or whose looked-up beans do not resolve (S §10.1, §10.3.1,
// §22.1; 10.6)
@Dependent class C208Target:
  def run(): String                        = "run"
  val label: String                        = "label"
  override def equals(other: Any): Boolean = super.equals(other)
  override def hashCode(): Int             = super.hashCode()
  def needs(missing: C208Missing): String  = "needs"
  def picks(wheel: Wheel): String          = "picks"
trait C208Missing
@Dependent class C208Other:
  def elsewhere(): String = "elsewhere"
trait C208Facade:
  def visible(): String
@ApplicationScoped final class C208Hidden extends C208Facade:
  def visible(): String = "visible"
  def hidden(): String  = "hidden"

/** An extension that builds one invoker; `member` is a member of the bean class as the event lists it. */
abstract class InvokerExtension extends Extension:
  protected def member(e: ProcessManagedBean[?], name: String): AnnotatedMember =
    val t = e.annotatedBeanClass
    (t.methods ++ t.properties).find(_.member.name == name).getOrElse(throw new IllegalStateException("no member " + name))

final class C208ConstructorExtension extends InvokerExtension:
  def on(@Observes e: ProcessManagedBean[C208Target]): Unit =
    val _ = e.createInvoker(e.annotatedBeanClass.constructors.head).build()
final class C208ValExtension extends InvokerExtension:
  def on(@Observes e: ProcessManagedBean[C208Target]): Unit =
    val _ = e.createInvoker(member(e, "label")).build()
final class C208EqualsExtension extends InvokerExtension:
  def on(@Observes e: ProcessManagedBean[C208Target]): Unit =
    val _ = e.createInvoker(member(e, "equals")).build()
/** A method of another class, which the extension describes itself. */
final class C208ForeignExtension extends InvokerExtension:
  def on(@Observes e: ProcessManagedBean[C208Target]): Unit =
    val elsewhere = com.anjunar.scalaee.reflection.Reflection.registry
      .find("com.anjunar.scalaee.cdi.tests.negative.C208Other")
      .flatMap(_.methods.find(_.name == "elsewhere"))
      .getOrElse(throw new IllegalStateException("C208Other.elsewhere is not described"))
    val foreign = new AnnotatedMember:
      def member      = elsewhere
      def annotations = Seq.empty
      def parameters  = Seq.empty
    val _ = e.createInvoker(foreign).build()
final class C208InterceptorExtension extends InvokerExtension:
  def on(@Observes e: ProcessManagedBean[BoundInterceptor]): Unit =
    val _ = e.createInvoker(member(e, "around")).build()
final class C208HiddenExtension extends InvokerExtension:
  def on(@Observes e: ProcessManagedBean[C208Hidden]): Unit =
    val _ = e.createInvoker(member(e, "hidden")).withInstanceLookup().build()
final class C201LookupExtension extends InvokerExtension:
  def on(@Observes e: ProcessManagedBean[C208Target]): Unit =
    val _ = e.createInvoker(member(e, "needs")).withArgumentLookup(0).build()
final class C202LookupExtension extends InvokerExtension:
  def on(@Observes e: ProcessManagedBean[C208Target]): Unit =
    val _ = e.createInvoker(member(e, "picks")).withArgumentLookup(0).build()

// C128: the metadata of an interceptor or a decorator injected into a bean that is neither (S §5.5.8)
@Dependent class C128InterceptorInBean(val metadata: com.anjunar.scalaee.cdi.spi.Interceptor[C128InterceptorInBean])
@Dependent class C128DecoratorInBean(val metadata: com.anjunar.scalaee.cdi.spi.Decorator[C128DecoratorInBean])
