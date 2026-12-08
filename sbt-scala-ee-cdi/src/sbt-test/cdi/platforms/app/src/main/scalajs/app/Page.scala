package app

import com.anjunar.scalaee.cdi.inject.Singleton

import org.scalajs.dom

// A bean that names a type of scalajs-dom, whose class the validator loads on the JVM, with the Scala.js library's
// js.Object above it: the platform's own libraries stay on its class path (Scala EE UI's XR-U1).
@Singleton class Page:
  def tag(element: dom.Element): String = element.tagName
