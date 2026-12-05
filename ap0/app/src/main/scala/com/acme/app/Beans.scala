package com.acme.app

import java.util.UUID

import scala.compiletime.uninitialized

import com.acme.lib.*
import com.anjunar.scalaee.annotation.{PostConstruct, PreDestroy, Priority}
import com.anjunar.scalaee.cdi.context.Dependent
import com.anjunar.scalaee.cdi.event.{Event, Observes, ObservesAsync, Reception, Shutdown, Startup}
import com.anjunar.scalaee.cdi.inject.*
import com.anjunar.scalaee.cdi.spi.InjectionPoint
import com.anjunar.scalaee.reflection.PrivateAccess

// AP0 fixture, application module (architecture document 17.3).

/** An opaque type as a qualifier-free bean type (5.1, E-C8). */
opaque type DatabaseUrl = String

object DatabaseUrl:
  def apply(s: String): DatabaseUrl                 = s
  extension (url: DatabaseUrl) def value: String    = url

/** A stand-in resource, produced and disposed (check 5). */
final class Connection(val url: String) extends AutoCloseable:
  def close(): Unit = Trace.add("C5 disposer closed the connection " + url)

trait OrderRepository:
  def save(order: String): Unit

@Dependent class InMemoryOrders extends OrderRepository:
  def save(order: String): Unit = Trace.add("C6 InMemoryOrders saved " + order)

@Dependent @Named class JournalOrders extends OrderRepository:
  def save(order: String): Unit = Trace.add("C6 JournalOrders saved " + order)

@Singleton object Config:
  @Produces given DatabaseUrl                                   = DatabaseUrl("jdbc:h2:mem:ap0")
  @Produces @Named("node") def node: UUID                      = UUID.fromString("00000000-0000-0000-0000-00000000000a")
  @Produces @Named("db") def url: String                        = "jdbc:h2:mem:ap0"
  @Produces def connection(@Named("db") url: String): Connection =
    Trace.add("C5 producer method made a connection to " + url)
    Connection(url)
  def close(@Disposes connection: Connection): Unit = connection.close()

sealed trait DomainEvent
final case class OrderPlaced(user: UUID, amount: Int, receipt: String) extends DomainEvent

@Service
class OrderService(@Premium gateway: PaymentGateway, orders: Instance[OrderRepository])(using connection: Connection)
    derives PrivateAccess:

  Trace.add("C4 constructor of OrderService: gateway, Instance and using clause injected, connection=" + connection.url)

  @Inject var audit: AuditLog                         = uninitialized
  @Inject private var events: Event[DomainEvent]      = uninitialized
  private var stamped: String                         = "no"

  @Inject def initialize(stamp: Stamp): Unit =
    stamped = stamp.node
    Trace.add("C4 initializer method after fields: audit set=" + (audit != null) + ", events set=" + (events != null))

  @PostConstruct def started(): Unit = Trace.add("C4 @PostConstruct after injection: stamp node=" + stamped)

  @PreDestroy def stopped(): Unit = Trace.add("C8 @PreDestroy of the @Singleton OrderService at shutdown")

  def place(user: UUID, amount: Int): String =
    val receipt = gateway.charge(amount)
    orders.select(Named("journalOrders")).get.save(receipt)
    events.fire(OrderPlaced(user, amount, receipt))
    events.select(Premium()).fire(OrderPlaced(user, amount * 10, receipt + "/premium"))
    receipt

  def fireAsync(event: DomainEvent): scala.concurrent.Future[DomainEvent] = events.fireAsync(event)

/** A dependent bean that injects its injection point (check 7). */
@Dependent class AuditLog(ip: InjectionPoint):
  Trace.add("C7 AuditLog created, injection point member=" + ip.member.map(_.name).getOrElse("<none>"))

  def onOrder(@Observes @Priority(10) event: OrderPlaced): Unit = Trace.add("C9 AuditLog(priority 10) observed " + event.receipt)

  @PreDestroy def gone(): Unit = Trace.add("C7 @PreDestroy of a dependent AuditLog")

/** Observes the event-type hierarchy and a qualified event (check 9). */
@Singleton class Metrics:
  Trace.add("C8 Metrics (@Singleton) created lazily")
  def onDomain(@Observes event: DomainEvent): Unit = Trace.add("C9 Metrics(default priority) observed DomainEvent " + summary(event))
  def onPremium(@Observes @Premium event: OrderPlaced): Unit = Trace.add("C9 Metrics observed @Premium OrderPlaced " + summary(event))
  def onStartup(@Observes event: Startup): Unit = Trace.add("C9 Startup observed")
  def onShutdown(@Observes event: Shutdown): Unit = Trace.add("C9 Shutdown observed")
  def onLate(@Observes(notifyObserver = Reception.IfExists) event: String): Unit = Trace.add("C9 conditional observer got " + event)
  private def summary(e: DomainEvent): String = e match
    case OrderPlaced(_, amount, receipt) => receipt + " amount=" + amount

@Singleton class AsyncObservers:
  def ok(@ObservesAsync event: DomainEvent): Unit    = Trace.add("C9 async observer ran asynchronously=" + Ap0Platform.asynchronous)
  def fails(@ObservesAsync event: DomainEvent): Unit = throw new IllegalStateException("async observer failure")

/** Selected over StandardGateway (check 10). */
@Alternative @Priority(100) @Dependent class FastGateway extends PaymentGateway:
  def charge(amount: Int): String = "fast:" + amount

trait Notifier
@Alternative @Priority(5) @Dependent class MailNotifier extends Notifier
@Alternative @Priority(5) @Dependent class SmsNotifier  extends Notifier

/** `@Typed` restricts the bean types (check 2). */
trait Speaker
trait Loud
@Typed(classOf[Speaker]) @Dependent class LoudSpeaker extends Speaker, Loud

/** A generic bean resolved by an unbounded type parameter (5.3 stage 1). */
trait Store[T]:
  def kind: String
@Dependent class MemoryStore[T] extends Store[T]:
  def kind: String = "memory"

trait Warehouse:
  def code: String
@Dependent @Region("eu", note = "Frankfurt") class EuWarehouse extends Warehouse:
  def code: String = "eu"
@Dependent @Region("us") class UsWarehouse extends Warehouse:
  def code: String = "us"

@Vetoed @Dependent class Ignored
@Dependent class VetoedByExtension

/** CDI does not inherit annotations from traits (4.8): a class whose only scope comes from a trait is no bean. */
@Dependent trait DependentByTrait
class ImplementsScopedTrait extends DependentByTrait

/** A secondary @Inject constructor is the bean constructor (ADR-C16). */
@Dependent class TwoConstructors(val origin: String):
  @Inject def this(gateway: PaymentGateway) = this("secondary:" + gateway.charge(1))
