package com.anjunar.scalaee.cdi.runtime

import scala.collection.concurrent.Map as ConcurrentMap
import scala.collection.mutable
import scala.concurrent.ExecutionContext
import scala.scalajs.concurrent.QueueExecutionContext

/** What the container takes from its platform (architecture document 13.3, phase C6): on Scala.js, which has one thread
  * and no `TrieMap` (its nodes are Java sources of the standard library), a hash map behind the concurrent map's
  * operations, and the JavaScript event loop for asynchronous observers (8.3): they run after the current task, never
  * during `fireAsync`.
  */
private[runtime] object Platform:

  def concurrentMap[K, V](): ConcurrentMap[K, V] = new SingleThreadedMap[K, V]

  /** The default executor of asynchronous observers and how to shut it down: the event loop, nothing to shut down. */
  def asyncExecutor(): (ExecutionContext, () => Unit) = (QueueExecutionContext(), () => ())

  /** `concurrent.Map` on one thread: each operation is atomic because nothing runs between its steps. */
  private final class SingleThreadedMap[K, V] extends ConcurrentMap[K, V]:
    private val underlying = mutable.HashMap.empty[K, V]

    def get(key: K): Option[V]          = underlying.get(key)
    def iterator: Iterator[(K, V)]      = underlying.iterator
    def addOne(kv: (K, V)): this.type   = { underlying.addOne(kv); this }
    def subtractOne(key: K): this.type  = { underlying.subtractOne(key); this }

    def putIfAbsent(key: K, value: V): Option[V] = underlying.get(key) match
      case found @ Some(_) => found
      case None            => underlying.update(key, value); None

    def remove(key: K, value: V): Boolean = underlying.get(key) match
      case Some(v) if v == value => underlying.remove(key); true
      case _                     => false

    def replace(key: K, oldValue: V, newValue: V): Boolean = underlying.get(key) match
      case Some(v) if v == oldValue => underlying.update(key, newValue); true
      case _                        => false

    def replace(key: K, value: V): Option[V] = underlying.get(key) match
      case found @ Some(_) => underlying.update(key, value); found
      case None            => None
