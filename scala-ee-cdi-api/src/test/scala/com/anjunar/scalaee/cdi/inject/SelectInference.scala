package com.anjunar.scalaee.cdi.inject

import scala.annotation.StaticAnnotation

import com.anjunar.scalaee.reflection.TypeToken

// Evidence E-C9, part 7: the two select methods of the API with Reflection's TypeToken macro, in the patterns that
// matter: qualifiers only, type only, chained, and the result used directly (`.get.call(...)`).
// Run: sbt "api/Test/runMain com.anjunar.scalaee.cdi.inject.SelectInference"

trait Animal:
  def sound: String
final class Dog extends Animal:
  def sound: String = "woof"

/** Records the type and the qualifiers of every `select`; `get` makes a Dog. */
final class RecordingInstance[T](path: String) extends Instance[T]:
  def get: T                                                             = Dog().asInstanceOf[T]
  def select(qualifiers: StaticAnnotation*): Instance[T]                 = RecordingInstance[T](path + " + " + qualifiers.size + " qualifier(s)")
  def select[U <: T](using token: TypeToken[U]): Instance[U]             = RecordingInstance[U](path + " as " + token.tpe.show)
  def iterator: Iterator[T]                                              = Iterator.empty
  def foreach[U](f: T => U): Unit                                        = ()
  def isUnsatisfied: Boolean                                             = true
  def isAmbiguous: Boolean                                               = false
  def destroy(instance: T): Unit                                         = ()
  def handle: Instance.Handle[T]                                         = throw new UnsupportedOperationException(path)
  def handles: Iterator[Instance.Handle[T]]                              = Iterator.empty
  override def toString: String                                          = path

object SelectInference:
  def main(args: Array[String]): Unit =
    val animals: Instance[Animal] = RecordingInstance[Animal]("Instance[Animal]")
    println("E-C9 7.1 " + animals.select(Named("rex")))
    println("E-C9 7.2 " + animals.select(Named("rex")).get.sound)
    println("E-C9 7.3 " + animals.select[Dog])
    println("E-C9 7.4 " + animals.select[Dog].get.sound)
    println("E-C9 7.5 " + animals.select[Dog].select(Named("rex")))
    println("E-C9 7.6 " + animals.select(Named("rex")).select[Dog])
    val any: Instance[Any] = RecordingInstance[Any]("Instance[Any]")
    println("E-C9 7.7 " + any.select[Dog] + " -> " + any.select[Dog].get.sound)
    println("E-C9 7.8 " + any.select(Named("rex")))
