package com.anjunar.scalaee.cdi.tests.conformance

import scala.annotation.StaticAnnotation
import scala.collection.mutable.ArrayBuffer
import scala.compiletime.uninitialized
import scala.concurrent.{ExecutionContext, Future, Promise}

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
import com.anjunar.scalaee.cdi.event.{Event, Observes, ObservesAsync, Reception, Shutdown, Startup, TransactionPhase}
import com.anjunar.scalaee.cdi.inject.*
import com.anjunar.scalaee.cdi.interceptor.{AroundConstruct, AroundInvoke, Interceptor, InterceptorBinding, InvocationContext, Nonbinding}
import com.anjunar.scalaee.cdi.spi.*
import com.anjunar.scalaee.reflection.{PrivateAccess, Reflection}

// The fixtures of the conformance suite (architecture document 18.3, 18.4 M1), grouped by the section of CDI 4.1 they
// exercise. Each case of ConformanceSuite selects its own classes; Log records what the beans do.

object Log:
  private val lines = ArrayBuffer.empty[String]
  def add(line: String): Unit = synchronized(lines += line)
  def take(): Vector[String] = synchronized {
    val all = lines.toVector
    lines.clear()
    all
  }

// ---- S §2.2 bean types, §2.3 qualifiers, §3.9 names -----------------------------------------------------------------

trait Repository[T]
trait UserRepository extends Repository[String]
@Dependent case class JpaUsers() extends UserRepository

@Typed(classOf[Speaker]) @Dependent class LoudSpeaker extends Speaker, Loud
trait Speaker
trait Loud

@Qualifier final class Region(val code: String, @Nonbinding val note: String = "") extends StaticAnnotation
trait Warehouse:
  def code: String
@Region("eu", note = "Frankfurt") @Dependent class EuWarehouse extends Warehouse:
  def code: String = "eu"
@Region("us") @Dependent class UsWarehouse extends Warehouse:
  def code: String = "us"

@Named @Dependent class NamedByDefault
@Named("explicit") @Dependent class NamedExplicitly

@Singleton object Numbers:
  @Produces def answer: Int = 42
@Dependent class NeedsBoxedInt(val value: java.lang.Integer)

// ---- S §2.7, §5.1.2, §5.2.2 alternatives -----------------------------------------------------------------------------

trait Gateway:
  def name: String
@Dependent class StandardGateway extends Gateway:
  def name: String = "standard"
@Alternative @Priority(10) @Dependent class LowGateway extends Gateway:
  def name: String = "low"
@Alternative @Priority(20) @Dependent class HighGateway extends Gateway:
  def name: String = "high"
@Alternative @Dependent class DisabledGateway extends Gateway:
  def name: String = "disabled"

// ---- S §2.8 stereotypes -------------------------------------------------------------------------------------------

@Stereotype @Singleton @Named final class Service extends StaticAnnotation
@Stereotype @Alternative @Priority(5) final class Mock extends StaticAnnotation
@Service class StereotypedService
@Mock @Dependent class MockGateway extends Gateway:
  def name: String = "mock"

// ---- S §3.1 constructors, §3.6 fields, §3.7 initializers, §5.5.2 order, §4.2 member inheritance -----------------------

@Dependent class Engine:
  Log.add("Engine created")
@Dependent class Car(val engine: Engine):
  @Inject def this(engine: Engine, label: String) =
    this(engine)
    Log.add("secondary constructor " + label)
@Singleton object Labels:
  @Produces def label: String = "label"

@Dependent class Base:
  @Inject var baseField: Engine = uninitialized
  @Inject def baseInit(e: Engine): Unit                 = Log.add("Base.init after field=" + (baseField != null))
  @PostConstruct def baseStarted(): Unit                = Log.add("Base.postConstruct")
  @PostConstruct def overridden(): Unit                 = Log.add("Base.overridden")
@Dependent class Derived extends Base derives PrivateAccess:
  @Inject private var derivedField: Engine = uninitialized
  @Inject def derivedInit(e: Engine): Unit = Log.add("Derived.init after field=" + (derivedField != null))
  @PostConstruct def derivedStarted(): Unit = Log.add("Derived.postConstruct")
  override def overridden(): Unit = Log.add("Derived.overridden, not a callback")

// ---- S §4.1 type-level inheritance ------------------------------------------------------------------------------------

@Singleton class SingletonParent
class InheritsNothing extends SingletonParent // @Singleton is not @Inherited: a selected class is @Dependent
@Scope @Inherited final class Pooled extends StaticAnnotation // a pseudo-scope with CDI's @Inherited
@Pooled class PooledParent
class InheritsPooled extends PooledParent // inherits @Pooled from its superclass (S §4.1)

// ---- S §3.2 to §3.4, §6.4.2 producers, disposers, dependent receivers ------------------------------------------------

final class Resource(val id: Int):
  def close(): Unit = Log.add("disposed resource " + id)
@Dependent class ResourceFactory:
  Log.add("factory created")
  @Produces def resource: Resource = Resource(1)
  def dispose(@Disposes r: Resource): Unit = r.close()
  @PreDestroy def gone(): Unit = Log.add("factory destroyed")
@Dependent class UsesResource(val resource: Resource):
  @PreDestroy def gone(): Unit = Log.add("user destroyed")

// ---- S §5.5.7 InjectionPoint, §6.4 dependents, @TransientReference -------------------------------------------------

@Dependent class Logger(ip: InjectionPoint):
  val where: String = ip.member.map(_.name).getOrElse("-") + " in " + ip.bean.map(_.beanClass.name).getOrElse("-") +
    " type=" + ip.tpe.show
  @PreDestroy def gone(): Unit = Log.add("logger destroyed: " + where)
@Dependent class HasLogger(val logger: Logger):
  @PreDestroy def gone(): Unit = Log.add("owner destroyed")
@Dependent class Temporary:
  @PreDestroy def gone(): Unit = Log.add("transient destroyed")
@Dependent class UsesTransient(@TransientReference t: Temporary):
  Log.add("constructed with transient")

// ---- S §5.6 Instance -------------------------------------------------------------------------------------------------

@Dependent class Lookups(val gateways: Instance[Gateway], val provider: Provider[Engine])

// ---- S §9 events ------------------------------------------------------------------------------------------------------

sealed trait DomainEvent
final case class Placed(n: Int) extends DomainEvent
@Qualifier final class Important extends StaticAnnotation

@Singleton class Observers:
  def first(@Observes @Priority(1) e: Placed): Unit                      = Log.add("priority 1: " + e.n)
  def domain(@Observes e: DomainEvent): Unit                             = Log.add("supertype: " + e)
  def important(@Observes @Important e: Placed): Unit                    = Log.add("@Important: " + e.n)
  def defaultOnly(@Observes @Default e: Placed): Unit                    = Log.add("@Default: " + e.n)
  def metadata(@Observes @Priority(3000) e: Placed, m: EventMetadata): Unit =
    Log.add("metadata qualifiers=" + m.qualifiers.map(_.annotationType.simpleName).toSeq.sorted.mkString(","))
  def async(@ObservesAsync e: Placed): Unit                              = Log.add("async: " + e.n)

@Singleton class ConditionalReceiver:
  Log.add("conditional receiver created")
  def on(@Observes(notifyObserver = Reception.IfExists) e: Placed): Unit = Log.add("conditional: " + e.n)

@Dependent class Fires(val event: Event[Placed])

// S §9.5: observer methods of beans whose scope has no active context are not called (A-C3 of the Anjunar stack plan, 1.1).
@RequestScoped class RequestObserver:
  def on(@Observes e: Placed): Unit = Log.add("request observer: " + e.n)

@RequestScoped class ConditionalRequestObserver:
  def on(@Observes(notifyObserver = Reception.IfExists) e: Placed): Unit = Log.add("conditional request observer: " + e.n)

// ---- S §9.4.5 transactional observers through TransactionServices (8.4, 1.1) ------------------------------------------

final case class Paid(n: Int, fail: Boolean = false)

/** A transaction manager for the tests: one transaction at a time; its registrations run in their order, those of
  * `BeforeCompletion` first and only on a commit, then those of the outcome and of `AfterCompletion`.
  */
@Singleton class Transactions extends TransactionServices:
  private var open       = false
  private val registered = ArrayBuffer.empty[(TransactionPhase, () => Unit)]
  def begin(): Unit      = open = true
  def isActive: Boolean  = open
  def register(phase: TransactionPhase, notify: () => Unit): Unit =
    Log.add("registered " + phase)
    registered += ((phase, notify))
  def commit(): Unit   = complete(TransactionPhase.AfterSuccess)
  def rollback(): Unit = complete(TransactionPhase.AfterFailure)
  private def complete(outcome: TransactionPhase): Unit =
    val all = registered.toVector
    registered.clear()
    if outcome == TransactionPhase.AfterSuccess then all.filter(_._1 == TransactionPhase.BeforeCompletion).foreach(_._2())
    open = false
    all.filter(r => r._1 == outcome || r._1 == TransactionPhase.AfterCompletion).foreach(_._2())

