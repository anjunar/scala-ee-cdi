package com.anjunar.scalaee.cdi.tests

import scala.collection.mutable.ArrayBuffer
import scala.concurrent.{ExecutionContext, Future}

import com.anjunar.scalaee.cdi.context.{Contexts, RequestContextController, RequestScoped, SessionScoped}
import com.anjunar.scalaee.cdi.spi.{CDI, Contextual, CreationalContext}
import com.anjunar.scalaee.cdi.tests.ConformanceSuite.{attempt, check, deploy}
import com.anjunar.scalaee.cdi.tests.conformance.*
import com.anjunar.scalaee.reflection.Reflection

/** The Scala.js counterparts of the checks that need a second thread on the JVM and Scala Native (7.5, 7.6; phase C6
  * M2). Scala.js has one thread: a task given to an `ExecutionContext` runs later on that thread, when the event loop
  * reaches it, and sees the request and session bound there when it runs (13.3: one active request context at a time).
  * [[Later]] is such an executor whose tasks the checks run at a chosen point, the event loop's order made explicit, so
  * that the outcome is known in place. Requests and sessions bound by the container behave as on the JVM; what differs
  * is only that no task runs on another thread. The checks of a session give the JVM's lines; those of a request show
  * that a plain later task sees the request that is active when it runs.
  */
