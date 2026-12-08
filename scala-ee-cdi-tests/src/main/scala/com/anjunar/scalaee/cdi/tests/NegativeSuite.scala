package com.anjunar.scalaee.cdi.tests

import scala.util.control.NonFatal

import com.anjunar.scalaee.cdi.runtime.{Level, Validation}
import com.anjunar.scalaee.cdi.se.SeContainerInitializer
import com.anjunar.scalaee.cdi.spi.{DefinitionException, DeploymentException, Diagnostic, Extension, Severity}
import com.anjunar.scalaee.cdi.tests.negative.*
import com.anjunar.scalaee.reflection.{ClassDescriptor, Reflection}

/** The negative suite (architecture document 18.3, 18.4 M1): one case per code of the diagnostic catalogue (17.9). Each
  * case is bootstrapped twice with the same selection of classes and extensions: at run time through
  * `SeContainerInitializer` with discovery disabled, and through the validation entry point that `cdiValidate` runs
  * (`Validation.runSelected`). Both must report the case's code; the line records every code each way, so that a new
  * cascade shows up as a difference to the expected output.
  */
object NegativeSuite:

  /** A case; `reflection` are lines of Reflection's diagnostics file for a check that only the validation run makes (C134). */
  final case class Case(code: String, title: String, classes: Seq[String], extensions: Seq[Extension] = Seq.empty, reflection: Seq[String] = Seq.empty)

  /** Reflection 1.0.2's warning R117 for `C134HiddenInject`, as its generator writes it for this module (F-AS23). */
  val C134Warning: String =
    "warning R117 scala-ee-cdi-tests/src/main/scala/com/anjunar/scalaee/cdi/tests/negative/Fixtures.scala:315:23: member " +
      "com/anjunar/scalaee/cdi/tests/negative/C134HiddenInject#service. of com.anjunar.scalaee.cdi.tests.negative.C134HiddenInject " +
      "is private and carries @com.anjunar.scalaee.cdi.inject.Inject, a framework annotation (it reaches @reflect), but the member " +
      "is not described, so no framework sees it: add `derives PrivateAccess` to " +
      "com.anjunar.scalaee.cdi.tests.negative.C134HiddenInject (ADR-027) or make the member public"

  private val Package = "com.anjunar.scalaee.cdi.tests.negative."

  private def descriptor(simpleName: String): ClassDescriptor[?] =
    Reflection.registry.find(Package + simpleName).getOrElse(throw new IllegalStateException("not described: " + simpleName))

  val cases: Seq[Case] = Seq(
    Case("C101", "two @Inject constructors (S §3.1.1)", Seq("C101TwoInjectConstructors", "ServiceImpl")),
    Case("C102", "producer with a wildcard in its result type (S §3.2)", Seq("C102Factory")),
    Case("C103", "@Inject on a val (S §3.6)", Seq("C103InjectVal", "ServiceImpl")),
    Case("C104", "type variable in the result of a producer that is not @Dependent (S §3.2)", Seq("C104Factory")),
    Case("C105", "disposer with two @Disposes parameters (S §3.4)", Seq("C105Factory")),
    Case("C106", "disposer without a producer (S §3.4.2)", Seq("C106Disposer")),
    Case("C107", "two scopes on one class (S §2.4.3)", Seq("C107TwoScopes")),
    Case("C108", "object with another scope than @Singleton (4.1)", Seq("C108DependentObject")),
    Case("C109", "InjectionPoint in a bean that is not @Dependent (S §5.5.7)", Seq("C109SingletonWithInjectionPoint")),
    Case("C110", "by-name constructor parameter (6.1)", Seq("C110ByName", "ServiceImpl")),
    Case("C111", "constructor without a dispatch case: a refinement-typed parameter (Refl. 16.6)", Seq("C111RefinedParameter")),
    Case("C112", "two @PostConstruct methods in one class (Interceptors 2.2 §2.7)", Seq("C112TwoPostConstructs")),
    Case("C113", "observer method with two event parameters (S §9.4)", Seq("C113TwoEventParameters")),
    Case("C114", "conditional observer of a @Dependent bean (S §9.4.4)", Seq("C114ConditionalDependent")),
    Case("C115", "no described constructor (6.2)", Seq("C115PrivateConstructor")),
    Case("C116", "lifecycle callback on an object (4.1)", Seq("C116ObjectCallback")),
    Case("C117", "generic class that is not @Dependent (S §3.1)", Seq("C117Generic")),
    Case("C118", "producer method of an object that is also an initializer (S §3.2)", Seq("C118Factory", "ServiceImpl")),
    Case("C118", "producer method of a class that is also an initializer (S §3.2)", Seq("C118ClassFactory", "ServiceImpl")),
    Case("C120", "Instance without an actual type argument (S §5.6)", Seq("C120RawInstance")),
    Case("C121", "@Named without a value on a constructor parameter (S §3.11)", Seq("C121NamedParameter", "ServiceImpl")),
    Case("C122", "two disposers for one producer (S §3.4.2)", Seq("C122Factory")),
    Case("C123", "generic initializer method (S §3.7)", Seq("C123GenericInitializer")),
    Case("C124", "@Typed naming a class that is no bean type (S §2.2.2)", Seq("C124TypedForeign")),
    Case("C125", "interceptor binding on a final method, which no proxy intercepts (9.5)", Seq("C125BindingOnBusinessMethod", "BoundInterceptor")),
    Case("C125", "intercepted class Reflection has no proxy for: final, without a trait (9.1)", Seq("C125NoProxy", "BoundInterceptor")),
    Case("C125", "binding on a member no trait declares, the class intercepted through its traits (9.1)", Seq("C125OffTrait", "BoundInterceptor")),
    Case("C126", "interceptor method without an InvocationContext (Interceptors 2.2 §2.5)", Seq("C126BadSignature")),
    Case("C127", "interceptor without a binding (S §9.2)", Seq("C127NoBinding")),
    Case("C128", "Bean[T] with another type argument than the class declaring the injection point (S §5.5.8)", Seq("C128WrongTypeArgument", "ServiceImpl")),
    Case("C128", "@Intercepted Bean injected into a bean that is no interceptor (S §5.5.8)", Seq("C128InterceptedInBean")),
    Case("C128", "bean metadata injected into an observer method (S §5.5.8)", Seq("C128InObserver")),
    Case("C128", "Interceptor[T] injected into a bean that is no interceptor (S §5.5.8)", Seq("C128InterceptorInBean")),
    Case("C128", "Decorator[T] injected into a bean that is no decorator (S §5.5.8)", Seq("C128DecoratorInBean")),
    Case("C130", "injection point whose type is a type variable (S §5.2.3)", Seq("C130Variable")),
    Case("C131", "decorator without a @Delegate injection point (S §20.1.1)", Seq("C131NoDelegate", "DecorableImpl")),
    Case("C131", "abstract decorator (ADR-C09)", Seq("C131AbstractDecorator", "DecorableImpl")),
    Case("C131", "@Delegate on a method parameter, outside the bean constructor (9.4)", Seq("C131DelegateElsewhere", "DecorableImpl")),
    Case("C132", "InterceptionFactory injected into a bean constructor (S §23.8)", Seq("C132Constructor")),
    Case("C132", "InterceptionFactory with a wildcard as its type argument (S §23.8)", Seq("C132Wildcard")),
    Case("C133", "asynchronous observer made transactional by a configurator (S §9.4.5)", Seq.empty, Seq(C133AsyncTransactionalExtension())),
    Case("C134", "@Inject on a private var of a class without PrivateAccess, which Reflection does not describe (F-AS23; validation only)", Seq("C134HiddenInject", "ServiceImpl"), reflection = Seq(C134Warning)),
    Case("C191", "extension whose class is not described (10.1)", Seq.empty, Seq(new Extension {})),
    Case("C192", "lifecycle observer that injects something else than BeanManager (S §11.5)", Seq.empty, Seq(C192InjectingExtension())),
    Case("C192", "lifecycle observer that throws (S §11.5)", Seq.empty, Seq(C192ThrowingExtension())),
    Case("C192", "@WithAnnotations on an observer of another event than ProcessAnnotatedType (S §11.5.6)", Seq.empty, Seq(C192WithAnnotationsExtension())),
    Case("C192", "setProducer after configureProducer in one notification (S §23.6.11)", Seq("C192Producing", "ServiceImpl"), Seq(C192ProducerExtension())),
    Case("C199", "definition error added by an extension (S §11.5.3)", Seq.empty, Seq(C199Extension())),
    Case("C199", "synthetic observer method without notifyWith (S §11.5.3)", Seq.empty, Seq(C199SyntheticObserverExtension())),
    Case("C199", "ProcessBeanAttributes sets an annotation that is not a scope (S §11.5.9)", Seq("C199Rescoped"), Seq(C199RescopingExtension())),
    Case("C199", "definition error added in ProcessInjectionTarget (S §23.6.8)", Seq("C199Targeted"), Seq(C199InjectionTargetExtension())),
    Case("C201", "unsatisfied dependency (S §5.2.2)", Seq("C201Car")),
    Case("C201", "unsatisfied although the parameter has a default value (Q-C10, 6.1)", Seq("C201WithDefault")),
    Case("C202", "ambiguous dependency (S §5.2.2)", Seq("C202Axle", "FrontWheel", "BackWheel")),
    Case("C203", "cycle of pseudo-scoped beans (6.9)", Seq("C203Chicken", "C203Egg")),
    Case("C204", "bounded wildcard against a refined type argument, which Reflection's conformance cannot decide (5.3)", Seq("C204BoundedWildcard", "RefinedBox")),
    Case("C205", "normal-scoped final class injected through its class, its client proxy implements its trait (S §3.10)", Seq("C205ClassClient", "C205FinalStore")),
    Case("C205", "normal-scoped class with neither a trait nor a class proxy, injected (S §3.10)", Seq("C205UnproxyableClient", "C205Unproxyable")),
    Case("C205", "normal-scoped class with an @Inject var, injected through its class (S §3.10, F-AS20)", Seq("C205InjectVarClient", "C205InjectVar", "ServiceImpl")),
    Case("C205", "@Dependent final class intercepted through its trait, injected through its class (9.1)", Seq("C205WrappedClient", "C205Wrapped", "BoundInterceptor")),
    Case("C205", "normal-scoped decorated class without interceptors, injected through its class (9.4, RR-30)", Seq("C205DecoratedClient", "C205DecoratedShared", "DecorableDecorator")),
    Case("C206", "decorated method that is final in a class decorated through its intercepted subclass (S §20.3)", Seq("C206FinalDecorated", "DecorableDecorator")),
    Case("C207", "InterceptionFactory of a trait no module registered a proxy for (9.6, RR-33)", Seq("C207NoShape")),
    Case("C208", "invoker for a constructor (S §10.1)", Seq("C208Target"), Seq(C208ConstructorExtension())),
    Case("C208", "invoker for a val, which is no method (10.6)", Seq("C208Target"), Seq(C208ValExtension())),
    Case("C208", "invoker for equals, a method of Any other than toString (S §10.1)", Seq("C208Target"), Seq(C208EqualsExtension())),
    Case("C208", "invoker for a method the bean class neither declares nor inherits (S §10.1)", Seq("C208Target"), Seq(C208ForeignExtension())),
    Case("C208", "invoker whose target bean is an interceptor (S §10.1)", Seq("BoundInterceptor"), Seq(C208InterceptorExtension())),
    Case("C208", "instance lookup through a client proxy that implements no declaration of the method (10.6)", Seq("C208Hidden"), Seq(C208HiddenExtension())),
    Case("C201", "invoker argument lookup without a bean (S §10.3.1)", Seq("C208Target"), Seq(C201LookupExtension())),
    Case("C202", "invoker argument lookup with two beans (S §10.3.1)", Seq("C208Target", "FrontWheel", "BackWheel"), Seq(C202LookupExtension())),
    Case("C209", "two TransactionServices beans and a transactional observer (S §9.4.5, 8.4)", Seq("C209Observer", "C209One", "C209Two")),
    Case("C299", "deployment problem added by an extension (S §11.5.4)", Seq.empty, Seq(C299Extension())),
    Case("C301", "CDI annotation on a trait, warning (4.8)", Seq("C301AnnotatedTrait", "C301Implementation")),
    Case("C301", "interceptor binding on a trait method, warning (Q-C9, 4.8)", Seq("C301TraitMethodImpl", "BoundInterceptor")),
    Case("C303", "@AroundInvoke bound to an object, whose application calls are not intercepted, warning (4.1, 9.3)", Seq("C303ObjectBound", "BoundInterceptor")),
    Case("C304", "decorator matching an object, which is not decorated, warning (4.1, 9.4)", Seq("C304DecoratedObject", "DecorableDecorator"))
  )

  private def codes(ds: Seq[Diagnostic]): String = ds.map(_.code).distinct.sorted.mkString("[", ",", "]")

  /** The run-time bootstrap: the codes of its exception, or `started` when the container starts. */
  private def bootstrap(c: Case, classes: Seq[ClassDescriptor[?]]): (String, Seq[Diagnostic]) =
    try
      SeContainerInitializer().disableDiscovery().addBeanClasses(classes*).addExtensions(c.extensions*).initialize().close()
      ("started", Seq.empty)
    catch
      case e: DeploymentException => (codes(e.problems), e.problems)
      case e: DefinitionException => (codes(e.problems), e.problems)
      case NonFatal(e)            => ("crash " + e.getClass.getSimpleName + ": " + e.getMessage, Seq.empty)

  /** One line per case: `N <code> ok|FAIL <title> bootstrap=<codes> validate=<codes> subject=<subject>`. */
  def run(): Seq[(Boolean, String)] = cases.map { c =>
    val classes            = c.classes.map(descriptor)
    val (booted, problems) = bootstrap(c, classes)
    val validation         = Validation.runSelected(Level.Deployment, classes, c.extensions, Validation.hiddenMembers(c.reflection)).diagnostics
    val validated          = codes(validation)
    val warning            = validation.exists(d => d.code == c.code && d.severity == Severity.Warning)
    // A warning, or a member only the validation run knows of (C134): the container starts.
    val bootOk             = if warning || c.reflection.nonEmpty then booted == "started" else problems.exists(_.code == c.code)
    val ok                 = bootOk && validation.exists(_.code == c.code)
    val subject            = validation.find(_.code == c.code).map(_.subject).getOrElse("-")
    (ok, "N " + c.code + " " + (if ok then "ok" else "FAIL") + " " + c.title + " bootstrap=" + booted + " validate=" + validated +
      " subject=" + subject)
  }