@Singleton class TxObservers:
  def before(@Observes(during = TransactionPhase.BeforeCompletion) @Priority(10) e: Paid): Unit = Log.add("before completion: " + e.n)
  def failing(@Observes(during = TransactionPhase.AfterSuccess) @Priority(15) e: Paid): Unit =
    if e.fail then throw IllegalStateException("failing observer")
  def success(@Observes(during = TransactionPhase.AfterSuccess) @Priority(20) e: Paid): Unit = Log.add("after success: " + e.n)
  def failure(@Observes(during = TransactionPhase.AfterFailure) @Priority(30) e: Paid): Unit = Log.add("after failure: " + e.n)
  def completion(@Observes(during = TransactionPhase.AfterCompletion) @Priority(40) e: Paid): Unit =
    Log.add("after completion: " + e.n)
  def now(@Observes @Priority(50) e: Paid): Unit = Log.add("in progress: " + e.n)

/** Its instance exists only in a request context, which nothing activates around the commit of the tests. */
@RequestScoped class TxRequestObserver:
  def on(@Observes(during = TransactionPhase.AfterSuccess) e: Paid): Unit = Log.add("request-scoped after success: " + e.n)

@Dependent class PaidFires(val event: Event[Paid])

/** The phases `ProcessObserverMethod` reports, and a synthetic transactional observer (S §11.5.12, §23.6.3.2). */
final class TxPhases extends Extension:
  val seen = ArrayBuffer.empty[String]
  def pom(@Observes e: ProcessObserverMethod[Paid, ?]): Unit = seen += e.observerMethod.transactionPhase.toString
  def abd(@Observes e: AfterBeanDiscovery): Unit =
    e.addObserverMethod[Paid]()
      .observedType(Reflection.typeOf[Paid])
      .priority(25)
      .transactionPhase(TransactionPhase.AfterSuccess)
      .notifyWith((p, _) => Log.add("synthetic after success: " + p.n))

// ---- S §11 extensions, §25 SE -----------------------------------------------------------------------------------------

final class Recorder extends Extension:
  val seen = ArrayBuffer.empty[String]
  def bbd(@Observes e: BeforeBeanDiscovery): Unit         = seen += "BeforeBeanDiscovery"
  def pat(@Observes e: ProcessAnnotatedType[?]): Unit     =
    seen += "ProcessAnnotatedType " + e.annotatedType.descriptor.name
    if e.annotatedType.descriptor.name == "Vetoed" then e.veto()
  def atd(@Observes e: AfterTypeDiscovery): Unit          = seen += "AfterTypeDiscovery"
  def pb(@Observes e: ProcessBean[?]): Unit               = seen += "ProcessBean " + e.bean.beanClass.name
  def abd(@Observes e: AfterBeanDiscovery): Unit          =
    seen += "AfterBeanDiscovery"
    e.addBean[String]().types(Reflection.typeOf[String]).qualifiers(Named("synthetic")).createWith[String](_ => "made by an extension")
  def adv(@Observes e: AfterDeploymentValidation): Unit   = seen += "AfterDeploymentValidation"
  def bs(@Observes e: BeforeShutdown): Unit               =
    seen += "BeforeShutdown"
    Log.add("BeforeShutdown")

/** S §23.3: what `BeanManager` answers in each phase of the bootstrap. */
final class Phases extends Extension:
  val seen = ArrayBuffer.empty[String]
  private def outcome(body: => Any): String = scala.util.Try(body).fold(_.getClass.getSimpleName, String.valueOf)
  def bbd(@Observes e: BeforeBeanDiscovery, bm: BeanManager): Unit =
    seen += "BeforeBeanDiscovery getBeans " + outcome(bm.getBeans(Reflection.typeOf[Kept]).size)
  def abd(@Observes e: AfterBeanDiscovery, bm: BeanManager): Unit =
    val kept = bm.getBeans(Reflection.typeOf[Kept])
    seen += "AfterBeanDiscovery getBeans " + kept.size
    seen += "AfterBeanDiscovery getReference " + outcome(bm.getReference(kept.head, Reflection.typeOf[Kept], bm.createCreationalContext(None)))
    seen += "AfterBeanDiscovery createInstance " + outcome(bm.createInstance())
  def adv(@Observes e: AfterDeploymentValidation, bm: BeanManager): Unit =
    val kept = bm.getBeans(Reflection.typeOf[Kept]).head
    seen += "AfterDeploymentValidation getReference " + outcome(bm.getReference(kept, Reflection.typeOf[Kept], bm.createCreationalContext(None)).getClass.getSimpleName)

@Dependent class Vetoed
@Dependent class Kept

@Singleton class ShutdownWatcher:
  def on(@Observes e: com.anjunar.scalaee.cdi.event.Shutdown): Unit = Log.add("Shutdown event")
  @PreDestroy def gone(): Unit = Log.add("singleton destroyed")

// ---- Interceptors 2.2 and S §9 without proxies: lifecycle and the container's own calls (9.3, phase C1 M2) ----------

@InterceptorBinding final class Lifecycle extends StaticAnnotation
@InterceptorBinding final class Invoked extends StaticAnnotation
@InterceptorBinding final class Audited(@Nonbinding val note: String = "") extends StaticAnnotation

/** An interceptor with a dependency of its own, around construction and the lifecycle callbacks. */
@Interceptor @Lifecycle @Priority(Interceptor.Priority.Application)
class LifecycleInterceptor(engine: Engine):
  @AroundConstruct def construct(ctx: InvocationContext): Any =
    Log.add("around construct: target before=" + ctx.target.isDefined + ", constructor=" + ctx.constructor.isDefined)
    val result = ctx.proceed()
    Log.add("around construct: target after=" + ctx.target.isDefined)
    result
  @PostConstruct def post(ctx: InvocationContext): Any =
    Log.add("interceptor @PostConstruct, member=" + ctx.member.map(_.name).getOrElse("-"))
    ctx.proceed()
  @PreDestroy def pre(ctx: InvocationContext): Any =
    Log.add("interceptor @PreDestroy")
    ctx.proceed()

@Lifecycle @Dependent class LifecycleTarget:
  Log.add("target constructed")
  @PostConstruct def init(): Unit = Log.add("target @PostConstruct")
  @PreDestroy def gone(): Unit    = Log.add("target @PreDestroy")

@Interceptor @Invoked @Priority(Interceptor.Priority.Application)
class FirstInvoke:
  @AroundInvoke def around(ctx: InvocationContext): Any =
    ctx.contextData.put("seen-by", "first")
    Log.add("first around " + ctx.member.map(_.name).getOrElse("-") + "(" + ctx.parameters.size + " argument(s)), bindings=" +
      ctx.interceptorBindings.map(_.annotationType.simpleName).toSeq.sorted.mkString(","))
    ctx.proceed()

@Interceptor @Invoked @Priority(Interceptor.Priority.Application + 10)
class SecondInvoke:
  @AroundInvoke def around(ctx: InvocationContext): Any =
    Log.add("second around " + ctx.member.map(_.name).getOrElse("-") + ", contextData=" + ctx.contextData.get("seen-by").getOrElse("-"))
    ctx.proceedWith(ctx.parameters.map {
      case s: String => s.toUpperCase
      case other     => other
    })

@Invoked @Singleton class InvokedObserver:
  def on(@Observes event: String): Unit = Log.add("observed " + event)

final class Lease(val id: Int)
@Invoked @Singleton object InvokedFactory:
  @Produces def make(engine: Engine): Lease = Lease(2)
  def dispose(@Disposes p: Lease): Unit     = Log.add("disposed " + p.id)

@Interceptor @Audited @Priority(Interceptor.Priority.Application + 20)
class AuditInvoke:
  @AroundInvoke def around(ctx: InvocationContext): Any =
    Log.add("audit around " + ctx.member.map(_.name).getOrElse("-"))
    ctx.proceed()

@Singleton object AuditedFactory:
  @Produces @Audited("method level, note is @Nonbinding") @Named("audited") def make(engine: Engine): String = "made"

// ---- S §11.5 extensions that change the deployment (10.2, phase C1 M3a) ----------------------------------------------

/** Changes annotations through `ProcessAnnotatedType` (S §11.5.6.1): a qualifier on the type, `@Inject` on a property,
  * no `@PostConstruct` on a method, `@Named` on a constructor parameter.
  */
final class Configures extends Extension:
  def pat(@Observes e: ProcessAnnotatedType[Configured]): Unit =
    val c = e.configureAnnotatedType()
    c.add(Important())
    c.properties.filter(_.member.name == "engine").foreach(_.add(Inject()))
    c.methods.filter(_.member.name == "init").foreach(_.remove(_.annotationType == Reflection.typeOf[PostConstruct].classSymbol.get))
    c.constructors.flatMap(_.parameters).filter(_.parameter.name == "label").foreach(_.add(Named("formal")))

