package com.anjunar.scalaee.cdi.runtime

import java.util.concurrent.{Executors, ThreadFactory}

import scala.collection.concurrent.{Map as ConcurrentMap, TrieMap}
import scala.concurrent.ExecutionContext

/** What the container takes from its platform (architecture document 13.3, phase C6): on Scala Native a `TrieMap` for
  * state shared between threads and, without virtual threads, a cached pool of daemon threads for asynchronous
  * observers (8.3), shut down with the container as the JVM's executor is.
  */
private[runtime] object Platform:

  def concurrentMap[K, V](): ConcurrentMap[K, V] = TrieMap.empty[K, V]

  /** The default executor of asynchronous observers and how to shut it down; created on the first asynchronous event. */
  def asyncExecutor(): (ExecutionContext, () => Unit) =
    val daemons: ThreadFactory = r =>
      val t = new Thread(r, "scala-ee-cdi-async")
      t.setDaemon(true)
      t
    val executor = Executors.newCachedThreadPool(daemons)
    (ExecutionContext.fromExecutorService(executor), () => executor.shutdown())
