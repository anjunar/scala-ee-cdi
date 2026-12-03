package com.anjunar.scalaee.cdi.runtime

import scala.collection.concurrent.TrieMap

import com.anjunar.scalaee.cdi.inject.CreationException
import com.anjunar.scalaee.cdi.interceptor.InvocationContext
import com.anjunar.scalaee.reflection.{Annotation, Constructor, Member, Method}

/** An enabled interceptor (architecture document 9.1, ADR-C08): its class as a `@Dependent` managed bean, the interceptor
  * bindings it declares, its priority, and its interceptor methods, each taking one `InvocationContext`.
  */
private[runtime] final class InterceptorInfo(
    val bean: ManagedBean[Any],
    val bindings: Set[QualifierKey],
    val priority: Int,
    val aroundInvoke: Option[Method[?]],
    val aroundConstruct: Option[Method[?]],
    val postConstruct: Option[Method[?]],
    val preDestroy: Option[Method[?]]
):
  def id: String = bean.id

  override def toString: String = "interceptor " + id

/** The kinds of interception without a proxy (9.3). */
private[runtime] enum InterceptionKind:
  case AroundInvoke, AroundConstruct, PostConstruct, PreDestroy

  def methodOf(i: InterceptorInfo): Option[Method[?]] = this match
    case AroundInvoke    => i.aroundInvoke
    case AroundConstruct => i.aroundConstruct
    case PostConstruct   => i.postConstruct
    case PreDestroy      => i.preDestroy

/** The interceptors of one interception point, in order of priority (Interceptors 2.2 §5.2.1, S §9.5), and the bindings
  * its `InvocationContext` reports.
  */
private[runtime] final case class Chain(kind: InterceptionKind, interceptors: Seq[InterceptorInfo], bindings: Set[Annotation]):

  def isEmpty: Boolean = interceptors.isEmpty

  /** Runs the chain around `terminal`, which receives the arguments the last interceptor proceeds with. `instances` are
    * the interceptor instances of the intercepted instance (ADR-C17); every call goes through Reflection's dispatchers.
    * Returns the outermost result and the target as the chain leaves it (for `@AroundConstruct` the instance `terminal`
    * created, `None` if no interceptor proceeded).
    */
  def run(
      instances: Map[InterceptorInfo, AnyRef],
      initialTarget: Option[Any],
      interceptedMember: Option[Member],
      interceptedConstructor: Option[Constructor[?]],
      arguments: Seq[Any]
  )(terminal: Seq[Any] => Any): (Any, Option[Any]) =
    val steps = interceptors.map { i =>
      val instance = instances.getOrElse(i, throw new CreationException("No instance of " + i + " for this target"))
      (instance, kind.methodOf(i).get.asInstanceOf[Method[AnyRef]])
    }
    val data  = TrieMap.empty[String, Any]
    val state = Chain.State(initialTarget)
    def at(index: Int, args: Seq[Any]): Any =
      if index == steps.size then
        val result = terminal(args)
        if kind == InterceptionKind.AroundConstruct then state.target = Some(result)
        result
      else
        val (instance, method) = steps(index)
        method.invoke(instance, Chain.Context(state, interceptedMember, interceptedConstructor, args, data, bindings, a => at(index + 1, a)))
    val result = at(0, arguments)
    (result, state.target)

private[runtime] object Chain:

  def empty(kind: InterceptionKind): Chain = Chain(kind, Seq.empty, Set.empty)

  /** Calls `method` on `target`, through `chain` when it has interceptors (9.3): a business method the container calls
    * itself, a producer, disposer or observer method. The interceptor instances are those of `target` (ADR-C17).
    */
  def invoke(chain: Chain, host: Host, target: AnyRef, method: Method[?], args: Seq[Any]): Any =
    val m = method.asInstanceOf[Method[AnyRef]]
    if chain.isEmpty then m.invoke(target, args*)
    else chain.run(host.interceptorsOf(target), Some(target), Some(method), None, args)(a => m.invoke(target, a*))._1

  final class State(@volatile var target: Option[Any])

  /** One interceptor's view of the call. */
  final class Context(
      state: State,
      val member: Option[Member],
      val constructor: Option[Constructor[?]],
      val parameters: Seq[Any],
      val contextData: scala.collection.concurrent.Map[String, Any],
      val interceptorBindings: Set[Annotation],
      next: Seq[Any] => Any
  ) extends InvocationContext:
    def target: Option[Any]                     = state.target
    def proceed(): Any                          = next(parameters)
    def proceedWith(parameters: Seq[Any]): Any = next(parameters)

/** The interception of one managed bean or object (ADR-C17): the interceptors its instances need, one instance of each
  * per bean instance, and its lifecycle chains. An object has no construction and no callbacks of its own (4.1), so only
  * its producer, disposer and observer methods are intercepted.
  */
private[runtime] final case class BeanInterception(needed: Seq[InterceptorInfo], aroundConstruct: Chain, postConstruct: Chain, preDestroy: Chain)

private[runtime] object BeanInterception:
  val None: BeanInterception = BeanInterception(
    Seq.empty,
    Chain.empty(InterceptionKind.AroundConstruct),
    Chain.empty(InterceptionKind.PostConstruct),
    Chain.empty(InterceptionKind.PreDestroy)
  )
