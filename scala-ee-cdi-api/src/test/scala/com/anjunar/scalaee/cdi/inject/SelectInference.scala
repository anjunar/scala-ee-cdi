package com.anjunar.scalaee.cdi.inject

import scala.annotation.StaticAnnotation

import com.anjunar.scalaee.cdi.spi.Bean
import com.anjunar.scalaee.reflection.TypeToken

// Evidence E-C9: which type argument Scala 3 infers for the one polymorphic `select` of `Instance` when none is given,
// with Reflection's TypeToken macro supplying the token. Run: sbt "api/Test/runMain com.anjunar.scalaee.cdi.inject.SelectInference"

trait Animal
trait Dog extends Animal

/** Records the type of every `select` instead of resolving anything. */
final class RecordingInstance[T](path: String) extends Instance[T]:
  def get: T                                                                     = throw new UnsupportedOperationException(path)
  def select[U <: T](qualifiers: StaticAnnotation*)(using token: TypeToken[U]): Instance[U] =
    RecordingInstance[U](path + " -> select(" + qualifiers.size + " qualifiers): " + token.tpe.show)
  def iterator: Iterator[T]                                                      = Iterator.empty
  def foreach[U](f: T => U): Unit                                                = ()
  def isUnsatisfied: Boolean                                                     = true
  def isAmbiguous: Boolean                                                       = false
  def destroy(instance: T): Unit                                                 = ()
  def handle: Instance.Handle[T]                                                 = throw new UnsupportedOperationException(path)
  def handles: Iterator[Instance.Handle[T]]                                      = Iterator.empty
  override def toString: String                                                  = path

object SelectInference:
  def main(args: Array[String]): Unit =
    val animals: Instance[Animal] = RecordingInstance[Animal]("Instance[Animal]")
    println("E-C9 1 " + animals.select(Named("rex")))
    println("E-C9 2 " + animals.select())
    println("E-C9 3 " + animals.select[Dog](Named("rex")))
    println("E-C9 4 " + animals.select[Dog]())
    val narrowed: Instance[Animal] = animals.select(Named("rex"))
    println("E-C9 5 " + narrowed)
    val any: Instance[Any] = RecordingInstance[Any]("Instance[Any]")
    println("E-C9 6 " + any.select[Dog]())
    println("E-C9 7 " + any.select(Named("rex")))
    println("E-C9 8 " + animals.select(Named("a")).select[Dog]().select(Named("b")))
