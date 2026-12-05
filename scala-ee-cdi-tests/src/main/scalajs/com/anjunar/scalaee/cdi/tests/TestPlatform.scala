package com.anjunar.scalaee.cdi.tests

import scala.collection.mutable.ArrayBuffer
import scala.concurrent.{ExecutionContext, Future}
import scala.scalajs.js

/** What the test program takes from its platform (phase C6 M2): on Scala.js, which cannot block, a group of checks that
  * completes in a future is queued and run by [[drain]] after the synchronous checks, one group after the other; its
  * lines keep their place in the output (ConformanceSuite's segments).
  */
private[tests] object TestPlatform:

  private val queued = ArrayBuffer.empty[() => Future[Unit]]

  def later(group: () => Future[Unit]): Unit = queued += group

  /** Nothing to wait for: what follows runs when `f` completes. */
  def settle[T](f: Future[T]): Future[T] = f

  def drain(): Future[Unit] =
    if queued.isEmpty then Future.unit
    else
      val group = queued.remove(0)
      group().flatMap(_ => drain())(using ExecutionContext.parasitic)

  /** Node.js ends with this code once the event loop is empty. */
  def exit(code: Int): Unit = js.Dynamic.global.process.exitCode = code
