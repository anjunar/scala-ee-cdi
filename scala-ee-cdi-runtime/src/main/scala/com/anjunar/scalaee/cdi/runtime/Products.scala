package com.anjunar.scalaee.cdi.runtime

import com.anjunar.scalaee.cdi.inject.UnproxyableResolutionException
import com.anjunar.scalaee.cdi.spi.{AnnotatedTypeConfigurator, InterceptionFactory}
import com.anjunar.scalaee.reflection.*
import com.anjunar.scalaee.reflection.intercept.{ObjectMethods, TargetSource}

/** The built-in `InterceptionFactory[T]` (S §23.8, architecture document 9.6): one per producer method invocation (or
  * `BeanManager.createInterceptionFactory` call). `configure` changes the annotations of `T`'s annotated type in an
  * overlay of its own, which nothing else reads; `createInterceptedInstance` builds the `@AroundInvoke` chain of every
  * member of `T` from them as the bootstrap builds a bean's business chains (9.1) and wraps the instance in Reflection's
  * delegating proxy with the instance as its fixed target. The interceptor instances are created once, as dependent
  * objects of `cc`: for a producer method the creational context of its product (S §6.4.2), destroyed with it.
  */
private[runtime] final class InterceptionFactoryImpl[T](
    rt: Runtime,
    product: Type,
    plan: Either[String, (ClassDescriptor[?], ProxyPlan)],
    cc: CreationalContextImpl[?]
) extends InterceptionFactory[T]:

  private val overlay                                          = Overlay()
  private var configurator: AnnotatedTypeConfiguratorImpl[T] = null
  private var used                                             = false

  private def resolved: (ClassDescriptor[T], ProxyPlan) = plan match
    case Right((d, p)) => (d.asInstanceOf[ClassDescriptor[T]], p)
    case Left(reason) =>
      throw new UnproxyableResolutionException(
        "InterceptionFactory[" + product.show + "]: Scala EE Reflection has no proxy for it: " + reason + " (S §23.8, 9.6)"
      )

  // Reflection generates no proxy for a type with a public final member (R136 for a trait, R138 for a class proxy, E-C33
  // F1): such a `T` has no plan (C207), so there is nothing to loosen.
  def ignoreFinalMethods(): InterceptionFactory[T] = this

  def configure(): AnnotatedTypeConfigurator[T] =
    if configurator == null then
      val d = resolved._1
      configurator = AnnotatedTypeConfiguratorImpl(overlay, rt.meta, d, rt.types.ofClass(d).toSet, rt.typeLevel(d))
    configurator

  def createInterceptedInstance(instance: T): T =
    if used then throw new IllegalStateException("createInterceptedInstance was already called on this InterceptionFactory (S §23.8)")
    used = true
    val (d, p) = resolved
    if instance == null then throw new IllegalArgumentException("createInterceptedInstance needs an instance of " + product.show)
    val business  = InterceptionFactoryImpl.chains(rt, d, overlay)
    val needed    = business.chains.flatMap(_.interceptors).filter(_.needsInstance).distinct
    val instances = needed.map(i => i -> rt.createInterceptor(i, cc)).toMap
    rt.proxyFactory
      .newProxy(p.shape, TargetSource.fixed(instance.asInstanceOf[AnyRef]), business.interceptorsFor(instances), ObjectMethods.TargetToString)
      .asInstanceOf[T]

private[runtime] object InterceptionFactoryImpl:

  /** The `@AroundInvoke` chains of `d`'s members from the bindings of its annotated type as `overlay` has them: the
    * type-level ones (also through stereotypes) and each member's own (9.1). Every public, not final member the proxy
    * can forward is a candidate, abstract ones included: the instance implements them.
    */
  def chains(rt: Runtime, d: ClassDescriptor[?], overlay: Overlay): BusinessChains =
    if rt.interceptors.isEmpty then BusinessChains.Empty
    else
      val meta          = rt.meta
      val anns          = overlay.typeAnnotations(d).getOrElse(rt.typeLevel(d))
      val classBindings = anns.filter(meta.isInterceptorBinding) ++ anns.filter(meta.isStereotype).flatMap(meta.stereotype(_).bindings)
      def chainOf(m: Member): Chain =
        Chain.matching(InterceptionKind.AroundInvoke, classBindings ++ overlay.memberAnnotations(d, m).filter(meta.isInterceptorBinding), rt.interceptors, meta)
      def candidate(name: String, visibility: Visibility): Boolean = visibility == Visibility.Public && !Bootstrap.ObjectMethodNames(name)
      val methods = d.methods.filter(m => candidate(m.name, m.visibility) && !m.modifiers.isFinal).map(m => m -> chainOf(m)).filterNot(_._2.isEmpty)
      val defs    = d.properties.filter(p => p.kind == PropertyKind.Def && candidate(p.name, p.visibility)).map(p => p -> chainOf(p)).filterNot(_._2.isEmpty)
      BusinessChains(
        methods.flatMap((x, c) => (x.id +: x.overridden.map(_.id)).map(_ -> (x: Member, c))).toMap,
        defs.map((p, c) => p.name -> (p: Member, c)).toMap
      )
