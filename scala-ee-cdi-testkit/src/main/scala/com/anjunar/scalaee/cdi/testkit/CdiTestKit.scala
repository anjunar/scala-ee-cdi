package com.anjunar.scalaee.cdi.testkit

import scala.annotation.StaticAnnotation

import com.anjunar.scalaee.annotation.Priority
import com.anjunar.scalaee.cdi.context.{RequestContextController, SessionContextController}
import com.anjunar.scalaee.cdi.event.Observes
import com.anjunar.scalaee.cdi.inject.{Instance, Qualifiers}
import com.anjunar.scalaee.cdi.se.{SeContainer, SeContainerInitializer}
import com.anjunar.scalaee.cdi.spi.{AfterBeanDiscovery, BeanManager, Extension, ProcessAnnotatedType}
import com.anjunar.scalaee.reflection.{ClassDescriptor, Reflection, Type, TypeToken}
import com.anjunar.scalaee.reflection.annotation.reflect

/** A container per test (architecture document 12.1, 18.7 M2), in the spirit of Weld Testing's `WeldInitiator`: the
  * bean classes a test chooses, alternatives selected for this container only, mocks that replace beans, and the request
  * and session contexts on demand. It needs no test framework: [[run]] starts a container, runs the test and closes it,
  * and [[start]] returns one for a framework's fixture.
  *
  * {{{
  * CdiTestKit
  *   .of(Reflection.of[OrderService], Reflection.of[JpaOrders], Reflection.of[InMemoryOrders])
  *   .alternatives(Reflection.of[InMemoryOrders])
  *   .mock[Clock](FixedClock(42))
  *   .run { c => c.inRequest(c.select[OrderService].get.report) }
  * }}}
  *
  * A selected alternative must be an alternative (`@Alternative`, directly or through a stereotype); it is enabled with
  * priority [[CdiTestKit.SelectedPriority]], above every application priority. A mock is a synthetic `@Dependent`
  * alternative of priority [[CdiTestKit.MockPriority]], above the selected alternatives, whose bean types are the mocked
  * type and `Any`; it wins every injection point its type and qualifiers satisfy, and the container never destroys it.
  * Nothing here adds a class the registry does not describe (closed world, 3.2).
  */
final class CdiTestKit private (
    discovery: Boolean,
    beanClasses: Vector[ClassDescriptor[?]],
    selected: Vector[ClassDescriptor[?]],
    mocks: Vector[CdiTestKit.Mock],
    extensions: Vector[Extension],
    properties: Map[String, Any]
):

  private def copy(
      beanClasses: Vector[ClassDescriptor[?]] = beanClasses,
      selected: Vector[ClassDescriptor[?]] = selected,
      mocks: Vector[CdiTestKit.Mock] = mocks,
      extensions: Vector[Extension] = extensions,
      properties: Map[String, Any] = properties
  ): CdiTestKit = new CdiTestKit(discovery, beanClasses, selected, mocks, extensions, properties)

  /** Adds bean classes to the deployment. */
  def beans(classes: ClassDescriptor[?]*): CdiTestKit = copy(beanClasses = beanClasses ++ classes)

  /** Selects alternatives for this container only; each must also be among the deployment's classes. */
  def alternatives(classes: ClassDescriptor[?]*): CdiTestKit = copy(selected = selected ++ classes)

  /** Replaces the beans of type `T` with these qualifiers (`@Default` without any) by `instance`. */
  def mock[T](instance: T, qualifiers: StaticAnnotation*)(using token: TypeToken[T]): CdiTestKit =
    copy(mocks = mocks :+ CdiTestKit.Mock(token.tpe, instance, qualifiers.toVector))

  /** Adds portable extensions, in addition to the discovered ones. */
  def extensions(es: Extension*): CdiTestKit = copy(extensions = extensions ++ es)

  /** Adds a container property (`SeContainerInitializer.addProperty`). */
  def property(key: String, value: Any): CdiTestKit = copy(properties = properties.updated(key, value))

  /** Bootstraps the container.
    * @throws com.anjunar.scalaee.cdi.spi.DeploymentException with every problem found, if a deployment problem is among
    *   them
    * @throws com.anjunar.scalaee.cdi.spi.DefinitionException with every definition error found, if there are only those
    * @throws IllegalArgumentException if a selected class is not an alternative of the deployment
    */
  def start(): TestContainer =
    val init0 = SeContainerInitializer()
    val init1 = if discovery then init0 else init0.disableDiscovery()
    val init2 = init1.addBeanClasses(beanClasses*).setProperties(properties)
    val kit   = TestKitExtension(selected.map(_.fullName).toSet, mocks)
    val container = init2.addExtensions((extensions :+ kit)*).initialize()
    val notAlternatives = selected.filterNot(d => container.beanManager.getBeans(d.tpe, Qualifiers.Any()).exists(b => b.beanClass.fullName == d.fullName && b.isAlternative))
    if notAlternatives.nonEmpty then
      container.close()
      throw new IllegalArgumentException(
        "not an alternative of the deployment, so it cannot be selected: " + notAlternatives.map(_.fullName).mkString(", ")
      )
    TestContainer(container)

  /** Starts a container, runs `test` with it and closes it, also when `test` throws. */
  def run[A](test: TestContainer => A): A =
    val c = start()
    try test(c)
    finally c.close()

