package probe.app

import java.util.UUID
import probe.cdi.*

@Qualifier final class Premium extends scala.annotation.StaticAnnotation
@Stereotype @ApplicationScoped final class Service extends scala.annotation.StaticAnnotation

final case class User(id: UUID, name: String)
final case class OrderPlaced(orderId: Long)

trait Repository[T]:
  def find(id: UUID): Option[T]

trait UserRepository extends Repository[User]

@ApplicationScoped
class JpaUserRepository extends UserRepository:
  def find(id: UUID): Option[User] = Some(User(id, "Alice"))

trait PaymentGateway:
  def charge(amount: Int): String

@Dependent
class StandardGateway extends PaymentGateway:
  def charge(amount: Int): String = "standard:" + amount

@Dependent @Premium
class PremiumGateway extends PaymentGateway:
  def charge(amount: Int): String = "premium:" + amount

@Dependent
class AuditLog:
  var entries: List[String] = Nil

@Service
class OrderService(repo: UserRepository, @Premium gateway: PaymentGateway)(using clock: java.time.Clock):
  @Inject var audit: AuditLog = null
  var initialized: Boolean = false
  @PostConstruct def init(): Unit = initialized = true
  def place(user: UUID, amount: Int): String =
    audit.entries = ("order by " + repo.find(user).map(_.name).getOrElse("?")) :: audit.entries
    gateway.charge(amount)
  def onOrder(@Observes event: OrderPlaced): Unit =
    audit.entries = ("observed " + event.orderId) :: audit.entries

object Producers:
  @Produces given java.time.Clock = java.time.Clock.systemUTC()
  @Produces @Named("greeting") def greeting(clock: java.time.Clock): String = "hello"

class Animal
class Dog extends Animal
trait Source[+A]:
  def get: A
@Dependent class DogSource extends Source[Dog]:
  def get: Dog = new Dog

@ApplicationScoped trait ScopedByTrait
class ImplementsScopedTrait extends ScopedByTrait

@Dependent class TwoCtors(val a: String):
  @Inject def this(n: Int) = this(n.toString)

@ApplicationScoped object SystemInfo:
  def name: String = "probe"

@Dependent class InMemoryRepo[T] extends Repository[T]:
  def find(id: UUID): Option[T] = None

// P7 (review finding 4): opaque types in constructor, producer and producer-parameter signatures
opaque type DatabaseUrl = String
object DatabaseUrl:
  def apply(s: String): DatabaseUrl = s
  extension (u: DatabaseUrl) def value: String = u

object OpaqueProducers:
  @Produces given DatabaseUrl = DatabaseUrl("jdbc:h2:mem:probe")
  @Produces def describe(url: DatabaseUrl): String = "db=" + url.value

@Dependent class UsesOpaque(val label: String)(using url: DatabaseUrl):
  def show: String = label + " " + url.value
