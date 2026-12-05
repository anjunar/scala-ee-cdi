package com.anjunar.scalaee.cdi.runtime

import scala.collection.concurrent.Map as ConcurrentMap

import com.anjunar.scalaee.cdi.inject.CreationException
import com.anjunar.scalaee.cdi.interceptor.InvocationContext
import com.anjunar.scalaee.cdi.spi.InterceptionType
import com.anjunar.scalaee.reflection.{Annotation, Constructor, Member, Method, Property, SymbolId}
import com.anjunar.scalaee.reflection.intercept.{Interceptor as ProxyInterceptor, InvocationContext as ProxyInvocation}

/** An enabled interceptor (architecture document 9.1, ADR-C08): its class as a `@Dependent` bean (or a built-in bean
  * for container-provided interceptors such as `@ActivateRequestContext`), the interceptor bindings it declares, its
  * priority, and its interceptor handlers. `needsInstance` is `false` for stateless built-in interceptors.
  */
private[runtime] final class InterceptorInfo(
    val bean: BeanImpl[Any],
    val bindings: Set[QualifierKey],
    val priority: Int,
    val aroundInvoke: Option[(AnyRef, InvocationContext) => Any],
    val aroundConstruct: Option[(AnyRef, InvocationContext) => Any],
    val postConstruct: Option[(AnyRef, InvocationContext) => Any],
    val preDestroy: Option[(AnyRef, InvocationContext) => Any],
    val needsInstance: Boolean = true,
    val bindingAnnotations: Set[Annotation] = Set.empty
):
  def id: String = bean.id

  /** What `BeanManager.resolveInterceptors` returns and `Interceptor[T]` injects (S §23.1.2). */
  val metadata: InterceptorMetadata = InterceptorMetadata(this)

  override def toString: String = "interceptor " + id

private[runtime] object InterceptorInfo:

  def handler(m: Option[Method[?]]): Option[(AnyRef, InvocationContext) => Any] =
    m.map(method => (instance, ctx) => method.asInstanceOf[Method[AnyRef]].invoke(instance, ctx))

/** The kinds of interception (9.1, 9.3). */
private[runtime] enum InterceptionKind:
  case AroundInvoke, AroundConstruct, PostConstruct, PreDestroy

  def handlerOf(i: InterceptorInfo): Option[(AnyRef, InvocationContext) => Any] = this match
    case AroundInvoke    => i.aroundInvoke
    case AroundConstruct => i.aroundConstruct
    case PostConstruct   => i.postConstruct
    case PreDestroy      => i.preDestroy

private[runtime] object InterceptionKind:

  /** The SPI's kind of interception (S §11.3.13, §23.1.2). */
  def of(kind: InterceptionType): InterceptionKind = kind match
    case InterceptionType.AroundInvoke    => AroundInvoke
    case InterceptionType.AroundConstruct => AroundConstruct
    case InterceptionType.PostConstruct   => PostConstruct
    case InterceptionType.PreDestroy      => PreDestroy

/** The interceptors of one interception point, in order of priority (Interceptors 2.2 §5.2.1, S §9.5), and the bindings
  * its `InvocationContext` reports.
  */
private[runtime] final case class Chain(kind: InterceptionKind, interceptors: Seq[InterceptorInfo], bindings: Set[Annotation]):

  def isEmpty: Boolean = interceptors.isEmpty

  /** The chain with the interceptor instances of one intercepted instance (ADR-C17), resolved once: a business method
    * binds its chain when the proxy asks for its interceptors, not on every call.
    */
  def bind(instances: Map[InterceptorInfo, AnyRef]): Chain.Bound =
    val n        = interceptors.size
    val targets  = new Array[AnyRef](n)
    val handlers = new Array[(AnyRef, InvocationContext) => Any](n)
    var i        = 0
    while i < n do
      val info = interceptors(i)
      targets(i) =
        if !info.needsInstance then info
        else instances.getOrElse(info, throw new CreationException("No instance of " + info + " for this target"))
      handlers(i) = kind.handlerOf(info).get
      i += 1
    Chain.Bound(this, targets, handlers)

  /** Runs the chain around `terminal`, which receives the arguments the last interceptor proceeds with. `instances` are
    * the interceptor instances of the intercepted instance (ADR-C17); every user interceptor call goes through
    * Reflection's dispatchers. Returns the outermost result and the target as the chain leaves it (for `@AroundConstruct`
    * the instance `terminal` created, `None` if no interceptor proceeded).
    */
  def run(
      instances: Map[InterceptorInfo, AnyRef],
      initialTarget: Option[Any],
      interceptedMember: Option[Member],
      interceptedConstructor: Option[Constructor[?]],
      arguments: Seq[Any]
  )(terminal: Seq[Any] => Any): (Any, Option[Any]) =
    bind(instances).run(initialTarget, interceptedMember, interceptedConstructor, arguments)(terminal)

