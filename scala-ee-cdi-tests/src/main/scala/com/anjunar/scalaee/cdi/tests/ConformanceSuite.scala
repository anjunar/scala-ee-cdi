package com.anjunar.scalaee.cdi.tests

import scala.collection.mutable.ArrayBuffer
import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.util.{Success, Try}

import com.anjunar.scalaee.cdi.context.{
  ActivateRequestContext,
  ApplicationScoped,
  Contexts,
  RequestContextController,
  RequestScoped,
  SessionContextController,
  SessionScoped,
  SessionState
}
import com.anjunar.scalaee.cdi.inject.{AmbiguousResolutionException, Inject, Named, Qualifiers, Singleton, UnsatisfiedResolutionException}
import com.anjunar.scalaee.cdi.runtime.{Level, Validation}
import com.anjunar.scalaee.cdi.se.{SeContainer, SeContainerInitializer}
import com.anjunar.scalaee.cdi.spi.{AlterableContext, Bean, CDI, ClientProxy, Contextual, CreationalContext, Extension, InterceptionType, Unmanaged}
import com.anjunar.scalaee.cdi.tests.conformance.*
import com.anjunar.scalaee.reflection.{ClassDescriptor, Reflection}

/** The conformance suite (architecture document 18.3, 18.4 M1), organised by section of CDI 4.1 ("S §x"), for what AP0
  * and phase C1 build: pseudo-scoped beans, producers, disposers, injection, lifecycle, programmatic lookup, events,
  * portable extensions and the SE container. Every case bootstraps its own deployment with discovery disabled. One line
  * per check: `S <section> ok|FAIL <rule>: <observed>`.
  */
