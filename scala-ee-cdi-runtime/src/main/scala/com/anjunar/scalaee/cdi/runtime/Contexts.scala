package com.anjunar.scalaee.cdi.runtime

import java.util.concurrent.ConcurrentHashMap

import scala.collection.mutable.ArrayBuffer

import com.anjunar.scalaee.cdi.context.{
  ApplicationScoped,
  BeforeDestroyed,
  ContextNotActiveException,
  Contexts,
  Destroyed,
  Initialized,
  RequestContextController,
  RequestScoped,
  SessionContextController,
  SessionRequest,
  SessionScoped,
  SessionState
}
import com.anjunar.scalaee.cdi.spi.{AlterableContext, Bean, Contextual, CreationalContext, InjectionPoint}
import com.anjunar.scalaee.reflection.SymbolId

/** The dependent objects of one contextual instance (architecture document 6.8), as Weld's `CreationalContextImpl`:
  * destroyed in reverse order of creation when the instance is destroyed, after its `@PreDestroy`.
  */
private[runtime] final class CreationalContextImpl[T](val contextual: Option[Contextual[T]]) extends CreationalContext[T]:

  /** The injection point of the instance this context belongs to, which its own `InjectionPoint` injection receives
    * (S §5.5.7); set by the bean before it creates the instance, so that an injection target or producer an extension
    * wrapped still finds it. `None` for a non-contextual instance or a lookup without one.
    */
  @volatile var injectionPoint: Option[InjectionPoint] = None

  /** For the context of an interceptor or decorator instance: the bean whose instance it intercepts or decorates, which
    * an `@Intercepted Bean[?]` or `@Decorated Bean[?]` injection receives (S §5.5.8, ADR-C17). `None` for every other
    * context, and for the interceptors and decorators of a non-contextual instance.
    */
  @volatile var intercepted: Option[Bean[?]] = None

  /** For the context of a decorator instance: the delegate proxy its `@Delegate` injection point receives (9.4). */
  @volatile var delegate: Option[AnyRef] = None

  private final class Dependent(val bean: BeanImpl[?], val instance: Any, val context: CreationalContextImpl[?]):
    def destroy(): Unit = bean.destroyAny(instance, context)

  private val dependents = ArrayBuffer.empty[Dependent]

  def addDependent(bean: BeanImpl[?], instance: Any, context: CreationalContextImpl[?]): Unit =
    synchronized(dependents += Dependent(bean, instance, context))

  /** Destroys the dependent object `instance` if it is one of this context's (by identity). */
  def destroyDependent(instance: Any): Boolean =
    val found = synchronized {
      val i = dependents.indexWhere(_.instance.asInstanceOf[AnyRef] eq instance.asInstanceOf[AnyRef])
      if i < 0 then None else Some(dependents.remove(i))
    }
    found.foreach(_.destroy())
    found.isDefined

  def release(): Unit =
    val all = synchronized {
      val copy = dependents.toVector
      dependents.clear()
      copy
    }
    all.reverseIterator.foreach(_.destroy())

private[runtime] object CreationalContextImpl:

  /** The context of the dependents of `@TransientReference` parameters (S §6.4.2): its own, destroyed when the call
    * returns, with the intercepted bean of `parent`, so that an interceptor's transient parameter sees it too.
    */
  def transientOf(parent: CreationalContextImpl[?]): CreationalContextImpl[Any] =
    val cc = CreationalContextImpl[Any](None)
    cc.intercepted = parent.intercepted
    cc

  def of[T](cc: CreationalContext[T]): CreationalContextImpl[T] = cc match
    case impl: CreationalContextImpl[T] @unchecked => impl
    case other => throw new IllegalArgumentException("Not a creational context of this container: " + other)

/** The context of `@Dependent` (S §6.4): a new instance for every request, owned by the creational context passed in. */
private[runtime] final class DependentContext extends AlterableContext:
  def scope: SymbolId                                                                 = Sym.Dependent
  def get[T](contextual: Contextual[T], creationalContext: CreationalContext[T]): T   = contextual.create(creationalContext)
  def get[T](contextual: Contextual[T]): Option[T]                                    = None
  def isActive: Boolean                                                               = true
  def destroy(contextual: Contextual[?]): Unit                                        = ()

