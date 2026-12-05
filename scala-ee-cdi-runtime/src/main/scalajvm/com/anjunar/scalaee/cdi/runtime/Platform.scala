package com.anjunar.scalaee.cdi.runtime

import java.util.concurrent.Executors

import scala.collection.concurrent.{Map as ConcurrentMap, TrieMap}
import scala.concurrent.ExecutionContext

/** What the container takes from its platform (architecture document 13.3, phase C6): on the JVM and in a native image
  * a `TrieMap` for state shared between threads and virtual threads for asynchronous observers (8.3).
  */
private[runtime] object Platform:

  def concurrentMap[K, V](): ConcurrentMap[K, V] = TrieMap.empty[K, V]

  /** The default executor of asynchronous observers and how to shut it down; created on the first asynchronous event. */
  def asyncExecutor(): (ExecutionContext, () => Unit) =
    val executor = Executors.newVirtualThreadPerTaskExecutor()
    (ExecutionContext.fromExecutorService(executor), () => executor.shutdown())
