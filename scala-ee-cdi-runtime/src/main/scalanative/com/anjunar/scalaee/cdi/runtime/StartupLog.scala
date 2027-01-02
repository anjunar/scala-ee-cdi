package com.anjunar.scalaee.cdi.runtime

/** What the container says of its start and its end (architecture document 11.7): on Scala Native, which has no
  * `System.Logger`, lines on the standard error stream, and only where the system property
  * `com.anjunar.scalaee.log` is `info` or `debug` (`System.setProperty` before the container starts).
  */
private[runtime] object StartupLog:

  private def level: String | Null = System.getProperty("com.anjunar.scalaee.log")

  def tellsDebug: Boolean = level == "debug"
  def tellsInfo: Boolean  = level == "info" || tellsDebug

  def say(message: String): Unit = System.err.println("[scala-ee-cdi] " + message)

  inline def info(inline message: String): Unit  = if tellsInfo then say(message)
  inline def debug(inline message: String): Unit = if tellsDebug then say(message)
