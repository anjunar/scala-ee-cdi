package com.anjunar.scalaee.cdi.spi

import com.anjunar.scalaee.reflection.ClassDescriptor

/** Creates, injects, calls the lifecycle callbacks of and destroys instances of a described class that is not a bean
  * (CDI's `Unmanaged`, architecture document 6.5), for integration code that owns its objects:
  *
  * {{{
  * val reports  = Unmanaged(Reflection.of[LegacyReport])
  * val instance = reports.newInstance().produce().inject().postConstruct()
  * try instance.get.render()
  * finally instance.preDestroy().dispose()
  * }}}
  *
  * The class must be described by Scala EE Reflection. It is read through `BeanManager.getInjectionTargetFactory`
  * (S §23.3.13) when the `Unmanaged` is created: its injection points are resolved against the deployment then, and a
  * definition error or an unsatisfied, ambiguous or undecidable dependency is an `IllegalArgumentException`. An
  * `Unmanaged` can be held for the lifetime of the container; its instances are not meant to be shared between threads.
  */
final class Unmanaged[T](beanManager: BeanManager, descriptor: ClassDescriptor[T]):

  /** An `Unmanaged` of the running container (`CDI.current`).
    * @throws IllegalStateException if no container is running
    */
  def this(descriptor: ClassDescriptor[T]) = this(CDI.current.beanManager, descriptor)

  private val injectionTarget: InjectionTarget[T] =
    beanManager.getInjectionTargetFactory(beanManager.createAnnotatedType(descriptor)).createInjectionTarget(None)

  /** A new instance, not produced yet, with a creational context of its own. */
  def newInstance(): Unmanaged.UnmanagedInstance[T] =
    new Unmanaged.UnmanagedInstance(injectionTarget, beanManager.createCreationalContext[T](None))

object Unmanaged:

  /** One non-contextual instance through its lifecycle, as CDI's `UnmanagedInstance`: `produce()` creates it, then
    * `inject()`, `postConstruct()`, `preDestroy()` and `dispose()` act on it; each but `produce()` throws
    * `IllegalStateException` before `produce()` and after `dispose()`, `produce()` a second time. `dispose()` destroys
    * the dependent objects injected into it. Where CDI's `get()` returns `null` before `produce()`, `get` throws.
    */
  final class UnmanagedInstance[T] private[spi] (target: InjectionTarget[T], context: CreationalContext[T]):

    private var instance: Option[T] = None
    private var disposed            = false

    /** The instance; after `dispose()` the destroyed one, as in CDI.
      * @throws IllegalStateException before `produce()`
      */
    def get: T = instance.getOrElse(throw new IllegalStateException("Trying to call get before produce() was called"))

    /** Creates the instance: calls its constructor with the injected arguments, builds its interceptors. */
    def produce(): UnmanagedInstance[T] =
      if instance.isDefined then throw new IllegalStateException("Trying to call produce() on an already produced instance")
      instance = Some(target.produce(context))
      this

    /** Sets the injected properties and calls the initializer methods. */
    def inject(): UnmanagedInstance[T] =
      target.inject(produced("inject"), context)
      this

    /** Calls the `@PostConstruct` callback, through its interceptors. */
    def postConstruct(): UnmanagedInstance[T] =
      target.postConstruct(produced("postConstruct"))
      this

    /** Calls the `@PreDestroy` callback, through its interceptors. */
    def preDestroy(): UnmanagedInstance[T] =
      target.preDestroy(produced("preDestroy"))
      this

    /** Disposes of the instance and destroys its dependent objects. */
    def dispose(): UnmanagedInstance[T] =
      val i = produced("dispose")
      disposed = true
      target.dispose(i)
      context.release()
      this

    private def produced(op: String): T =
      val i = instance.getOrElse(throw new IllegalStateException("Trying to call " + op + "() before produce() was called"))
      if disposed then throw new IllegalStateException("Trying to call " + op + "() on an already disposed instance")
      i
