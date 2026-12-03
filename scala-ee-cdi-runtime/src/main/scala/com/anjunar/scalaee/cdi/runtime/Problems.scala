package com.anjunar.scalaee.cdi.runtime

import scala.collection.mutable.ArrayBuffer

import com.anjunar.scalaee.cdi.spi.{Diagnostic, Severity}

/** The diagnostic catalogue (architecture document 12.5): `C1xx` definition errors, properties of one bean class,
  * checked in every module; `C2xx` deployment problems, which depend on the set of beans and are checked only for an
  * application; `C3xx` warnings. Codes are stable: tests and builds refer to them.
  */
private[runtime] object Codes:
  // definition errors
  final val TwoInjectConstructors   = "C101" // S §3.1.1
  final val ProducerWildcard        = "C102" // S §3.2, §3.3
  final val InjectVal               = "C103" // S §3.6
  final val ProducerTypeVariable    = "C104" // S §3.2, §3.3
  final val DisposerParameters      = "C105" // S §3.4
  final val DisposerWithoutProducer = "C106" // S §3.4.2
  final val ConflictingScopes       = "C107" // S §2.4.3, §2.8.1.1
  final val ObjectScope             = "C108" // 4.1
  final val InjectionPointScope     = "C109" // S §5.5.7
  final val ByNameParameter         = "C110" // 6.1
  final val NotInvocable            = "C111" // Reflection could not generate a dispatch case (RR-20 for opaque types)
  final val TwoCallbacks            = "C112" // Interceptors 2.2 §2.7
  final val ObserverParameters      = "C113" // S §9.4
  final val ConditionalDependent    = "C114" // S §9.4.4
  final val NoBeanConstructor       = "C115" // S §3.1.1, 6.2
  final val ObjectCallback          = "C116" // 4.1
  final val GenericBeanScope        = "C117" // S §3.1
  final val ProducerAnnotations     = "C118" // S §3.2, §3.3
  final val BuiltInTypeArgument     = "C120" // S §5.6, §9.2
  final val NamedWithoutValue       = "C121" // S §3.11
  final val TwoDisposers            = "C122" // S §3.4.2
  final val InitializerParameters   = "C123" // S §3.7
  final val TypedNotBeanType        = "C124" // S §2.2.2
  final val BindingNotInterceptable = "C125" // 9.5: a binding on a method neither the container calls nor a proxy reaches
  final val InterceptorMethod       = "C126" // Interceptors 2.2 §2.5: one InvocationContext parameter
  final val InterceptorDefinition   = "C127" // S §9.2: bindings, one method per kind, no producers or observers
  final val BeanMetadata            = "C128" // S §5.5.8: Bean[T] where it may not be injected, or with another type argument
  final val NotSupportedYet         = "C190" // a feature of a later phase (normal scopes, interceptors: phase C2)
  final val ExtensionInstance       = "C191" // 10.1
  final val ExtensionObserver       = "C192" // S §11.5
  final val ExtensionDefinition     = "C199" // added or thrown by an extension
  // deployment problems
  final val Unsatisfied             = "C201" // S §5.2.2
  final val Ambiguous               = "C202" // S §5.2.2
  final val Cycle                   = "C203" // S ch. 5, 6.9
  final val Undecidable             = "C204" // 5.3, ADR-C07: needs Reflection phase 4
  final val ExtensionDeployment     = "C299" // added by an extension
  // warnings
  final val TraitAnnotation         = "C301" // 4.8: CDI ignores type-level annotations on traits
  final val ScopeFromTraitOnly      = "C302" // 4.8: a class that would be a bean only through a trait's annotation
  final val BusinessInterception    = "C303" // 9.3: @AroundInvoke on application calls needs proxies (phase C2)

/** Collects the diagnostics of one bootstrap, in the order they are found. */
private[runtime] final class Problems:

  private val found = ArrayBuffer.empty[Diagnostic]

  def error(code: String, subject: String, message: String): Unit =
    synchronized(found += Diagnostic(code, Severity.Error, subject, message))

  def warning(code: String, subject: String, message: String): Unit =
    synchronized(found += Diagnostic(code, Severity.Warning, subject, message))

  def all: Seq[Diagnostic] = synchronized(found.toVector)

  def errors: Seq[Diagnostic] = all.filter(_.severity == Severity.Error)

  def warnings: Seq[Diagnostic] = all.filter(_.severity == Severity.Warning)

  def hasErrors: Boolean = errors.nonEmpty

  def hasDeploymentProblems: Boolean = errors.exists(_.code.startsWith("C2"))
