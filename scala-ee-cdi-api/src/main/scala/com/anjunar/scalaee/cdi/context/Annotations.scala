package com.anjunar.scalaee.cdi.context

import scala.annotation.StaticAnnotation
import scala.concurrent.ExecutionContext

import com.anjunar.scalaee.cdi.inject.{Inherited, Qualifier, Scope}
import com.anjunar.scalaee.cdi.interceptor.InterceptorBinding
import com.anjunar.scalaee.cdi.spi.CDIProvider
import com.anjunar.scalaee.reflection.annotation.{notInherited, proxied, proxiedResult, reflect}

// The scopes, context lifecycle qualifiers, controller and propagation API of jakarta.enterprise.context (architecture
// document 4.4, 7.3 to 7.5, 8.4, 11.2). `@Dependent`, the normal scopes and `@ActivateRequestContext` carry CDI's
// `@Inherited`, as in the CDI API, and therefore not Reflection's `@notInherited`: the container reads them along the
// superclass chain and ignores them on traits (4.8).

/** Marks an annotation class as a normal scope (S §2.4); normal-scoped beans are injected through a client proxy
  * (7.2). Without `passivating` (11.4).
  *
  * Its meta-annotations request the client proxies from Scala EE Reflection at build time (RR-2, RR-3, RR-21): a class
  * whose scope is a normal scope, directly or through a stereotype, gets its trait shape and, where Reflection proves
  * its construction inert, its delegating class shape; a producer with a normal scope gets the shape of its result
  * type. The request is optional: a class without a proxyable trait is reported by CDI only when an injection point
  * resolves to it (C205, S §3.10). It asks for the delegating form only (RR-30): the intercepted subclass is requested
  * by an interceptor binding, so a normal-scoped class that no interceptor binds carries none (9.1, 9.4).
  */
@reflect @notInherited @proxied(optional = true, intercepted = false) @proxiedResult
final class NormalScope extends StaticAnnotation

/** The default scope: a new instance per injection point, owned by the bean it is injected into (S §2.4.1, 6.8). */
@reflect @Scope @Inherited
final class Dependent extends StaticAnnotation

/** One instance per container behind a client proxy (S §2.4.1). */
@reflect @NormalScope @Inherited
final class ApplicationScoped extends StaticAnnotation

/** One instance per request context activation behind a client proxy (S §2.4.1). */
@reflect @NormalScope @Inherited
final class RequestScoped extends StaticAnnotation

/** One instance per HTTP session behind a client proxy (S §2.4.1). The platform that owns HTTP sessions, the web module
  * of Scala EE, drives its context through [[SessionContextController]] (7.6). Not passivating: its beans need not be
  * serializable (11.4).
  */
@reflect @NormalScope @Inherited
final class SessionScoped extends StaticAnnotation

/** Qualifies the event fired synchronously when the context of `value` is initialized (S §6.6, 8.4):
  * `@Initialized(classOf[ApplicationScoped])`, `@Initialized(classOf[RequestScoped])`,
  * `@Initialized(classOf[SessionScoped])`.
  */
@reflect @notInherited @Qualifier
final class Initialized(val value: Class[?]) extends StaticAnnotation

/** Qualifies the event fired synchronously when the context of `value` is about to be destroyed, before its instances
  * are destroyed (S §6.6, 8.4).
  */
@reflect @notInherited @Qualifier
final class BeforeDestroyed(val value: Class[?]) extends StaticAnnotation

/** Qualifies the event fired synchronously after the context of `value` has been destroyed (S §6.6, 8.4). */
@reflect @notInherited @Qualifier
final class Destroyed(val value: Class[?]) extends StaticAnnotation

/** Activates a request context on the calling thread for the duration of the intercepted invocation when none is active
  * yet, and destroys it on completion (S §6.5.2.1, 7.4). Registered automatically at
  * `Interceptor.Priority.PlatformBefore + 100`.
  */
@reflect @InterceptorBinding @Inherited
final class ActivateRequestContext extends StaticAnnotation