/** Thread-safe contextual instance store shared by `@Singleton`, `@ApplicationScoped` and each `@RequestScoped`
  * activation (7.3, 7.5): one creation per bean under a per-bean lock, destroyed in reverse order of creation.
  */
private[runtime] final class ContextStore:

  private final class Entry(val contextual: Contextual[Any]):
    @volatile var instance: Option[Any]         = None
    var context: Option[CreationalContext[Any]] = None

  private val entries = new ConcurrentHashMap[Contextual[?], Entry]()
  private val created = ArrayBuffer.empty[Entry]

  def get[T](contextual: Contextual[T], creationalContext: CreationalContext[T]): T =
    val entry = entries.computeIfAbsent(contextual, c => Entry(c.asInstanceOf[Contextual[Any]]))
    entry.instance match
      case Some(i) => i.asInstanceOf[T]
      case None =>
        entry.synchronized {
          entry.instance match
            case Some(i) => i.asInstanceOf[T]
            case None =>
              val i = contextual.create(creationalContext)
              entry.context = Some(creationalContext.asInstanceOf[CreationalContext[Any]])
              entry.instance = Some(i)
              created.synchronized(created += entry)
              i
        }

  def get[T](contextual: Contextual[T]): Option[T] =
    Option(entries.get(contextual)).flatMap(_.instance).map(_.asInstanceOf[T])

  /** The instance of `contextual`, created with a creational context of its own when there is none yet: what a client
    * proxy's call looks up (7.2), without an allocation once the instance exists.
    */
  def instance[T](contextual: Contextual[T]): T =
    val entry    = entries.get(contextual)
    val existing = if entry == null then None else entry.instance
    existing match
      case Some(i) => i.asInstanceOf[T]
      case None    => get(contextual, CreationalContextImpl[T](Some(contextual)))

  def destroy(contextual: Contextual[?]): Unit =
    Option(entries.remove(contextual)).foreach { e =>
      created.synchronized(created -= e)
      destroyEntry(e)
    }

  /** Destroys every instance, the last created first. */
  def destroyAll(): Unit =
    val all = created.synchronized {
      val copy = created.toVector
      created.clear()
      copy
    }
    entries.clear()
    all.reverseIterator.foreach(destroyEntry)

  private def destroyEntry(e: Entry): Unit =
    e.synchronized {
      for i <- e.instance; c <- e.context do e.contextual.destroy(i, c)
      e.instance = None
    }

/** The context of `@Singleton` (7.1): one instance per bean and container, created on first use, destroyed at shutdown. */
private[runtime] final class SingletonContext extends AlterableContext:
  private val store = ContextStore()

  def scope: SymbolId                                                               = Sym.Singleton
  def isActive: Boolean                                                             = true
  def get[T](contextual: Contextual[T], creationalContext: CreationalContext[T]): T = store.get(contextual, creationalContext)
  def get[T](contextual: Contextual[T]): Option[T]                                  = store.get(contextual)
  def destroy(contextual: Contextual[?]): Unit                                      = store.destroy(contextual)
  def destroyAll(): Unit                                                            = store.destroyAll()

/** A built-in context whose store a client proxy reads directly (7.2): the instance of a bean in the active store,
  * created on first use; `ContextNotActiveException` when the context is not active.
  */
private[runtime] trait StoreContext:
  def instance(contextual: Contextual[Any]): Any

/** The built-in context of `@ApplicationScoped` (S §6.6.2, §26.1.1, 7.3): one store per container, active while the
  * container runs, firing `@Initialized`, `@BeforeDestroyed` and `@Destroyed`.
  */
