package com.anjunar.scalaee.cdi.inject

// The exceptions of jakarta.enterprise.inject (architecture document 11.6). Exceptions thrown by application code
// propagate unchanged and are never wrapped in these. A cause is passed through the secondary constructor, so that no
// signature of the API has a `null` default.

/** A problem while injecting or looking up a reference. */
class InjectionException(message: String) extends RuntimeException(message):
  def this(message: String, cause: Throwable) =
    this(message)
    initCause(cause)

/** Typesafe resolution failed (S §5.2). */
class ResolutionException(message: String) extends InjectionException(message)

/** No bean resolves (S §5.2.2). */
final class UnsatisfiedResolutionException(message: String) extends ResolutionException(message)

/** More than one bean resolves after alternatives are applied (S §5.2.2). */
final class AmbiguousResolutionException(message: String) extends ResolutionException(message)

/** The bean resolves, but no client proxy can stand for it at this type (7.2). */
final class UnproxyableResolutionException(message: String) extends ResolutionException(message)

/** A producer returned `null` for a bean that is not `@Dependent` (S §3.2). */
final class IllegalProductException(message: String) extends InjectionException(message)

/** Creating a contextual instance failed for a reason that is not an exception of application code (S §6.1). */
final class CreationException(message: String) extends InjectionException(message):
  def this(message: String, cause: Throwable) =
    this(message)
    initCause(cause)