@Dependent class Configured(val label: String):
  var engine: Engine = uninitialized
  @PostConstruct def init(): Unit = Log.add("Configured.init")

@Singleton object Greetings:
  @Produces @Named("formal") def formal: String = "Good day"
  @Produces @Named("casual") def casual: String = "hi"

/** `@WithAnnotations` (S §11.5.6): only types with `@Marked` on the type, a member or a parameter, or as a
  * meta-annotation.
  */
final class Marked extends StaticAnnotation
@Marked @Qualifier final class MarkedQualifier extends StaticAnnotation
@Marked @Dependent class MarkedType
@Dependent class MarkedMember:
  @Marked def touched(): Unit = ()
@Dependent class MarkedParameter(@Marked val engine: Engine)
@MarkedQualifier @Dependent class MetaMarked

final class Filters extends Extension:
  val seen = ArrayBuffer.empty[String]
  def marked(@Observes @WithAnnotations(classOf[Marked]) e: ProcessAnnotatedType[?]): Unit = seen += e.annotatedType.descriptor.name

/** `BeforeBeanDiscovery` (S §11.5.1): a qualifier, a pseudo-scope with its context, a stereotype and a type without a
  * bean-defining annotation, all declared by the extension.
  */
final class Tag extends StaticAnnotation
final class Conversation extends StaticAnnotation
final class Managed extends StaticAnnotation

@Tag @Dependent class Tagged
@Conversation class InConversation:
  Log.add("conversation bean created")
@Managed class Serviced
class AddedByExtension

final class ConversationContext extends Context:
  private val instances  = scala.collection.mutable.HashMap.empty[Contextual[?], Any]
  @volatile var active   = true
  def scope: com.anjunar.scalaee.reflection.SymbolId = Reflection.typeOf[Conversation].classSymbol.get
  def get[T](contextual: Contextual[T], creationalContext: CreationalContext[T]): T =
    synchronized(instances.getOrElseUpdate(contextual, contextual.create(creationalContext)).asInstanceOf[T])
  def get[T](contextual: Contextual[T]): Option[T] = synchronized(instances.get(contextual).map(_.asInstanceOf[T]))
  def isActive: Boolean = active

final class Declares extends Extension:
  val context = ConversationContext()
  def bbd(@Observes e: BeforeBeanDiscovery): Unit =
    e.addQualifier[Tag]
    e.addScope[Conversation](normal = false)
    e.addStereotype[Managed](Singleton(), Named())
    e.addAnnotatedType(Reflection.of[AddedByExtension]).add(Important())
  def abd(@Observes e: AfterBeanDiscovery): Unit = e.addContext(context)

/** Annotations of another framework on traits, declared to CDI by its extension (S §11.5.1, 4.8): a stereotype that
  * brings the scope every class has anyway, as Scala EE JAX-RS declares `@Path`; one that brings another scope, one that
  * brings a binding, a qualifier and a binding, which a class that mixes the trait in lacks.
  */
final class Route extends StaticAnnotation
final class Component extends StaticAnnotation
final class Throttled extends StaticAnnotation
final class Channel extends StaticAnnotation
final class ThrottledRoute extends StaticAnnotation

@Route trait RouteContract
@Component trait ComponentContract
@ThrottledRoute trait ThrottledRouteContract
@Channel trait ChannelContract
@Throttled trait ThrottledContract
@Route @Channel trait RouteAndChannelContract

@Dependent class RouteResource extends RouteContract
class RouteResourceWithoutScope extends RouteContract
@Dependent class LosesOnTraits extends ComponentContract, ThrottledRouteContract, ChannelContract, ThrottledContract, RouteAndChannelContract

final class DeclaresForTraits extends Extension:
  def bbd(@Observes e: BeforeBeanDiscovery): Unit =
    e.addInterceptorBinding[Throttled]
    e.addQualifier[Channel]
    e.addStereotype[Route](Dependent())
    e.addStereotype[Component](Singleton())
    e.addStereotype[ThrottledRoute](Dependent(), Throttled())
    e.addAnnotatedType(Reflection.of[RouteResourceWithoutScope])

/** `ProcessInjectionPoint` (S §11.5.10), observed for one bean class and one required type. */
@Dependent class NeedsGreeting(val greeting: String)

final class Reroutes extends Extension:
  val seen = ArrayBuffer.empty[String]
  def pip(@Observes e: ProcessInjectionPoint[NeedsGreeting, String]): Unit =
    seen += e.injectionPoint.member.map(_.name).getOrElse("-")
    e.configureInjectionPoint().qualifiers(Named("casual"))

/** `ProcessBeanAttributes` (S §11.5.9): a name, a qualifier and a scope changed; a bean vetoed with its producer. */
@Dependent class Renamed
@Dependent class Banned:
  @Produces @Named("banned") def product: String = "banned product"

final class Reshapes extends Extension:
  def pba(@Observes e: ProcessBeanAttributes[?]): Unit =
    e.beanAttributes.types.flatMap(_.classSymbol).map(_.simpleName).toSeq match
      case names if names.contains("Renamed") => e.configureBeanAttributes().name("renamedByExtension").addQualifier(Important()).scope[Singleton]
      case names if names.contains("Banned")  => e.veto()
      case _                                  => ()

/** `ProcessObserverMethod` (S §11.5.12) and a synthetic observer (S §11.5.3). */
@Singleton class ObservesStrings:
  def first(@Observes @Priority(1) s: String): Unit  = Log.add("first " + s)
  def second(@Observes @Priority(2) s: String): Unit = Log.add("second " + s)
  def third(@Observes @Priority(3) s: String): Unit  = Log.add("third " + s)

final class Rewires extends Extension:
  def pom(@Observes e: ProcessObserverMethod[String, ?]): Unit = e.observerMethod.priority match
    case 1 => e.veto()
    case 2 => e.configureObserverMethod().priority(10)
    case 3 => e.configureObserverMethod().notifyWith((s, _) => Log.add("replaced " + s))
    case _ => ()
  def abd(@Observes e: AfterBeanDiscovery): Unit =
    e.addObserverMethod[String]().observedType(Reflection.typeOf[String]).priority(0).notifyWith((s, _) => Log.add("synthetic " + s))

// ---- S §23.2, §23.3.13, §23.6.8 to §23.6.11 how instances are made (phase C1 M3b) -------------------------------------

/** `ProcessInjectionTarget` (S §23.6.8): the container's injection target wrapped. */
@Dependent class Wrapped:
  @Inject var engine: Engine = uninitialized
  Log.add("Wrapped constructed")
  @PostConstruct def init(): Unit = Log.add("Wrapped.init engine=" + (engine != null))
  @PreDestroy def gone(): Unit    = Log.add("Wrapped.gone")

final class WrapsTargets extends Extension:
  def pit(@Observes e: ProcessInjectionTarget[Wrapped]): Unit =
    val original = e.injectionTarget
    e.setInjectionTarget(new InjectionTarget[Wrapped]:
      def produce(c: CreationalContext[Wrapped]): Wrapped =
        Log.add("wrapper produce")
        original.produce(c)
      def inject(i: Wrapped, c: CreationalContext[Wrapped]): Unit =
        Log.add("wrapper inject")
        original.inject(i, c)
      def postConstruct(i: Wrapped): Unit =
        Log.add("wrapper postConstruct")
        original.postConstruct(i)
      def preDestroy(i: Wrapped): Unit =
        Log.add("wrapper preDestroy")
        original.preDestroy(i)
      def dispose(i: Wrapped): Unit             = original.dispose(i)
      def injectionPoints: Set[InjectionPoint] = original.injectionPoints
    )

/** `ProcessProducer` (S §23.6.11): a producer method's producer wrapped, a producer property's configured. */
final class Ticket(val n: Int)
@Dependent class TicketOffice:
  @Produces def ticket(engine: Engine): Ticket = Ticket(1)
  def close(@Disposes t: Ticket): Unit        = Log.add("closed ticket " + t.n)

final class Coupon(val code: String)
@Singleton object Coupons:
  @Produces val coupon: Coupon = Coupon("declared")

final class WrapsProducers extends Extension:
  val seen = ArrayBuffer.empty[String]
  def tickets(@Observes e: ProcessProducer[TicketOffice, Ticket]): Unit =
    seen += e.annotatedMember.member.name
    val original = e.producer
    e.setProducer(new Producer[Ticket]:
      def produce(c: CreationalContext[Ticket]): Ticket = Ticket(original.produce(c).n * 10)
      def dispose(t: Ticket): Unit =
        Log.add("wrapper dispose " + t.n)
        original.dispose(t)
      def injectionPoints: Set[InjectionPoint] = original.injectionPoints
    )
  def coupons(@Observes e: ProcessProducer[?, Coupon]): Unit =
    e.configureProducer().produceWith(_ => Coupon("configured")).disposeWith(c => Log.add("configured dispose " + c.code))