private[runtime] final class ApplicationContext(rt: Runtime) extends AlterableContext, StoreContext:

  private val store                = ContextStore()
  @volatile private var activeFlag = false

  def scope: SymbolId = Sym.ApplicationScoped

  def isActive: Boolean = activeFlag

  private def requireActive(): Unit =
    if !activeFlag then throw new ContextNotActiveException("The application context (@ApplicationScoped) is not active")

  def get[T](contextual: Contextual[T], creationalContext: CreationalContext[T]): T =
    requireActive()
    store.get(contextual, creationalContext)

  def get[T](contextual: Contextual[T]): Option[T] =
    requireActive()
    store.get(contextual)

  def instance(contextual: Contextual[Any]): Any =
    requireActive()
    store.instance(contextual)

  def destroy(contextual: Contextual[?]): Unit =
    requireActive()
    store.destroy(contextual)

  /** Active without the `@Initialized` event: from `AfterDeploymentValidation` on, whose observers may use
    * application-scoped beans, the idiom of eager initialization (S §26.1.1: active during any method invocation; Weld's
    * application context is always active; 1.1, the stack's F-C4-13). [[activate]] fires the event once the container
    * starts.
    */
  def open(): Unit = activeFlag = true

  /** Destroys the instances and leaves the context inactive, without its events: a container that did not start, since
    * `AfterDeploymentValidation` found a problem (F-C4-13).
    */
  def close(): Unit =
    try store.destroyAll()
    finally activeFlag = false

  def activate(): Unit =
    activeFlag = true
    rt.fireContextLifecycle(Sym.Initialized, new Initialized(classOf[ApplicationScoped]), Sym.ApplicationScoped)

  def deactivate(): Unit =
    if activeFlag then
      try rt.fireContextLifecycle(Sym.BeforeDestroyed, new BeforeDestroyed(classOf[ApplicationScoped]), Sym.ApplicationScoped)
      finally
        try store.destroyAll()
        finally
          activeFlag = false
          rt.fireContextLifecycle(Sym.Destroyed, new Destroyed(classOf[ApplicationScoped]), Sym.ApplicationScoped)

/** What a thread-bound context has active on a thread: one request, or the state of one session (7.3, 7.5, 7.6). */
private[runtime] trait Activation:
  def store: ContextStore
  def isAlive: Boolean

/** One activation of `@RequestScoped` (7.3, 7.5): shared across threads when propagated, inactive as soon as the
  * request that created it ends (`alive = false`). It carries the session attached to the request (7.6,
  * `SessionContextController.attach`), which counts as running until the request ends.
  */
private[runtime] final class RequestStore extends Activation:
  val store                  = ContextStore()
  @volatile private var live = true
  def isAlive: Boolean       = live
  def markDestroyed(): Unit  = live = false

  @volatile private var attachedState: SessionStateImpl = null
  private var closed                                    = false // guarded by this: the request has ended

  /** The session attached to this request, while it is alive. */
  def attached: Option[SessionStateImpl] =
    val s = attachedState
    if s != null && s.isAlive then Some(s) else None

  /** Attaches `state`, which `enter` admits as a running request of its session; returns the session it replaces, which
    * the caller leaves, or `null`. Nothing changes when `state` is attached already.
    * @throws ContextNotActiveException once the request has ended
    */
  def attach(state: SessionStateImpl, enter: SessionStateImpl => Unit): SessionStateImpl = synchronized {
    if closed then throw new ContextNotActiveException("The request context (@RequestScoped) has ended")
    val previous = attachedState
    if previous eq state then null
    else
      enter(state)
      attachedState = state
      previous
  }

  /** Ends the attachment when the request ends; returns the session the caller leaves, or `null`. */
  def detach(): SessionStateImpl = synchronized {
    closed = true
    val s = attachedState
    attachedState = null
    s
  }

/** The internal per-thread context seam (7.5, ADR-C14; Q-C4, decided: `ThreadLocal` on the JVM), keyed by the
  * thread-bound contexts of the runtime (request and session).
  */
