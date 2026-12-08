package app

import com.anjunar.scalaee.cdi.inject.Singleton

import scala.scalanative.unsafe.{CString, fromCString}

// A bean that names a type of Scala Native's nativelib (CString, a Ptr[CChar]), whose class the validator loads on the
// JVM: the platform's own libraries stay on its class path (XR-U1).
@Singleton class Strings:
  def text(s: CString): String = fromCString(s)