/** The order of S §24.4.4 and the subtypes of `ProcessBean` (S §23.6.10). */
final class Made
@Dependent class OrderedFactory(val engine: Engine):
  @Produces def made(e: Engine): Made                  = Made()
  def dispose(@Disposes m: Made, e: Engine): Unit      = ()
  def on(@Observes s: com.anjunar.scalaee.cdi.event.Startup, e: Engine): Unit = ()

final class RecordsOrder extends Extension:
  val seen = ArrayBuffer.empty[String]
  private def names(types: Set[com.anjunar.scalaee.reflection.Type]): String =
    types.flatMap(_.classSymbol).map(_.simpleName).filterNot(n => n == "Any" || n == "Object").toSeq.sorted.mkString("|")
  def pip(@Observes e: ProcessInjectionPoint[?, ?]): Unit = seen += "PIP " + e.injectionPoint.member.map(_.name).getOrElse("-")
  def pit(@Observes e: ProcessInjectionTarget[?]): Unit   = seen += "PIT " + e.annotatedType.descriptor.name
  def pp(@Observes e: ProcessProducer[?, ?]): Unit        = seen += "PP " + e.annotatedMember.member.name
  def pba(@Observes e: ProcessBeanAttributes[?]): Unit    = seen += "PBA " + names(e.beanAttributes.types)
  def pb(@Observes e: ProcessBean[?]): Unit = seen += (e match
    case m: ProcessManagedBean[?] => "PMB " + m.annotatedBeanClass.descriptor.name
    case p: ProcessProducerMethod[?, ?] =>
      "PPM " + p.annotatedProducerMethod.member.name + " disposed=" + p.annotatedDisposedParameter.map(_.parameter.name).getOrElse("-")
    case f: ProcessProducerField[?, ?] => "PPF " + f.annotatedProducerField.member.name
    case s: ProcessSyntheticBean[?]    => "PSB source=" + (s.source eq this)
    case _                             => "PB")
  def pom(@Observes e: ProcessObserverMethod[?, ?]): Unit = seen += "POM " + e.observerMethod.observedType.show
  def abd(@Observes e: AfterBeanDiscovery): Unit =
    e.addBean[Made]().types(Reflection.typeOf[Made]).qualifiers(Named("synthetic")).createWith(_ => Made())

/** Not a bean: a framework creates it and has it injected (S §23.3.13). */
class NonContextual:
  @Inject var engine: Engine = uninitialized
  var greeting: String       = uninitialized
  @PostConstruct def init(): Unit = Log.add("NonContextual.init engine=" + (engine != null) + " greeting=" + greeting)
  @PreDestroy def gone(): Unit    = Log.add("NonContextual.gone")

trait Missing
class NeedsMissing:
  @Inject var missing: Missing = uninitialized

// Unmanaged (6.5, phase C5 M7): a class that is no bean, created, injected and destroyed by `Unmanaged`.
@Dependent class Part:
  @PreDestroy def gone(): Unit = Log.add("Part destroyed")
class Assembly(val part: Part):
  @Inject var engine: Engine = uninitialized
  @PostConstruct def init(): Unit = Log.add("Assembly.init engine=" + (engine != null))
  @PreDestroy def gone(): Unit    = Log.add("Assembly.gone")

// ---- Rules of sections 4 and 6 that had no test before the audit of phase C1 M6 (E-C23) ----------------------------

/** Q-C8 (6.7): a given is a bean only with @Produces. */
final class Plain(val tag: String)
final class Clockwork
@Singleton object Givens:
  given unannotated: Plain            = Plain("given")
  @Produces given produced: Clockwork = Clockwork()

/** Q-C2 (5.1): resolution is invariant; declaration-site variance is ignored. */
trait Source[+A]
class Animal
class Dog extends Animal
@Singleton class DogSource extends Source[Dog]

/** 4.6: a producer can be an alternative itself, or through the alternative bean that declares it. */
trait Mailer:
  def name: String
@Singleton class SmtpMailer extends Mailer:
  def name: String = "smtp"
final class TestMailer extends Mailer:
  def name: String = "test producer"
@Singleton object MailerFactory:
  @Produces @Alternative @Priority(10) def testMailer(engine: Engine): Mailer = TestMailer()

final class Motto(val text: String)
@Singleton object PlainMottos:
  @Produces val motto: Motto = Motto("plain")
@Alternative @Priority(20) @Singleton class AlternativeMottos:
  @Produces def motto: Motto = Motto("alternative")

/** 4.8 (S §4.2): observer methods are inherited, producers are not. */
final class Badge(val owner: String)
final case class Ping(n: Int)
@Dependent class ParentFactory:
  @Produces def badge: Badge                 = Badge("parent")
  def seen(@Observes ping: Ping): Unit       = Log.add("observed by " + getClass.getSimpleName)
@Dependent class ChildFactory extends ParentFactory

/** 4.8: concrete members of a trait are members of the class, injected and called as a superclass's would be. */
trait AuditedMembers:
  @Inject var auditEngine: Engine = uninitialized
  @PostConstruct def audited(): Unit = Log.add("trait @PostConstruct, engine injected=" + (auditEngine != null))
@Dependent class UsesAuditedMembers extends AuditedMembers

/** 4.1: an abstract class is never a bean, whatever it carries. */
@Dependent abstract class AbstractService

// ---- S §5.5.8 bean metadata (phase C1, after M6) ----------------------------------------------------------------------

@Named("orders") @Dependent class OrderProcessor(val bean: Bean[OrderProcessor]):
  @Inject var self: Bean[OrderProcessor] = uninitialized

final class Described(val text: String)
@Singleton object MetaFactory:
  @Produces def described(bean: Bean[Described]): Described =
    Described(bean.beanClass.name + " " + bean.scope.simpleName + " " + bean.types.flatMap(_.classSymbol).map(_.simpleName).filter(_ == "Described").mkString)

@InterceptorBinding final class Watched extends StaticAnnotation

@Interceptor @Watched @Priority(Interceptor.Priority.Application + 30)
class WatchingInterceptor(@Intercepted val target: Bean[?], val self: Bean[WatchingInterceptor]):
  @PostConstruct def watch(ctx: InvocationContext): Any =
    Log.add("watching " + target.beanClass.name + ", interceptor " + self.beanClass.name)
    ctx.proceed()

@Watched @Dependent class WatchedService

// ---- Phase C2 M1: built-in contexts, RequestContextController, @ActivateRequestContext, propagation (7.3 to 7.5) -----

@Singleton class AppLifecycleRecorder(bm: BeanManager):
  private val appScope = com.anjunar.scalaee.reflection.Reflection.typeOf[ApplicationScoped].classSymbol.get
  private def active   = bm.getContexts(appScope).head.isActive

  def onInit(@Observes @Initialized(classOf[ApplicationScoped]) e: AnyRef): Unit =
    Log.add("Initialized(Application):" + active)
  def onStartup(@Observes e: Startup): Unit =
    Log.add("Startup:" + active)
  def onShutdown(@Observes e: Shutdown): Unit =
    Log.add("Shutdown:" + active)
  def onBefore(@Observes @BeforeDestroyed(classOf[ApplicationScoped]) e: AnyRef): Unit =
    Log.add("BeforeDestroyed(Application):" + active)
  def onDestroyed(@Observes @Destroyed(classOf[ApplicationScoped]) e: AnyRef): Unit =
    Log.add("Destroyed(Application):" + active)

// 1.1, the stack's F-C4-13: the application context is active during AfterDeploymentValidation (S §26.1.1; Weld's is
// always active), so that an extension may initialize an application-scoped bean eagerly; its @Initialized event and
// Startup follow, as in Weld SE. A deployment problem added after the eager initialization destroys the instance.
@ApplicationScoped class Warmed:
  @PostConstruct def made(): Unit = Log.add("Warmed created")
  @PreDestroy def gone(): Unit    = Log.add("Warmed destroyed")
  def touch(): String             = "warm"

final class EagerInit extends Extension:
  @volatile var refuse: Boolean = false
  def adv(@Observes e: AfterDeploymentValidation, bm: BeanManager): Unit =
    val bean   = bm.getBeans(Reflection.typeOf[Warmed]).head
    val warmed = bm.getReference(bean, Reflection.typeOf[Warmed], bm.createCreationalContext(None)).asInstanceOf[Warmed]
    Log.add("AfterDeploymentValidation: " + scala.util.Try(warmed.touch()).fold(_.getClass.getSimpleName, identity))
    if refuse then e.addDeploymentProblem(IllegalStateException("refused after the eager initialization"))

@Singleton class ReqLifecycleRecorder(bm: BeanManager):
  private val reqScope = com.anjunar.scalaee.reflection.Reflection.typeOf[RequestScoped].classSymbol.get
  private def active   = bm.getContexts(reqScope).head.isActive

  def onInit(@Observes @Initialized(classOf[RequestScoped]) e: AnyRef): Unit =
    Log.add("Initialized(Request):" + active)
  def onBefore(@Observes @BeforeDestroyed(classOf[RequestScoped]) e: AnyRef): Unit =
    Log.add("BeforeDestroyed(Request):" + active)
  def onDestroyed(@Observes @Destroyed(classOf[RequestScoped]) e: AnyRef): Unit =
    Log.add("Destroyed(Request):" + active)