private[runtime] object ContextSeam:

  private val local: ThreadLocal[Map[AnyRef, Activation]] =
    new ThreadLocal[Map[AnyRef, Activation]]:
      override def initialValue(): Map[AnyRef, Activation] = Map.empty

  def get(ctx: AnyRef): Option[Activation] = local.get().get(ctx).filter(_.isAlive)

  def bind(ctx: AnyRef, activation: Activation): Unit = local.set(local.get().updated(ctx, activation))

  def unbind(ctx: AnyRef): Unit =
    val next = local.get() - ctx
    if next.isEmpty then local.remove() else local.set(next)

  /** Runs `body` with `activation` bound for `ctx` on the calling thread, then restores what was bound before. */
  def within[T](ctx: AnyRef, activation: Activation)(body: => T): T =
    val previous = local.get().get(ctx)
    bind(ctx, activation)
    try body
    finally
      previous match
        case Some(p) => bind(ctx, p)
        case None    => unbind(ctx)

  /** Whether `activation` is what is bound for `ctx` on the calling thread, alive or not. */
  def isBound(ctx: AnyRef, activation: Activation): Boolean = local.get().get(ctx).exists(_ eq activation)

  def snapshot(): Contexts.Snapshot = new Captured(local.get().filter(_._2.isAlive))

  /** The snapshot of no context (`Contexts.unbound`, 7.5). */
  val empty: Contexts.Snapshot = new Captured(Map.empty)

  private final class Captured(entries: Map[AnyRef, Activation]) extends Contexts.Snapshot:
    def run[T](body: => T): T =
      val previous = local.get()
      val live     = entries.filter(_._2.isAlive)
      if live.isEmpty then local.remove() else local.set(live)
      try body
      finally
        if previous.isEmpty then local.remove() else local.set(previous)

/** The built-in context of `@RequestScoped` (S §6.6.1, 7.3, 7.4): active per thread through [[ContextSeam]], with
  * lifecycle events on each activation and destruction.
  */
private[runtime] final class RequestContext(rt: Runtime) extends AlterableContext, StoreContext:

  def scope: SymbolId = Sym.RequestScoped

  private def activeStore: Option[Activation] = ContextSeam.get(this)

  private def requireStore(): Activation =
    activeStore.getOrElse(
      throw new ContextNotActiveException("No request context (@RequestScoped) is active on thread " + Thread.currentThread().getName)
    )

  def isActive: Boolean = activeStore.isDefined

  def isCurrent(store: RequestStore): Boolean = activeStore.exists(_ eq store)

  def get[T](contextual: Contextual[T], creationalContext: CreationalContext[T]): T =
    requireStore().store.get(contextual, creationalContext)

  def get[T](contextual: Contextual[T]): Option[T] =
    requireStore().store.get(contextual)

  def instance(contextual: Contextual[Any]): Any =
    requireStore().store.instance(contextual)

  def destroy(contextual: Contextual[?]): Unit =
    requireStore().store.destroy(contextual)

  def activateFresh(): RequestStore =
    val s = RequestStore()
    ContextSeam.bind(this, s)
    rt.fireContextLifecycle(Sym.Initialized, new Initialized(classOf[RequestScoped]), Sym.RequestScoped)
    s

  /** The request active on the calling thread, if any. */
  def currentStore: Option[RequestStore] = activeStore.collect { case r: RequestStore => r }

  def deactivateCurrent(): Unit =
    currentStore.foreach { s =>
      try rt.fireContextLifecycle(Sym.BeforeDestroyed, new BeforeDestroyed(classOf[RequestScoped]), Sym.RequestScoped)
      finally
        try s.store.destroyAll()
        finally
          s.markDestroyed()
          ContextSeam.unbind(this)
          val attached = s.detach()
          try rt.fireContextLifecycle(Sym.Destroyed, new Destroyed(classOf[RequestScoped]), Sym.RequestScoped)
          finally if attached != null then rt.sessionContext.detached(attached)
    }

/** Stateful `@Dependent` controller of the calling thread's request context (S §6.5.2.1, 7.4). */
private[runtime] final class RequestContextControllerImpl(rt: Runtime) extends RequestContextController:

  private var owned: Option[RequestStore] = None

  def activate(): Boolean =
    if rt.requestContext.isActive then false
    else
      owned = Some(rt.requestContext.activateFresh())
      true

  def deactivate(): Unit =
    if !rt.requestContext.isActive then
      throw new ContextNotActiveException("No request context (@RequestScoped) is active on thread " + Thread.currentThread().getName)
    owned match
      case Some(store) if rt.requestContext.isCurrent(store) =>
        owned = None
        rt.requestContext.deactivateCurrent()
      case _ => ()

