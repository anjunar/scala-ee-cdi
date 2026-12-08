package com.anjunar.scalaee.cdi.runtime

import com.anjunar.scalaee.cdi.context.ContextNotActiveException
import com.anjunar.scalaee.cdi.spi.Context
import com.anjunar.scalaee.reflection.*
import com.anjunar.scalaee.reflection.intercept.{Interceptor as ProxyInterceptor, ObjectMethods, ProxyShape, TargetSource}

/** How the client proxy of a normal-scoped bean is made (architecture document 7.2): the registered shape, whether it is
  * the class's own delegating shape (Reflection's S5) or a shape over traits, and the erased classes an injection point
  * may require of it.
  */
private[runtime] final class ProxyPlan(val shape: ProxyShape, val ofClass: Boolean, val implemented: Set[SymbolId]):

  def describe: String =
    (if ofClass then "class proxy " else "trait proxy ") + shape.interfaces.map(_.fullName).mkString("[", ", ", "]")

/** The client proxies of normal-scoped beans (7.2, ADR-C05), made only through Reflection's `ProxyFactory`, which
  * generated their classes at build time, requested by `@proxied(optional = true) @proxiedResult` on `@NormalScope`.
  * One proxy per bean, shared by every reference; each call resolves the contextual instance in the active context of
  * the bean's scope, on the calling thread.
  */
private[runtime] final class ClientProxies(rt: Runtime):

  private def factory = rt.registry.proxies

  // The client proxies made so far with their beans, by the proxy's class (one generated class may serve several
  // beans and other proxies of the same shape): a reference that is no client proxy costs one
  // lookup by its class, and none of its own methods is called (ClientProxy.unwrap, 1.1).
  private val byClass = Platform.concurrentMap[Class[?], Vector[(AnyRef, BeanImpl[Any])]]()

  /** The normal-scoped bean whose client proxy `reference` is, if it is one of this container's. */
  def beanOf(reference: AnyRef): Option[BeanImpl[Any]] =
    byClass.get(reference.getClass).flatMap(_.collectFirst { case (p, b) if p eq reference => b })

  /** The contextual instance behind the client proxy of `b`, as a call through the proxy finds it. */
  def targetOf(b: BeanImpl[Any]): AnyRef = ContextualSource(rt, b).target()

  private def implementedBy(ds: Seq[ClassDescriptor[?]]): Set[SymbolId] =
    ds.flatMap(_.baseTypes.flatMap(rt.types.key)).toSet + Type.AnySymbol + Sym.AnyRef

  /** The class's own delegating proxy (S5): registered when the class requests a proxy, can be extended, its
    * construction is proven inert and every member a caller reaches is a `def`. It implements every type of the class.
    */
  private def ofClass(d: ClassDescriptor[?]): Either[String, ProxyPlan] =
    factory.classShape(d).map(s => ProxyPlan(s, ofClass = true, implementedBy(Seq(d))))

  /** The proxy over the minimal set of proxyable traits a class implements, or over a trait itself. */
  private def ofTraits(d: ClassDescriptor[?]): Either[String, ProxyPlan] =
    factory.proxyability(d).map(s => ProxyPlan(s, ofClass = false, implementedBy(s.interfaces)))

  private def firstOf(a: Either[String, ProxyPlan], b: => Either[String, ProxyPlan]): Either[String, ProxyPlan] = a match
    case Right(_) => a
    case Left(ra) =>
      b match
        case Right(_) => b
        case Left(rb) => Left(ra + "; " + rb)

  /** A class: its class proxy where Reflection registered one, else its traits' proxy (Q-C14, decided); a trait: its own
    * proxy.
    */
  private def ofDescriptor(d: ClassDescriptor[?], classShape: Boolean): Either[String, ProxyPlan] =
    if d.kind == ClassKind.Trait then ofTraits(d)
    else if classShape then firstOf(ofClass(d), ofTraits(d))
    else ofTraits(d)

  /** How the references of `b` are proxied, or why they cannot be: a managed bean by its class, a producer by its result
    * type (RR-3), a synthetic bean by the first described class among its bean types or else the traits among them. A
    * bean whose instances are wrapped in a delegating interception proxy (9.1) is proxied over its traits only.
    */
  private def plan(b: BeanImpl[?]): Either[String, ProxyPlan] = b match
    case m: ManagedBean[?] => ofDescriptor(m.descriptor, classShape = !m.delegatingInterception)
    case p: ProducerBean[?] =>
      rt.types.key(p.resultType).flatMap(rt.registry.bySymbol) match
        case Some(d) => ofDescriptor(d, classShape = true)
        case None    => Left("its result type " + p.resultType.show + " is not described by Scala EE Reflection")
    case s: SyntheticBean[?] =>
      val described = s.attributes.typeSeq.flatMap(rt.types.key).flatMap(rt.registry.bySymbol)
      described.find(d => d.kind != ClassKind.Trait && d.id != Sym.AnyRef) match
        case Some(d) => ofDescriptor(d, classShape = true)
        case None =>
          factory.shapeFor(described.filter(_.kind == ClassKind.Trait)) match
            case Some(shape) => Right(ProxyPlan(shape, ofClass = false, implementedBy(shape.interfaces)))
            case None =>
              Left(
                "no module registered a proxy shape for its bean types " + s.attributes.typeSeq.map(_.show).mkString(", ") +
                  "; declare the combination with cdiProxyShapes"
              )
    case other => Left("a " + other.kind + " has no client proxy")

  /** The plan of `b`, decided on first use. */
  def planOf(b: BeanImpl[?]): Either[String, ProxyPlan] = b.proxyPlan match
    case Some(p) => p
    case None =>
      val p = plan(b)
      b.proxyPlan = Some(p)
      p

  /** Whether the proxy of `plan` can be used where `required` is required: its erased class is one the proxy implements. */
  def implements(plan: ProxyPlan, required: Type): Boolean =
    rt.types.key(rt.types.normalize(required)).exists(plan.implemented.contains)

  /** Why `b`'s client proxy cannot be used where `required` is required, if it cannot (S §3.10, §5.4.1). */
  def unproxyable(b: BeanImpl[?], required: Type): Option[String] = planOf(b) match
    case Left(reason) => Some(reason)
    case Right(plan) =>
      if implements(plan, required) then None
      else Some("its " + plan.describe + " does not implement " + required.show)

  /** The delegating interception proxy of a class S4 cannot extend (9.1): over the class's traits, as its client proxy
    * would be.
    */
  def traitPlan(d: ClassDescriptor[?]): Either[String, ProxyPlan] = ofTraits(d)

  /** The proxy over the given traits together: the delegating form of a decorated bean whose own traits have no
    * registered shape, over its delegate types, which `@Delegate` registers (9.4, RR-22).
    */
  def combinedPlan(traits: Seq[ClassDescriptor[?]]): Either[String, ProxyPlan] =
    factory.shapeFor(traits) match
      case Some(s) => Right(ProxyPlan(s, ofClass = false, implementedBy(s.interfaces)))
      case None =>
        Left("no module registered a proxy shape for " + traits.map(_.fullName).mkString(", ") + "; declare the combination with cdiProxyShapes")

  /** The proxy of `InterceptionFactory[T]` (9.6): the registered proxy of the class of `product`, as a producer's client
    * proxy would be (its class proxy, else its traits'), which must implement `product` itself.
    */
  def productPlan(product: Type): Either[String, (ClassDescriptor[?], ProxyPlan)] =
    rt.types.key(rt.types.normalize(product)).flatMap(rt.registry.bySymbol) match
      case None => Left("its type " + product.show + " is not described by Scala EE Reflection")
      case Some(d) =>
        ofDescriptor(d, classShape = true).flatMap { plan =>
          if implements(plan, product) then Right((d, plan))
          else Left("its registered " + plan.describe + " does not implement " + product.show)
        }

  /** Why the delegating interception proxy of `m` cannot be used where `required` is required, if `m` has one and it
    * cannot (S §3.10, 9.1): the bean's references are that proxy, which implements the class's traits only.
    */
  def wrapperUnproxyable(m: ManagedBean[?], required: Type): Option[String] = m.interception.mode match
    case BusinessMode.Delegating(plan) if !implements(plan, required) =>
      Some("its interception proxy, a " + plan.describe + ", does not implement " + required.show)
    case _ => None

  /** The one client proxy of `b`, made on first use. */
  def proxyOf(b: BeanImpl[?], plan: ProxyPlan): AnyRef = b.clientProxy match
    case Some(p) => p
    case None =>
      b.synchronized {
        b.clientProxy match
          case Some(p) => p
          case None =>
            val p = factory.newProxy(plan.shape, ContextualSource(rt, b.asInstanceOf[BeanImpl[Any]]), ClientProxies.NoInterceptors, ObjectMethods.TargetToString)
            byClass.updateWith(p.getClass)(made => Some(made.getOrElse(Vector.empty) :+ (p, b.asInstanceOf[BeanImpl[Any]])))
            b.clientProxy = Some(p)
            p
      }

