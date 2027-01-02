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
    val begun = System.nanoTime()
    StartupLog.info("CDI starts")
    val (rt, bootstrap) = Prepared.take(options).getOrElse {
      val rt        = Runtime(Reflection.registry, BootstrapMode.Run)
      val bootstrap = Bootstrap(rt, options, Level.Deployment)
      bootstrap.define()
      (rt, bootstrap)
    }
    if StartupLog.tellsInfo then tellDefinitions(rt, begun)
    // The application context is active from AfterDeploymentValidation on, so that its observers may use
    // application-scoped beans (S §26.1.1; Weld's is always active; 1.1, the stack's F-C4-13); @Initialized and Startup
    // follow in rt.start(), as in Weld SE. A problem found there destroys what the observers created.
    rt.applicationContext.open()
    val problems =
      try bootstrap.afterDeploymentValidation()
      catch
        case t: Throwable =>
          rt.discard()
          throw t
    problems.warnings.foreach(w => System.err.println("[scala-ee-cdi] " + w.render))
    if problems.hasErrors then rt.discard()
    Validation.throwIfErrors(problems.all)
    StartupLog.info("CDI has validated the deployment, " + Elapsed.since(begun) + " after its start")
    val container = Container(rt)
    RuntimeCDIProvider.register(container)
    try rt.start()
    catch
      case t: Throwable =>
        container.close()
        throw t
    StartupLog.info("CDI is up after " + Elapsed.since(begun))
    container

  /** What the definitions are (11.7): how many of each kind, and at the level of debugging every one of them. */
  private def tellDefinitions(rt: Runtime, begun: Long): Unit =
    StartupLog.info(rt.extensions.size.toString + " extensions: " + rt.extensions.map(_.beanClass.name).sorted.mkString(", "))
    val (extensions, beans) = rt.beans.partition(_.isInstanceOf[ExtensionBean[?]])
    val kinds = beans.groupBy(_.kind).toSeq.map((k, bs) => (k, bs.size)).sortBy((k, n) => (-n, k))
    StartupLog.info(
      beans.size.toString + " beans (" + kinds.map((k, n) => k + ": " + n).mkString(", ") + "), " + rt.observerResolver.size + " observers, " +
        rt.interceptors.size + " interceptors, " + rt.decorators.size + " decorators, defined in " + Elapsed.since(begun)
    )
    if StartupLog.tellsDebug then
      (beans ++ extensions).sortBy(b => (b.kind, b.id)).foreach(b => StartupLog.debug(b.toString + " @" + b.scope.simpleName))
      rt.interceptors.foreach(i => StartupLog.debug("interceptor " + i.bean.id))
      rt.decorators.foreach(d => StartupLog.debug("decorator " + d.bean.id))

/** How long something took, as the log tells it (11.7). */
private[runtime] object Elapsed:
  def since(begun: Long): String = ((System.nanoTime() - begun) / 1000000L).toString + " ms"

/** What a validation bootstrap found. */
final case class ValidationResult(diagnostics: Seq[Diagnostic], beans: Seq[String])

/** A member that carries a CDI annotation and that Reflection does not describe (F-AS23): a private or protected member
  * of a class without `derives PrivateAccess`, or of an object or trait, which have none. Read by
  * [[Validation.hiddenMembers]] from Reflection's warning R117; `owner` is `class`, `object` or `trait`, `position`
  * the member's source position as the generator wrote it.
  */
final case class HiddenMember(className: String, member: String, visibility: String, annotations: Seq[String], owner: String, position: String):
  def subject: String = className + "." + member

/** The bootstrap in validation mode (12.5): what `cdiValidate` runs in a forked JVM, through `scala-ee-cdi-validator`.
  * No contextual instance is created, no context is used, no `Startup` event is fired.
  */