private[runtime] object Chain:

  def empty(kind: InterceptionKind): Chain = Chain(kind, Seq.empty, Set.empty)

  /** The interceptors among `enabled` that `bindings` bind (S §9.5): every binding of the interceptor among them, with
    * equal members but `@Nonbinding` ones; by priority, then by class.
    */
  def matching(kind: InterceptionKind, bindings: Seq[Annotation], enabled: collection.Seq[InterceptorInfo], meta: Meta): Chain =
    val keys    = bindings.map(a => meta.key(a)).toSet
    val matched = enabled.filter(i => kind.handlerOf(i).isDefined && i.bindings.subsetOf(keys)).sortBy(i => (i.priority, i.id))
    Chain(kind, matched.toVector, bindings.toSet)

  /** Calls `method` on `target`, through `chain` when it has interceptors (9.3): a business method the container calls
    * itself, a producer, disposer or observer method. The interceptor instances are those of `target` (ADR-C17).
    */
  def invoke(chain: Chain, host: Host, target: AnyRef, method: Method[?], args: Seq[Any]): Any =
    val m = method.asInstanceOf[Method[AnyRef]]
    if chain.isEmpty then m.invoke(target, args*)
    else chain.run(host.interceptorsOf(target), Some(target), Some(method), None, args)(a => m.invoke(target, a*))._1

  /** A chain bound to the interceptor instances of one intercepted instance. Each interceptor sees a context that knows
    * its position in the chain; `proceed` creates the next interceptor's context, so a call allocates one context per
    * interceptor and nothing else of its own (E-C29).
    */
  final class Bound(val chain: Chain, targets: Array[AnyRef], handlers: Array[(AnyRef, InvocationContext) => Any]):

    private val construct = chain.kind == InterceptionKind.AroundConstruct

    def run(initialTarget: Option[Any], member: Option[Member], constructor: Option[Constructor[?]], arguments: Seq[Any])(
        terminal: Seq[Any] => Any
    ): (Any, Option[Any]) =
      val state  = State(initialTarget)
      val result = at(state, 0, member, constructor, arguments, terminal)
      (result, state.target)

    /** A business method's call (9.1): the result only. */
    def invoke(target: Any, member: Option[Member], arguments: Seq[Any], terminal: Seq[Any] => Any): Any =
      at(State(Some(target)), 0, member, None, arguments, terminal)

    private[Chain] def at(
        state: State,
        index: Int,
        member: Option[Member],
        constructor: Option[Constructor[?]],
        args: Seq[Any],
        terminal: Seq[Any] => Any
    ): Any =
      if index == targets.length then
        val result = terminal(args)
        if construct then state.target = Some(result)
        result
      else handlers(index)(targets(index), Context(this, state, index, member, constructor, args, terminal))

  /** What the interceptors of one call share: the target and, created on first use, the context data. */
  final class State(@volatile var target: Option[Any]):
    private var data: ConcurrentMap[String, Any] = null
    def contextData: ConcurrentMap[String, Any] = synchronized {
      if data == null then data = Platform.concurrentMap()
      data
    }

  /** One interceptor's view of the call: the interceptor at `index` of `bound`. */
  final class Context(
      bound: Bound,
      state: State,
      index: Int,
      val member: Option[Member],
      val constructor: Option[Constructor[?]],
      val parameters: Seq[Any],
      terminal: Seq[Any] => Any
  ) extends InvocationContext:
    def interceptorBindings: Set[Annotation]                       = bound.chain.bindings
    def target: Option[Any]                                        = state.target
    def contextData: scala.collection.concurrent.Map[String, Any] = state.contextData
    def proceed(): Any                                             = bound.at(state, index + 1, member, constructor, parameters, terminal)
    def proceedWith(parameters: Seq[Any]): Any                    = bound.at(state, index + 1, member, constructor, parameters, terminal)

/** How the business methods of a managed bean's instances are intercepted when application code calls them (9.1, 9.2,
  * ADR-C17).
  */
