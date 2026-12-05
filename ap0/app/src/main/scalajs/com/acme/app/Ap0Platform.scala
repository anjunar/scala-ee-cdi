package com.acme.app

import scala.concurrent.Future
import scala.scalajs.concurrent.QueueExecutionContext
import scala.util.Try

/** What the AP0 program takes from its platform (phase C6 M1): Scala.js has one thread and cannot block, so the program
  * continues when the asynchronous event's future completes, and an asynchronous observer runs in a later task of the
  * event loop, after `fireAsync` has returned.
  */
object Ap0Platform:

  private var insideFire = false

  def firing[T](fire: => Future[T]): Future[T] =
    insideFire = true
    try fire
    finally insideFire = false

  /** Whether the calling observer runs asynchronously: not inside the call that fired. */
  def asynchronous: Boolean = !insideFire

  def continueWith[T](f: Future[T])(k: Try[T] => Unit): Unit = f.onComplete(k)(using QueueExecutionContext())