object CdiTestKit:

  /** The priority of a selected alternative: above every application priority, below a mock. */
  final val SelectedPriority: Int = Int.MaxValue - 1

  /** The priority of a mock. */
  final val MockPriority: Int = Int.MaxValue

  private[testkit] final case class Mock(tpe: Type, instance: Any, qualifiers: Vector[StaticAnnotation])

  /** A deployment of exactly these classes, discovery disabled (Weld Testing's `WeldInitiator.of`). */
  def of(classes: ClassDescriptor[?]*): CdiTestKit = new CdiTestKit(false, classes.toVector, Vector.empty, Vector.empty, Vector.empty, Map.empty)

  /** The deployment the registry describes, as an application's (Weld Testing's `performDefaultDiscovery`). */
  def performDefaultDiscovery(): CdiTestKit = new CdiTestKit(true, Vector.empty, Vector.empty, Vector.empty, Vector.empty, Map.empty)

/** A running test container: the SE container and the contexts a test activates. */
final class TestContainer private[testkit] (val container: SeContainer) extends AutoCloseable:

  /** The container's `BeanManager`. */
  def beanManager: BeanManager = container.beanManager

  /** Programmatic lookup, as `SeContainer.select[U]`. */
  def select[U](using TypeToken[U]): Instance[U] = container.select[U]

  /** Runs `body` in a request context, activated for it unless one is active already (S §6.5.2.1). */
  def inRequest[A](body: => A): A =
    val controller = container.select[RequestContextController].get
    val activated  = controller.activate()
    try body
    finally if activated then controller.deactivate()

  /** Runs `body` as one request of a new session, which is invalidated afterwards (7.6). */
  def inSession[A](body: => A): A =
    val sessions = container.select[SessionContextController].get
    val session  = sessions.begin("cdi-test-kit")
    try sessions.run(session)(body)
    finally sessions.invalidate(session)

  /** The session context's SPI, for tests that span several requests of a session (7.6). */
  def sessions: SessionContextController = container.select[SessionContextController].get

  def close(): Unit = container.close()

/** The test kit's portable extension: raises the selected alternatives to [[CdiTestKit.SelectedPriority]] and adds the
  * mocks as synthetic alternatives (S §11.5.4, §11.5.3).
  */
@reflect final class TestKitExtension private[testkit] (selected: Set[String], mocks: Vector[CdiTestKit.Mock]) extends Extension:

  private val priority = Reflection.typeOf[Priority].classSymbol

  def select(@Observes event: ProcessAnnotatedType[?]): Unit =
    if selected.contains(event.annotatedType.descriptor.fullName) then
      val _ = event
        .configureAnnotatedType()
        .remove(a => priority.contains(a.annotationType))
        .add(Priority(CdiTestKit.SelectedPriority))

  def addMocks(@Observes event: AfterBeanDiscovery): Unit =
    for m <- mocks do
      val _ = event
        .addBean[Any]()
        .types(m.tpe, Reflection.typeOf[Any])
        .qualifiers(m.qualifiers*)
        .alternative(true)
        .priority(CdiTestKit.MockPriority)
        .createWith[Any](_ => m.instance)