@Dependent class ControllerClient(val controller: RequestContextController)

final class RequestStamp(val n: Int)

@Singleton class RequestActivatingProducer(bm: BeanManager):
  private val reqScope = com.anjunar.scalaee.reflection.Reflection.typeOf[RequestScoped].classSymbol.get
  private var seq      = 0

  @Produces @ActivateRequestContext def stamp(): RequestStamp =
    seq += 1
    Log.add("produce active=" + bm.getContext(reqScope).isActive)
    RequestStamp(seq)

  @ActivateRequestContext def onPing(@Observes ping: Ping): Unit =
    Log.add("observe active=" + bm.getContext(reqScope).isActive + " n=" + ping.n)

@Interceptor @ActivateRequestContext @Priority(Interceptor.Priority.PlatformBefore + 50)
class EarlyPlatformInterceptor:
  @AroundInvoke def around(ctx: InvocationContext): Any =
    Log.add("early-50")
    ctx.proceed()

@Interceptor @ActivateRequestContext @Priority(Interceptor.Priority.Application)
class LateAppInterceptor(bm: BeanManager):
  private val reqScope = com.anjunar.scalaee.reflection.Reflection.typeOf[RequestScoped].classSymbol.get
  @AroundInvoke def around(ctx: InvocationContext): Any =
    Log.add("app-2000 active=" + bm.getContext(reqScope).isActive)
    ctx.proceed()

@Dependent class PostConstructChecksRequest(bm: BeanManager):
  private val reqScope = com.anjunar.scalaee.reflection.Reflection.typeOf[RequestScoped].classSymbol.get
  var activeInPostConstruct: Boolean = false
  @PostConstruct def init(): Unit =
    activeInPostConstruct = bm.getContext(reqScope).isActive

@Singleton class AsyncRequestObserver(bm: BeanManager):
  private val reqScope = com.anjunar.scalaee.reflection.Reflection.typeOf[RequestScoped].classSymbol.get
  def onAsync(@ObservesAsync ping: Ping): Unit =
    Log.add("async request active=" + bm.getContext(reqScope).isActive + ":" + ping.n)

// ---- Phase C2 M2: client proxies and normal scopes (7.2, S §5.4, §6.5.3) ---------------------------------------------

/** Construction inert, every public member a `def`: Reflection registers the class's own delegating proxy (S5). */
@ApplicationScoped class Counter:
  private val count = java.util.concurrent.atomic.AtomicInteger()
  def next(): Int                = count.incrementAndGet()
  override def toString: String  = "Counter(" + count.get + ")"
  @PreDestroy def bye(): Unit    = Log.add("Counter destroyed at " + count.get)

/** A final class behind a trait: no class proxy, the client proxy implements `Greeter`. */
trait Greeter:
  def greet(name: String): String

@RequestScoped final class FinalGreeter extends Greeter:
  val serial: Int                 = FinalGreeter.serials.incrementAndGet()
  def greet(name: String): String = "hello " + name + " from #" + serial

object FinalGreeter:
  val serials = java.util.concurrent.atomic.AtomicInteger()

/** A case class behind a trait: its public `val` rules out a class proxy, the client proxy implements `Clock`. */
trait Clock:
  def now: Long

@Singleton class Zone:
  def offset: Long = 1000L

@ApplicationScoped case class ZonedClock(zone: Zone) extends Clock:
  def now: Long = 42L + zone.offset

@Singleton class ProxyClient(val greeter: Greeter, val clock: Clock, val counter: Counter)

/** No trait and a public `val`: no client proxy. Legal while no injection point resolves to it (S §3.10). */
@ApplicationScoped class Unproxied:
  val created: String = "now"
  def onStartup(@Observes s: Startup): Unit = Log.add("Unproxied observed Startup")

/** A cycle through normal-scoped beans: each receives the other's client proxy (6.9). */
@ApplicationScoped class Tick(tock: Tock):
  def tick(n: Int): String = if n == 0 then "tick" else tock.tock(n - 1)

@ApplicationScoped class Tock(tick: Tick):
  def tock(n: Int): String = if n == 0 then "tock" else tick.tick(n - 1)

/** A `@RequestScoped` producer of a trait: the client proxy is a proxy of its result type (RR-3). */
trait Session:
  def user: String

@Singleton object SessionFactory:
  val sessions = java.util.concurrent.atomic.AtomicInteger()
  @Produces @RequestScoped def session(): Session =
    val id = sessions.incrementAndGet()
    new Session:
      def user: String = "user-" + id

/** A custom normal scope (S §2.4.2) whose context an extension adds (S §11.5.3): one store per tenant. */
@NormalScope final class TenantScoped extends StaticAnnotation

@TenantScoped class TenantData:
  private val hits = java.util.concurrent.atomic.AtomicInteger()
  def hit(): Int   = hits.incrementAndGet()

final class TenantContext extends AlterableContext:
  private val stores    = scala.collection.mutable.HashMap.empty[String, scala.collection.mutable.HashMap[Contextual[?], Any]]
  @volatile var current = Option.empty[String]
  def scope: com.anjunar.scalaee.reflection.SymbolId = Reflection.typeOf[TenantScoped].classSymbol.get
  private def store = stores.getOrElseUpdate(current.get, scala.collection.mutable.HashMap.empty)
  def get[T](contextual: Contextual[T], creationalContext: CreationalContext[T]): T =
    synchronized(store.getOrElseUpdate(contextual, contextual.create(creationalContext)).asInstanceOf[T])
  def get[T](contextual: Contextual[T]): Option[T] = synchronized(store.get(contextual).map(_.asInstanceOf[T]))
  def destroy(contextual: Contextual[?]): Unit     = synchronized { val _ = store.remove(contextual) }
  def isActive: Boolean                            = current.isDefined

final class TenantExtension extends Extension:
  val context = TenantContext()
  def abd(@Observes e: AfterBeanDiscovery): Unit = e.addContext(context)

// ---- Phase C2 M3: interception of business methods that application code calls (9.1, 9.2, 9.5) ------------------------

@InterceptorBinding final class Traced extends StaticAnnotation

/** The outer interceptor of business methods: the member and its arguments. */
@Interceptor @Traced @Priority(Interceptor.Priority.Application)
class TraceOuter:
  @AroundInvoke def around(ctx: InvocationContext): Any =
    Log.add("outer " + ctx.member.map(_.name).getOrElse("-") + ctx.parameters.mkString("(", ",", ")"))
    ctx.proceed()

/** The inner interceptor: numbered, so that a check sees which intercepted instance an interceptor instance belongs to. */
@Interceptor @Traced @Priority(Interceptor.Priority.Application + 10)
class TraceInner:
  private val serial = TraceInner.serials.incrementAndGet()
  @AroundInvoke def around(ctx: InvocationContext): Any =
    Log.add("inner#" + serial + " " + ctx.member.map(_.name).getOrElse("-"))
    ctx.proceed()

object TraceInner:
  val serials = java.util.concurrent.atomic.AtomicInteger()

/** An extendable class with a public primary constructor: Reflection's intercepted subclass (S4) is the instance. The
  * constructor's own call is not intercepted, calls through `this` afterwards are (Q-C15, decided); a `final` method is
  * not, a parameterless `def` is.
  */
@Traced @Dependent class Calculator:
  Log.add("constructed: " + add(1, 1))
  def add(a: Int, b: Int): Int    = a + b
  def twice(a: Int): Int          = add(a, a)
  def label: String               = "calc"
  final def seven(): Int          = 7
  @PostConstruct def init(): Unit = Log.add("init " + add(2, 2))

/** Constructed through an `@Inject` secondary constructor, its primary one private: Reflection's subclass (S4) calls the
  * constructor `@Inject` chooses, through `@proxiedConstructor` (RR-28), so the instance is intercepted by its subclass
  * and self-invocation is intercepted (Q-C15).
  */
@Traced @Dependent class Till private (prefix: String, start: Int):
  @Inject def this(engine: Engine) = this("till-", 100)
  def ring(n: Int): String      = prefix + (start + n)
  def ringTwice(n: Int): String = ring(n) + "/" + ring(n + 1)

/** A final class behind a trait: intercepted through a delegating proxy over `Pricing` with the instance as its fixed
  * target (9.1); calls inside the instance are not intercepted.
  */
trait Pricing:
  def price(n: Int): Int
  def quote(n: Int): String

@Traced @Dependent final class FinalPricing extends Pricing:
  def price(n: Int): Int    = n * 10
  def quote(n: Int): String = "quote " + price(n)

@Dependent class PricingClient(val pricing: Pricing)

@InterceptorBinding final class Retried extends StaticAnnotation

