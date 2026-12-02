package com.acme.lib

import scala.collection.mutable.ArrayBuffer

import com.anjunar.scalaee.cdi.event.Observes
import com.anjunar.scalaee.cdi.inject.{Named, Singleton}
import com.anjunar.scalaee.cdi.spi.*
import com.anjunar.scalaee.reflection.Reflection

/** The product of the synthetic bean (check 13). */
final class Greeter(val greeting: String)

/** The AP0 portable extension (17.3, check 13): records the lifecycle events in the order it sees them, vetoes one class
  * in `ProcessAnnotatedType`, adds a synthetic `@Singleton` bean with a Scala function in `AfterBeanDiscovery`.
  */
final class Ap0Extension extends Extension:

  private val seen = ArrayBuffer.empty[String]

  private def record(event: String): Unit =
    synchronized {
      if seen.lastOption.forall(!_.startsWith(event)) then seen += event + " x1"
      else
        val count = seen.last.stripPrefix(event + " x").toInt
        seen(seen.size - 1) = event + " x" + (count + 1)
    }

  def events: Vector[String] = synchronized(seen.toVector)

  def beforeDiscovery(@Observes event: BeforeBeanDiscovery): Unit = record("BeforeBeanDiscovery")

  def processType(@Observes event: ProcessAnnotatedType[?]): Unit =
    record("ProcessAnnotatedType")
    if event.annotatedType.descriptor.name == "VetoedByExtension" then event.veto()

  def afterTypes(@Observes event: AfterTypeDiscovery): Unit = record("AfterTypeDiscovery")

  def processBean(@Observes event: ProcessBean[?]): Unit = record("ProcessBean")

  def afterDiscovery(@Observes event: AfterBeanDiscovery): Unit =
    record("AfterBeanDiscovery")
    event
      .addBean[Greeter]()
      .types(Reflection.typeOf[Greeter])
      .qualifiers(Named("greeter"))
      .scope[Singleton]
      .createWith[Greeter](_ => Greeter("hello from a synthetic bean"))

  def afterValidation(@Observes event: AfterDeploymentValidation, manager: BeanManager): Unit =
    record("AfterDeploymentValidation(" + manager.bootstrapMode + ")")

  def beforeShutdown(@Observes event: BeforeShutdown): Unit =
    record("BeforeShutdown")
    Trace.add("C13 BeforeShutdown observed")