/** The context state of one session (7.6): its store, the number of its running requests and whether it is invalidated.
  * Destroyed once: by `invalidate` when no request runs, else by the end of the last running request, or at shutdown.
  */
private[runtime] final class SessionStateImpl(val id: String, val owner: SessionContext) extends SessionState, Activation:
  val store                   = ContextStore()
  @volatile private var live  = true
  private var running         = 0     // guarded by this
  private var invalidated     = false // guarded by this
  private var claimed         = false // guarded by this: the destruction is taken by one caller

  def isAlive: Boolean = live

  /** Enters a request; `false` once the session is invalidated. */
  def enter(): Boolean = synchronized {
    if invalidated then false
    else
      running += 1
      true
  }

  /** Leaves a request; `true` if the caller must now destroy the session (the last request of an invalidated one). */
  def leave(): Boolean = synchronized {
    running -= 1
    claim(running == 0 && invalidated)
  }

  /** Invalidates the session; `true` if the caller must destroy it now (no request runs). */
  def invalidate(): Boolean = synchronized {
    if invalidated then false
    else
      invalidated = true
      claim(running == 0)
  }

  /** Invalidates the session whatever runs (shutdown); `true` if the caller must destroy it. */
  def invalidateNow(): Boolean = synchronized {
    invalidated = true
    claim(true)
  }

  private def claim(now: Boolean): Boolean =
    if now && !claimed then
      claimed = true
      true
    else false

  def markDestroyed(): Unit = live = false

  override def toString: String = "SessionState(" + id + ")"

/** The built-in context of `@SessionScoped` (7.6): active per thread through [[ContextSeam]] while the platform runs a
  * request of a session through [[SessionContextControllerImpl]], with lifecycle events whose payload is the session's
  * state; the sessions still alive are destroyed at shutdown. Where no session is bound on the thread, the session
  * attached to the active request is active.
  */
