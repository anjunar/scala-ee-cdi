package com.anjunar.scalaee.cdi.tests.conformance

import scala.annotation.StaticAnnotation
import scala.collection.mutable.ArrayBuffer
import scala.compiletime.uninitialized

import com.anjunar.scalaee.annotation.{PostConstruct, PreDestroy, Priority}
import com.anjunar.scalaee.cdi.context.Dependent
import com.anjunar.scalaee.cdi.event.{Event, Observes, ObservesAsync, Reception}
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
