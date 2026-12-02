package com.anjunar.scalaee.cdi.event

import scala.annotation.StaticAnnotation
import scala.concurrent.{ExecutionContext, Future}

import com.anjunar.scalaee.reflection.TypeToken
import com.anjunar.scalaee.reflection.annotation.{notInherited, reflect}

// jakarta.enterprise.event in Scala types (architecture document 8, 11.3): `Future` and `ExecutionContext` instead of
// `CompletionStage` and `Executor` (ADR-C10).

/** Whether a conditional observer is notified when its bean has no instance yet (S §9.4.4). */
enum Reception:
  case Always, IfExists

/** When a transactional observer is notified (S §9.4.5). Without a transaction manager every phase is notified at once,
  * as the specification says for an event fired outside a transaction (8.4, ADR-C10).
  */
enum TransactionPhase:
  case InProgress, BeforeCompletion, AfterCompletion, AfterFailure, AfterSuccess

/** Marks the event parameter of a synchronous observer method (S §9.4). `during` is kept from the start, because a
  * member cannot be added to an annotation class later without breaking its uses (8.4).
  */
@reflect @notInherited
final class Observes(val notifyObserver: Reception = Reception.Always, val during: TransactionPhase = TransactionPhase.InProgress)
    extends StaticAnnotation

/** Marks the event parameter of an asynchronous observer method (S §9.4). */
@reflect @notInherited
final class ObservesAsync(val notifyObserver: Reception = Reception.Always) extends StaticAnnotation

/** Fires events of type `T` (S §9.2, 8.2, 8.3). */
trait Event[T]:

  /** Notifies the synchronous observers in priority order on the calling thread; an observer's exception aborts the
    * notification and propagates (8.2).
    */
  def fire(event: T): Unit

  /** Notifies the asynchronous observers on the options' `ExecutionContext`, or on the container's default. The future
    * fails with an [[ObserverException]] that carries every observer's exception as suppressed (8.3).
    */
  def fireAsync[U <: T](event: U, options: NotificationOptions = NotificationOptions.Default): Future[U]

  /** A child `Event` with these qualifiers in addition to the current ones. As `Instance.select` (E-C9). */
  def select(qualifiers: StaticAnnotation*): Event[T]

  /** A child `Event` for the narrower event type `U`, with the current qualifiers. */
  def select[U <: T](using TypeToken[U]): Event[U]

/** Options of an asynchronous notification (S §9.5.1). */
final case class NotificationOptions(executionContext: Option[ExecutionContext], options: Map[String, Any]):
  def get(key: String): Option[Any] = options.get(key)

object NotificationOptions:

  val Default: NotificationOptions = NotificationOptions(None, Map.empty)

  def ofExecutionContext(ec: ExecutionContext): NotificationOptions = NotificationOptions(Some(ec), Map.empty)

  def of(key: String, value: Any): NotificationOptions = NotificationOptions(None, Map(key -> value))

/** An observer failed (S §9.5); in an asynchronous notification it carries every observer's failure as suppressed. */
final class ObserverException(message: String) extends RuntimeException(message):
  def this(message: String, cause: Throwable) =
    this(message)
    initCause(cause)

/** Fired synchronously after the container has started, before it is used (S §9.6.1). Not fired in validation mode. */
final class Startup

/** Fired synchronously when the container shuts down, before any context is destroyed (S §9.6.2). */
final class Shutdown
