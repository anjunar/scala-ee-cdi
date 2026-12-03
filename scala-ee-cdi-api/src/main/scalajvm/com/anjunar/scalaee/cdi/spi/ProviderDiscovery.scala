package com.anjunar.scalaee.cdi.spi

import java.util.ServiceLoader

import scala.collection.mutable.ArrayBuffer

/** How the API finds the runtime's [[CDIProvider]] on the JVM and in a native image (12.2, 13.3): `ServiceLoader`, whose
  * service file the image builder registers without metadata (Refl. 13.2).
  */
private[spi] object ProviderDiscovery:

  def providers(): Vector[CDIProvider] =
    val found = ArrayBuffer.empty[CDIProvider]
    val it    = ServiceLoader.load(classOf[CDIProvider]).iterator()
    while it.hasNext do found += it.next()
    found.toVector
