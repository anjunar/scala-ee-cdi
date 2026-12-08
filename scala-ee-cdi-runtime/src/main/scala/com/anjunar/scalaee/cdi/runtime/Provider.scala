package com.anjunar.scalaee.cdi.runtime

import java.util.concurrent.atomic.AtomicReference

import com.anjunar.scalaee.cdi.context.Contexts
import com.anjunar.scalaee.cdi.se.{SeContainer, SeContainerInitializer}
import com.anjunar.scalaee.cdi.spi.*
import com.anjunar.scalaee.reflection.{ClassDescriptor, Reflection}
import com.anjunar.scalaee.reflection.annotation.reflect

/** The runtime's provider for the API's seam (architecture document 12.2, 13.3), registered in
  * `META-INF/services/com.anjunar.scalaee.cdi.spi.CDIProvider` for the JVM and described for Reflection's discovery on
  * Scala.js and Scala Native (`@reflect`, phase C6). Which container `CDI.current` is: see the companion object.
  */
@reflect
final class RuntimeCDIProvider extends CDIProvider:
  def getCDI: Option[CDI]                                  = RuntimeCDIProvider.current
  def newSeContainerInitializer(): SeContainerInitializer = SeContainerInitializerImpl()
  def captureContexts(): Contexts.Snapshot                 = ContextSeam.snapshot()
  def emptyContexts(): Contexts.Snapshot                   = ContextSeam.empty

  def isClientProxy(reference: AnyRef): Boolean = RuntimeCDIProvider.clientProxyBean(reference).isDefined

  def clientProxyTarget(reference: AnyRef): Option[AnyRef] =
    RuntimeCDIProvider.clientProxyBean(reference).map((c, b) => c.rt.proxies.targetOf(b))

/** The running containers (11.5). Since 1.1 `CDI.current` is per container where several run at once, as tests run in
  * parallel do (A-C3 of the Anjunar stack plan): the container whose request or session context is active on the
  * calling thread, else the one the calling thread started, else the one started last that is still running (1.0's
  * only rule, which one running container meets alone).
  */
private[runtime] object RuntimeCDIProvider:

  private val running = new AtomicReference[Vector[Container]](Vector.empty)

  private val startedHere: ThreadLocal[Option[Container]] =
    new ThreadLocal[Option[Container]]:
      override def initialValue(): Option[Container] = None

  def current: Option[CDI] =
    val all = running.get()
    if all.size <= 1 then all.headOption
    else
      all.reverseIterator
        .find(c => c.rt.requestContext.isActive || c.rt.sessionContext.isActive)
        .orElse(startedHere.get().filter(c => all.exists(_ eq c)))
        .orElse(all.lastOption)

  /** The running container and the normal-scoped bean whose client proxy `reference` is, if it is one (7.2, 1.1). */
  def clientProxyBean(reference: AnyRef): Option[(Container, BeanImpl[Any])] =
    running.get().iterator.flatMap(c => c.rt.proxies.beanOf(reference).map(b => (c, b))).nextOption()

  def register(c: Container): Unit =
    running.updateAndGet(_ :+ c)
    startedHere.set(Some(c))

  def unregister(c: Container): Unit =
    running.updateAndGet(_.filterNot(_ eq c))
    if startedHere.get().exists(_ eq c) then startedHere.remove()

/** Weld SE's `Weld` for Scala EE CDI (S §25.1, 11.5). */
private[runtime] final class SeContainerInitializerImpl extends SeContainerInitializer:

  private var options = Options()

  def addBeanClasses(classes: ClassDescriptor[?]*): SeContainerInitializer =
    options = options.copy(beanClasses = options.beanClasses ++ classes)
    this

  def addPackages(scanRecursively: Boolean, packageNames: String*): SeContainerInitializer =
    options = options.copy(packages = options.packages ++ packageNames.map(n => (n, scanRecursively)))
    this

  def addExtensions(extensions: Extension*): SeContainerInitializer =
    options = options.copy(extensions = options.extensions ++ extensions)
    this

  def addProperty(key: String, value: Any): SeContainerInitializer =
    options = options.copy(properties = options.properties.updated(key, value))
    this

  def setProperties(properties: Map[String, Any]): SeContainerInitializer =
    options = options.copy(properties = properties)
    this

  def disableDiscovery(): SeContainerInitializer =
    options = options.copy(discovery = false)
    this

  def initialize(): SeContainer =
    val (rt, bootstrap) = Prepared.take(options).getOrElse {
      val rt        = Runtime(Reflection.registry, BootstrapMode.Run)
      val bootstrap = Bootstrap(rt, options, Level.Deployment)
      bootstrap.define()
      (rt, bootstrap)
    }
    val problems = bootstrap.afterDeploymentValidation()
    problems.warnings.foreach(w => System.err.println("[scala-ee-cdi] " + w.render))
    Validation.throwIfErrors(problems.all)
    val container = Container(rt)
    RuntimeCDIProvider.register(container)
    try rt.start()
    catch
      case t: Throwable =>
        container.close()
        throw t
    container