/** Proceeds not at all, twice, or with other arguments (Interceptors 2.2 §2.5, Reflection A-15). */
@Interceptor @Retried @Priority(Interceptor.Priority.Application)
class RetryInterceptor:
  @AroundInvoke def around(ctx: InvocationContext): Any = ctx.member.map(_.name) match
    case Some("cached")  => "from interceptor"
    case Some("attempt") =>
      val _ = ctx.proceed()
      ctx.proceed()
    case Some("echo") => ctx.proceedWith(Seq("changed"))
    case _            => ctx.proceed()

@Retried @ApplicationScoped class Flaky:
  private val calls           = java.util.concurrent.atomic.AtomicInteger()
  def attempt(): Int          = calls.incrementAndGet()
  def cached(): String        = "from target"
  def echo(s: String): String = s

/** An interceptor binding with a member that takes part in binding resolution (Interceptors 2.2 §3.2, S §9.5). */
@InterceptorBinding final class Tier(val level: String) extends StaticAnnotation

@Interceptor @Tier("gold") @Priority(Interceptor.Priority.Application + 20)
class GoldInterceptor:
  @AroundInvoke def around(ctx: InvocationContext): Any = "gold:" + ctx.proceed()

/** A stereotype that declares an interceptor binding (S §2.8.1.3): its beans are intercepted as if they carried it, and
  * request their intercepted subclass through it (RR-2, three meta-annotations deep).
  */
@Stereotype @Traced final class Monitored extends StaticAnnotation

@Monitored @Dependent class MonitoredService:
  def mul(a: Int, b: Int): Int          = a * b
  @Tier("gold") def gold(): String     = "g"
  @Tier("silver") def silver(): String = "s"

/** `@ActivateRequestContext` on a method application code calls through the bean's client proxy (S §6.5.2.1). */
@ApplicationScoped class RequestWorker(greeter: Greeter):
  @ActivateRequestContext def work(name: String): String = greeter.greet(name)

// ---- Phase C3 M1: resolution stage 2 (5.3 "Stage 2 as designed", S §5.2.4, §9.3.1; E-C30) ---------------------------

/** Type arguments against wildcards, variables and each other, position by position (S §5.2.4). */
class Puppy extends Dog
trait Crate[T]
@Dependent class DogCrate    extends Crate[Dog]
@Dependent class AnimalCrate extends Crate[Animal]
@Dependent class StringCrate extends Crate[String]
@Dependent class IntCrate    extends Crate[Int]

/** A generic bean (S §3.1): its bean type `Crate[T]` has a variable with an upper bound. */
@Dependent class AnimalCrates[T <: Animal] extends Crate[T]

/** A required type with a variable, the injection point of a generic bean (S §5.2.4, both variables). */
@Dependent class CrateUser[X <: Dog](val crate: Crate[X])

/** A variable bounded by a type that mentions another variable: the bound is checked with the bindings substituted. A
  * class with such a type parameter, F-bounded ones included, has no invocable constructor (Reflection R101 at
  * `5345ed4`, E-C31), so the bean is synthetic, with the bean type `Ladder[A, B]` of a trait that is never constructed.
  */
trait Ranked[T]
class Score extends Ranked[Score]
class Unranked
trait Ladder[A, B]
trait LadderShape[A, B <: Ranked[A]] extends Ladder[A, B]
final class Ladders extends Extension:
  def abd(@Observes e: AfterBeanDiscovery): Unit =
    val shape  = Reflection.registry.find("com.anjunar.scalaee.cdi.tests.conformance.LadderShape").get
    val ladder = shape.baseTypes.find(_.classSymbol == Reflection.typeOf[Ladder[?, ?]].classSymbol).get
    e.addBean[Any]().types(ladder).createWith(_ => "ladder")

/** The same bound on a bean class (RR-32): since Reflection's phase 6a-T (`a5ecf08`) a class whose type parameter has a
  * bound that mentions another type parameter, F-bounded ones included, has an invocable constructor, so it is a managed
  * bean.
  */
trait Rung[A, B]
@Dependent class RankedRung[A, B <: Ranked[A]] extends Rung[A, B]

/** An opaque type is a bean type of its own, not its underlying type (5.1): since Reflection's phase 6a-T (`a5ecf08`,
  * RR-20) constructors and methods with an opaque-typed parameter are invocable, so it is injected like any type, and
  * replaces a qualifier.
  */
object Urls:
  opaque type DatabaseUrl = String
  def apply(s: String): DatabaseUrl = s
@Singleton object UrlConfig:
  @Produces def databaseUrl: Urls.DatabaseUrl = Urls("jdbc:h2:mem:cdi")
  @Produces def plain: String                 = "not a url"
@Dependent class UrlClient(val url: Urls.DatabaseUrl):
  var initialized: String                          = ""
  @Inject def init(again: Urls.DatabaseUrl): Unit = initialized = again.toString
final class UrlLabel(val text: String)
@Singleton object UrlLabels:
  @Produces def label(url: Urls.DatabaseUrl): UrlLabel = UrlLabel("label of " + url.toString)

/** A variable is bound once (5.3, E-C30 F3 c). */
trait Couple[A, B]
@Dependent class Twins[T] extends Couple[T, T]

/** An intersection as required type (5.3). */
trait Walker
trait Swimmer
@Dependent class Duck  extends Walker, Swimmer
@Dependent class Hiker extends Walker
@Dependent class Pond(val both: Walker & Swimmer)

/** A producer's bean types: its result type and the supertypes Reflection's type information knows (S §3.2.1, RR-8). */
@Singleton object Rosters:
  @Produces def names: ArrayBuffer[String] = ArrayBuffer("ann", "bob")

/** A generic producer method: its variable is owned by the method (S §3.2, 5.3). */
final class Shelf[T](val label: String)
@Singleton object Shelves:
  @Produces def shelf[T <: Animal]: Shelf[T] = Shelf("shelf")

/** A union is satisfied by an equal bean type only (5.1). */
@Singleton object Unions:
  @Produces def code: Int | String = "A1"

/** Observer methods with type parameters and a bounded observed type (S §9.3.1, §9.4.1). */
@Singleton class Keeper:
  def seen[T <: Animal](@Observes animal: T): Unit         = Log.add("seen " + animal.getClass.getSimpleName)
  def crated[T <: Animal](@Observes crate: Crate[T]): Unit = Log.add("crate of animals " + crate.getClass.getSimpleName)
  def ofDogs(@Observes crate: Crate[? <: Dog]): Unit       = Log.add("crate of dogs " + crate.getClass.getSimpleName)

/** An event whose type argument Reflection's conformance cannot compare, a refinement: `fire` throws (5.3, ADR-C07). */
@Dependent class RefinedCrate extends Crate[Animal { def name: String }]

// ---- Phase C3 M2: decorators (9.4, S ch. 20) ---------------------------------------------------------------------------

trait Greeting:
  def greet(who: String): String
  def name: String

/** Neither bound nor normal-scoped, so no intercepted subclass: decorated through a delegating proxy over the trait the
  * delegates register (9.4); its own call of `name` is not decorated.
  */
@Dependent class PlainGreeting extends Greeting:
  def greet(who: String): String = "hello " + who + " from " + name
  def name: String               = "plain"

/** The first decorator by priority (S §20.2): decorates `greet`, forwards `name` with `export` (ADR-C09). */
@Decorator @Priority(Interceptor.Priority.Application)
final class Shouting(@Delegate greeting: Greeting) extends Greeting:
  export greeting.name
  def greet(who: String): String =
    Log.add("shouting " + who)
    greeting.greet(who).toUpperCase

/** The second decorator: decorates both members, knows the bean it decorates (S §5.5.8) and is destroyed with it. */
@Decorator @Priority(Interceptor.Priority.Application + 10)
final class Polite(@Delegate greeting: Greeting, @Decorated decorated: Bean[?]) extends Greeting:
  private val serial = Polite.serials.incrementAndGet()
  Log.add("polite#" + serial + " decorates " + decorated.beanClass.name)
  def greet(who: String): String =
    Log.add("polite#" + serial + " " + who)
    greeting.greet("dear " + who)
  def name: String                = "polite " + greeting.name
  @PreDestroy def bye(): Unit     = Log.add("polite#" + serial + " destroyed")

object Polite:
  val serials = java.util.concurrent.atomic.AtomicInteger()

/** A normal-scoped bean asks for the delegating form only (RR-30): no interceptor binds it, so it has no intercepted
  * subclass and is decorated through a proxy over its trait, behind a client proxy over the same trait (9.4).
  */
@ApplicationScoped class SharedGreeting extends Greeting:
  def greet(who: String): String = "hi " + who
  def name: String               = "shared"

trait Counting:
  def count(n: Int): Int
  def twice(n: Int): Int

/** Intercepted by its subclass and decorated: the interceptors first, then the decorator (S §20.2); the decorator's call
  * on its delegate reaches the class's own implementation, not the interceptors again (S §20.4); self-invocation is
  * intercepted and decorated (Q-C15).
  */
@Traced @Dependent class TracedCounter extends Counting:
  def count(n: Int): Int = n + 1
  def twice(n: Int): Int = count(count(n))

