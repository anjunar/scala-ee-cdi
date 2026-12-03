package com.anjunar.scalaee.cdi.tests.conformance

import scala.annotation.StaticAnnotation
import scala.collection.mutable.ArrayBuffer
import scala.compiletime.uninitialized

import com.anjunar.scalaee.annotation.{PostConstruct, PreDestroy, Priority}
import com.anjunar.scalaee.cdi.context.Dependent
import com.anjunar.scalaee.cdi.event.{Event, Observes, ObservesAsync, Reception}
import com.anjunar.scalaee.cdi.inject.*
import com.anjunar.scalaee.cdi.interceptor.Nonbinding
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
