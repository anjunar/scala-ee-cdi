package com.anjunar.scalaee.cdi.runtime

import java.util.concurrent.ConcurrentHashMap

import scala.collection.mutable.ArrayBuffer

import com.anjunar.scalaee.cdi.spi.{AlterableContext, Bean, Contextual, CreationalContext, InjectionPoint}
import com.anjunar.scalaee.reflection.SymbolId

/** The dependent objects of one contextual instance (architecture document 6.8), as Weld's `CreationalContextImpl`:
  * destroyed in reverse order of creation when the instance is destroyed, after its `@PreDestroy`.
  */
private[runtime] final class CreationalContextImpl[T](val contextual: Option[Contextual[T]]) extends CreationalContext[T]:

  /** The injection point of the instance this context belongs to, which its own `InjectionPoint` injection receives
    * (S §5.5.7); set by the bean before it creates the instance, so that an injection target or producer an extension
    * wrapped still finds it. `None` for a non-contextual instance or a lookup without one.
    */
  @volatile var injectionPoint: Option[InjectionPoint] = None

  /** For the context of an interceptor instance: the bean whose instance it intercepts, which an `@Intercepted Bean[?]`
    * injection receives (S §5.5.8, ADR-C17). `None` for every other context, and for the interceptors of a non-contextual
    * instance.
    */
  @volatile var intercepted: Option[Bean[?]] = None

  private final class Dependent(val bean: BeanImpl[?], val instance: Any, val context: CreationalContextImpl[?]):
    def destroy(): Unit = bean.destroyAny(instance, context)

  private val dependents = ArrayBuffer.empty[Dependent]

  def addDependent(bean: BeanImpl[?], instance: Any, context: CreationalContextImpl[?]): Unit =
    synchronized(dependents += Dependent(bean, instance, context))

  /** Destroys the dependent object `instance` if it is one of this context's (by identity). */
  def destroyDependent(instance: Any): Boolean =
    val found = synchronized {
      val i = dependents.indexWhere(_.instance.asInstanceOf[AnyRef] eq instance.asInstanceOf[AnyRef])
      if i < 0 then None else Some(dependents.remove(i))
    }
    found.foreach(_.destroy())
    found.isDefined

  def release(): Unit =
    val all = synchronized {
      val copy = dependents.toVector
      dependents.clear()
      copy
    }
    all.reverseIterator.foreach(_.destroy())

private[runtime] object CreationalContextImpl:

  /** The context of the dependents of `@TransientReference` parameters (S §6.4.2): its own, destroyed when the call
    * returns, with the intercepted bean of `parent`, so that an interceptor's transient parameter sees it too.
    */
  def transientOf(parent: CreationalContextImpl[?]): CreationalContextImpl[Any] =
    val cc = CreationalContextImpl[Any](None)
    cc.intercepted = parent.intercepted
    cc

  def of[T](cc: CreationalContext[T]): CreationalContextImpl[T] = cc match
    case impl: CreationalContextImpl[T] @unchecked => impl
    case other => throw new IllegalArgumentException("Not a creational context of this container: " + other)

/** The context of `@Dependent` (S §6.4): a new instance for every request, owned by the creational context passed in. */
private[runtime] final class DependentContext extends AlterableContext:
  def scope: SymbolId                                                                 = Sym.Dependent
  def get[T](contextual: Contextual[T], creationalContext: CreationalContext[T]): T   = contextual.create(creationalContext)
  def get[T](contextual: Contextual[T]): Option[T]                                    = None
  def isActive: Boolean                                                               = true
  def destroy(contextual: Contextual[?]): Unit                                        = ()

/** The context of `@Singleton` (7.1): one instance per bean and container, created on first use under a lock per bean
  * (7.5), destroyed at shutdown in reverse order of creation.
  */
private[runtime] final class SingletonContext extends AlterableContext:

  private final class Entry(val contextual: Contextual[Any]):
    @volatile var instance: Option[Any]            = None
    var context: Option[CreationalContext[Any]]    = None

  private val entries = new ConcurrentHashMap[Contextual[?], Entry]()
  private val created = ArrayBuffer.empty[Entry]

  def scope: SymbolId = Sym.Singleton

  def isActive: Boolean = true

  def get[T](contextual: Contextual[T], creationalContext: CreationalContext[T]): T =
    val entry = entries.computeIfAbsent(contextual, c => Entry(c.asInstanceOf[Contextual[Any]]))
    entry.instance match
      case Some(i) => i.asInstanceOf[T]
      case None =>
        entry.synchronized {
          entry.instance match
            case Some(i) => i.asInstanceOf[T]
            case None =>
              val i = contextual.create(creationalContext)
              entry.context = Some(creationalContext.asInstanceOf[CreationalContext[Any]])
              entry.instance = Some(i)
              created.synchronized(created += entry)
              i
        }

  def get[T](contextual: Contextual[T]): Option[T] =
    Option(entries.get(contextual)).flatMap(_.instance).map(_.asInstanceOf[T])

  def destroy(contextual: Contextual[?]): Unit =
    Option(entries.remove(contextual)).foreach { e =>
      created.synchronized(created -= e)
      destroyEntry(e)
    }

  /** Destroys every instance, the last created first. */
  def destroyAll(): Unit =
    val all = created.synchronized {
      val copy = created.toVector
      created.clear()
      copy
    }
    entries.clear()
    all.reverseIterator.foreach(destroyEntry)

  private def destroyEntry(e: Entry): Unit =
    e.synchronized {
      for i <- e.instance; c <- e.context do e.contextual.destroy(i, c)
      e.instance = None
    }
