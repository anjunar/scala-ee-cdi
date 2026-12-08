package com.anjunar.scalaee.cdi.tests

import java.util.concurrent.{CountDownLatch, Executors, TimeUnit}

import scala.concurrent.{Await, ExecutionContext, Future}
import scala.concurrent.duration.*

import com.anjunar.scalaee.cdi.context.{Contexts, RequestContextController, RequestScoped, SessionScoped}
import com.anjunar.scalaee.cdi.spi.{CDI, Contextual, CreationalContext}
import com.anjunar.scalaee.cdi.tests.ConformanceSuite.{attempt, check, deploy}
import com.anjunar.scalaee.cdi.tests.conformance.*
import com.anjunar.scalaee.reflection.Reflection

/** The checks of the conformance suite that need a second thread (7.5, 7.6), on the JVM, in a native image and on Scala
  * Native, which have threads (phase C6 M2; src/main/scalathreads, a source directory of those rows). Scala.js has its
  * single-threaded counterparts in src/main/scalajs.
  */
private[tests] object ThreadChecks:

  /** Contexts.snapshot and Contexts.propagating carry the active request to another thread. */
  def requestAcrossTasks(): Unit =
    deploy("ControllerClient")() { c =>
      val reqScope = Reflection.typeOf[RequestScoped].classSymbol.get
      val pool     = Executors.newSingleThreadExecutor()
      try
        val plainEc = ExecutionContext.fromExecutorService(pool)
        val propEc  = Contexts.propagating(plainEc)
        val ctrl    = c.select[RequestContextController].get

        val entry = new Contextual[String]:
          def create(cc: CreationalContext[String]): String              = "shared-req"
          def destroy(instance: String, cc: CreationalContext[String]): Unit = ()

        val _       = ctrl.activate()
        val onMain  = c.beanManager.getContext(reqScope).get(entry, c.beanManager.createCreationalContext(Some(entry)))
        val unprop  = Await.result(Future(attempt(c.beanManager.getContext(reqScope)))(using plainEc), 10.seconds)
        val prop    = Await.result(Future(c.beanManager.getContext(reqScope).get(entry).getOrElse("-"))(using propEc), 10.seconds)
        val snap    = Contexts.snapshot()
        val viaSnap = Await.result(Future(snap.run(c.beanManager.getContext(reqScope).get(entry).getOrElse("-")))(using plainEc), 10.seconds)
        val cleaned = Await.result(Future(attempt(c.beanManager.getContext(reqScope)))(using plainEc), 10.seconds)
        ctrl.deactivate()
        val stale   = Await.result(Future(snap.run(attempt(c.beanManager.getContext(reqScope))))(using plainEc), 10.seconds)

        check(
          "7.5, ADR-C14",
          "Contexts.snapshot and Contexts.propagating share the active request across threads and fail once ended",
          (onMain, unprop, prop, viaSnap, cleaned, stale),
          ("shared-req", "ContextNotActiveException", "shared-req", "shared-req", "ContextNotActiveException", "ContextNotActiveException")
        )
      finally pool.shutdown()
    }

  /** A @RequestScoped client proxy in a Future on another thread. */
  def clientProxyInFuture(): Unit =
    FinalGreeter.serials.set(0)
    deploy("FinalGreeter")() { c =>
      val greeter = c.select[Greeter].get
      val pool    = Executors.newSingleThreadExecutor()
      try
        val plainEc = ExecutionContext.fromExecutorService(pool)
        val ctrl    = c.select[RequestContextController].get
        val _       = ctrl.activate()
        val onMain  = greeter.greet("m")
        val viaProp = Await.result(Future(greeter.greet("p"))(using Contexts.propagating(plainEc)), 10.seconds)
        val plain   = Await.result(Future(attempt(greeter.greet("q")))(using plainEc), 10.seconds)
        ctrl.deactivate()
        check(
          "7.5, §6.5.3",
          "a @RequestScoped client proxy in a Future: the caller's instance with Contexts.propagating, ContextNotActiveException without",
          (onMain, viaProp, plain),
          ("hello m from #1", "hello p from #1", "ContextNotActiveException")
        )
      finally pool.shutdown()
    }

  /** Two requests of one session on two threads at once. */
  def concurrentSessionRequests(): Unit =
    deploy("SessionCart", "SessionLifecycleRecorder", "WebStandIn")() { c =>
      val web     = c.select[WebStandIn].get
      val s       = web.sessions.begin("D")
      val started = new CountDownLatch(1)
      val release = new CountDownLatch(1)
      @volatile var seen: Seq[String] = Nil
      val second = new Thread(
        () =>
          web.sessions.run(s) {
            started.countDown()
            release.await()
            web.cart.add("t")
            seen = web.cart.items
            Log.add("request 2 of D ends")
          },
        "session-d-request-2"
      )
      second.start()
      started.await()
      web.sessions.run(s) {
        web.cart.add("m")
        web.sessions.invalidate(s)
        Log.add("request 1 of D ends")
      }
      val aliveBetween = s.isAlive
      release.countDown()
      second.join()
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

  /** Contexts.propagating carries the active session into a Future on another thread. */
  def sessionInFuture(): Unit =
    deploy("SessionCart", "SessionLifecycleRecorder", "WebStandIn")() { c =>
      val reqScope     = Reflection.typeOf[RequestScoped].classSymbol.get
      val sessionScope = Reflection.typeOf[SessionScoped].classSymbol.get
      val pool         = Executors.newSingleThreadExecutor()
      try
        val plainEc = ExecutionContext.fromExecutorService(pool)
        val propEc  = Contexts.propagating(plainEc)
        val web     = c.select[WebStandIn].get
        val s       = web.sessions.begin("E")
        val observed = web.sessions.run(s) {
          web.cart.add("e")
          val prop    = Await.result(Future(web.cart.items)(using propEc), 10.seconds)
          val unprop  = Await.result(Future(attempt(web.cart.items))(using plainEc), 10.seconds)
          val _       = web.requests.activate()
          val both    = (c.beanManager.getContext(reqScope).isActive, c.beanManager.getContext(sessionScope).isActive)
          val withReq = Await.result(Future(web.cart.items)(using propEc), 10.seconds)
          web.requests.deactivate()
          (prop, unprop, both, withReq)
        }
        web.sessions.invalidate(s)
        val _ = Log.take()
        check(
          "7.5, 7.6",
          "Contexts.propagating carries the active session into a Future, with a request context or without",
          observed,
          (Vector("e"), "ContextNotActiveException", (true, true), Vector("e"))
        )
      finally pool.shutdown()
    }

  /** CDI.current per container (11.5, A-C3 of the Anjunar stack plan, 1.1): a container another thread started, and
    * which is still running, is that thread's; this thread's is the one it started, though it started earlier.
    */
  def containersPerThread(): Unit =
    deploy("Kept")() { mine =>
      val pool    = Executors.newSingleThreadExecutor()
      val started = new CountDownLatch(1)
      val release = new CountDownLatch(1)
      try
        val theirs = Future {
          deploy("Kept")() { other =>
            val own = CDI.current.beanManager eq other.beanManager
            started.countDown()
            val _ = release.await(10, TimeUnit.SECONDS)
            own
          }
        }(using ExecutionContext.fromExecutorService(pool))
        val _ = started.await(10, TimeUnit.SECONDS)
        val onMine = CDI.current.beanManager eq mine.beanManager
        release.countDown()
        val onTheirs = Await.result(theirs, 10.seconds)
        check("§11.3.1, 11.5", "with a container started on another thread, each thread's CDI.current is the container it started",
          (onMine, onTheirs), (true, true))
      finally pool.shutdown()
    }