private[tests] object ThreadChecks:

  /** An executor whose tasks run, in their order, when [[runAll]] is called: the later tasks of the event loop. */
  private final class Later extends ExecutionContext:
    private val queue                         = ArrayBuffer.empty[Runnable]
    def execute(runnable: Runnable): Unit     = queue += runnable
    def reportFailure(cause: Throwable): Unit = cause.printStackTrace()
    def runAll(): Unit                        = while queue.nonEmpty do queue.remove(0).run()

  private def value[T](f: Future[T]): Any = f.value.fold("not run")(_.fold(e => e.getClass.getSimpleName, identity))

  /** Contexts.snapshot and Contexts.propagating carry the active request into later tasks; a plain task sees it too. */
  def requestAcrossTasks(): Unit =
    deploy("ControllerClient")() { c =>
      val reqScope = Reflection.typeOf[RequestScoped].classSymbol.get
      val later    = Later()
      val propEc   = Contexts.propagating(later)
      val ctrl     = c.select[RequestContextController].get

      val entry = new Contextual[String]:
        def create(cc: CreationalContext[String]): String              = "shared-req"
        def destroy(instance: String, cc: CreationalContext[String]): Unit = ()

      def shared(): String = c.beanManager.getContext(reqScope).get(entry).getOrElse("-")

      val _       = ctrl.activate()
      val onMain  = c.beanManager.getContext(reqScope).get(entry, c.beanManager.createCreationalContext(Some(entry)))
      val plain   = Future(shared())(using later)
      val prop    = Future(shared())(using propEc)
      val snap    = Contexts.snapshot()
      val viaSnap = Future(snap.run(shared()))(using later)
      later.runAll() // while the request is active
      ctrl.deactivate()
      val cleaned = Future(attempt(c.beanManager.getContext(reqScope)))(using later)
      val stale   = Future(snap.run(attempt(c.beanManager.getContext(reqScope))))(using later)
      later.runAll()

      check(
        "7.5, ADR-C14",
        "on one thread (Scala.js) a later task sees the active request; Contexts.snapshot and Contexts.propagating carry it and fail once ended",
        (onMain, value(plain), value(prop), value(viaSnap), value(cleaned), value(stale)),
        ("shared-req", "shared-req", "shared-req", "shared-req", "ContextNotActiveException", "ContextNotActiveException")
      )
    }

  /** A @RequestScoped client proxy in later tasks, while the request is active and after it ended. */
  def clientProxyInFuture(): Unit =
    FinalGreeter.serials.set(0)
    deploy("FinalGreeter")() { c =>
      val greeter = c.select[Greeter].get
      val later   = Later()
      val ctrl    = c.select[RequestContextController].get
      val _       = ctrl.activate()
      val onMain  = greeter.greet("m")
      val viaProp = Future(greeter.greet("p"))(using Contexts.propagating(later))
      val plain   = Future(attempt(greeter.greet("q")))(using later)
      later.runAll() // while the request is active
      ctrl.deactivate()
      val ended = Future(attempt(greeter.greet("r")))(using later)
      later.runAll()
      check(
        "7.5, §6.5.3",
        "a @RequestScoped client proxy in a later task on one thread (Scala.js): the active request's instance, ContextNotActiveException once it ended",
        (onMain, value(viaProp), value(plain), value(ended)),
        ("hello m from #1", "hello p from #1", "hello q from #1", "ContextNotActiveException")
      )
    }

  /** Two requests of one session that overlap: on one thread, request 1 runs within request 2. */
  def concurrentSessionRequests(): Unit =
    deploy("SessionCart", "SessionLifecycleRecorder", "WebStandIn")() { c =>
      val web                = c.select[WebStandIn].get
      val s                  = web.sessions.begin("D")
      var aliveBetween       = false
      var seen: Seq[String]  = Nil
      web.sessions.run(s) {
        web.sessions.run(s) {
          web.cart.add("m")
          web.sessions.invalidate(s)
          Log.add("request 1 of D ends")
        }
        aliveBetween = s.isAlive
        web.cart.add("t")
        seen = web.cart.items
        Log.add("request 2 of D ends")
      }
      check(
        "P §13.4.3.2, 7.6",
        "concurrent requests of one session share its instances; the destruction waits for the last of them",
        (aliveBetween, seen, s.isAlive, Log.take()),
        (
          true,
          Vector("m", "t"),
          false,
          Vector(
            "Initialized(Session D):true",
            "request 1 of D ends",
            "request 2 of D ends",
            "BeforeDestroyed(Session D):true",
            "cart#4 destroyed with [m,t]",
            "Destroyed(Session D):false"
          )
        )
      )
    }

  /** Contexts.propagating carries the active session into a later task, which runs after the session's request. */
  def sessionInFuture(): Unit =
    deploy("SessionCart", "SessionLifecycleRecorder", "WebStandIn")() { c =>
      val reqScope     = Reflection.typeOf[RequestScoped].classSymbol.get
      val sessionScope = Reflection.typeOf[SessionScoped].classSymbol.get
      val later        = Later()
      val propEc       = Contexts.propagating(later)
      val web          = c.select[WebStandIn].get
      val s            = web.sessions.begin("E")
      val (prop, unprop, both, withReq) = web.sessions.run(s) {
        web.cart.add("e")
        val prop    = Future(web.cart.items)(using propEc)
        val unprop  = Future(attempt(web.cart.items))(using later)
        val _       = web.requests.activate()
        val both    = (c.beanManager.getContext(reqScope).isActive, c.beanManager.getContext(sessionScope).isActive)
        val withReq = Future(web.cart.items)(using propEc)
        web.requests.deactivate()
        (prop, unprop, both, withReq)
      }
      later.runAll() // after the request of the session: the session is no longer bound
      web.sessions.invalidate(s)
      val _ = Log.take()
      check(
        "7.5, 7.6",
        "Contexts.propagating carries the active session into a Future, with a request context or without",
        (value(prop), value(unprop), both, value(withReq)),
        (Vector("e"), "ContextNotActiveException", (true, true), Vector("e"))
      )
    }

  /** CDI.current per container (11.5, A-C3 of the Anjunar stack plan, 1.1). On one thread (Scala.js) a container started
    * later is the thread's own: the counterpart of the JVM's check with a container started on another thread.
    */
  def containersPerThread(): Unit =
    deploy("Kept")() { _ =>
      deploy("Kept")() { later =>
        check("§11.3.1, 11.5", "on one thread (Scala.js) CDI.current is the container the thread started last",
          CDI.current.beanManager eq later.beanManager, true)
      }
    }
