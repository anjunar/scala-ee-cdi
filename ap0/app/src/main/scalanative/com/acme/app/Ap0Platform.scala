package com.acme.app

import scala.concurrent.{Await, Future}
import scala.concurrent.duration.*
import scala.util.Try

/** What the AP0 program takes from its platform (phase C6 M1): on Scala Native it waits for the asynchronous event, as
  * on the JVM; without virtual threads an asynchronous observer runs on another thread than the one that fired.
  */
object Ap0Platform:

  @volatile private var firingThread: Option[Thread] = None

  def firing[T](fire: => Future[T]): Future[T] =
    firingThread = Some(Thread.currentThread())
    fire

  /** Whether the calling observer runs asynchronously: on another thread than the one that fired. */
  def asynchronous: Boolean = firingThread.exists(_ ne Thread.currentThread())

  def continueWith[T](f: Future[T])(k: Try[T] => Unit): Unit = k(Try(Await.result(f, 10.seconds)))