@Decorator @Priority(Interceptor.Priority.Application)
final class Doubling(@Delegate inner: Counting) extends Counting:
  export inner.twice
  def count(n: Int): Int =
    Log.add("doubling " + n)
    inner.count(n) * 2

trait Store[T]:
  def put(value: T): String

@Dependent class StringStore extends Store[String]:
  def put(value: String): String = "string " + value

@Dependent class IntStore extends Store[Int]:
  def put(value: Int): String = "int " + value

/** Applies to beans of `Store[String]` only (S §20.3.1: actual arguments identical). */
@Decorator @Priority(Interceptor.Priority.Application)
final class StringOnly(@Delegate store: Store[String]) extends Store[String]:
  def put(value: String): String = "[" + store.put(value) + "]"

/** A generic decorator: its delegate variable accepts every actual argument within its bound (S §20.3.1). */
@Decorator @Priority(Interceptor.Priority.Application + 10)
final class EveryStore[T](@Delegate store: Store[T]) extends Store[T]:
  def put(value: T): String = "<" + store.put(value) + ">"

@Qualifier final class Shouted extends StaticAnnotation

@Shouted @Dependent class LoudGreeting extends Greeting:
  def greet(who: String): String = "HEY " + who
  def name: String               = "loud"

/** Decorates the beans with `@Shouted` only: the delegate's qualifiers select them (S §20.3). */
@Decorator @Priority(Interceptor.Priority.Application)
final class Exclaiming(@Delegate @Shouted greeting: Greeting) extends Greeting:
  export greeting.name
  def greet(who: String): String = greeting.greet(who) + "!"

@Dependent class GreetingUser(@Shouted val loud: Greeting, val plain: Greeting)

// ---- Phase C3 M3: InterceptionFactory (9.6, S §23.8) ----------------------------------------------------------------

/** A type as a library declares it: no bindings, no bean. A public `final` member would make it unproxyable for
  * Reflection (R136, E-C33 F1).
  */
trait Tariff:
  def rate(n: Int): Int
  def label(n: Int): String
  def zone: String

/** An instance the application creates itself; its own call of `rate` inside `label` is not intercepted. */
final class FlatTariff(base: Int) extends Tariff:
  def rate(n: Int): Int     = base * n
  def label(n: Int): String = "tariff " + rate(n)
  def zone: String          = "flat"

@Qualifier final class Billed extends StaticAnnotation

@InterceptorBinding final class Metered extends StaticAnnotation

/** Numbered, with a dependent object of its own, so that a check sees when an interceptor instance is destroyed. */
@Interceptor @Metered @Priority(Interceptor.Priority.Application + 40)
class Meter(probe: MeterProbe):
  private val serial = Meter.serials.incrementAndGet()
  @AroundInvoke def around(ctx: InvocationContext): Any =
    Log.add("meter#" + serial + " " + ctx.member.map(_.name).getOrElse("-") + " on " + ctx.target.map(_.getClass.getSimpleName).getOrElse("-"))
    ctx.proceed()

object Meter:
  val serials = java.util.concurrent.atomic.AtomicInteger()

@Dependent class MeterProbe:
  private val serial = MeterProbe.serials.incrementAndGet()
  @PreDestroy def gone(): Unit = Log.add("probe#" + serial + " destroyed")

object MeterProbe:
  val serials = java.util.concurrent.atomic.AtomicInteger()

/** The producers of S §23.8's example: an instance the application creates, wrapped with the bindings `configure` adds. */
@Singleton object Tariffs:

  /** Normal-scoped, so its result requests the proxy shape [Tariff] (RR-3). A type-level binding and one on `label`
    * through `configure`; the factory's rules recorded on the way: one configurator, a factory per injection point, one
    * instance per factory.
    */
  @Produces @ApplicationScoped def tariff(factory: InterceptionFactory[Tariff], other: InterceptionFactory[Tariff]): Tariff =
    val configurator = factory.configure()
    configurator.add(Traced())
    configurator.methods.filter(_.member.name == "label").foreach(_.add(Tier("gold")))
    Log.add("one configurator " + (factory.configure() eq configurator) + ", a factory per injection point " + (factory ne other))
    val wrapped = factory.ignoreFinalMethods().createInterceptedInstance(FlatTariff(3))
    Log.add("second call: " + scala.util.Try(factory.createInterceptedInstance(FlatTariff(4))).failed.map(_.getClass.getSimpleName).getOrElse("accepted"))
    wrapped

  /** `@Dependent`: the interceptor instances are dependent objects of each product, destroyed with it (S §6.4.2). */
  @Produces @Billed def metered(factory: InterceptionFactory[Tariff]): Tariff =
    factory.configure().add(Metered())
    factory.ignoreFinalMethods().createInterceptedInstance(FlatTariff(5))

// ---- Phase C4 M1: the session scope through the web SPI (7.6)

/** What the stand-in web module's requests use; the session-scoped bean is reached through its trait, because its
  * construction is not inert (a counter), so Reflection gives it no class proxy (Q-C14).
  */
trait Cart:
  def add(item: String): Unit
  def items: Seq[String]
  def number: Int

object CartSeq:
  private var n = 0
  def next(): Int  = synchronized { n += 1; n }
  def reset(): Unit = synchronized { n = 0 }

@SessionScoped class SessionCart extends Cart:
  private val no   = CartSeq.next()
  private val list = ArrayBuffer.empty[String]
  def add(item: String): Unit = list.synchronized { list += item; () }
  def items: Seq[String]      = list.synchronized(list.toVector)
  def number: Int             = no
  @PreDestroy def bye(): Unit = Log.add("cart#" + no + " destroyed with " + items.mkString("[", ",", "]"))

@Singleton class SessionLifecycleRecorder(bm: BeanManager):
  private val sessionScope = com.anjunar.scalaee.reflection.Reflection.typeOf[SessionScoped].classSymbol.get
  private def active       = bm.getContexts(sessionScope).head.isActive

  def onInit(@Observes @Initialized(classOf[SessionScoped]) s: SessionState): Unit =
    Log.add("Initialized(Session " + s.id + "):" + active)
  def onBefore(@Observes @BeforeDestroyed(classOf[SessionScoped]) s: SessionState): Unit =
    Log.add("BeforeDestroyed(Session " + s.id + "):" + active)
  def onDestroyed(@Observes @Destroyed(classOf[SessionScoped]) s: AnyRef): Unit =
    Log.add("Destroyed(Session " + s.asInstanceOf[SessionState].id + "):" + active)

/** A stand-in for the web module of Scala EE: it begins, runs and invalidates sessions through the SPI and serves its
  * requests with the cart's client proxy.
  */
@Dependent class WebStandIn(val sessions: SessionContextController, val cart: Cart, val requests: RequestContextController)

// ---- method invokers (S ch. 10 and 22; phase C5 M2)

/** The target bean of most invokers (S §10.2). */
@Dependent class Concierge:
  def hello(name: String): String          = "Hello " + name + "!"
  def shout(name: String, mark: Mark): String = name.toUpperCase + mark.symbol
  def fail(): String                       = throw new IllegalStateException("from Concierge.fail")
  def touch(): Unit                        = Log.add("Concierge.touch")
  def greeting: String                     = "hi"
  def later(mark: Mark): Future[String]    = Gate.promise.future.map(_ + mark.symbol)(using ExecutionContext.parasitic)
  @PreDestroy def bye(): Unit              = Log.add("Concierge destroyed")

/** A looked-up argument (S §10.3.1). */
@Dependent class Mark:
  def symbol: String          = "!"
  @PreDestroy def gone(): Unit = Log.add("Mark destroyed")

/** Completes `Concierge.later`'s future when the check says so. */
object Gate:
  @volatile var promise: Promise[String] = Promise[String]()

/** A normal-scoped final class behind its trait: its client proxy implements the trait, so the invoker calls the trait's
  * declaration of the method (S §10.3.1, 7.2).
  */
trait Counts:
  def next(): Int
@ApplicationScoped final class Tally extends Counts:
  private val count = java.util.concurrent.atomic.AtomicInteger()
  def next(): Int   = count.incrementAndGet()

/** An intercepted target bean: a call through an invoker is a business method invocation (S §10.2). */
@InterceptorBinding final class Inspected extends StaticAnnotation
@Interceptor @Inspected @Priority(Interceptor.Priority.Application)
class InspectionInterceptor:
  @AroundInvoke def around(ctx: InvocationContext): Any = "inspected(" + ctx.proceed() + ")"
@Inspected @Dependent class InspectedConcierge:
  def hello(name: String): String = "hi " + name

