package com.anjunar.scalaee.cdi.runtime

import scala.collection.concurrent.TrieMap

import com.anjunar.scalaee.reflection.{Member, Method, Property, SymbolId, Type}
import com.anjunar.scalaee.reflection.intercept.{Interceptor as ProxyInterceptor, InvocationContext as ProxyInvocation, ProxyHandler, ProxyShape}

/** An enabled decorator (architecture document 9.4, S ch. 20): its class as a `@Dependent` bean, its delegate injection
  * point, its decorated types and priority, the shape of its delegate proxy, and the members of decorated types it
  * implements, by the id of the trait method it implements (a method) or by name (a parameterless `def`).
  */
private[runtime] final class DecoratorInfo(
    val bean: ManagedBean[Any],
    val delegate: InjectionPointImpl,
    val decoratedTypes: Seq[Type],
    val priority: Int,
    val delegateShape: ProxyShape,
    val methods: Map[SymbolId, Method[?]],
    val defs: Map[String, Property[?, ?]]
):
  def id: String = bean.id

  /** What `BeanManager.resolveDecorators` returns and `Decorator[T]` injects (S §23.1.1). */
  val metadata: DecoratorMetadata = DecoratorMetadata(this)

  /** The decorator's own member that implements `m`, a member of a decorated type as a proxy reports it (the trait's
    * declaration) or as the bean class declares it.
    */
  def implementing(m: Member): Option[Member] = m match
    case p: Property[?, ?] => defs.get(p.name)
    case x: Method[?] =>
      if methods.isEmpty then None
      else
        methods.get(x.id) match
          case found @ Some(_) => found
          case None            => x.overridden.iterator.map(o => methods.get(o.id)).collectFirst { case Some(d) => d }
    case _ => None

  override def toString: String = "decorator " + id

/** Where a call goes from a position in the decorator stack (S §20.4): to the decorator at `index` through its own
  * `member`, or, with `index` -1, to the bean instance.
  */
private[runtime] final class Route(val index: Int, val member: Member)

/** The enabled decorators of one managed bean, in order of priority (S §20.2), and the routes of its calls, computed
  * once per member and position.
  */
private[runtime] final class Decorators(val infos: IndexedSeq[DecoratorInfo]):

  private val routes = TrieMap.empty[(Int, String), Route]

  private def key(m: Member): String = m match
    case p: Property[?, ?] => "def " + p.name
    case x                 => x.id.value

  /** The first decorator from position `from` on that implements `m`; else the bean, called through `m` itself. */
  def route(m: Member, from: Int): Route =
    routes.getOrElseUpdate(
      (from, key(m)), {
        var i     = from
        var found = Option.empty[Route]
        while found.isEmpty && i < infos.size do
          found = infos(i).implementing(m).map(Route(i, _))
          i += 1
        found.getOrElse(Route(-1, m))
      }
    )

  /** Whether some decorator implements `m`, so that a call of `m` on the bean goes to the decorators first. */
  def decorates(m: Member): Boolean = route(m, 0).index >= 0

/** The decorators of one bean instance (9.4): their instances, created right after the bean instance and owned by its
  * creational context, and the instance the last delegate calls. For an intercepted subclass (Reflection's S4) the
  * call to the instance must not run the interceptors and decorators again: the delegate marks the instance on its
  * thread, and the first interceptor of the generated override, the [[Decoration.Gate]], lets the class's own
  * implementation run (`proceedToTarget`, as Reflection documents for frameworks that keep this state).
  */
private[runtime] final class Decoration(val decorators: Decorators, val subclass: Boolean, val gated: Member => Boolean):

  val instances: Array[AnyRef] = new Array[AnyRef](decorators.infos.size)

  @volatile var target: AnyRef = null

  /** The call of `m` with `args` from position `from` on: the next decorator that implements it, or the instance. */
  def proceed(m: Member, from: Int, args: Seq[Any]): Any =
    val r = decorators.route(m, from)
    if r.index >= 0 then Decoration.invoke(r.member, instances(r.index), args)
    else if subclass && gated(m) then
      val t = target
      Decoration.bypass.set(t)
      try Decoration.invoke(m, t, args)
      finally if Decoration.bypass.get() eq t then Decoration.bypass.remove()
    else Decoration.invoke(m, target, args)

  /** The delegate of the decorator at `index`: its calls continue after it. */
  def handler(index: Int): ProxyHandler = (_, member, arguments) => proceed(member, index + 1, arguments)

private[runtime] object Decoration:

  /** The instance a delegate is calling on this thread, whose generated override must not intercept the call. */
  private[runtime] val bypass: ThreadLocal[AnyRef] = new ThreadLocal[AnyRef]

  def invoke(m: Member, target: AnyRef, args: Seq[Any]): Any = m match
    case x: Method[?] => x.asInstanceOf[Method[AnyRef]].invoke(target, args*)
    case p: Property[?, ?] =>
      val q = p.asInstanceOf[Property[AnyRef, Any]]
      if args.isEmpty then q.get(target)
      else
        q.setAny(target, args.head)
        ()
    case other => throw new IllegalStateException("Not a method or property: " + other)

  /** The first interceptor of every member of a decorated S4 instance: a call that a delegate makes on the instance goes
    * straight to the class's own implementation (S §20.4: the delegate reaches the bean, not its interceptors).
    */
  object Gate extends ProxyInterceptor:
    def aroundInvoke(context: ProxyInvocation): Any =
      val t = context.target.asInstanceOf[AnyRef]
      if bypass.get() eq t then
        bypass.remove()
        context.proceedToTarget()
      else context.proceed()

  /** The last interceptor of a decorated member (S §20.2: after the interceptors): the first decorator that implements
    * it, with the arguments the interceptors proceeded with.
    */
  final class Decorating(decoration: Decoration, route: Route) extends ProxyInterceptor:
    def aroundInvoke(context: ProxyInvocation): Any =
      Decoration.invoke(route.member, decoration.instances(route.index), context.parameters)