private[runtime] final class SessionContext(rt: Runtime) extends AlterableContext, StoreContext:

  private val sessions = ConcurrentHashMap.newKeySet[SessionStateImpl]()

  def scope: SymbolId = Sym.SessionScoped

  private def current: Option[Activation] =
    val bound = ContextSeam.get(this)
    if bound.isDefined then bound
    else
      rt.requestContext.currentStore match
        case Some(request) => request.attached
        case None          => None

  private def requireState(): Activation =
    current.getOrElse(
      throw new ContextNotActiveException("No session context (@SessionScoped) is active on thread " + Thread.currentThread().getName)
    )

  def isActive: Boolean = current.isDefined

  def get[T](contextual: Contextual[T], creationalContext: CreationalContext[T]): T =
    requireState().store.get(contextual, creationalContext)

  def get[T](contextual: Contextual[T]): Option[T] =
    requireState().store.get(contextual)

  def instance(contextual: Contextual[Any]): Any =
    requireState().store.instance(contextual)

  def destroy(contextual: Contextual[?]): Unit =
    requireState().store.destroy(contextual)

  def begin(id: String): SessionStateImpl =
    val state = SessionStateImpl(id, this)
    sessions.add(state)
    ContextSeam.within(this, state) {
      rt.fireContextLifecycle(Sym.Initialized, new Initialized(classOf[SessionScoped]), Sym.SessionScoped, state, Sym.SessionStateType)
    }
    state

  private def enterOrFail(state: SessionStateImpl): Unit =
    if !state.enter() then throw new IllegalStateException("The session " + state.id + " has been invalidated")

  def run[T](state: SessionStateImpl)(body: => T): T =
    enterOrFail(state)
    try ContextSeam.within(this, state)(body)
    finally leave(state)

  /** A request of `state` that runs until it leaves (XR-S2). */
  def enter(state: SessionStateImpl): SessionRequest =
    enterOrFail(state)
    SessionRequestImpl(state, this)

  /** Runs one turn of a request entered with [[enter]]. */
  def turn[T](state: SessionStateImpl)(body: => T): T = ContextSeam.within(this, state)(body)

  /** Ends a running request of `state`; destroys the session if it was the last request of an invalidated one. */
  def leave(state: SessionStateImpl): Unit =
    if state.leave() then destroyState(state)

  /** Attaches `state` to the request active on the calling thread (XR-S2) and binds it here. */
  def attach(state: SessionStateImpl): Unit =
    val request = rt.requestContext.currentStore.getOrElse(
      throw new ContextNotActiveException(
        "No request context (@RequestScoped) is active on thread " + Thread.currentThread().getName +
          ": a session is attached to the active request"
      )
    )
    val replaced = request.attach(state, enterOrFail)
    ContextSeam.bind(this, state)
    if replaced != null then leave(replaced)

  /** The request `state` was attached to has ended: unbinds it where `attach` bound it, then leaves. */
  def detached(state: SessionStateImpl): Unit =
    if ContextSeam.isBound(this, state) then ContextSeam.unbind(this)
    leave(state)

  def invalidate(state: SessionStateImpl): Unit =
    if state.invalidate() then destroyState(state)

  /** Destroys every session still alive, whatever runs (container shutdown). */
  def destroyAll(): Unit =
    sessions.toArray(Array.empty[SessionStateImpl]).foreach(s => if s.invalidateNow() then destroyState(s))

  private def destroyState(state: SessionStateImpl): Unit =
    try
      ContextSeam.within(this, state) {
        try rt.fireContextLifecycle(Sym.BeforeDestroyed, new BeforeDestroyed(classOf[SessionScoped]), Sym.SessionScoped, state, Sym.SessionStateType)
        finally state.store.destroyAll()
      }
    finally
      state.markDestroyed()
      sessions.remove(state)
      rt.fireContextLifecycle(Sym.Destroyed, new Destroyed(classOf[SessionScoped]), Sym.SessionScoped, state, Sym.SessionStateType)

/** The built-in `@Dependent` bean of the session context's SPI (7.6): stateless, a facade of the runtime's
  * [[SessionContext]].
  */
private[runtime] final class SessionContextControllerImpl(rt: Runtime) extends SessionContextController:

  private def own(session: SessionState): SessionStateImpl = session match
    case s: SessionStateImpl if s.owner eq rt.sessionContext => s
    case other => throw new IllegalStateException("The session state " + other + " belongs to another container")

  def begin(id: String): SessionState                  = rt.sessionContext.begin(id)
  def run[T](session: SessionState)(body: => T): T     = rt.sessionContext.run(own(session))(body)
  def enter(session: SessionState): SessionRequest     = rt.sessionContext.enter(own(session))
  def attach(session: SessionState): Unit              = rt.sessionContext.attach(own(session))
  def invalidate(session: SessionState): Unit          = rt.sessionContext.invalidate(own(session))

/** One request of a session that runs in several turns (7.6, XR-S2): it holds the session as running from `enter` until
  * `leave` and the end of the last turn running then, so that an invalidation waits for it.
  */
private[runtime] final class SessionRequestImpl(state: SessionStateImpl, owner: SessionContext) extends SessionRequest:
  private var turns    = 0     // guarded by this
  private var left     = false // guarded by this
  private var released = false // guarded by this

  def session: SessionState = state

  def run[T](body: => T): T =
    synchronized {
      if left then throw new IllegalStateException("This request of the session " + state.id + " has left")
      turns += 1
    }
    try owner.turn(state)(body)
    finally if endTurn() then owner.leave(state)

  def leave(): Unit = if markLeft() then owner.leave(state)

  private def endTurn(): Boolean = synchronized {
    turns -= 1
    releasable()
  }

  private def markLeft(): Boolean = synchronized {
    if left then false
    else
      left = true
      releasable()
  }

  private def releasable(): Boolean =
    if left && turns == 0 && !released then
      released = true
      true
    else false

  override def toString: String = "SessionRequest(" + state.id + ")"