/** Programmatic activation of the request context on the calling thread (S §6.5.2.1, 7.4). Provided as a built-in
  * `@Dependent` bean; stateful, meant for use on one thread.
  */
trait RequestContextController:

  /** Activates a new request context on the calling thread if none is active and returns `true`; returns `false` if a
    * request context is already active.
    */
  def activate(): Boolean

  /** Deactivates and destroys the request context if this controller activated it; does nothing if another activator
    * started the active request context.
    * @throws ContextNotActiveException if no request context is active on the calling thread
    */
  def deactivate(): Unit

/** The context state of one HTTP session (7.6): begun by [[SessionContextController.begin]] and kept by the platform
  * with its session, for example as a session attribute. The session's contextual instances live in the container, not
  * in the HTTP session: passivation is dropped (11.4).
  */
trait SessionState:

  /** The id the platform gave the session when it began it. It stays that id when the platform later changes the HTTP
    * session's id (Servlet's `changeSessionId`): the platform finds the state by its own bookkeeping, which follows the
    * change, so the id here names the session for its observers and diagnostics only.
    */
  def id: String

  /** `false` once the session's context has been destroyed. */
  def isAlive: Boolean

/** The SPI of the session context for the platform that owns HTTP sessions, the web module of Scala EE (7.6), in the
  * role Weld's `BoundSessionContext` has for Weld Servlet:
  *
  * {{{
  * val state = sessions.begin(httpSession.id)        // when the HTTP session is created
  * sessions.run(state) { chain.proceed(request) }     // around a request of the session that runs in one block
  * val request = sessions.enter(state)                // a request that goes on in later turns (asynchronous)
  * request.run { turn() }                             //   around each of its turns
  * request.leave()                                    //   when it ends
  * sessions.attach(state)                             // a session begun inside a request, for the rest of it
  * sessions.invalidate(state)                         // when the session times out or is invalidated
  * }}}
  *
  * Provided as a built-in `@Dependent` bean; stateless and safe on any thread.
  */
trait SessionContextController:

  /** Begins a session: a new context state, alive and active on no thread. Fires `@Initialized(classOf[SessionScoped])`
    * with the state as its payload, with the session's context active for the observers.
    */
  def begin(id: String): SessionState

  /** Runs `body` with the context of `session` active on the calling thread (one request of the session) and restores
    * the thread's previous session afterwards. Requests of one session may run concurrently on several threads and
    * share its instances; [[Contexts.snapshot]] captures the active session together with the request. The same as
    * `enter(session)`, `run(body)` on it and `leave()`.
    * @throws IllegalStateException if `session` has been invalidated or belongs to another container
    */
  def run[T](session: SessionState)(body: => T): T

  /** Enters a request of `session` that may go on after the block that starts it, in later turns, on other threads
    * (7.6, Scala EE Servlet's XR-S2): it counts as running from now on until [[SessionRequest.leave]], so that
    * [[invalidate]] does not destroy the session's instances under it. Its turns run inside [[SessionRequest.run]].
    * @throws IllegalStateException if `session` has been invalidated or belongs to another container
    */
  def enter(session: SessionState): SessionRequest

  /** Makes `session` the session of the request whose context is active on the calling thread, for the rest of that
    * request (7.6, Scala EE Servlet's XR-S2): for a session begun inside a request, typically at a login. The session
    * becomes active on the calling thread at once, in place of the session active there; it is the active session of
    * every later turn of the request that has no session of its own, and of every turn that binds a snapshot taken
    * after this call. It counts as running until the request context ends. A second call in the same request with
    * another session replaces the first; with the same session it only binds it on the calling thread.
    * @throws ContextNotActiveException if no request context is active on the calling thread
    * @throws IllegalStateException if `session` has been invalidated or belongs to another container
    */
  def attach(session: SessionState): Unit

  /** Ends a session (P §13.4.3.2): fires `@BeforeDestroyed(classOf[SessionScoped])`, destroys the session's instances,
    * then fires `@Destroyed(classOf[SessionScoped])`, each with the state as payload. While requests of the session run
    * (a [[run]] block, a request entered and not left, a request the session is attached to), the destruction waits
    * for the end of the last of them, so that no instance is destroyed in use; no further request of the session
    * starts. A second call does nothing.
    * @throws IllegalStateException if `session` belongs to another container
    */
  def invalidate(session: SessionState): Unit