object Validation:

  /** Every diagnostic of a validation bootstrap over the registry of this process's class path. */
  def run(level: Level): Seq[Diagnostic] = runWithReport(level).diagnostics

  /** The diagnostics and the beans of a validation bootstrap; `beans` are lines in a stable order, for `cdiReport`. */
  def runWithReport(level: Level): ValidationResult = runWithReport(level, Options(), Seq.empty)

  /** As [[runWithReport]], with the members that carry a CDI annotation and that Reflection does not describe, read
    * from its generator's warnings by [[hiddenMembers]]: each is the definition error C134 (12.5, F-AS23).
    */
  def runWithReport(level: Level, hidden: Seq[HiddenMember]): ValidationResult = runWithReport(level, Options(), hidden)

  /** A validation bootstrap of a selected deployment, as `SeContainerInitializer.disableDiscovery().addBeanClasses(...)
    * .addExtensions(...)` selects it: the negative suite checks each case both ways (18.4, M1).
    */
  def runSelected(level: Level, beanClasses: Seq[ClassDescriptor[?]], extensions: Seq[Extension]): ValidationResult =
    runSelected(level, beanClasses, extensions, Seq.empty)

  /** As [[runSelected]], with hidden members as in [[runWithReport]]; only those of the selected classes count. */
  def runSelected(level: Level, beanClasses: Seq[ClassDescriptor[?]], extensions: Seq[Extension], hidden: Seq[HiddenMember]): ValidationResult =
    runWithReport(level, Options(discovery = false, beanClasses = beanClasses, extensions = extensions), hidden)

  /** The annotations by which the container finds a member: injection, producers, lifecycle callbacks and interceptor
    * methods. A private or protected member that carries one in a class without `derives PrivateAccess` is not
    * described by Reflection, so no bootstrap sees it (F-AS23).
    */
  private val MemberAnnotations = Set(
    "com.anjunar.scalaee.cdi.inject.Inject",
    "com.anjunar.scalaee.cdi.inject.Produces",
    "com.anjunar.scalaee.annotation.PostConstruct",
    "com.anjunar.scalaee.annotation.PreDestroy",
    "com.anjunar.scalaee.cdi.interceptor.AroundInvoke",
    "com.anjunar.scalaee.cdi.interceptor.AroundConstruct"
  )

  /** Reflection's warning R117 (from 1.0.2), as its generator writes it into the module's diagnostics file:
    * `warning R117 <position>: member <symbol> of <class> is private|protected and carries @a.B, @c.D, a framework
    * annotation ...`; `error` instead of `warning` under `reflectionFatalWarnings`.
    */
  private val R117 = """^(?:warning|error) R117 (.+?): member (\S+) of (\S+) is (private|protected) and carries (.+?), a framework annotation.*$""".r

  /** The members of Reflection's R117 lines that carry an annotation of [[MemberAnnotations]]; other lines are ignored,
    * so the whole diagnostics file may be passed.
    */
  def hiddenMembers(lines: Seq[String]): Seq[HiddenMember] = lines.flatMap {
    case line @ R117(position, symbol, className, visibility, carried) =>
      val annotations = carried.split(", ").toSeq.map(_.stripPrefix("@")).filter(MemberAnnotations)
      val owner =
        if line.contains("an object has no PrivateAccess") then "object"
        else if line.contains("a trait has no PrivateAccess") then "trait"
        else "class"
      if annotations.isEmpty then None else Some(HiddenMember(className, memberName(symbol), visibility, annotations, owner, position))
    case _ => None
  }

  /** `a/B#c.` and `a/B.c().` (Reflection's symbol of a member) to `c`. */
  private def memberName(symbol: String): String =
    val bare = symbol.stripSuffix(".").replaceAll("""\(\+?\d*\)$""", "")
    bare.substring(bare.lastIndexWhere(c => c == '#' || c == '.' || c == '/') + 1)

  private def hiddenProblem(h: HiddenMember): Diagnostic =
    val carried = h.annotations.map(a => "@" + a.substring(a.lastIndexOf('.') + 1)).mkString(", ")
    val (owner, fix) =
      if h.owner == "class" then
        (
          "a class without `derives PrivateAccess`",
          "add `derives PrivateAccess` to " + h.className + " (Reflection's ADR-027) or make the member public" +
            (if h.annotations.contains("com.anjunar.scalaee.cdi.inject.Inject") then "; or inject through the constructor" else "")
        )
      else
        val kind = if h.owner == "object" then "an object" else "a trait"
        (kind, "make the member public: " + kind + " has no PrivateAccess")
    Diagnostic(
      Codes.HiddenMember,
      Severity.Error,
      h.subject,
      h.member + " is " + h.visibility + " and carries " + carried + ", but Reflection describes no " + h.visibility +
        " member of " + owner + ", so the container never sees it: " + fix + " (Reflection's R117 at " + h.position + ")"
    )

  private def runWithReport(level: Level, options: Options, hidden: Seq[HiddenMember]): ValidationResult =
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
    // C134 (F-AS23): the bootstrap cannot see these members; with discovery disabled only those of the selected classes.
    val selected = if options.discovery then None else Some(options.beanClasses.map(_.fullName).toSet)
    val hiddenProblems = hidden.filter(h => selected.forall(_.contains(h.className))).distinct.map(hiddenProblem)
    ValidationResult(
      problems.all.prependedAll(hiddenProblems), // the bootstrap's Vector, as before C134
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
