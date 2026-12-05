package com.anjunar.scalaee.cdi.tests

import scala.concurrent.{Await, Future}
import scala.concurrent.duration.*

/** What the test program takes from its platform (phase C6 M2): on the JVM, in a native image and on Scala Native a group
  * of checks that completes in a future is waited for at once, in its place.
  */
private[tests] object TestPlatform:

  def later(group: () => Future[Unit]): Unit = Await.result(group(), 30.seconds)

  /** Waits for `f` where the platform can, so that what follows runs on this thread. */
  def settle[T](f: Future[T]): Future[T] = Future.fromTry(scala.util.Try(Await.result(f, 30.seconds)))

  def drain(): Future[Unit] = Future.unit

  def exit(code: Int): Unit = System.exit(code)
