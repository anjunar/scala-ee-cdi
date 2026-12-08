package com.anjunar.scalaee.cdi.spi

import com.anjunar.scalaee.cdi.context.Contexts
import com.anjunar.scalaee.cdi.inject.Instance
import com.anjunar.scalaee.cdi.se.SeContainerInitializer

/** The running container, for code outside the container's reach (S §11.3.1, 6.5). Its use from inside beans is
  * discouraged, as in CDI.
  */
trait CDI extends Instance[Any]:
  def beanManager: BeanManager

object CDI:

  /** The running container. Where several run at once, as tests run in parallel do (since 1.1): the one whose request
    * or session context is active on the calling thread, else the one the calling thread started, else the one started
    * last.
    * @throws IllegalStateException if no container is running
    */
  def current: CDI =
    CDIProvider.current.getCDI.getOrElse(throw new IllegalStateException("No Scala EE CDI container is running"))

/** The seam through which the API finds `scala-ee-cdi-runtime` (12.2): one provider, found once through the platform's
  * discovery (`ProviderDiscovery`, 13.3). On the JVM and in a native image that is `ServiceLoader`, which the image builder
  * registers without metadata (Refl. 13.2); on Scala.js and Scala Native Reflection's discovery. Implemented by the
  * runtime only.
  */
trait CDIProvider:

  /** The running container, if any. */
  def getCDI: Option[CDI]

  def newSeContainerInitializer(): SeContainerInitializer

  /** Captures the contexts currently active on the calling thread (`Contexts.snapshot`, 7.5). */
  def captureContexts(): Contexts.Snapshot

  /** A snapshot of no context: its `run` unbinds the contexts of the calling thread and restores them afterwards
    * (`Contexts.unbound`, 7.5).
    */
  def emptyContexts(): Contexts.Snapshot

object CDIProvider:

  // A failure is kept and thrown on every access as it is, as Reflection's provider holder does, instead of failing this
  // object's initialisation (which would turn the next access into NoClassDefFoundError).
  private val loaded: AnyRef =
    try load()
    catch case e: IllegalStateException => e

  /** The runtime's provider.
    * @throws IllegalStateException if `scala-ee-cdi-runtime` is not part of the program, or is twice
    */
  def current: CDIProvider = loaded match
    case p: CDIProvider            => p
    case e: IllegalStateException  => throw e
    case other                     => throw new IllegalStateException(String.valueOf(other))

  private def load(): CDIProvider =
    val found = ProviderDiscovery.providers()
    if found.isEmpty then
      throw new IllegalStateException(
        "No com.anjunar.scalaee.cdi.spi.CDIProvider found: scala-ee-cdi-runtime must be part of the program"
      )
    if found.size > 1 then
      throw new IllegalStateException(
        "More than one com.anjunar.scalaee.cdi.spi.CDIProvider in the program (" + found(0).getClass.getName + " and " +
          found(1).getClass.getName + ")"
      )
    found(0)