private[runtime] object ClientProxies:

  /** A client proxy runs no interceptors of its own: the contextual instance carries them (9.1). */
  val NoInterceptors: Member => Seq[ProxyInterceptor] = _ => Nil

/** The target of a client proxy (7.2): the bean's contextual instance in the active context of its scope, looked up on
  * every call; an inactive context raises `ContextNotActiveException` (S §6.5.3). `toString` is delegated to it,
  * `equals` and `hashCode` are the proxy's identity (S §5.4.1, RR-18). The context is taken once: contexts are
  * registered before any proxy exists (S §11.5.3).
  */
private[runtime] final class ContextualSource(rt: Runtime, bean: BeanImpl[Any]) extends TargetSource[AnyRef]:

  private val context: Option[Context] = rt.contextOf(bean.scope)

  def target(): AnyRef = context match
    case Some(s: StoreContext) => s.instance(bean).asInstanceOf[AnyRef]
    case Some(c) if c.isActive =>
      c.get(bean) match
        case Some(i) => i.asInstanceOf[AnyRef]
        case None    => c.get(bean, CreationalContextImpl[Any](Some(bean))).asInstanceOf[AnyRef]
    case _ =>
      throw new ContextNotActiveException("No active context for the scope @" + bean.scope.simpleName + " of " + bean)

  override def toString: String = "ContextualSource(" + bean + ")"