/** What a validation bootstrap found. */
final case class ValidationResult(diagnostics: Seq[Diagnostic], beans: Seq[String])

/** The bootstrap in validation mode (12.5): what `cdiValidate` runs in a forked JVM, through `scala-ee-cdi-validator`.
  * No contextual instance is created, no context is used, no `Startup` event is fired.
  */
object Validation:

  /** Every diagnostic of a validation bootstrap over the registry of this process's class path. */
  def run(level: Level): Seq[Diagnostic] = runWithReport(level).diagnostics

  /** The diagnostics and the beans of a validation bootstrap; `beans` are lines in a stable order, for `cdiReport`. */
  def runWithReport(level: Level): ValidationResult = runWithReport(level, Options())

  /** A validation bootstrap of a selected deployment, as `SeContainerInitializer.disableDiscovery().addBeanClasses(...)
    * .addExtensions(...)` selects it: the negative suite checks each case both ways (18.4, M1).
    */
  def runSelected(level: Level, beanClasses: Seq[ClassDescriptor[?]], extensions: Seq[Extension]): ValidationResult =
    runWithReport(level, Options(discovery = false, beanClasses = beanClasses, extensions = extensions))

  private def runWithReport(level: Level, options: Options): ValidationResult =
    val rt       = Runtime(Reflection.registry, BootstrapMode.Validate)
    val problems = Bootstrap(rt, options, level).run()
    // A normal-scoped bean's line names its scope and client proxy (7.2), or why it has none; an intercepted managed
    // bean's line how its business methods are intercepted (9.1), a decorated one by which decorators and how (9.4).
    def proxy(b: BeanImpl[?]): String =
      val client =
        if !b.normalScoped then ""
        else " @" + b.scope.simpleName + " " + rt.proxies.planOf(b).fold("no client proxy: " + _, _.describe)
      val intercepted = b match
        case m: ManagedBean[?] =>
          val how = m.interception.mode match
            case BusinessMode.Subclass      => " by its subclass"
            case BusinessMode.Delegating(p) => " through a " + p.describe
            case BusinessMode.Unintercepted => ""
          val byInterceptors = if m.interception.business.isEmpty then "" else " intercepted" + how
          val byDecorators = m.interception.decorators.fold("") { ds =>
            val through = m.interception.mode match
              case BusinessMode.Subclass      => " through its subclass"
              case BusinessMode.Delegating(p) => " through a " + p.describe
              case BusinessMode.Unintercepted => ""
            " decorated by " + ds.infos.map(_.bean.descriptor.name).mkString(", ") + (if m.interception.business.isEmpty then through else "")
          }
          byInterceptors + byDecorators
        case _ => ""
      client + intercepted
    ValidationResult(
      problems.all,
      rt.beans.map(b => b.kind + " " + b.id + " " + b.attributes.typeSeq.map(_.show).mkString("[", ", ", "]") + proxy(b)).sorted
    )

  /** Throws [[DeploymentException]] when a deployment problem is among the errors, else [[DefinitionException]] when
    * there are definition errors (11.6); every error is listed.
    */
  def throwIfErrors(diagnostics: Seq[Diagnostic]): Unit =
    val errors = diagnostics.filter(_.severity == Severity.Error)
    if errors.exists(_.code.startsWith("C2")) then throw new DeploymentException(errors)
    else if errors.nonEmpty then throw new DefinitionException(errors)

/** The bootstrap at image build time (13.1, phase C5 part two). When the native-image builder initialises this object
  * (the application's opt-in: its classes initialised at build time), it runs the definitions of the default deployment,
  * `SeContainerInitializer().initialize()` without options, and keeps the runtime in the image heap; the first such
  * `initialize()` of the process takes it and only fires `AfterDeploymentValidation` and starts the contexts. Anywhere
  * else, on the JVM and in an image initialised at run time, it holds nothing. A deployment with errors is not kept:
  * the run-time bootstrap finds and reports them again.
  */
private[runtime] object Prepared:

  private val slot: AtomicReference[Option[(Runtime, Bootstrap)]] =
    new AtomicReference(if System.getProperty("org.graalvm.nativeimage.imagecode") == "buildtime" then prepare() else None)

  private def prepare(): Option[(Runtime, Bootstrap)] =
    val rt        = Runtime(Reflection.registry, BootstrapMode.Run)
    val bootstrap = Bootstrap(rt, Options(), Level.Deployment)
    if bootstrap.define().hasErrors then None else Some((rt, bootstrap))

  /** The prepared deployment, once, for the default options only. */
  def take(options: Options): Option[(Runtime, Bootstrap)] =
    if options == Options() then slot.getAndSet(None) else None