/** One request of a session that runs in several turns (7.6): returned by [[SessionContextController.enter]], kept by
  * the platform with its request. The request counts as running until [[leave]] and the end of the last turn running
  * then. Safe on any thread; its turns may overlap.
  */
trait SessionRequest:

  /** The session this request belongs to. */
  def session: SessionState

  /** Runs `body`, one turn of the request, with the session's context active on the calling thread, and restores the
    * thread's previous session afterwards. The session is active even when it was invalidated in the meantime: it is
    * destroyed only after the request.
    * @throws IllegalStateException after [[leave]]
    */
  def run[T](body: => T): T

  /** Ends the request. A turn still running finishes first: the session's destruction, if it waits for this request,
    * happens at the end of that turn. A second call does nothing.
    */
  def leave(): Unit

/** Explicit propagation of active contexts across threads (7.5, ADR-C14, Q-C4). */
object Contexts:

  /** The active propagatable contexts captured at one point in time. */
  trait Snapshot:

    /** Binds the captured contexts on the calling thread for the duration of `body` and restores the thread's previous
      * context state afterwards. A context destroyed before or during `body` is inactive inside `body` (7.5).
      */
    def run[T](body: => T): T

  /** Captures the contexts currently active on the calling thread (`@RequestScoped` and `@SessionScoped`). */
  def snapshot(): Snapshot = CDIProvider.current.captureContexts()

  /** Runs `body` with no request or session context active on the calling thread and restores the thread's contexts
    * afterwards (7.5, Scala EE Servlet's XR-S1): what a snapshot taken where nothing is active does, under a name. Code
    * that suspends a turn, for example around an await under JSPI on Scala.js, runs the suspension inside it, so that
    * the turn's contexts are unbound while it waits and bound again when it resumes.
    */
  def unbound[T](body: => T): T = CDIProvider.current.emptyContexts().run(body)

  /** Wraps `ec` so each submitted task captures [[snapshot]] on the submitting thread and runs inside `snapshot.run`,
    * propagating active contexts into `Future` callbacks (7.5).
    *
    * The snapshot is taken when a task is submitted, not when `propagating` is called. A `Future` submits a callback
    * when it is registered on a completed future, and otherwise when the future completes, from the code that completes
    * it: a callback registered on a pending future runs with the completing code's contexts, which in a server may be
    * another request's. To run a callback with the contexts of the code that registers it, use [[capturing]], or take
    * a [[snapshot]] there and run the callback inside it.
    */
  def propagating(ec: ExecutionContext): ExecutionContext = new Propagating(ec)

  /** Wraps `ec` so every submitted task runs inside the [[snapshot]] taken now, on the calling thread (7.5, Scala EE
    * JAX-RS's XR-RS2): made where a request registers its callbacks, it runs them with that request's contexts, also
    * when the future completes in another request. A context destroyed before a task runs is inactive in it; a task
    * submitted where no context was active runs with none.
    */
  def capturing(ec: ExecutionContext): ExecutionContext = new Capturing(snapshot(), ec)

  private final class Propagating(underlying: ExecutionContext) extends ExecutionContext:
    def execute(runnable: Runnable): Unit =
      val captured = snapshot()
      underlying.execute(() => captured.run(runnable.run()))
    def reportFailure(cause: Throwable): Unit = underlying.reportFailure(cause)

  private final class Capturing(captured: Snapshot, underlying: ExecutionContext) extends ExecutionContext:
    def execute(runnable: Runnable): Unit     = underlying.execute(() => captured.run(runnable.run()))
    def reportFailure(cause: Throwable): Unit = underlying.reportFailure(cause)

/** A problem with a context (S §6.2). */
class ContextException(message: String) extends RuntimeException(message)

/** The context of a scope is not active on the calling thread (S §6.2). */
final class ContextNotActiveException(message: String) extends ContextException(message)
