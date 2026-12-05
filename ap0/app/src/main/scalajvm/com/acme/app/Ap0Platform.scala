package com.acme.app

import scala.concurrent.{Await, Future}
import scala.concurrent.duration.*
import scala.util.Try

/** What the AP0 program takes from its platform (phase C6 M1): on the JVM and in a native image it waits for the
  * asynchronous event, and an asynchronous observer runs on a virtual thread, the container's default executor (8.3).
  */
object Ap0Platform:

  def firing[T](fire: => Future[T]): Future[T] = fire

  /** Whether the calling observer runs asynchronously: on a virtual thread. */
  def asynchronous: Boolean = Thread.currentThread().isVirtual

  def continueWith[T](f: Future[T])(k: Try[T] => Unit): Unit = k(Try(Await.result(f, 10.seconds)))
