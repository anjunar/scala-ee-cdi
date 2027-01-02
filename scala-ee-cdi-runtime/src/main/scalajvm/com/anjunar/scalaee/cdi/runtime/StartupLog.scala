package com.anjunar.scalaee.cdi.runtime

import java.lang.System.Logger.Level
import java.lang.System.Logger.Level.{DEBUG, INFO}

/** What the container says of its start and its end (architecture document 11.7): on the JVM and in a native image to the
  * `System.Logger` `com.anjunar.scalaee.cdi`, so that the application's logging decides what is seen and where. The
  * methods are inline, so that a log record names the code that says something and not this object.
  */
private[runtime] object StartupLog:

  /** Asked for at each use, never kept: a container prepared while a native image is built (Prepared, 13.1) must leave no
    * logger in the image heap.
    */
  def logger: System.Logger = System.getLogger("com.anjunar.scalaee.cdi")

  /** Nothing is said while a native image is built. */
  private def speaks: Boolean = System.getProperty("org.graalvm.nativeimage.imagecode") != "buildtime"

  def tellsInfo: Boolean  = speaks && logger.isLoggable(INFO)
  def tellsDebug: Boolean = speaks && logger.isLoggable(DEBUG)

  inline def info(inline message: String): Unit  = if tellsInfo then write(INFO, message)
  inline def debug(inline message: String): Unit = if tellsDebug then write(DEBUG, message)

  /** A line that the application's logging cannot write goes to the standard error stream and never ends the start: in a
    * native image the JDK's own formatter fails with an `Error` where the image has no date names for the computer's
    * language.
    */
  inline def write(level: Level, inline message: String): Unit =
    val line = message
    try logger.log(level, line)
    catch case e: Error => aside(e, line)

  def aside(e: Error, line: String): Unit =
    val inImage = System.getProperty("org.graalvm.nativeimage.imagecode") == "runtime"
    if e.isInstanceOf[LinkageError] || (inImage && !e.isInstanceOf[VirtualMachineError]) then System.err.println("[scala-ee-cdi] " + line)
    else throw e
