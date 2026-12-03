package com.anjunar.scalaee.cdi.spi

import com.anjunar.scalaee.reflection.{ClassKind, ObjectDescriptor, Reflection}

/** How the API finds the runtime's [[CDIProvider]] on Scala.js and Scala Native (13.3), which have no usable
  * `ServiceLoader`: Reflection's discovery, which the module list of the linked program feeds (Refl. 9.3). The runtime's
  * provider must be described, an object or a class with a constructor without parameters; the runtime is built for the
  * JVM only in phase C1, so on these platforms no provider is found yet.
  */
private[spi] object ProviderDiscovery:

  def providers(): Vector[CDIProvider] =
    Reflection.registry
      .subtypesOf[CDIProvider]
      .filter(d => d.kind == ClassKind.Object || (d.kind == ClassKind.Class && !d.modifiers.isAbstract))
      .sortBy(_.fullName)
      .toVector
      .flatMap {
        case o: ObjectDescriptor[?] => Vector(o.instance.asInstanceOf[CDIProvider])
        case c => c.primaryConstructor.filter(_.parameters.isEmpty).map(_.newInstance().asInstanceOf[CDIProvider]).toVector
      }
