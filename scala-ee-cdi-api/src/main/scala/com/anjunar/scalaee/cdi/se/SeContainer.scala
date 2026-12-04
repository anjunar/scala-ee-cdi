package com.anjunar.scalaee.cdi.se

import com.anjunar.scalaee.cdi.inject.Instance
import com.anjunar.scalaee.cdi.spi.{BeanManager, CDIProvider, Extension}
import com.anjunar.scalaee.reflection.ClassDescriptor

/** Starts a container in a Scala application (S §25.1, 11.5), as Weld SE does:
  *
  * {{{
  * Using.resource(SeContainerInitializer().initialize()) { container =>
  *   container.select[OrderService].get.place(userId, 7)
  * }
  * }}}
  *
  * By default the deployment is every bean the registry knows. The options narrow what the registry offers; they never
  * add an undescribed class (closed world).
  */
abstract class SeContainerInitializer:

  /** Adds bean classes to the synthetic bean archive (used with [[disableDiscovery]]). */
  def addBeanClasses(classes: ClassDescriptor[?]*): SeContainerInitializer

  /** Adds the described classes of packages to the synthetic bean archive (used with [[disableDiscovery]]). */
  def addPackages(scanRecursively: Boolean, packageNames: String*): SeContainerInitializer

  /** Adds extension instances, in addition to the discovered ones. */
  def addExtensions(extensions: Extension*): SeContainerInitializer

  def addProperty(key: String, value: Any): SeContainerInitializer

  def setProperties(properties: Map[String, Any]): SeContainerInitializer

  /** Only the classes and packages added explicitly are discovered. */
  def disableDiscovery(): SeContainerInitializer

  /** Bootstraps the container.
    * @throws com.anjunar.scalaee.cdi.spi.DeploymentException with every problem found, if a deployment problem is among
    *   them
    * @throws com.anjunar.scalaee.cdi.spi.DefinitionException with every definition error found, if there are only those
    */
  def initialize(): SeContainer

object SeContainerInitializer:

  /** A new initializer of the runtime found on the class path (12.2). */
  def apply(): SeContainerInitializer = CDIProvider.current.newSeContainerInitializer()

  /** CDI's name for [[apply]]. */
  def newInstance(): SeContainerInitializer = apply()

/** A running container (S §25.2). `Instance[Any]`, because a producer may produce a value of a primitive type. */
trait SeContainer extends Instance[Any], AutoCloseable:

  def isRunning: Boolean

  def beanManager: BeanManager

  /** Fires `Shutdown`, destroys every context and fires `BeforeShutdown`. */
  def close(): Unit