/** The framework's extension: it builds its invokers while the container processes the beans (S §22.2). */
final class Invokers extends Extension:
  @volatile var hello: Option[Invoker[Concierge, ?]]         = None
  @volatile var shout: Option[Invoker[Concierge, ?]]         = None
  @volatile var fail: Option[Invoker[Concierge, ?]]          = None
  @volatile var touch: Option[Invoker[Concierge, ?]]         = None
  @volatile var greeting: Option[Invoker[Concierge, ?]]      = None
  @volatile var later: Option[Invoker[Concierge, ?]]         = None
  @volatile var tally: Option[Invoker[Tally, ?]]           = None
  @volatile var traced: Option[Invoker[InspectedConcierge, ?]]  = None
  @volatile var outOfRange: String                         = ""
  @volatile var lateBuild: String                          = ""
  @volatile private var late: Option[InvokerBuilder[Invoker[Concierge, ?]]] = None

  private def method(t: AnnotatedType[?], name: String): AnnotatedMember =
    (t.methods ++ t.properties).find(_.member.name == name).get

  def onGreeter(@Observes e: ProcessManagedBean[Concierge]): Unit =
    val t = e.annotatedBeanClass
    hello = Some(e.createInvoker(method(t, "hello")).build())
    shout = Some(e.createInvoker(method(t, "shout")).withInstanceLookup().withArgumentLookup(1).build())
    fail = Some(e.createInvoker(method(t, "fail")).build())
    touch = Some(e.createInvoker(method(t, "touch")).build())
    greeting = Some(e.createInvoker(method(t, "greeting")).withInstanceLookup().build())
    later = Some(e.createInvoker(method(t, "later")).withInstanceLookup().withArgumentLookup(0).build())
    outOfRange = scala.util.Try(e.createInvoker(method(t, "hello")).withArgumentLookup(1)).fold(_.getClass.getSimpleName, _ => "accepted")
    late = Some(e.createInvoker(method(t, "hello")))

  def onTally(@Observes e: ProcessManagedBean[Tally]): Unit =
    tally = Some(e.createInvoker(method(e.annotatedBeanClass, "next")).withInstanceLookup().build())

  def onTraced(@Observes e: ProcessManagedBean[InspectedConcierge]): Unit =
    traced = Some(e.createInvoker(method(e.annotatedBeanClass, "hello")).build())

  /** After validation the lookups cannot be resolved any more (S §10.3.1). */
  def validated(@Observes e: AfterDeploymentValidation): Unit =
    lateBuild = late.map(b => scala.util.Try(b.build()).fold(_.getClass.getSimpleName, _ => "built")).getOrElse("no builder")

// ---- the rest of the SPI (S §5.5.8, §16.4.2, §23.1, §23.3.14, §23.3.15; phase C5 M3)

/** An interceptor that receives its own metadata (S §5.5.8). */
@InterceptorBinding final class Measured extends StaticAnnotation
@Interceptor @Measured @Priority(Interceptor.Priority.Application + 20)
class MeasuringInterceptor(val self: com.anjunar.scalaee.cdi.spi.Interceptor[MeasuringInterceptor]):
  @AroundInvoke def around(ctx: InvocationContext): Any =
    "measured by " + self.beanClass.name + " with " + self.interceptorBindings.map(_.annotationType.simpleName).mkString(",") + ": " + ctx.proceed()
@Measured @Dependent class Measurable:
  def compute(): String = "42"

/** The `InvocationContext` of a framework that calls an interceptor method through the interceptor's metadata (S §23.1.2). */
final class FixedContext(result: Any) extends InvocationContext:
  def target: Option[Any]                                        = None
  def member: Option[com.anjunar.scalaee.reflection.Member]      = None
  def constructor: Option[com.anjunar.scalaee.reflection.Constructor[?]] = None
  def parameters: Seq[Any]                                       = Seq.empty
  def proceed(): Any                                             = result
  def proceedWith(parameters: Seq[Any]): Any                     = result
  val contextData: scala.collection.concurrent.Map[String, Any]  = scala.jdk.CollectionConverters.ConcurrentMapHasAsScala(new java.util.concurrent.ConcurrentHashMap[String, Any]()).asScala // TrieMap does not link on Scala.js
  def interceptorBindings: Set[com.anjunar.scalaee.reflection.Annotation] = Set.empty

/** A decorator that receives its own metadata (S §16.4.2). */
trait Paper:
  def text(): String
@Dependent class PlainPaper extends Paper:
  def text(): String = "plain"
@Decorator @Priority(Interceptor.Priority.Application)
class FramingDecorator(@Delegate val paper: Paper, val self: com.anjunar.scalaee.cdi.spi.Decorator[FramingDecorator]) extends Paper:
  def text(): String = "[" + paper.text() + " by " + self.delegateType.show + "]"

/** A method without `@Produces` that `BeanManager.getProducerFactory` turns into a producer (S §23.3.14), and a property
  * and parameters that `createInjectionPoint` makes injection points of (S §23.3.15): `named`'s has a definition error
  * (C121), `missing`'s no bean.
  */
final class Emblem(val label: String)
@Dependent class Emblems:
  def make(engine: Engine): Emblem = Emblem("emblem with " + engine.getClass.getSimpleName)
  @Named("plate") val plate: String = "unused"
  def accept(@Named("plate") plate: String, engine: Engine): Unit = ()
  def named(@Named plate: String): Unit           = ()
  def missing(emblem: Emblem): Unit                 = ()
@Singleton object Plates:
  @Produces @Named("plate") def plate: String = "AB-123"

// ---- S §5.5.8 bean metadata through Instance (phase C5, after M9) -----------------------------------------------------

/** Looks up the metadata it could inject: its own, another bean's, and `@Intercepted`, which it is no interceptor for. */
@Named("lookups") @Dependent class LooksUpItself(
    val own: Instance[Bean[LooksUpItself]],
    val other: Instance[Bean[Engine]],
    @Intercepted val intercepted: Instance[Bean[?]]
):
  @Inject var provided: Provider[Bean[LooksUpItself]] = uninitialized

final class Examined(val text: String)
@Singleton object Examiners:
  @Produces def examined(bean: Instance[Bean[Examined]]): Examined = Examined(bean.get.beanClass.name + " " + bean.get.scope.simpleName)

@InterceptorBinding final class Looked extends StaticAnnotation
@Interceptor @Looked @Priority(Interceptor.Priority.Application + 40)
class LookingInterceptor(
    @Intercepted val target: Instance[Bean[?]],
    val self: Instance[com.anjunar.scalaee.cdi.spi.Interceptor[LookingInterceptor]]
):
  @AroundInvoke def around(ctx: InvocationContext): Any =
    "looked at " + target.get.beanClass.name + " by " + self.get.beanClass.name + ": " + ctx.proceed()
@Looked @Dependent class LookedAt:
  def value(): String = "7"

trait Note:
  def read(): String
@Dependent class PlainNote extends Note:
  def read(): String = "note"
@Decorator @Priority(Interceptor.Priority.Application + 1)
class SigningDecorator(
    @Delegate val note: Note,
    @Decorated val decorated: Instance[Bean[?]],
    val self: Instance[com.anjunar.scalaee.cdi.spi.Decorator[SigningDecorator]]
) extends Note:
  def read(): String = note.read() + " signed by " + self.get.beanClass.name + " for " + decorated.get.beanClass.name

@Dependent class ObservesWithLookup:
  def on(@Observes s: Startup, own: Instance[Bean[ObservesWithLookup]]): Unit = Log.add("observer lookup unsatisfied: " + own.isUnsatisfied)

// ---- S §23.6 a container lifecycle event outside the notification of its observer (phase C5, after M9) ----------------

@Dependent class HeldPart
@Dependent class Held(val part: HeldPart)

/** Keeps the lifecycle events it observes, to use them after their notification. */
final class KeepsEvents extends Extension:
  val seen                                                  = ArrayBuffer.empty[String]
  var before: Option[BeforeBeanDiscovery]                   = None
  var annotated: Option[ProcessAnnotatedType[Held]]         = None
  var pointConfigurator: Option[InjectionPointConfigurator] = None
  var attributes: Option[ProcessBeanAttributes[Held]]       = None
  var managed: Option[ProcessManagedBean[Held]]             = None
  var afterDiscovery: Option[AfterBeanDiscovery]            = None
  var validation: Option[AfterDeploymentValidation]         = None
  private def outcome(body: => Any): String = scala.util.Try(body).fold(_.getClass.getSimpleName, _ => "ok")
  def bbd(@Observes e: BeforeBeanDiscovery): Unit = before = Some(e)
  def pat(@Observes e: ProcessAnnotatedType[Held]): Unit =
    annotated = Some(e)
    seen += "during PAT: " + outcome(e.annotatedType)
  def pip(@Observes e: ProcessInjectionPoint[Held, HeldPart]): Unit = pointConfigurator = Some(e.configureInjectionPoint())
  def pba(@Observes e: ProcessBeanAttributes[Held]): Unit           = attributes = Some(e)
  def pmb(@Observes e: ProcessManagedBean[Held]): Unit              = managed = Some(e)
  def abd(@Observes e: AfterBeanDiscovery): Unit =
    afterDiscovery = Some(e)
    seen += "PAT in ABD: " + annotated.fold("none")(a => outcome(a.veto()))
  def adv(@Observes e: AfterDeploymentValidation): Unit = validation = Some(e)
