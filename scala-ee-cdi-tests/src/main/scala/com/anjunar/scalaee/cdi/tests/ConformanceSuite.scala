package com.anjunar.scalaee.cdi.tests

import scala.collection.mutable.ArrayBuffer
import scala.concurrent.Await
import scala.concurrent.duration.*
import scala.util.Try

import com.anjunar.scalaee.cdi.inject.{AmbiguousResolutionException, Inject, Named, Qualifiers, Singleton, UnsatisfiedResolutionException}
import com.anjunar.scalaee.cdi.se.{SeContainer, SeContainerInitializer}
import com.anjunar.scalaee.cdi.spi.{CDI, Extension, InterceptionType}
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

  private def deploy[A](classes: String*)(extensions: Extension*)(body: SeContainer => A): A =
    Log.take()
    val c = SeContainerInitializer().disableDiscovery().addBeanClasses(classes.map(descriptor)*).addExtensions(extensions*).initialize()
    try body(c)
    finally c.close()

  private val results = ArrayBuffer.empty[(Boolean, String)]

  private def check(section: String, rule: String, observed: Any, expected: Any): Unit =
    val ok = observed == expected
    results += ((ok, "S " + section + " " + (if ok then "ok" else "FAIL") + " " + rule + ": " + observed +
      (if ok then "" else " (expected " + expected + ")")))

  private def attempt(body: => Any): String = Try(body).fold(e => e.getClass.getSimpleName, String.valueOf)

  def run(): Seq[(Boolean, String)] =
    results.clear()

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

    deploy("Observers", "Fires")() { c =>
      val fires = c.select[Fires].get
      fires.event.fire(Placed(1))
      check("§9.5.2", "observers by priority, then by method; @Default only for unqualified events; EventMetadata", Log.take(),
        Vector("priority 1: 1", "@Default: 1", "supertype: Placed(1)", "metadata qualifiers=Any,Default"))
      fires.event.select(Important()).fire(Placed(2))
      check("§9.3", "a qualified event reaches observers of a subset of its qualifiers", Log.take(),
        Vector("priority 1: 2", "supertype: Placed(2)", "@Important: 2", "metadata qualifiers=Any,Important"))
      Await.result(fires.event.fireAsync(Placed(3)), 10.seconds)
      check("§9.5.1", "an asynchronous observer", Log.take(), Vector("async: 3"))
    }

    deploy("ConditionalReceiver", "Fires")() { c =>
      val fires = c.select[Fires].get
      fires.event.fire(Placed(1))
      check("§9.4.4", "a conditional observer without an instance is not notified", Log.take(), Vector.empty)
      c.select[ConditionalReceiver].get
      fires.event.fire(Placed(2))
      check("§9.4.4", "and is notified once its instance exists", Log.take(), Vector("conditional receiver created", "conditional: 2"))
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

    results.toVector