object ConformanceSuite:

  private val Package = "com.anjunar.scalaee.cdi.tests.conformance."

  private def descriptor(simpleName: String): ClassDescriptor[?] =
    Reflection.registry.find(Package + simpleName).getOrElse(throw new IllegalStateException("not described: " + simpleName))

  private def container(classes: Seq[String], extensions: Seq[Extension]): SeContainer =
    Log.take()
    SeContainerInitializer().disableDiscovery().addBeanClasses(classes.map(descriptor)*).addExtensions(extensions*).initialize()

  private[tests] def deploy[A](classes: String*)(extensions: Extension*)(body: SeContainer => A): A =
    val c = container(classes, extensions)
    try body(c)
    finally c.close()

  // Phase C6 M2 (18.9): the results in segments, so that a group of checks that completes in a future (an asynchronous
  // event, a task on another executor) keeps its place in the output. On the JVM and Scala Native it runs at once and
  // is waited for; on Scala.js, which cannot block, after the synchronous checks, one group after the other
  // (TestPlatform.later, TestPlatform.drain).
  private val segments = ArrayBuffer.empty[ArrayBuffer[(Boolean, String)]]
  private var current  = ArrayBuffer.empty[(Boolean, String)]

  private[tests] def check(section: String, rule: String, observed: Any, expected: Any): Unit =
    val ok = observed == expected
    current += ((ok, "S " + section + " " + (if ok then "ok" else "FAIL") + " " + rule + ": " + observed +
      (if ok then "" else " (expected " + expected + ")")))

  // () is rendered as on the JVM: on Scala.js String.valueOf(()) is "undefined", as () is JavaScript's undefined there.
  private[tests] def attempt(body: => Any): String =
    Try(body).fold(e => e.getClass.getSimpleName, { case () => "()"; case v => String.valueOf(v) })

  /** An execution context that keeps its tasks until `runAll`, on the calling thread: the same order on every platform. */
  private final class Queue extends ExecutionContext:
    private val tasks                         = ArrayBuffer.empty[Runnable]
    def execute(runnable: Runnable): Unit     = tasks += runnable
    def reportFailure(cause: Throwable): Unit = cause.printStackTrace()
    def runAll(): Unit                        = while tasks.nonEmpty do tasks.remove(0).run()

  /** A deployment whose checks complete in a future, at its place in the output; the container closes when it has. */
  private[tests] def laterIn(classes: String*)(extensions: Extension*)(body: SeContainer => Future[Unit]): Unit =
    val segment = ArrayBuffer.empty[(Boolean, String)]
    val rest    = ArrayBuffer.empty[(Boolean, String)]
    segments += segment
    segments += rest
    current = rest
    TestPlatform.later { () =>
      current = segment
      val c = container(classes, extensions)
      TestPlatform
        .settle(Try(body(c)).fold(Future.failed, identity))
        .transform { r =>
          c.close()
          r.failed.foreach(e => segment += ((false, "S later FAIL " + classes.mkString(",") + ": " + e)))
          current = rest
          Success(())
        }(using ExecutionContext.parasitic)
    }

  def run(): Future[Seq[(Boolean, String)]] =
    segments.clear()
    current = ArrayBuffer.empty
    segments += current

    deploy("JpaUsers")() { c =>
      val b = c.beanManager.getBeans(Reflection.typeOf[JpaUsers]).head
      check("§2.2.1", "bean types of a case class: its class, supertypes with arguments, AnyRef and Any, no markers",
        b.types.map(_.show).toSeq.sorted.mkString(","), "Any,JpaUsers,Object,Repository[String],UserRepository")
    }

    deploy("NeedsBoxedInt", "Numbers")() { c =>
      check("§2.2.1", "a primitive producer satisfies its box", c.select[NeedsBoxedInt].get.value.intValue, 42)
    }

    deploy("LoudSpeaker")() { c =>
      check("§2.2.2", "@Typed keeps the listed type", c.select[Speaker].isResolvable, true)
      check("§2.2.2", "@Typed removes the others", c.select[Loud].isUnsatisfied, true)
    }

    deploy("EuWarehouse", "UsWarehouse")() { c =>
      check("§5.2.6", "qualifier members compared, @Nonbinding ignored", attempt(c.select[Warehouse].select(Region("eu", "x")).get.code), "eu")
      check("§5.2.6", "another member value", attempt(c.select[Warehouse].select(Region("us")).get.code), "us")
      check("§5.2.6", "no bean with that member value", c.select[Warehouse].select(Region("asia")).isUnsatisfied, true)
      check("§2.3.1", "qualified beans have no @Default", c.select[Warehouse].isUnsatisfied, true)
      check("§2.3.1", "every bean has @Any", c.select[Warehouse].select(Qualifiers.Any()).iterator.size, 2)
    }

    deploy("NamedByDefault", "NamedExplicitly")() { c =>
      check("§3.9", "default name of a managed bean", c.beanManager.getBeans("namedByDefault").size, 1)
      check("§3.9", "explicit name", c.beanManager.getBeans("explicit").size, 1)
      check("§2.3.1", "a bean with only @Named has @Default", c.select[NamedByDefault].isResolvable, true)
    }

    deploy("StandardGateway", "LowGateway", "HighGateway", "DisabledGateway")() { c =>
      check("§5.2.2", "the alternative with the highest priority wins", attempt(c.select[Gateway].get.name), "high")
      check("§5.1.2", "an alternative without priority is not available", c.select[Gateway].iterator.map(_.name).toSeq.sorted.mkString(","),
        "high,low,standard")
    }

    deploy("StandardGateway", "DisabledGateway")() { c =>
      check("§5.1.2", "a disabled alternative does not compete", attempt(c.select[Gateway].get.name), "standard")
    }

    deploy("StereotypedService", "MockGateway", "StandardGateway")() { c =>
      val service = c.beanManager.getBeans(Reflection.typeOf[StereotypedService]).head
      check("§2.8.1", "the stereotype's scope", service.scope.simpleName, "Singleton")
      check("§2.8.1", "the stereotype's empty @Named gives the default name", service.name, Some("stereotypedService"))
      check("§2.8.1", "the stereotype's @Alternative @Priority", attempt(c.select[Gateway].get.name), "mock")
    }

    deploy("Car", "Engine", "Labels")() { c =>
      c.select[Car].get
      check("§3.1.1", "a secondary @Inject constructor is the bean constructor", Log.take().filterNot(_ == "Engine created"),
        Vector("secondary constructor label"))
    }

    deploy("Derived", "Engine")() { c =>
      c.select[Derived].get
      check("§5.5.2", "fields, then initializers, superclass first; @PostConstruct last, superclass first; an override without the annotation is no callback",
        Log.take().filterNot(_ == "Engine created"),
        Vector("Base.init after field=true", "Derived.init after field=true", "Base.postConstruct", "Derived.postConstruct"))
    }

    deploy("InheritsNothing", "InheritsPooled")() { c =>
      check("§4.1", "@Singleton (no @Inherited) is not inherited", c.beanManager.getBeans(Reflection.typeOf[InheritsNothing]).head.scope.simpleName,
        "Dependent")
      check("§4.1", "a scope with @Inherited is inherited from the superclass",
        c.beanManager.getBeans(Reflection.typeOf[InheritsPooled]).head.scope.simpleName, "Pooled")
    }

    deploy("UsesResource", "ResourceFactory")() { c =>
      val user = c.select[UsesResource].get
      check("§6.4.2", "the @Dependent receiver of a producer is destroyed after the call", Log.take(),
        Vector("factory created", "factory destroyed"))
      c.destroy(user)
      check("§3.4", "destroying the user destroys its dependent product through the disposer, with a new receiver", Log.take(),
        Vector("user destroyed", "factory created", "disposed resource 1", "factory destroyed"))
    }

    deploy("HasLogger", "Logger")() { c =>
      val owner = c.select[HasLogger].get
      check("§5.5.7", "InjectionPoint of a dependent bean: member, bean, type", owner.logger.where, "<init> in HasLogger type=Logger")
      check("§5.5.7", "InjectionPoint without an injection point: no member, no bean", c.select[Logger].get.where, "- in - type=Logger")
      c.destroy(owner)
      check("§6.4.2", "dependents are destroyed after their parent's @PreDestroy", Log.take().filter(l => l.startsWith("owner") || l.contains("<init>")),
        Vector("owner destroyed", "logger destroyed: <init> in HasLogger type=Logger"))
    }

    deploy("UsesTransient", "Temporary")() { c =>
      c.select[UsesTransient].get
      check("§6.4.2", "@TransientReference: destroyed when the constructor returns", Log.take(),
        Vector("constructed with transient", "transient destroyed"))
    }

    deploy("Lookups", "StandardGateway", "LowGateway", "Engine")() { c =>
      val l = c.select[Lookups].get
      check("§5.6.1", "Instance.get applies alternatives", l.gateways.get.name, "low")
      check("§5.6.1", "Instance iterates every available bean", l.gateways.iterator.size, 2)
      check("§5.6.1", "select narrows the type", attempt(l.gateways.select[StandardGateway].get.name), "standard")
      check("§5.6.1", "an unsatisfied select", Try(l.gateways.select(Named("none")).get).failed.toOption.map(_.getClass.getSimpleName),
        Some(classOf[UnsatisfiedResolutionException].getSimpleName))
      check("§5.6.1", "handles are lazy", { Log.take(); val h = l.gateways.handles.toSeq; (h.size, Log.take().size) }, (2, 0))
      check("§5.6", "Provider.get creates a dependent instance", { l.provider.get; Log.take() }, Vector("Engine created"))
    }

    laterIn("Observers", "Fires")() { c =>
      val fires = c.select[Fires].get
      fires.event.fire(Placed(1))
      check("§9.5.2", "observers by priority, then by method; @Default only for unqualified events; EventMetadata", Log.take(),
        Vector("priority 1: 1", "@Default: 1", "supertype: Placed(1)", "metadata qualifiers=Any,Default"))
      fires.event.select(Important()).fire(Placed(2))
      check("§9.3", "a qualified event reaches observers of a subset of its qualifiers", Log.take(),
        Vector("priority 1: 2", "supertype: Placed(2)", "@Important: 2", "metadata qualifiers=Any,Important"))
      fires.event.fireAsync(Placed(3)).map { _ =>
        check("§9.5.1", "an asynchronous observer", Log.take(), Vector("async: 3"))
      }(using ExecutionContext.parasitic)
    }

    deploy("ConditionalReceiver", "Fires")() { c =>
      val fires = c.select[Fires].get
      fires.event.fire(Placed(1))
      check("§9.4.4", "a conditional observer without an instance is not notified", Log.take(), Vector.empty)
      c.select[ConditionalReceiver].get
      fires.event.fire(Placed(2))
      check("§9.4.4", "and is notified once its instance exists", Log.take(), Vector("conditional receiver created", "conditional: 2"))
    }

    // A-C3 of the Anjunar stack plan (1.1): 1.0 threw ContextNotActiveException to the caller of fire.
    deploy("RequestObserver", "ConditionalRequestObserver", "Fires")() { c =>
      val fires   = c.select[Fires].get
      val outside = attempt(fires.event.fire(Placed(1)))
      val notCalled = Log.take()
      val ctrl    = c.select[RequestContextController].get
      val _       = ctrl.activate()
      val inside =
        try
          fires.event.fire(Placed(2))
          Log.take()
        finally ctrl.deactivate()
      check("§9.5", "an observer method of a bean whose scope is not active is not called, a conditional one neither",
        (outside, notCalled), ("()", Vector.empty))
      check("§9.5", "and is called once the scope is active, a conditional one only for an existing instance", inside,
        Vector("request observer: 2"))
    }

    // Transactional observers through TransactionServices (8.4, ADR-C10; 1.1).
    deploy("TxObservers", "PaidFires")() { c =>
      c.select[PaidFires].get.event.fire(Paid(1))
      check("§9.4.5", "without TransactionServices every transactional observer is notified at once, by priority", Log.take(),
        Vector("before completion: 1", "after success: 1", "after failure: 1", "after completion: 1", "in progress: 1"))
    }

    val txPhases = TxPhases()
    deploy("TxObservers", "PaidFires", "Transactions")(txPhases) { c =>
      check("§11.5.12, §23.1.3", "ProcessObserverMethod reports each observer's phase, a synthetic one's as configured",
        txPhases.seen.sorted.mkString(","), "AfterCompletion,AfterFailure,AfterSuccess,AfterSuccess,AfterSuccess,BeforeCompletion,InProgress")
      val paid = c.select[PaidFires].get.event
      val tx   = c.select[Transactions].get
      paid.fire(Paid(2))
      check("§9.4.5", "no active transaction: every observer at once, by priority", Log.take(),
        Vector("before completion: 2", "after success: 2", "synthetic after success: 2", "after failure: 2", "after completion: 2", "in progress: 2"))
      tx.begin()
      paid.fire(Paid(3))
      check("§9.4.5", "an active transaction: each transactional observer registered by priority, the others notified", Log.take(),
        Vector("registered BeforeCompletion", "registered AfterSuccess", "registered AfterSuccess", "registered AfterSuccess",
          "registered AfterFailure", "registered AfterCompletion", "in progress: 3"))
      tx.commit()
      check("§9.4.5", "a commit: BeforeCompletion, then AfterSuccess and AfterCompletion", Log.take(),
        Vector("before completion: 3", "after success: 3", "synthetic after success: 3", "after completion: 3"))
      tx.begin()
      paid.fire(Paid(4))
      Log.take()
      tx.rollback()
      check("§9.4.5", "a rollback: AfterFailure and AfterCompletion", Log.take(), Vector("after failure: 4", "after completion: 4"))
      tx.begin()
      paid.fire(Paid(5, fail = true))
      Log.take()
      check("§9.5", "a transactional observer's failure is caught: the commit completes, the other observers are notified",
        (attempt(tx.commit()), Log.take()),
        ("()", Vector("before completion: 5", "after success: 5", "synthetic after success: 5", "after completion: 5")))
      check("§9.4.5, 8.2", "without a transaction it is notified at once, and its failure propagates as any observer's",
        attempt(paid.fire(Paid(6, fail = true))), "IllegalStateException")
      Log.take()
    }

    deploy("TxRequestObserver", "PaidFires", "Transactions")() { c =>
      val tx = c.select[Transactions].get
      tx.begin()
      c.select[PaidFires].get.event.fire(Paid(7))
      tx.commit()
      check("§9.4.5", "a deferred notification runs in a request context, activated for it if none is active", Log.take(),
        Vector("registered AfterSuccess", "request-scoped after success: 7"))
    }

    deploy("LifecycleTarget", "LifecycleInterceptor", "Engine")() { c =>
      val t = c.select[LifecycleTarget].get
      check("Interceptors 2.2 §2.4, §2.6", "@AroundConstruct around the constructor, then @PostConstruct of the interceptor before the target's",
        Log.take().filterNot(_ == "Engine created"),
        Vector("around construct: target before=false, constructor=true", "target constructed", "around construct: target after=true",
          "interceptor @PostConstruct, member=init", "target @PostConstruct"))
      c.destroy(t)
      check("Interceptors 2.2 §2.6", "@PreDestroy of the interceptor before the target's", Log.take(),
        Vector("interceptor @PreDestroy", "target @PreDestroy"))
    }

    deploy("InvokedObserver", "FirstInvoke", "SecondInvoke")() { c =>
      c.beanManager.getEvent.select[String].fire("abc")
      check("§7.2, Interceptors 2.2 §5", "an observer call is intercepted: interceptors by priority, shared contextData, proceedWith",
        Log.take(), Vector("first around on(1 argument(s)), bindings=Invoked", "second around on, contextData=first", "observed ABC"))
    }

    deploy("InvokedFactory", "FirstInvoke", "SecondInvoke", "Engine")() { c =>
      val leases = c.select[Lease]
      val lease  = leases.get
      check("§7.2", "a producer method call is intercepted (class-level binding of an object)", Log.take().filterNot(_ == "Engine created"),
        Vector("first around make(1 argument(s)), bindings=Invoked", "second around make, contextData=first"))
      leases.destroy(lease)
      check("§7.2", "a disposer method call is intercepted", Log.take(),
        Vector("first around dispose(1 argument(s)), bindings=Invoked", "second around dispose, contextData=first", "disposed 2"))
    }

    deploy("AuditedFactory", "AuditInvoke", "Engine")() { c =>
      val made = c.select[String].select(Named("audited")).get
      check("§9.5", "a method-level binding with a @Nonbinding member", (made, Log.take().filterNot(_ == "Engine created")),
        ("made", Vector("audit around make")))
    }

    val recorder = Recorder()
    deploy("Vetoed", "Kept", "ShutdownWatcher")(recorder) { c =>
      check("§11.5", "lifecycle events in the order of S §24.2", recorder.seen.toVector,
        Vector("BeforeBeanDiscovery", "ProcessAnnotatedType Kept", "ProcessAnnotatedType ShutdownWatcher", "ProcessAnnotatedType Vetoed",
          "AfterTypeDiscovery", "ProcessBean Kept", "ProcessBean ShutdownWatcher", "AfterBeanDiscovery", "ProcessBean Recorder",
          "AfterDeploymentValidation"))
      check("§11.5.6", "a vetoed type is no bean", c.beanManager.getBeans(Reflection.typeOf[Vetoed]).isEmpty, true)
      check("§11.5.3", "a synthetic bean", attempt(c.select[String].select(Named("synthetic")).get), "made by an extension")
      check("§11.3.1", "getExtension returns the instance given", c.beanManager.getExtension[Recorder] eq recorder, true)
      check("§11.3.1", "CDI.current is the running container", CDI.current.beanManager eq c.beanManager, true)
      c.select[ShutdownWatcher].get
      Log.take()
    }
    check("§9.6.2, §11.5.5", "Shutdown, then the contexts, then BeforeShutdown", Log.take(),
      Vector("Shutdown event", "singleton destroyed", "BeforeShutdown"))

    // 11.5, A-C3 of the Anjunar stack plan (1.1): CDI.current per container where several run at once.
    deploy("Kept")() { first =>
      deploy("Kept")() { second =>
        val startedLast = CDI.current.beanManager eq second.beanManager
        val ctrl        = first.select[RequestContextController].get
        val _           = ctrl.activate()
        val inRequest =
          try CDI.current.beanManager eq first.beanManager
          finally ctrl.deactivate()
        check("§11.3.1, 11.5", "with two containers running, CDI.current is the one whose request is active on the thread, " +
          "else the one the thread started last", (inRequest, startedLast), (true, true))
      }
      check("§11.3.1, 11.5", "and the one still running once the other is closed", CDI.current.beanManager eq first.beanManager, true)
    }
    ThreadChecks.containersPerThread()

    val phases = Phases()
    deploy("Kept")(phases) { _ =>
      check("§23.3", "BeanManager resolves from AfterBeanDiscovery on and creates references from AfterDeploymentValidation on",
        phases.seen.toVector,
        Vector("BeforeBeanDiscovery getBeans IllegalStateException", "AfterBeanDiscovery getBeans 1",
          "AfterBeanDiscovery getReference IllegalStateException", "AfterBeanDiscovery createInstance IllegalStateException",
          "AfterDeploymentValidation getReference Kept"))
    }

    deploy("Kept")() { c =>
      check("§25.1 (Weld SE)", "with discovery disabled no extension is discovered (E-C16)",
        Try(c.beanManager.getExtension[Recorder]).failed.toOption.map(_.getClass.getSimpleName), Some("IllegalArgumentException"))
    }

    // ---- extensions that change the deployment (10.2, phase C1 M3a)

    deploy("Configured", "Engine", "Greetings")(Configures()) { c =>
      val configured = Try(c.select[Configured].select(Important()).get)
      check("§11.5.6.1", "a qualifier added to the type", configured.isSuccess && c.select[Configured].isUnsatisfied, true)
      check("§11.5.6.1", "@Inject added to a property", configured.map(_.engine != null).getOrElse(false), true)
      check("§11.5.6.1", "@Named added to a constructor parameter", configured.map(_.label).getOrElse("-"), "Good day")
      check("§11.5.6.1", "@PostConstruct removed from a method", Log.take().filterNot(_ == "Engine created"), Vector.empty)
    }

    val filters = Filters()
    deploy("MarkedType", "MarkedMember", "MarkedParameter", "MetaMarked", "Kept", "Engine")(filters) { _ =>
      check("§11.5.6", "@WithAnnotations: on the type, a member, a parameter, as a meta-annotation", filters.seen.toVector,
        Vector("MarkedMember", "MarkedParameter", "MarkedType", "MetaMarked"))
    }

    val declares = Declares()
    deploy("Tagged", "InConversation", "Serviced")(declares) { c =>
      check("§11.5.1", "addQualifier", c.select[Tagged].select(Tag()).isResolvable && c.select[Tagged].isUnsatisfied, true)
      check("§11.5.1", "addStereotype with its scope and name", {
        val b = c.beanManager.getBeans(Reflection.typeOf[Serviced]).head
        (b.scope.simpleName, b.name)
      }, ("Singleton", Some("serviced")))
      check("§11.5.1", "addAnnotatedType with a configured qualifier", c.select[AddedByExtension].select(Important()).isResolvable, true)
      val first = c.select[InConversation].get
      check("§11.5.3", "addScope and addContext: the extension's context holds the instance",
        (first eq c.select[InConversation].get, Log.take(), c.beanManager.getContext(declares.context.scope) eq declares.context),
        (true, Vector("conversation bean created"), true))
      declares.context.active = false
      check("§6.5.1", "an inactive context", attempt(c.select[InConversation].get), "ContextNotActiveException")
    }

    // 4.8 (1.2): C301 for a trait's annotation that an extension declared, only where a class lacks something without it.
    locally {
      def warned(classes: String*): Seq[String] =
        Validation.runSelected(Level.Deployment, classes.map(descriptor), Seq(DeclaresForTraits())).diagnostics
          .map(d => d.code + " " + d.subject.replace(Package, "") + d.message.split("[ ,;]").filter(_.startsWith("@")).mkString(" ", " ", "")).sorted
      check("ch. 4, §11.5.1", "a trait's stereotype that an extension declared with @Dependent alone: no warning, no class lacks it",
        warned("RouteResource"), Seq.empty)
      check("ch. 4, §11.5.1", "one that brings another scope or a binding, a qualifier, a binding: ignored with C301",
        warned("LosesOnTraits"),
        Seq("C301 ChannelContract @Channel", "C301 ComponentContract @Component", "C301 RouteAndChannelContract @Channel",
          "C301 ThrottledContract @Throttled", "C301 ThrottledRouteContract @ThrottledRoute"))
    }
    deploy("RouteResource")(DeclaresForTraits()) { c =>
      def bean[T](using com.anjunar.scalaee.reflection.TypeToken[T]) = c.beanManager.getBeans(Reflection.typeOf[T]).head
      check("ch. 4, §11.5.1", "a class added by the extension that carries the stereotype through a trait only is a bean like one with a scope",
        Seq(bean[RouteResource], bean[RouteResourceWithoutScope]).map(b => (b.scope.simpleName, b.stereotypes.size)),
        Seq(("Dependent", 0), ("Dependent", 0)))
    }

    val reroutes = Reroutes()
    deploy("NeedsGreeting", "Greetings")(reroutes) { c =>
      check("§11.5.10", "ProcessInjectionPoint for one bean class and type; qualifiers replaced",
        (reroutes.seen.toVector, attempt(c.select[NeedsGreeting].get.greeting)), (Vector("<init>"), "hi"))
    }

    deploy("Renamed", "Banned")(Reshapes()) { c =>
      check("§11.5.9", "ProcessBeanAttributes: name, qualifier and scope changed",
        (c.beanManager.getBeans("renamedByExtension").size, c.select[Renamed].isUnsatisfied,
          attempt(c.select[Renamed].select(Important()).get eq c.select[Renamed].select(Important()).get)),
        (1, true, "true"))
      check("§11.5.9", "a vetoed bean takes its producer with it",
        (c.select[Banned].isUnsatisfied, c.select[String].select(Named("banned")).isUnsatisfied), (true, true))
    }

    deploy("ObservesStrings")(Rewires()) { c =>
      c.beanManager.getEvent.select[String].fire("x")
      check("§11.5.12, §11.5.3", "ProcessObserverMethod: vetoed, reprioritised, notifyWith; a synthetic observer", Log.take(),
        Vector("synthetic x", "replaced x", "second x"))
    }

    deploy("Observers", "FirstInvoke", "SecondInvoke", "MarkedType")() { c =>
      val bm = c.beanManager
      check("§11.3.10", "resolveObserverMethods: synchronous and asynchronous", bm.resolveObserverMethods(Placed(1)).map(_.isAsync),
        Seq(false, false, false, false, true))
      check("§11.3.13", "resolveInterceptors by binding, in order of priority",
        bm.resolveInterceptors(InterceptionType.AroundInvoke, Invoked()).map(_.beanClass.name), Seq("FirstInvoke", "SecondInvoke"))
      check("§11.3.20", "createAnnotatedType", bm.createAnnotatedType(Reflection.of[MarkedType]).annotations.map(_.annotationType.simpleName).sorted,
        Seq("Dependent", "Marked"))
    }

    // ---- how instances are made (S §23.2, §23.3.13, §23.6.8 to §23.6.11, §24.4.4; phase C1 M3b)

    deploy("Wrapped", "Engine")(WrapsTargets()) { c =>
      val w = c.select[Wrapped].get
      check("§23.6.8", "a wrapped injection target: produce, inject, postConstruct through the wrapper",
        Log.take().filterNot(_ == "Engine created"),
        Vector("wrapper produce", "Wrapped constructed", "wrapper inject", "wrapper postConstruct", "Wrapped.init engine=true"))
      c.destroy(w)
      check("§23.6.8", "and preDestroy", Log.take(), Vector("wrapper preDestroy", "Wrapped.gone"))
    }

    val wraps = WrapsProducers()
    deploy("TicketOffice", "Engine", "Coupons")(wraps) { c =>
      val tickets = c.select[Ticket]
      val ticket  = tickets.get
      tickets.destroy(ticket)
      check("§23.6.11", "setProducer: a producer method's producer wrapped, for produce and dispose",
        (wraps.seen.toVector, ticket.n, Log.take().filterNot(_ == "Engine created")),
        (Vector("ticket"), 10, Vector("wrapper dispose 10", "closed ticket 10")))
      val coupons = c.select[Coupon]
      val coupon  = coupons.get
      coupons.destroy(coupon)
      check("§23.6.11.1", "configureProducer: a producer property's produce and dispose configured", (coupon.code, Log.take()),
        ("configured", Vector("configured dispose configured")))
    }

    val order = RecordsOrder()
    deploy("Coupons", "Engine", "OrderedFactory")(order) { _ =>
      check("§24.4.4, §23.6.10", "events per bean in the order of S §24.4.4, with the subtypes of ProcessBean", order.seen.toVector,
        Vector("PBA Coupons", "PMB Coupons", "PP coupon", "PBA Coupon", "PPF coupon",
          "PIT Engine", "PBA Engine", "PMB Engine",
          "PIP <init>", "PIT OrderedFactory", "PBA OrderedFactory", "PMB OrderedFactory", "PIP made", "PP made", "PBA Made",
          "PPM made disposed=m", "PIP dispose", "PIP on", "POM Startup", "PSB source=true"))
    }

    deploy("Engine", "Greetings")() { c =>
      val bm      = c.beanManager
      val factory = bm.getInjectionTargetFactory(bm.createAnnotatedType(Reflection.of[NonContextual]))
      factory.configure().properties.filter(_.member.name == "greeting").foreach(_.add(Inject()).add(Named("casual")))
      val target = factory.createInjectionTarget(None)
      val cc     = bm.createCreationalContext[NonContextual](None)
      val x      = target.produce(cc)
      target.inject(x, cc)
      target.postConstruct(x)
      check("§23.3.13", "a non-contextual instance: injected, as configured, with its callbacks", Log.take().filterNot(_ == "Engine created"),
        Vector("NonContextual.init engine=true greeting=hi"))
      target.preDestroy(x)
      cc.release()
      check("§23.3.13", "configure() after createInjectionTarget; an unsatisfied injection point",
        (Log.take(), attempt(factory.configure()),
          attempt(bm.getInjectionTargetFactory(bm.createAnnotatedType(Reflection.of[NeedsMissing])).createInjectionTarget(None))),
        (Vector("NonContextual.gone"), "IllegalStateException", "IllegalArgumentException"))
      check("§11.1.12", "getContexts: the context of @Singleton, none for a scope without one",
        (bm.getContexts(Reflection.typeOf[Singleton].classSymbol.get).size, bm.getContexts(Reflection.typeOf[Conversation].classSymbol.get).size),
        (1, 0))
    }

    deploy("Engine", "Part")() { c =>
      val instance = Unmanaged(c.beanManager, Reflection.of[Assembly]).newInstance()
      val early    = (attempt(instance.get), attempt(instance.inject()))
      instance.produce().inject().postConstruct()
      check("§23.3.13 (Unmanaged)", "produce, inject, postConstruct: an instance of a class that is no bean, injected, with its callback",
        (early, instance.get.part != null, Log.take()),
        (("IllegalStateException", "IllegalStateException"), true, Vector("Engine created", "Assembly.init engine=true")))
      instance.preDestroy().dispose()
      check("§23.3.13 (Unmanaged)", "preDestroy, dispose: the callback, its dependents destroyed; no second produce or dispose",
        (Log.take(), attempt(instance.dispose()), attempt(instance.produce())),
        (Vector("Assembly.gone", "Part destroyed"), "IllegalStateException", "IllegalStateException"))
      check("§23.3.13 (Unmanaged)", "of the running container; an unsatisfied injection point fails when it is created",
        (Unmanaged(Reflection.of[Assembly]).newInstance().produce().get.part != null, attempt(Unmanaged(Reflection.of[NeedsMissing]))),
        (true, "IllegalArgumentException"))
    }

    // ---- rules of sections 4 and 6 that had no test before the audit of M6 (E-C23)

    deploy("Givens")() { c =>
      check("§3.2 (Q-C8)", "a given is a bean only with @Produces", (c.select[Plain].isUnsatisfied, c.select[Clockwork].isResolvable), (true, true))
    }

    deploy("DogSource")() { c =>
      check("§5.2.4 (Q-C2)", "invariant resolution: Source[Dog] satisfies Source[Dog], not Source[Animal]",
        (c.select[Source[Dog]].isResolvable, c.select[Source[Animal]].isUnsatisfied), (true, true))
    }

    deploy("SmtpMailer", "MailerFactory", "Engine", "PlainMottos", "AlternativeMottos")() { c =>
      check("§5.1.1, §5.2.2", "an alternative producer method with @Priority wins", attempt(c.select[Mailer].get.name), "test producer")
      check("§5.1.1", "a producer of an alternative bean is an alternative with its priority", attempt(c.select[Motto].get.text), "alternative")
    }

    deploy("ChildFactory")() { c =>
      c.beanManager.getEvent.select[Ping].fire(Ping(1))
      check("§4.2", "observer methods are inherited, producers are not", (Log.take(), c.select[Badge].isUnsatisfied),
        (Vector("observed by ChildFactory"), true))
    }

    deploy("UsesAuditedMembers", "Engine")() { c =>
      c.select[UsesAuditedMembers].get
      check("§4.2, 4.8", "concrete members of a trait: field injection and @PostConstruct", Log.take().filterNot(_ == "Engine created"),
        Vector("trait @PostConstruct, engine injected=true"))
    }

    deploy("AbstractService")() { c =>
      check("§3.1.1", "an abstract class is not a bean", c.beanManager.getBeans(Reflection.typeOf[AbstractService]).isEmpty, true)
    }

    // ---- bean metadata (S §5.5.8)

    deploy("OrderProcessor", "MetaFactory", "WatchedService", "WatchingInterceptor")() { c =>
      val p = c.select[OrderProcessor].get
      check("§5.5.8", "Bean[T] of the bean itself, into a constructor and a field", (p.bean.name, p.bean.beanClass.name, p.self eq p.bean),
        (Some("orders"), "OrderProcessor", true))
      check("§5.5.8", "Bean[T] of a producer method, into its parameter: its result type, @Dependent", attempt(c.select[Described].get.text),
        "MetaFactory Dependent Described")
      c.select[WatchedService].get
      check("§5.5.8", "@Intercepted Bean[?] and Bean[T] in an interceptor: the intercepted bean and its own", Log.take(),
        Vector("watching WatchedService, interceptor WatchingInterceptor"))
    }

    // ---- Phase C2 M1: built-in contexts, RequestContextController, @ActivateRequestContext, propagation (7.3 to 7.5)

    locally {
      deploy("AppLifecycleRecorder")()(_ => ())
      check(
        "§6.6.2, §9.6",
        "@ApplicationScoped context lifecycle events around Startup and Shutdown",
        Log.take(),
        Vector(
          "Initialized(Application):true",
          "Startup:true",
          "Shutdown:true",
          "BeforeDestroyed(Application):true",
          "Destroyed(Application):false"
        )
      )
    }

    // 1.1, the stack's F-C4-13: AfterDeploymentValidation with the application context active (Weld's eager
    // initialization), the context's @Initialized event and Startup after it; a problem destroys what it created.
    locally {
      val used = deploy("Warmed", "AppLifecycleRecorder")(EagerInit()) { c =>
        val during = Log.take()
        c.select[Warmed].get.touch()
        (during, Log.take())
      }
      check("§26.1.1, §11.5.4", "an AfterDeploymentValidation observer uses an application-scoped bean, before @Initialized and Startup",
        used._1, Vector("Warmed created", "AfterDeploymentValidation: warm", "Initialized(Application):true", "Startup:true"))
      check("§26.1.1, §11.5.4", "the container keeps that instance and destroys it at shutdown",
        (used._2, Log.take()),
        (Vector.empty, Vector("Shutdown:true", "BeforeDestroyed(Application):true", "Warmed destroyed", "Destroyed(Application):false")))
      val refusing = EagerInit()
      refusing.refuse = true
      val refused  = Try(container(Seq("Warmed", "AppLifecycleRecorder"), Seq(refusing)))
      refused.foreach(_.close())
      check("§11.5.4", "a deployment problem after the eager initialization: no container, the instance destroyed without context events",
        (refused.failed.map(_.getClass.getSimpleName).getOrElse("started"), Log.take()),
        ("DeploymentException", Vector("Warmed created", "AfterDeploymentValidation: warm", "Warmed destroyed")))
    }

    deploy("ReqLifecycleRecorder", "ControllerClient")() { c =>
      val reqScope = Reflection.typeOf[RequestScoped].classSymbol.get
      val appScope = Reflection.typeOf[ApplicationScoped].classSymbol.get
      val outer    = c.select[ControllerClient].get.controller
      val inner    = c.select[RequestContextController].get
      val inactive = (attempt(c.beanManager.getContext(reqScope)), attempt(outer.deactivate()))

      var seq = 0
      val entry = new Contextual[String]:
        def create(cc: CreationalContext[String]): String = { seq += 1; "req-" + seq }
        def destroy(instance: String, cc: CreationalContext[String]): Unit = Log.add("destroyed " + instance)

      val a1      = outer.activate()
      val a2      = inner.activate()
      val ctx     = c.beanManager.getContext(reqScope).asInstanceOf[AlterableContext]
      val first1  = ctx.get(entry, c.beanManager.createCreationalContext(Some(entry)))
      val first2  = ctx.get(entry).getOrElse("-")
      inner.deactivate()
      val stillActive = ctx.isActive
      outer.deactivate()
      val afterDeactivate = attempt(c.beanManager.getContext(reqScope))
      val a3              = outer.activate()
      val second          = c.beanManager.getContext(reqScope).get(entry, c.beanManager.createCreationalContext(Some(entry)))
      outer.deactivate()

      check(
        "§6.5.2.1, §11.1.12",
        "RequestContextController: nested activation, fresh store per request, ContextNotActiveException when inactive",
        (
          c.beanManager.getContexts(appScope).size,
          c.beanManager.getContexts(reqScope).size,
          inactive,
          (a1, a2, stillActive, a3),
          (first1, first2, second),
          afterDeactivate
        ),
        (1, 1, ("ContextNotActiveException", "ContextNotActiveException"), (true, false, true, true), ("req-1", "req-1", "req-2"), "ContextNotActiveException")
      )
      check(
        "§6.6.1",
        "@RequestScoped lifecycle events and reverse-order destruction per activation",
        Log.take(),
        Vector(
          "Initialized(Request):true",
          "BeforeDestroyed(Request):true",
          "destroyed req-1",
          "Destroyed(Request):false",
          "Initialized(Request):true",
          "BeforeDestroyed(Request):true",
          "destroyed req-2",
          "Destroyed(Request):false"
        )
      )
    }

    deploy("RequestActivatingProducer", "EarlyPlatformInterceptor", "LateAppInterceptor", "ReqLifecycleRecorder")() { c =>
      val reqScope = Reflection.typeOf[RequestScoped].classSymbol.get
      val resolved = c.beanManager.resolveInterceptors(InterceptionType.AroundInvoke, ActivateRequestContext()).map(_.beanClass.name)
      val s1       = c.select[RequestStamp].get.n
      c.beanManager.getEvent.select[Ping].fire(Ping(7))
      val events1  = Log.take()
      val ctrl     = c.select[RequestContextController].get
      val _        = ctrl.activate()
      val s2       = c.select[RequestStamp].get.n
      val staysOn  = c.beanManager.getContext(reqScope).isActive
      ctrl.deactivate()
      val _ = Log.take()
      check(
        "§6.5.2.1, §11.3.13",
        "@ActivateRequestContext at PlatformBefore + 100 on producer and observer methods, preserving an outer request",
        (resolved, s1, s2, staysOn, events1),
        (
          Seq("EarlyPlatformInterceptor", "ActivateRequestContext", "LateAppInterceptor"),
          1,
          2,
          true,
          Vector(
            "early-50",
            "Initialized(Request):true",
            "app-2000 active=true",
            "produce active=true",
            "BeforeDestroyed(Request):true",
            "Destroyed(Request):false",
            "early-50",
            "Initialized(Request):true",
            "app-2000 active=true",
            "observe active=true n=7",
            "BeforeDestroyed(Request):true",
            "Destroyed(Request):false"
          )
        )
      )
    }

    laterIn("PostConstructChecksRequest", "AsyncRequestObserver")() { c =>
      val reqScope = Reflection.typeOf[RequestScoped].classSymbol.get
      val bean1    = c.select[PostConstructChecksRequest].get
      val after1   = attempt(c.beanManager.getContext(reqScope))
      val ctrl     = c.select[RequestContextController].get
      val _        = ctrl.activate()
      val bean2    = c.select[PostConstructChecksRequest].get
      val after2   = c.beanManager.getContext(reqScope).isActive
      ctrl.deactivate()
      c.beanManager.getEvent.select[Ping].fireAsync(Ping(9)).map { _ =>
        check(
          "§6.6.1",
          "request context active during @PostConstruct and @ObservesAsync, destroyed only when created for them",
          (bean1.activeInPostConstruct, after1, bean2.activeInPostConstruct, after2, Log.take()),
          (true, "ContextNotActiveException", true, true, Vector("async request active=true:9"))
        )
      }(using ExecutionContext.parasitic)
    }

    ThreadChecks.requestAcrossTasks()

    // ---- Phase C2 M2: client proxies and normal scopes (7.2, S §5.4, §6.5.3)

    FinalGreeter.serials.set(0)
    deploy("ProxyClient", "FinalGreeter", "ZonedClock", "Zone", "Counter")() { c =>
      val client  = c.select[ProxyClient].get
      val ctrl    = c.select[RequestContextController].get
      val outside = attempt(client.greeter.greet("x"))
      val _       = ctrl.activate()
      val g1      = client.greeter.greet("a")
      val g1b     = client.greeter.greet("b")
      ctrl.deactivate()
      val _  = ctrl.activate()
      val g2 = client.greeter.greet("c")
      ctrl.deactivate()
      check(
        "§5.4, §6.5.3",
        "a @RequestScoped final class behind a trait: one instance per request through its client proxy, ContextNotActiveException outside",
        (outside, g1, g1b, g2),
        ("ContextNotActiveException", "hello a from #1", "hello b from #1", "hello c from #2")
      )
      val counter = client.counter
      val counted = (counter.next(), counter.next())
      check(
        "§5.4.1, 7.2",
        "an @ApplicationScoped class with inert construction: its class proxy, one per bean, toString delegated, identity its own",
        (counted, counter.toString, counter eq c.select[Counter].get, counter.getClass == classOf[Counter], counter == counter,
          counter.hashCode == System.identityHashCode(counter)),
        ((1, 2), "Counter(2)", true, false, true, true)
      )
      check("§5.4", "an @ApplicationScoped case class behind a trait, injected through the trait", client.clock.now, 1042L)
    }

    // 7.2, Scala EE Validation's XR-V2 (A-C4 of the Anjunar stack plan, 1.1): ClientProxy.unwrap and isClientProxy.
    FinalGreeter.serials.set(0)
    deploy("ProxyClient", "FinalGreeter", "ZonedClock", "Zone", "Counter")() { c =>
      val client  = c.select[ProxyClient].get
      val greeter = client.greeter
      val outside = attempt(ClientProxy.unwrap(greeter))
      val ctrl    = c.select[RequestContextController].get
      val _       = ctrl.activate()
      val inside =
        try
          val target = ClientProxy.unwrap(greeter)
          (ClientProxy.isClientProxy(greeter), ClientProxy.isClientProxy(target), target.getClass == classOf[FinalGreeter],
            target eq ClientProxy.unwrap(greeter), target.greet("u"))
        finally ctrl.deactivate()
      check("§5.4, 7.2", "ClientProxy.unwrap gives a client proxy's contextual instance in the active context, ContextNotActiveException outside",
        (outside, inside), ("ContextNotActiveException", (true, false, true, true, "hello u from #1")))
      val counter = client.counter
      val zone    = c.select[Zone].get
      check("§5.4, 7.2", "a class proxy unwraps to its class's instance; any other object is its own target and no client proxy",
        (ClientProxy.isClientProxy(counter), ClientProxy.unwrap(counter).getClass == classOf[Counter], ClientProxy.unwrap(zone) eq zone,
          ClientProxy.isClientProxy(zone), ClientProxy.unwrap("s"), ClientProxy.isClientProxy(42)),
        (true, true, true, false, "s", false))
    }

    deploy("Unproxied")() { c =>
      check(
        "§3.10, §5.6.1",
        "a normal-scoped bean without client proxy that nothing injects is legal; a lookup is UnproxyableResolutionException",
        (Log.take(), attempt(c.select[Unproxied].get)),
        (Vector("Unproxied observed Startup"), "UnproxyableResolutionException")
      )
    }

    deploy("Tick", "Tock")() { c =>
      check("6.9, §5.4", "a cycle through normal-scoped beans resolves: each holds the other's client proxy", c.select[Tick].get.tick(3), "tock")
    }

    SessionFactory.sessions.set(0)
    deploy("SessionFactory")() { c =>
      val session = c.select[Session].get
      val ctrl    = c.select[RequestContextController].get
      val _       = ctrl.activate()
      val u1      = session.user
      val u1b     = session.user
      ctrl.deactivate()
      val _  = ctrl.activate()
      val u2 = session.user
      ctrl.deactivate()
      check("§3.2, 7.2", "a @RequestScoped producer of a trait: a client proxy of its result type, one product per request",
        (u1, u1b, u2), ("user-1", "user-1", "user-2"))
    }

    deploy("Counter")() { c =>
      val instance = c.select[Counter]
      val counter  = instance.get
      val before   = (counter.next(), counter.next())
      instance.destroy(counter)
      val after = counter.next()
      check("§5.6.1", "Instance.destroy of a client proxy destroys the contextual instance; the next call creates another",
        (before, Log.take(), after), ((1, 2), Vector("Counter destroyed at 2"), 1))
    }

    locally {
      val tenants = TenantExtension()
      deploy("TenantData")(tenants) { c =>
        val data     = c.select[TenantData].get
        val inactive = attempt(data.hit())
        tenants.context.current = Some("a")
        val a = (data.hit(), data.hit())
        tenants.context.current = Some("b")
        val b = data.hit()
        tenants.context.current = Some("a")
        val a3 = data.hit()
        tenants.context.current = None
        check(
          "§2.4.2, §11.5.3",
          "a custom normal scope whose context an extension adds: the client proxy follows the context's current store",
          (inactive, a, b, a3),
          ("ContextNotActiveException", (1, 2), 1, 3)
        )
      }
    }

    ThreadChecks.clientProxyInFuture()

    locally {
      val selected = Seq("ProxyClient", "FinalGreeter", "ZonedClock", "Zone", "Counter", "Unproxied", "SessionFactory", "Tick", "Tock")
      val report   = Validation.runSelected(Level.Deployment, selected.map(descriptor), Seq.empty)
      // "<kind> <id> [<types>] @<scope> <proxy>": the bean's simple name and its proxy, Reflection's reason cut off.
      val proxies = report.beans.filter(_.contains("] @")).map { line =>
        val id    = line.split(' ').dropWhile(w => !w.startsWith("com.")).head
        val proxy = line.substring(line.indexOf("] @") + 2).replace(Package, "").takeWhile(_ != ':')
        id.split('.').last + " " + proxy
      }
      check(
        "7.2, 12.4",
        "the deployment report names each normal-scoped bean's client proxy: class proxy where Reflection proves it, else traits",
        (report.diagnostics.map(_.code), proxies),
        (
          Seq.empty,
          Seq(
            "Counter @ApplicationScoped class proxy [Counter]",
            "FinalGreeter @RequestScoped trait proxy [Greeter]",
            "Tick @ApplicationScoped class proxy [Tick]",
            "Tock @ApplicationScoped class proxy [Tock]",
            "Unproxied @ApplicationScoped no client proxy",
            "ZonedClock @ApplicationScoped trait proxy [Clock]",
            "session @RequestScoped trait proxy [Session]"
          )
        )
      )
    }

    // ---- Phase C2 M3: interception of business methods that application code calls (9.1, 9.2, 9.5) --------------------

    TraceInner.serials.set(0)
    deploy("Calculator", "TraceOuter", "TraceInner")() { c =>
      val calc         = c.select[Calculator].get
      val construction = Log.take()
      check("Interceptors 2.2 §2.3, §5.2.1, 9.1", "an application call of an S4 instance runs its interceptors by priority",
        (calc.add(3, 4), Log.take()), (7, Vector("outer add(3,4)", "inner#1 add")))
      check("9.5, Q-C15", "self-invocation on an S4 instance is intercepted, the constructor's own call is not",
        (construction, calc.twice(5), Log.take()),
        (Vector("constructed: 2", "outer add(2,2)", "inner#1 add", "init 4"), 10,
          Vector("outer twice(5)", "inner#1 twice", "outer add(5,5)", "inner#1 add")))
      check("9.1, 9.5", "a parameterless def is intercepted, a final method is not",
        (calc.label, calc.seven(), Log.take()), ("calc", 7, Vector("outer label()", "inner#1 label")))
      val other = c.select[Calculator].get
      val _     = Log.take()
      check("ADR-C17, Interceptors 2.2 §2.2", "each intercepted instance has interceptor instances of its own",
        (other.add(1, 2), calc.add(1, 2), Log.take()),
        (3, 3, Vector("outer add(1,2)", "inner#2 add", "outer add(1,2)", "inner#1 add")))
    }

    TraceInner.serials.set(0)
    deploy("PricingClient", "FinalPricing", "TraceOuter", "TraceInner")() { c =>
      val client = c.select[PricingClient].get
      check("9.1", "a final class is intercepted through a delegating proxy over its trait; calls inside it are not",
        (client.pricing.quote(2), client.pricing.isInstanceOf[FinalPricing], Log.take()),
        ("quote 20", false, Vector("outer quote(2)", "inner#1 quote")))
    }

    TraceInner.serials.set(0)
    deploy("Till", "Engine", "TraceOuter", "TraceInner")() { c =>
      val till         = c.select[Till].get
      val construction = Log.take()
      check("§3.1.1, 9.1, RR-28", "a bean constructed through an @Inject secondary constructor is its own S4 subclass; self-invocation is intercepted",
        (construction, till.ringTwice(1), Log.take()),
        (Vector("Engine created"), "till-101/till-102",
          Vector("outer ringTwice(1)", "inner#1 ringTwice", "outer ring(1)", "inner#1 ring", "outer ring(2)", "inner#1 ring")))
    }

    deploy("Flaky", "RetryInterceptor")() { c =>
      val flaky = c.select[Flaky].get
      check("Interceptors 2.2 §2.5, 9.1", "through a client proxy an interceptor proceeds not at all, twice, or with other arguments",
        (flaky.cached(), flaky.attempt(), flaky.attempt(), flaky.echo("original")), ("from interceptor", 2, 4, "changed"))
    }

    TraceInner.serials.set(0)
    deploy("MonitoredService", "TraceOuter", "TraceInner", "GoldInterceptor")() { c =>
      val s = c.select[MonitoredService].get
      check("§2.8.1.3, Interceptors 2.2 §3.2, 9.1", "a stereotype's binding intercepts application calls; a binding member selects the interceptor",
        (s.mul(2, 3), s.gold(), s.silver(), Log.take()),
        (6, "gold:g", "s", Vector("outer mul(2,3)", "inner#1 mul", "outer gold()", "inner#1 gold", "outer silver()", "inner#1 silver")))
    }

    FinalGreeter.serials.set(0)
    deploy("RequestWorker", "FinalGreeter")() { c =>
      val worker = c.select[RequestWorker].get
      check("§6.5.2.1, 9.1", "@ActivateRequestContext on a method application code calls: a request per call, none outside",
        (worker.work("w"), worker.work("v"), attempt(c.select[Greeter].get.greet("x"))),
        ("hello w from #1", "hello v from #2", "ContextNotActiveException"))
    }

    locally {
      val selected = Seq("Calculator", "Till", "Engine", "PricingClient", "FinalPricing", "Flaky", "TraceOuter", "TraceInner", "RetryInterceptor")
      val report   = Validation.runSelected(Level.Deployment, selected.map(descriptor), Seq.empty)
      val lines = report.beans.filter(_.contains(" intercepted ")).map { line =>
        val id = line.split(' ').dropWhile(w => !w.startsWith("com.")).head
        id.split('.').last + line.substring(line.indexOf("] ") + 1).replace(Package, "")
      }
      check("9.1, 12.4", "the deployment report names how each intercepted bean is intercepted",
        (report.diagnostics.map(_.code), lines),
        (
          Seq.empty,
          Seq(
            "Calculator intercepted by its subclass",
            "FinalPricing intercepted through a trait proxy [Pricing]",
            "Flaky @ApplicationScoped class proxy [Flaky] intercepted by its subclass",
            "Till intercepted by its subclass"
          )
        ))
    }

    // ---- Phase C3 M1: resolution stage 2 (5.3, E-C30)

    def names(i: Iterator[Any]): Seq[String] = i.map(_.getClass.getSimpleName).toSeq.sorted

    deploy("DogCrate", "AnimalCrate", "StringCrate", "IntCrate")() { c =>
      check("§5.2.4", "a bounded wildcard: the actual argument within its upper bound", names(c.select[Crate[? <: Animal]].iterator),
        Seq("AnimalCrate", "DogCrate"))
      check("§5.2.4", "a bounded wildcard: the actual argument within its lower bound", names(c.select[Crate[? >: Dog]].iterator),
        Seq("AnimalCrate", "DogCrate"))
      check("§5.2.4", "an unbounded wildcard accepts every argument", c.select[Crate[?]].iterator.size, 4)
      check("§2.2.1, 5.3", "a primitive argument within a Java bound, through its wrapper",
        attempt(c.select[Crate[? <: java.lang.Number]].get.getClass.getSimpleName), "IntCrate")
    }

    deploy("AnimalCrates")() { c =>
      check("§5.2.4", "a generic bean: the actual argument within the variable's bound",
        (c.select[Crate[Dog]].isResolvable, c.select[Crate[String]].isUnsatisfied), (true, true))
      check("§5.2.4", "a generic bean against wildcards: the variable's bound assignable to or from the wildcard's, and from its lower bound",
        (c.select[Crate[? <: Dog]].isResolvable, c.select[Crate[? >: Puppy]].isResolvable, c.select[Crate[? <: String]].isUnsatisfied,
          c.select[Crate[? >: String]].isUnsatisfied),
        (true, true, true, true))
    }

    deploy("AnimalCrates", "DogCrate", "CrateUser")() { c =>
      check("§5.2.4", "two variables: the required one's bound within the bean's; an actual bean argument never satisfies a variable",
        attempt(c.select[CrateUser[Puppy]].get.crate.getClass.getSimpleName), "AnimalCrates")
    }

    deploy()(Ladders()) { c =>
      check("§5.2.4, 5.3", "a bound that mentions another variable, checked with the bindings substituted",
        (c.select[Ladder[Score, Score]].isResolvable, c.select[Ladder[Unranked, Unranked]].isUnsatisfied), (true, true))
    }

    deploy("RankedRung")() { c =>
      check("§5.2.4, RR-32", "a generic bean class with an F-bounded variable is a managed bean, its bound checked with the bindings substituted",
        (attempt(c.select[Rung[Score, Score]].get.getClass.getSimpleName), c.select[Rung[Unranked, Unranked]].isUnsatisfied),
        ("RankedRung", true))
    }

    deploy("UrlConfig", "UrlClient", "UrlLabels")() { c =>
      val client = c.select[UrlClient].get
      check("5.1, RR-20", "an opaque type is injected into a constructor, an initializer and a producer method; its underlying type is another type",
        (client.url.toString, client.initialized, attempt(c.select[UrlLabel].get.text), c.select[String].get),
        ("jdbc:h2:mem:cdi", "jdbc:h2:mem:cdi", "label of jdbc:h2:mem:cdi", "not a url"))
    }

    deploy("Twins")() { c =>
      check("5.3 (E-C30 F3)", "a variable is bound once: Couple[T, T] satisfies Couple[Dog, Dog], not Couple[Dog, Animal]",
        (c.select[Couple[Dog, Dog]].isResolvable, c.select[Couple[Dog, Animal]].isUnsatisfied), (true, true))
    }

    deploy("Duck", "Hiker", "Pond")() { c =>
      check("5.1, 5.3", "an intersection as required type: a bean with a bean type for every member",
        attempt(c.select[Pond].get.both.getClass.getSimpleName), "Duck")
    }

    deploy("Rosters")() { c =>
      check("§3.2.1, RR-8 (18.2)", "a producer of ArrayBuffer[String] satisfies collection.Seq[String] and Iterable[String], not Seq[String]",
        (c.select[scala.collection.Seq[String]].isResolvable, c.select[Iterable[String]].isResolvable, c.select[Seq[String]].isUnsatisfied),
        (true, true, true))
      check("§3.2.1, 5.3 (E-C30 F8)", "a function type a collection extends is a bean type too",
        attempt(c.select[PartialFunction[Int, String]].get.apply(1)), "bob")
    }

    deploy("Shelves")() { c =>
      check("§3.2, 5.3", "a generic producer method: the method's variable within its bound",
        (attempt(c.select[Shelf[Dog]].get.label), c.select[Shelf[String]].isUnsatisfied), ("shelf", true))
    }

    deploy("Unions")() { c =>
      check("5.1", "a union is satisfied by an equal bean type only", (attempt(c.select[Int | String].get), c.select[String].isUnsatisfied),
        ("A1", true))
    }

    deploy("Keeper")() { c =>
      val events = c.beanManager.getEvent
      events.select[Dog].fire(Dog())
      events.select[DogCrate].fire(DogCrate())
      events.select[AnimalCrate].fire(AnimalCrate())
      events.select[StringCrate].fire(StringCrate())
      check("§9.3.1, §9.4.1", "observer methods with type parameters, and a bounded observed type",
        Log.take(), Vector("seen Dog", "crate of animals DogCrate", "crate of dogs DogCrate", "crate of animals AnimalCrate"))
      check("§9.3.1, 5.3 (ADR-C07)", "an event whose delivery is not decidable: fire throws instead of skipping the observer",
        Try(events.select[RefinedCrate].fire(RefinedCrate())).failed.toOption.map(e => (e.getClass.getSimpleName, e.getMessage.contains("is not decidable"))),
        Some(("IllegalArgumentException", true)))
    }

    // ---- Phase C3 M2: decorators (9.4, S ch. 20)

    Polite.serials.set(0)
    deploy("PlainGreeting", "Shouting", "Polite")() { c =>
      val g        = c.select[Greeting].get
      val creation = Log.take()
      check("§20.2, §20.4, 9.4", "decorators by priority, each delegate calling the next decorator that implements the member, then the bean",
        (creation, g.greet("ann"), Log.take()),
        (Vector("polite#1 decorates PlainGreeting"), "HELLO DEAR ANN FROM PLAIN", Vector("shouting ann", "polite#1 ann")))
      check("§20.4, ADR-C09", "a member the first decorator forwards with export reaches the next decorator that implements it",
        g.name, "polite plain")
      val other = c.select[Greeting].get
      val _     = Log.take()
      val calls = { other.greet("bob"); Log.take() }
      c.select[Greeting].destroy(other)
      check("§20.4, ADR-C17", "each decorated instance has decorator instances of its own, destroyed with it",
        calls ++ Log.take(), Vector("shouting bob", "polite#2 bob", "polite#2 destroyed"))
      check("§11.3.12", "BeanManager.resolveDecorators lists the decorators that apply, in order",
        c.beanManager.resolveDecorators(Set(Reflection.typeOf[Greeting])).map(_.beanClass.name), Seq("Shouting", "Polite"))
    }

    Polite.serials.set(0)
    deploy("SharedGreeting", "Shouting", "Polite")() { c =>
      val g = c.select[Greeting].get
      check("§20.3, 7.2, 9.4", "a normal-scoped bean is decorated behind its client proxy, once per contextual instance",
        (g.greet("cy"), g.greet("di"), Log.take()),
        ("HI DEAR CY", "HI DEAR DI", Vector("polite#1 decorates SharedGreeting", "shouting cy", "polite#1 cy", "shouting di", "polite#1 di")))
    }

    TraceInner.serials.set(0)
    deploy("TracedCounter", "Doubling", "TraceOuter", "TraceInner")() { c =>
      val counter = c.select[TracedCounter].get
      val _       = Log.take()
      check("§20.2, §20.4, 9.4", "on an S4 instance the interceptors run first, then the decorator, whose delegate reaches the class's own method",
        (counter.count(3), Log.take()), (8, Vector("outer count(3)", "inner#1 count", "doubling 3")))
      check("§20.4, Q-C15", "self-invocation inside the class's own method is intercepted and decorated again",
        (counter.twice(3), Log.take()),
        (18, Vector("outer twice(3)", "inner#1 twice", "outer count(3)", "inner#1 count", "doubling 3", "outer count(8)", "inner#1 count", "doubling 8")))
    }

    deploy("StringStore", "IntStore", "StringOnly", "EveryStore")() { c =>
      check("§20.3.1", "a decorator applies where its delegate type accepts a bean type: an actual argument only itself, a variable every argument",
        (c.select[Store[String]].get.put("a"), c.select[Store[Int]].get.put(1)), ("[<string a>]", "<int 1>"))
    }

    deploy("GreetingUser", "LoudGreeting", "PlainGreeting", "Exclaiming")() { c =>
      val u = c.select[GreetingUser].get
      check("§20.3", "the delegate's qualifiers select the beans a decorator applies to",
        (u.loud.greet("x"), u.plain.greet("y")), ("HEY x!", "hello y from plain"))
    }

    locally {
      val selected = Seq("PlainGreeting", "SharedGreeting", "Shouting", "Polite", "TracedCounter", "Doubling", "TraceOuter", "TraceInner")
      val report   = Validation.runSelected(Level.Deployment, selected.map(descriptor), Seq.empty)
      val lines = report.beans.filter(_.contains(" decorated by ")).map { line =>
        val id = line.split(' ').dropWhile(w => !w.startsWith("com.")).head
        id.split('.').last + line.substring(line.indexOf("] ") + 1).replace(Package, "")
      }
      check("9.4, 12.4", "the deployment report names each decorated bean's decorators and how they apply",
        (report.diagnostics.map(_.code), lines),
        (Vector(), Vector("PlainGreeting decorated by Shouting, Polite through a trait proxy [Greeting]",
          "SharedGreeting @ApplicationScoped trait proxy [Greeting] decorated by Shouting, Polite through a trait proxy [Greeting]", "TracedCounter intercepted by its subclass decorated by Doubling")))
    }

    // ---- Phase C3 M3: InterceptionFactory (9.6, S §23.8)

    TraceInner.serials.set(0)
    deploy("Tariffs", "TraceOuter", "TraceInner", "GoldInterceptor")() { c =>
      val t    = c.select[Tariff].get
      val rate = t.rate(2)
      check("§23.8, 9.6", "a producer wraps an instance it created: configure() adds a binding, each call runs the interceptors, then the instance's member",
        (rate, Log.take()),
        (6, Vector("one configurator true, a factory per injection point true", "second call: IllegalStateException", "outer rate(2)", "inner#1 rate")))
      check("§23.8, 9.6", "a binding configure() adds to one member applies to that member only; the instance's own calls are not intercepted",
        (t.label(3), t.zone, Log.take()), ("gold:tariff 9", "flat", Vector("outer label(3)", "inner#1 label", "outer zone()", "inner#1 zone")))
    }

    Meter.serials.set(0)
    MeterProbe.serials.set(0)
    deploy("Tariffs", "Meter", "MeterProbe")() { c =>
      val tariffs = c.select[Tariff].select(Billed())
      val a       = tariffs.get
      val b       = tariffs.get
      val calls   = (a.rate(1), b.rate(2), Log.take())
      tariffs.destroy(a)
      check("§23.8, §6.4.2, ADR-C17", "a @Dependent product has interceptor instances of its own, destroyed with it",
        (calls, Log.take()), ((5, 10, Vector("meter#1 rate on FlatTariff", "meter#2 rate on FlatTariff")), Vector("probe#1 destroyed")))
    }

    TraceInner.serials.set(0)
    deploy("TraceOuter", "TraceInner")() { c =>
      val bm      = c.beanManager
      val factory = bm.createInterceptionFactory(bm.createCreationalContext[Greeting](None), Reflection.of[Greeting])
      factory.configure().add(Traced())
      val g = factory.createInterceptedInstance(PlainGreeting())
      check("§23.3.19, 9.6", "BeanManager.createInterceptionFactory wraps an instance alike, here through the shape a decorator's @Delegate registered",
        (g.greet("eve"), Log.take()), ("hello eve from plain", Vector("outer greet(eve)", "inner#1 greet")))
    }

    // ---- Phase C4 M1: the session scope through the web SPI (7.6, S §2.4.1, P §13.4.3.2)

    CartSeq.reset()
    deploy("SessionCart", "SessionLifecycleRecorder", "WebStandIn")() { c =>
      val sessionScope = Reflection.typeOf[SessionScoped].classSymbol.get
      val web          = c.select[WebStandIn].get
      val before       = attempt(web.cart.items)
      val a            = web.sessions.begin("A")
      val b            = web.sessions.begin("B")
      web.sessions.run(a)(web.cart.add("apple"))
      web.sessions.run(b)(web.cart.add("pear"))
      val inA     = web.sessions.run(a) { web.cart.add("fig"); (web.cart.number, web.cart.items) }
      val inB     = web.sessions.run(b)((web.cart.number, web.cart.items))
      val outside = (attempt(web.cart.items), c.beanManager.getContexts(sessionScope).map(_.isActive).toList)
      web.sessions.invalidate(a)
      web.sessions.invalidate(b)
      check(
        "§2.4.1, P §13.4.3.2, 7.6",
        "a session's requests share its instances apart from other sessions; lifecycle events with the state as payload",
        (before, inA, inB, outside, (a.isAlive, b.isAlive), Log.take()),
        (
          "ContextNotActiveException",
          (1, Vector("apple", "fig")),
          (2, Vector("pear")),
          ("ContextNotActiveException", List(false)),
          (false, false),
          Vector(
            "Initialized(Session A):true",
            "Initialized(Session B):true",
            "BeforeDestroyed(Session A):true",
            "cart#1 destroyed with [apple,fig]",
            "Destroyed(Session A):false",
            "BeforeDestroyed(Session B):true",
            "cart#2 destroyed with [pear]",
            "Destroyed(Session B):false"
          )
        )
      )
    }

    deploy("SessionCart", "SessionLifecycleRecorder", "WebStandIn")() { c =>
      val web     = c.select[WebStandIn].get
      val foreign = new SessionState:
        def id: String       = "foreign"
        def isAlive: Boolean = true
      val s = web.sessions.begin("C")
      val during = web.sessions.run(s) {
        web.cart.add("x")
        web.sessions.invalidate(s)
        web.cart.add("y")
        Log.add("request of C ends")
        (s.isAlive, attempt(web.sessions.run(s)(())))
      }
      val after = (s.isAlive, attempt(web.sessions.run(s)(())), attempt(web.sessions.invalidate(s)), attempt(web.sessions.run(foreign)(())))
      check(
        "P §13.4.3.2, 7.6",
        "an invalidation during a request destroys the session at the request's end; it cannot be resumed",
        (during, after, Log.take()),
        (
          (true, "IllegalStateException"),
          (false, "IllegalStateException", "()", "IllegalStateException"),
          Vector(
            "Initialized(Session C):true",
            "request of C ends",
            "BeforeDestroyed(Session C):true",
            "cart#3 destroyed with [x,y]",
            "Destroyed(Session C):false"
          )
        )
      )
    }

    ThreadChecks.concurrentSessionRequests()

    ThreadChecks.sessionInFuture()

    locally {
      deploy("SessionCart", "SessionLifecycleRecorder")() { c =>
        val sessions = c.select[SessionContextController].get
        val s        = sessions.begin("F")
        sessions.run(s)(c.select[Cart].get.add("f"))
      }
      check(
        "§6.6.2, 7.6",
        "SessionContextController is a built-in bean; the sessions still alive are destroyed at shutdown",
        Log.take(),
        Vector(
          "Initialized(Session F):true",
          "BeforeDestroyed(Session F):true",
          "cart#6 destroyed with [f]",
          "Destroyed(Session F):false"
        )
      )
    }

    // ---- The family's requests (16.7): Contexts.unbound (XR-S1), Contexts.capturing (XR-RS2), a session request that
    // runs in several turns and a session attached to a request (XR-S2)

    CartSeq.reset()
    deploy("SessionCart", "SessionLifecycleRecorder", "WebStandIn")() { c =>
      val web     = c.select[WebStandIn].get
      val s       = web.sessions.begin("G")
      val request = web.sessions.enter(s)
      request.run(web.cart.add("a"))
      val between = attempt(web.cart.items)
      web.sessions.invalidate(s)
      Log.add("invalidated while the request waits")
      val second  = request.run { web.cart.add("b"); web.cart.items }
      val refused = (attempt(web.sessions.enter(s)), attempt(web.sessions.run(s)(())))
      val last = request.run {
        request.leave()
        Log.add("left inside its last turn")
        s.isAlive
      }
      val after = (s.isAlive, attempt(request.run(())), attempt(request.leave()), request.session eq s)
      check(
        "P §13.4.3.2, 7.6, XR-S2",
        "a request entered with enter holds its session between its turns until it leaves; an invalidation waits for it",
        (between, second, refused, last, after, Log.take()),
        (
          "ContextNotActiveException",
          Vector("a", "b"),
          ("IllegalStateException", "IllegalStateException"),
          true,
          (false, "IllegalStateException", "()", true),
          Vector(
            "Initialized(Session G):true",
            "invalidated while the request waits",
            "left inside its last turn",
            "BeforeDestroyed(Session G):true",
            "cart#1 destroyed with [a,b]",
            "Destroyed(Session G):false"
          )
        )
      )
    }

    CartSeq.reset()
    deploy("SessionCart", "SessionLifecycleRecorder", "WebStandIn")() { c =>
      val web      = c.select[WebStandIn].get
      val session  = c.beanManager.getContexts(Reflection.typeOf[SessionScoped].classSymbol.get).head
      val request  = c.beanManager.getContexts(Reflection.typeOf[RequestScoped].classSymbol.get).head
      val s        = web.sessions.begin("J")
      val observed = web.sessions.run(s) {
        val _ = web.requests.activate()
        web.cart.add("j")
        val inside   = Contexts.unbound((request.isActive, session.isActive, attempt(web.cart.items)))
        val nested   = Contexts.unbound((web.sessions.run(s)(web.cart.items), session.isActive))
        val restored = (request.isActive, web.cart.items)
        val failed   = attempt(Contexts.unbound(throw new IllegalArgumentException("in the body")))
        val again    = (request.isActive, session.isActive)
        web.requests.deactivate()
        (inside, nested, restored, failed, again)
      }
      web.sessions.invalidate(s)
      val _ = Log.take()
      check(
        "7.5, XR-S1",
        "Contexts.unbound runs a body with no request or session context and restores both afterwards, after a failure too",
        observed,
        ((false, false, "ContextNotActiveException"), (Vector("j"), false), (true, Vector("j")), "IllegalArgumentException", (true, true))
      )
    }

    CartSeq.reset()
    deploy("SessionCart", "SessionLifecycleRecorder", "WebStandIn")() { c =>
      val web       = c.select[WebStandIn].get
      val queue     = Queue()
      val nothing   = Contexts.capturing(queue)
      val h         = web.sessions.begin("H")
      val i         = web.sessions.begin("I")
      val completed = Promise[Unit]()
      val (capH, viaCapturing, viaPropagating, viaNothing) = web.sessions.run(h) {
        web.cart.add("h")
        val capH = Contexts.capturing(queue)
        (
          capH,
          completed.future.map(_ => web.cart.items)(using capH),
          completed.future.map(_ => web.cart.items)(using Contexts.propagating(queue)),
          Future(attempt(web.cart.items))(using nothing)
        )
      }
      web.sessions.run(i) {
        web.cart.add("i")
        completed.success(())
      }
      queue.runAll()
      web.sessions.invalidate(h)
      val stale = Future(attempt(web.cart.items))(using capH)
      queue.runAll()
      web.sessions.invalidate(i)
      val _ = Log.take()
      check(
        "7.5, XR-RS2",
        "Contexts.capturing runs every task in the snapshot taken when it is made, propagating in the submitter's; a destroyed context is inactive",
        (viaCapturing.value, viaPropagating.value, viaNothing.value, stale.value),
        (
          Some(Success(Vector("h"))),
          Some(Success(Vector("i"))),
          Some(Success("ContextNotActiveException")),
          Some(Success("ContextNotActiveException"))
        )
      )
    }

    CartSeq.reset()
    deploy("SessionCart", "SessionLifecycleRecorder", "WebStandIn")() { c =>
      val web            = c.select[WebStandIn].get
      val stray          = web.sessions.begin("K0")
      val outsideRequest = attempt(web.sessions.attach(stray))
      web.sessions.invalidate(stray)
      val _      = web.requests.activate()
      val early  = Contexts.snapshot()
      val before = attempt(web.cart.items)
      val s      = web.sessions.begin("K")
      web.sessions.attach(s)
      web.sessions.attach(s)
      web.cart.add("login")
      val late       = Contexts.snapshot()
      val laterTurns = Contexts.unbound((early.run(web.cart.items), late.run(web.cart.items)))
      web.sessions.invalidate(s)
      Log.add("invalidated during the request")
      val alive = s.isAlive
      web.requests.deactivate()
      val after = (s.isAlive, attempt(web.cart.items), attempt(web.sessions.attach(s)))
      check(
        "7.6, XR-S2",
        "a session begun in a request and attached is its session for the rest of it, in later turns too, and runs until the request ends",
        (outsideRequest, before, laterTurns, alive, after, Log.take()),
        (
          "ContextNotActiveException",
          "ContextNotActiveException",
          (Vector("login"), Vector("login")),
          true,
          (false, "ContextNotActiveException", "ContextNotActiveException"),
          Vector(
            "Initialized(Session K0):true",
            "BeforeDestroyed(Session K0):true",
            "Destroyed(Session K0):false",
            "Initialized(Session K):true",
            "invalidated during the request",
            "BeforeDestroyed(Session K):true",
            "cart#1 destroyed with [login]",
            "Destroyed(Session K):false"
          )
        )
      )
    }

    CartSeq.reset()
    deploy("SessionCart", "SessionLifecycleRecorder", "WebStandIn")() { c =>
      val web   = c.select[WebStandIn].get
      val old   = web.sessions.begin("L")
      var fresh = Option.empty[SessionState]
      val inRequest = web.sessions.run(old) {
        val _ = web.requests.activate()
        web.cart.add("anonymous")
        web.sessions.invalidate(old)
        val m = web.sessions.begin("M")
        fresh = Some(m)
        web.sessions.attach(m)
        web.cart.add("user")
        val items = web.cart.items
        web.requests.deactivate()
        Log.add("the request ends")
        (items, old.isAlive, m.isAlive)
      }
      val m     = fresh.get
      val later = (old.isAlive, web.sessions.run(m)(web.cart.items))
      web.sessions.invalidate(m)
      check(
        "7.6, XR-S2",
        "a login that invalidates the session and attaches a new one: the new one serves the rest of the request and survives it, the old one ends with it",
        (inRequest, later, Log.take()),
        (
          (Vector("user"), true, true),
          (false, Vector("user")),
          Vector(
            "Initialized(Session L):true",
            "Initialized(Session M):true",
            "the request ends",
            "BeforeDestroyed(Session L):true",
            "cart#1 destroyed with [anonymous]",
            "Destroyed(Session L):false",
            "BeforeDestroyed(Session M):true",
            "cart#2 destroyed with [user]",
            "Destroyed(Session M):false"
          )
        )
      )
    }

    // ---- S ch. 10 and 22: method invokers (phase C5 M2, 10.6)

    val invokers = Invokers()
    deploy("Concierge", "Mark", "Tally", "InspectionInterceptor", "InspectedConcierge")(invokers) { c =>
      val greeter = c.select[Concierge].get
      Log.take()
      val hello = invokers.hello.get
      check("§10.2", "an invoker calls the target method on the given instance", attempt(hello.invoke(Some(greeter), Seq("Ada"))), "Hello Ada!")
      check("§10.2.1", "no instance where the invoker looks none up", attempt(hello.invoke(None, Seq("Ada"))), "IllegalArgumentException")
      check("§10.2.1", "fewer arguments than parameters", attempt(hello.invoke(Some(greeter), Seq.empty)), "IllegalArgumentException")
      check("§10.2.1", "more arguments than parameters: the rest is ignored", attempt(hello.invoke(Some(greeter), Seq("Ada", "Bob"))), "Hello Ada!")
      check("§10.2.1", "the target method's exception propagates unchanged", attempt(invokers.fail.get.invoke(Some(greeter), Seq.empty)), "IllegalStateException")
      check("§10.2.1", "a Unit method returns ()", (attempt(invokers.touch.get.invoke(Some(greeter), Seq.empty)), Log.take()), ("()", Vector("Concierge.touch")))
      check("§10.3.1", "instance and argument lookup; their @Dependent instances are destroyed after the call",
        (attempt(invokers.shout.get.invoke(None, Seq("ada", "ignored"))), Log.take()), ("ADA!", Vector("Mark destroyed", "Concierge destroyed")))
      check("§10.3.1", "a parameterless def is a target method (10.6)", (attempt(invokers.greeting.get.invoke(None, Seq.empty)), Log.take()),
        ("hi", Vector("Concierge destroyed")))
      Gate.promise = Promise[String]()
      val later  = invokers.later.get.invoke(None, Seq("ignored")).asInstanceOf[Future[String]]
      val before = Log.take()
      Gate.promise.success("done")
      check("§10.3.1", "a Future result: the looked-up @Dependent instances are destroyed when it completes (10.6)",
        (before, later.value.map(_.get), Log.take()), (Vector(), Some("done!"), Vector("Mark destroyed", "Concierge destroyed")))
      val tally = invokers.tally.get
      check("§10.3.1", "instance lookup of a normal-scoped final class: its client proxy, through the trait's declaration (10.6)",
        (attempt(tally.invoke(None, Seq.empty)), attempt(tally.invoke(None, Seq.empty))), ("1", "2"))
      check("§10.2.1", "a given client proxy is a permissible instance",
        attempt(tally.invoke(Some(c.select[Counts].get).asInstanceOf[Option[Tally]], Seq.empty)), "3")
      check("§10.2", "a call through an invoker is a business method invocation: intercepted",
        attempt(invokers.traced.get.invoke(Some(c.select[InspectedConcierge].get), Seq("ada"))), "inspected(hi ada)")
      check("§10.3.1", "withArgumentLookup outside the parameters", invokers.outOfRange, "IllegalArgumentException")
      check("§10.3.1", "build() after the deployment was validated (10.6)", invokers.lateBuild, "IllegalStateException")
    }

    // ---- S §5.5.8, §23.1, §23.3.14, §23.3.15: the rest of the SPI (phase C5 M3)

    deploy("MeasuringInterceptor", "Measurable", "PlainPaper", "FramingDecorator", "Emblems", "Plates", "Engine")() { c =>
      val bm = c.beanManager
      check("§5.5.8", "an interceptor receives its own metadata, Interceptor[T]", attempt(c.select[Measurable].get.compute()),
        "measured by MeasuringInterceptor with Measured: 42")
      check("§5.5.8", "a decorator receives its own metadata, Decorator[T]; its @Delegate a val parameter", attempt(c.select[Paper].get.text()), "[plain by Paper]")
      val interceptors = bm.resolveInterceptors(InterceptionType.AroundInvoke, Measured())
      check("§23.1.2", "resolveInterceptors returns the interceptors' metadata",
        interceptors.map(i =>
          (i.beanClass.name, i.interceptorBindings.map(_.annotationType.simpleName), i.intercepts(InterceptionType.AroundInvoke),
            i.intercepts(InterceptionType.PostConstruct))
        ),
        Seq(("MeasuringInterceptor", Set("Measured"), true, false)))
      val measuring = interceptors.head.asInstanceOf[com.anjunar.scalaee.cdi.spi.Interceptor[Any]]
      def measuringInstance = measuring.create(bm.createCreationalContext(Some(measuring)))
      check("§23.1.2", "Interceptor.intercept calls the interceptor method on an instance of the interceptor",
        attempt(measuring.intercept(InterceptionType.AroundInvoke, measuringInstance, FixedContext("7"))), "measured by MeasuringInterceptor with Measured: 7")
      check("§23.1.2", "Interceptor.intercept for a kind of interceptor method the interceptor has not",
        attempt(measuring.intercept(InterceptionType.PreDestroy, measuringInstance, FixedContext("7"))), "IllegalArgumentException")
      check("§23.1.1", "resolveDecorators returns the decorators' metadata",
        bm.resolveDecorators(Set(Reflection.typeOf[Paper])).map(d =>
          (d.beanClass.name, d.decoratedTypes.map(_.show), d.delegateType.show, d.delegateQualifiers.map(_.annotationType.simpleName))
        ),
        Seq(("FramingDecorator", Set("Paper"), "Paper", Set("Default"))))

      val emblems     = bm.createAnnotatedType(descriptor("Emblems").asInstanceOf[ClassDescriptor[Emblems]])
      val emblemsBean = bm.getBeans(Reflection.typeOf[Emblems]).head.asInstanceOf[Bean[Emblems]]
      def method(name: String) = emblems.methods.find(_.member.name == name).get
      val producer = bm.getProducerFactory(method("make"), Some(emblemsBean)).createProducer[Emblem](None)
      check("§23.3.14", "getProducerFactory: the producer of a method without @Produces, its parameter injected",
        (attempt(producer.produce(bm.createCreationalContext[Emblem](None)).label), producer.injectionPoints.map(_.tpe.show)),
        ("emblem with Engine", Set("Engine")))
      check("§23.3.14", "a member of a class needs its declaring bean",
        attempt(bm.getProducerFactory(method("make"), None)), "IllegalArgumentException")

      val field = bm.createInjectionPoint(emblems.properties.find(_.member.name == "plate").get)
      check("§23.3.15", "createInjectionPoint for a property: its type and qualifiers, injectable",
        (field.tpe.show, field.qualifiers.map(_.annotationType.simpleName), attempt(bm.getInjectableReference(field, bm.createCreationalContext(None)))),
        ("String", Set("Named"), "AB-123"))
      val parameter = bm.createInjectionPoint(method("accept").parameters.head)
      check("§23.3.15", "createInjectionPoint for a parameter, with the parameter's qualifier",
        (parameter.tpe.show, method("accept").parameters.head.declaringCallable.member.name,
          attempt(bm.getInjectableReference(parameter, bm.createCreationalContext(None)))),
        ("String", "accept", "AB-123"))
      check("§23.3.15", "a definition error is an IllegalArgumentException: @Named without a value on a parameter, C121",
        Try(bm.createInjectionPoint(method("named").parameters.head)).fold(e => (e.getClass.getSimpleName, e.getMessage.contains("C121 ")), _ => "none"),
        ("IllegalArgumentException", true))
      check("§23.3.15", "an unsatisfied dependency is no definition error: it fails when a reference is obtained",
        attempt(bm.getInjectableReference(bm.createInjectionPoint(method("missing").parameters.head), bm.createCreationalContext(None))),
        "UnsatisfiedResolutionException")
    }

    // ---- S §5.5.8 bean metadata through Instance, S §23.6 lifecycle events after their notification (after M9)

    deploy("LooksUpItself", "Engine", "Examiners", "LookingInterceptor", "LookedAt", "PlainNote", "SigningDecorator", "ObservesWithLookup")() { c =>
      check("§5.5.8", "through an Instance injected into an observer method: unsatisfied, as injection would be a definition error",
        Log.take(), Vector("observer lookup unsatisfied: true"))
      val l    = c.select[LooksUpItself].get
      val bean = c.beanManager.getBeans(Reflection.typeOf[LooksUpItself]).head
      check("§5.5.8", "Bean[T] through Instance and Provider: the metadata of the bean that holds them",
        (l.own.get eq bean, l.own.get.name, l.provided.get eq bean, l.own.isResolvable, l.own.handles.size), (true, Some("lookups"), true, true, 1))
      check("§5.5.8", "with another type argument, or @Intercepted outside an interceptor: unsatisfied, with the reason",
        (l.other.isUnsatisfied, Try(l.other.get).failed.map(_.getMessage).getOrElse("none"), l.intercepted.isUnsatisfied),
        (true, "No bean metadata for Bean[Engine] @Default: the type argument of Bean is the class declaring the injection point, " +
          "LooksUpItself, not Bean[Engine] (S §5.5.8)", true))
      check("§5.5.8", "an Instance that is not injected belongs to no bean: no metadata", c.select[Bean[LooksUpItself]].isUnsatisfied, true)
      check("§5.5.8", "a metadata instance from an Instance is a @Dependent object it destroys", attempt(l.own.destroy(l.own.get)), "()")
      check("§5.5.8", "Bean[T] through Instance in a producer method: the producer's", attempt(c.select[Examined].get.text), "Examiners Dependent")
      check("§5.5.8", "@Intercepted Bean[?] and Interceptor[T] through Instance in an interceptor", attempt(c.select[LookedAt].get.value()),
        "looked at LookedAt by LookingInterceptor: 7")
      check("§5.5.8", "@Decorated Bean[?] and Decorator[T] through Instance in a decorator", attempt(c.select[Note].get.read()),
        "note signed by SigningDecorator for PlainNote")
    }

    locally {
      val keeps = KeepsEvents()
      deploy("Held", "HeldPart")(keeps) { c =>
        def outcome(body: => Any): String = Try(body).fold(_.getClass.getSimpleName, _ => "ok")
        check("§23.6", "an event's methods work during the notification of its observer, not in another observer's",
          keeps.seen.toVector, Vector("during PAT: ok", "PAT in ABD: IllegalStateException"))
        check("§23.6", "after its notification every method of an event throws IllegalStateException",
          Vector(
            outcome(keeps.before.get.addQualifier[Region]),
            outcome(keeps.pointConfigurator.get.transientReference(true)),
            outcome(keeps.attributes.get.configureBeanAttributes()),
            outcome(keeps.managed.get.bean),
            outcome(keeps.afterDiscovery.get.addBean[Held]()),
            outcome(keeps.validation.get.addDeploymentProblem(IllegalStateException("late")))
          ),
          Vector.fill(6)("IllegalStateException"))
        check("§23.6", "the exception names the event and the rule; the vetoes that failed left the deployment unchanged",
          (Try(keeps.attributes.get.veto()).failed.map(_.getMessage).getOrElse("none"), c.select[Held].isResolvable),
          ("ProcessBeanAttributes is used outside of the notification of its observer (S §23.6)", true))
      }
    }

    TestPlatform.drain().map(_ => segments.flatten.toVector)(using ExecutionContext.parasitic)
