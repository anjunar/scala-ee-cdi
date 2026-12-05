package com.acme.lib

import scala.annotation.StaticAnnotation
import scala.collection.mutable.ArrayBuffer

import com.anjunar.scalaee.cdi.context.Dependent
import com.anjunar.scalaee.cdi.inject.*
import com.anjunar.scalaee.cdi.interceptor.Nonbinding

// AP0 fixture, library module (architecture document 17.3): beans, qualifiers and a stereotype that the application
// module uses, so that discovery and resolution cross modules.

@Qualifier final class Premium extends StaticAnnotation

/** A qualifier with a binding member and a `@Nonbinding` one (check 3). */
@Qualifier final class Region(val code: String, @Nonbinding val note: String = "") extends StaticAnnotation

/** A user stereotype that declares `@Singleton` (4.5). */
@Stereotype @Singleton final class Service extends StaticAnnotation

trait PaymentGateway:
  def charge(amount: Int): String

@Dependent class StandardGateway extends PaymentGateway:
  def charge(amount: Int): String = "standard:" + amount

@Dependent @Premium class PremiumGateway extends PaymentGateway:
  def charge(amount: Int): String = "premium:" + amount

/** Depends on a bean only the application provides (check 12): library validation must not report it. Its type is a
  * JDK class that Scala.js and Scala Native have too (phase C6 M1; `java.time.Clock` before, which they do not have).
  */
@Dependent class Stamp(@Named("node") id: java.util.UUID):
  def node: String = id.toString

/** The trace the checks print; both modules write to it. */
object Trace:
  private val lines = ArrayBuffer.empty[String]
  def add(line: String): Unit  = synchronized(lines += line)
  def drain(): Vector[String] = synchronized {
    val all = lines.toVector
    lines.clear()
    all
  }