private[runtime] enum BusinessMode:

  /** No business method has an `@AroundInvoke` interceptor. */
  case Unintercepted

  /** The instance is its own interception proxy: Reflection's generated subclass (S4), constructed through the bean
    * constructor (RR-28); self-invocation is intercepted, calls the constructor makes are not (Q-C15, decided).
    */
  case Subclass

  /** The instance is wrapped in a delegating proxy over the class's traits with a fixed target (9.1): for a class S4
    * cannot extend (final, no public bean constructor) or that requests no S4 (a decorated class no interceptor binds,
    * RR-30). Only the members of the traits are reachable and intercepted; self-invocation is not.
    */
  case Delegating(plan: ProxyPlan)

/** The `@AroundInvoke` chains of a bean's business methods (9.1), by the member Reflection's proxy reports: a method by
  * its id (on a delegating proxy also by the ids of the trait methods it implements), a parameterless `def` by its name.
  * Each entry keeps the bean class's own member, which `InvocationContext.member` reports.
  */
private[runtime] final class BusinessChains(val methods: Map[SymbolId, (Member, Chain)], val defs: Map[String, (Member, Chain)]):

  def isEmpty: Boolean = methods.isEmpty && defs.isEmpty

  def of(m: Member): Option[(Member, Chain)] = m match
    case p: Property[?, ?] => defs.get(p.name)
    case _                 => methods.get(m.id)

  def chains: Seq[Chain] = (methods.valuesIterator ++ defs.valuesIterator).map(_._2).toSeq

  /** What Reflection's proxy asks once per member and instance: one interceptor that runs the member's chain, bound to
    * that instance's interceptor instances.
    */
  def interceptorsFor(instances: Map[InterceptorInfo, AnyRef]): Member => Seq[ProxyInterceptor] = m =>
    of(m) match
      case Some((member, chain)) => Seq(BusinessInterceptor(chain.bind(instances), Some(member)))
      case None                  => Nil

private[runtime] object BusinessChains:
  val Empty: BusinessChains = BusinessChains(Map.empty, Map.empty)

/** Runs one business method's chain inside Reflection's proxy call: the last interceptor's `proceed` continues to the
  * class's own implementation (S4) or the target's member (delegating), with the arguments it proceeds with.
  */
private[runtime] final class BusinessInterceptor(bound: Chain.Bound, member: Option[Member]) extends ProxyInterceptor:
  def aroundInvoke(context: ProxyInvocation): Any =
    val args = context.parameters
    bound.invoke(context.target, member, args, a => if a eq args then context.proceed() else context.proceedWith(a))

/** The interception of one managed bean or object (ADR-C17): the interceptors its instances need, one instance of each
  * per bean instance, its lifecycle chains, the chains and mode of its business methods, and its decorators (9.4). An
  * object has no construction and no callbacks of its own (4.1), so only its producer, disposer and observer methods
  * are intercepted, and it is not decorated.
  */
private[runtime] final case class BeanInterception(
    needed: Seq[InterceptorInfo],
    aroundConstruct: Chain,
    postConstruct: Chain,
    preDestroy: Chain,
    business: BusinessChains = BusinessChains.Empty,
    mode: BusinessMode = BusinessMode.Unintercepted,
    decorators: Option[Decorators] = scala.None
):

  /** What Reflection's proxy asks once per member and instance (9.1, 9.4): the member's interceptor chain, then, for a
    * decorated member, the first decorator that implements it (S §20.2). On a decorated S4 instance every intercepted
    * member starts with the gate that lets a delegate's call reach the class's own implementation.
    */
  def perMember(instances: Map[InterceptorInfo, AnyRef], decoration: Option[Decoration]): Member => Seq[ProxyInterceptor] =
    decoration match
      case scala.None => business.interceptorsFor(instances)
      case Some(d) =>
        m =>
          val chain = business.of(m).map((member, c) => BusinessInterceptor(c.bind(instances), Some(member)))
          val route = d.decorators.route(m, 0)
          val last  = if route.index >= 0 then Some(Decoration.Decorating(d, route)) else None
          if chain.isEmpty && last.isEmpty then Nil
          else (if d.subclass then Seq(Decoration.Gate) else Nil) ++ chain ++ last

  /** Whether a call of `m` on an S4 instance of this bean runs interceptors, so that a delegate must pass the gate. */
  def intercepts(m: Member): Boolean = business.of(m).isDefined || decorators.exists(_.decorates(m))

private[runtime] object BeanInterception:
  val None: BeanInterception = BeanInterception(
    Seq.empty,
    Chain.empty(InterceptionKind.AroundConstruct),
    Chain.empty(InterceptionKind.PostConstruct),
    Chain.empty(InterceptionKind.PreDestroy)
  )
