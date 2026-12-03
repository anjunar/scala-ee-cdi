package com.anjunar.scalaee.cdi.runtime

import java.util.concurrent.atomic.AtomicReference

import com.anjunar.scalaee.cdi.se.{SeContainer, SeContainerInitializer}
import com.anjunar.scalaee.cdi.spi.*
import com.anjunar.scalaee.reflection.{ClassDescriptor, Reflection}

/** The runtime's provider for the API's seam (architecture document 12.2), registered in
  * `META-INF/services/com.anjunar.scalaee.cdi.spi.CDIProvider`. `CDI.current` is the container started last that is
  * still running.
  */
final class RuntimeCDIProvider extends CDIProvider:
  def getCDI: Option[CDI]                                  = RuntimeCDIProvider.current
  def newSeContainerInitializer(): SeContainerInitializer = SeContainerInitializerImpl()

private[runtime] object RuntimeCDIProvider:

  private val running = new AtomicReference[Option[Container]](None)

  def current: Option[CDI] = running.get()

  def register(c: Container): Unit = running.set(Some(c))

  def unregister(c: Container): Unit = running.updateAndGet(r => if r.contains(c) then None else r)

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
    val rt       = Runtime(Reflection.registry, BootstrapMode.Run)
    val problems = Bootstrap(rt, options, Level.Deployment).run()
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
    ValidationResult(problems.all, rt.beans.map(b => b.kind + " " + b.id + " " + b.attributes.typeSeq.map(_.show).mkString("[", ", ", "]")).sorted)

  /** Throws [[DeploymentException]] when a deployment problem is among the errors, else [[DefinitionException]] when
    * there are definition errors (11.6); every error is listed.
    */
  def throwIfErrors(diagnostics: Seq[Diagnostic]): Unit =
    val errors = diagnostics.filter(_.severity == Severity.Error)
    if errors.exists(_.code.startsWith("C2")) then throw new DeploymentException(errors)
    else if errors.nonEmpty then throw new DefinitionException(errors)
