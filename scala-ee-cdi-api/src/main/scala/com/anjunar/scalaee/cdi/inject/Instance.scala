package com.anjunar.scalaee.cdi.inject

import scala.annotation.StaticAnnotation

import com.anjunar.scalaee.cdi.spi.Bean
import com.anjunar.scalaee.reflection.TypeToken

/** Provides instances of `T` (JSR 330's `Provider`, S §5.6). */
trait Provider[+T]:
  def get: T

/** Programmatic lookup (S §5.6, 6.5). Deliberately not a Scala collection: `Iterable.toString` iterates, so logging an
  * `Instance` would create every bean it can resolve.
  *
  * `select` is one method for both of CDI's forms (E-C9): without a type argument Scala infers `U = T`, so
  * `instances.select(Named("orders"))` keeps the required type, and `instances.select[JpaRepository]()` narrows it. Two
  * overloads, as in CDI, are ambiguous in Scala 3.
  */
trait Instance[T] extends Provider[T]:

  /** The instance of the one bean that resolves.
    * @throws UnsatisfiedResolutionException if no bean resolves
    * @throws AmbiguousResolutionException if more than one does
    */
  def get: T

  /** A child `Instance` for the required type `U` and these qualifiers in addition to the current ones (Scala
    * annotation instances, e.g. `Named("orders")`).
    * @throws IllegalArgumentException if a qualifier is given twice, or an argument is not a qualifier
    */
  def select[U <: T](qualifiers: StaticAnnotation*)(using TypeToken[U]): Instance[U]

  /** An instance of every bean that resolves, created as it is reached. */
  def iterator: Iterator[T]

  def foreach[U](f: T => U): Unit

  def isUnsatisfied: Boolean

  def isAmbiguous: Boolean

  def isResolvable: Boolean = !isUnsatisfied && !isAmbiguous

  /** Destroys a `@Dependent` instance this `Instance` created (S §5.6.1); for other scopes the context's instance. */
  def destroy(instance: T): Unit

  /** A lazy handle on the one bean that resolves; nothing is created before `Handle.get`. */
  def handle: Instance.Handle[T]

  /** A lazy handle per bean that resolves. */
  def handles: Iterator[Instance.Handle[T]]

object Instance:

  /** A lazily created contextual reference (S §5.6.1). `close()` destroys a `@Dependent` instance. */
  trait Handle[T] extends AutoCloseable:
    def get: T
    def bean: Bean[T]
    def destroy(): Unit
    override def close(): Unit = destroy()
