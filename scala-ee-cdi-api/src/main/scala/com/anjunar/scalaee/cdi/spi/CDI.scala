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

  /** Whether `reference` is the client proxy of a normal-scoped bean of a running container ([[ClientProxy]], 7.2;
    * since 1.1).
    */
  def isClientProxy(reference: AnyRef): Boolean

  /** The contextual instance behind `reference` if it is the client proxy of a normal-scoped bean of a running
    * container, else `None` ([[ClientProxy.unwrap]], 7.2; since 1.1).
    * @throws com.anjunar.scalaee.cdi.context.ContextNotActiveException
    *   if it is one and its bean's scope has no active context on the calling thread
    */
  def clientProxyTarget(reference: AnyRef): Option[AnyRef]

/** Client proxies (7.2) for integration code that must see the object behind a reference, as a validator does before it
  * looks up an object's class (Scala EE Validation's `Unwrapper`, its XR-V2). CDI has no such API; Weld offers
  * `WeldClientProxy`, Quarkus ArC `ClientProxy.unwrap`. Since 1.1.
  */
object ClientProxy:

  /** Whether `reference` is the client proxy of a normal-scoped bean of a running container. An interception proxy
    * (9.1) is none: it is the contextual instance itself, which [[unwrap]] returns as the container holds it.
    * @throws IllegalStateException if `scala-ee-cdi-runtime` is not part of the program
    */
  def isClientProxy(reference: Any): Boolean = reference match
    case r: AnyRef => CDIProvider.current.isClientProxy(r)
    case _         => false

  /** The object behind `reference`: for a client proxy the contextual instance of its bean in the active context of the
    * bean's scope on the calling thread, created if there is none yet, as a call through the proxy would create it; any
    * other object itself.
    * @throws com.anjunar.scalaee.cdi.context.ContextNotActiveException
    *   if `reference` is a client proxy and its bean's scope has no active context on the calling thread
    * @throws IllegalStateException if `scala-ee-cdi-runtime` is not part of the program
    */
  def unwrap[T](reference: T): T = reference match
    case r: AnyRef => CDIProvider.current.clientProxyTarget(r).fold(reference)(_.asInstanceOf[T])
    case _         => reference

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
