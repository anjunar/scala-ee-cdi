package com.anjunar.scalaee.cdi.runtime

import scala.concurrent.{ExecutionContext, Future}

import com.anjunar.scalaee.cdi.spi.{AnnotatedMember, Invoker, InvokerBuilder}
import com.anjunar.scalaee.reflection.{Executable, Member, Method, Property, Type}

// Method invokers (S ch. 10 and 22; architecture document 10.6).

/** Where an invoker builder hands its configuration: the bootstrap, which checks the target method and bean (C208) and
  * resolves the looked-up beans with the rest of the deployment (S §10.3.1).
  */
private[runtime] trait InvokerSite:
  def buildInvoker(bean: BeanImpl[?], target: AnnotatedMember, instanceLookup: Boolean, argumentLookups: Set[Int]): InvokerImpl

/** `ProcessManagedBean.createInvoker` (S §22.2): the configuration of one invoker. */
private[runtime] final class InvokerBuilderImpl[X](site: InvokerSite, bean: BeanImpl[?], target: AnnotatedMember)
    extends InvokerBuilder[Invoker[X, ?]]:

  private val arity = target.member match
    case e: Executable => e.parameters.size
    case _             => 0

  private var instanceLookup  = false
  private var argumentLookups = Set.empty[Int]

  def withInstanceLookup(): InvokerBuilder[Invoker[X, ?]] = synchronized {
    instanceLookup = true
    this
  }

  def withArgumentLookup(position: Int): InvokerBuilder[Invoker[X, ?]] = synchronized {
    if position < 0 || position >= arity then
      throw new IllegalArgumentException(
        "withArgumentLookup(" + position + "): " + target.member.name + " has " + arity + " parameters (S §10.3.1)"
      )
    argumentLookups += position
    this
  }

  def build(): Invoker[X, ?] = synchronized(site.buildInvoker(bean, target, instanceLookup, argumentLookups).asInstanceOf[Invoker[X, ?]])

/** An invoker (S §10.2): the target method called through Reflection's dispatcher on the instance, so that a call on a
  * contextual reference is a business method invocation (its client proxy, intercepted subclass or delegating proxy
  * intercepts it). `candidates` are the target method and the declarations it overrides, nearest first: a client proxy
  * or a delegating proxy implements the bean's traits, not its class, so the call is dispatched through the first
  * declaration whose class the instance is an instance of. Looked-up `@Dependent` instances belong to a creational
  * context of the call, released when it returns, or when its `Future` completes (S §10.3.1).
  */
private[runtime] final class InvokerImpl(
    rt: Runtime,
    val bean: BeanImpl[?],
    val subject: String,
    val candidates: Vector[Member],
    arity: Int,
    val instanceLookup: Boolean,
    val lookups: Vector[Option[InjectionPointImpl]],
    futureResult: Boolean
) extends Invoker[Any, Any]:

  /** Why the invoker cannot call its target (C208), set by the bootstrap. */
  @volatile var failure: Option[String] = None

  /** The type of the contextual reference an instance lookup asks for, set when the deployment is validated: a type
    * the bean's client proxy or delegating proxy implements and that declares the target method.
    */
  @volatile var referenceType: Type = bean.beanClass.tpe

  private val createsDependents = lookups.exists(_.isDefined) || (instanceLookup && bean.isDependent)

  def invoke(instance: Option[Any], arguments: Seq[Any]): Any =
    failure.foreach(f => throw new IllegalStateException("The invoker of " + subject + " cannot be used: " + f))
    rt.requireRun("Invoking " + subject)
    if arguments.size < arity then
      throw new IllegalArgumentException(
        "The invoker of " + subject + " needs " + arity + " arguments, one per parameter, looked-up ones included; it got " +
          arguments.size + " (S §10.2.1)"
      )
    val cc       = CreationalContextImpl[Any](None)
    var deferred = false
    try
      val target: Any =
        if instanceLookup then rt.reference(bean, cc, rt.emptyInjectionPoint(referenceType))
        else
          instance.getOrElse(
            throw new IllegalArgumentException("The invoker of " + subject + " needs an instance: it does not look one up (S §10.2.1)")
          )
      val args = new Array[Any](arity)
      var i    = 0
      while i < arity do
        args(i) = lookups(i) match
          case Some(ip) => rt.inject(ip, cc, ip)
          case None     => arguments(i)
        i += 1
      val result = dispatch(target) match
        case m: Method[?]      => m.asInstanceOf[Method[Any]].invoke(target, args*)
        case p: Property[?, ?] => p.asInstanceOf[Property[Any, Any]].get(target)
        case other             => throw new IllegalStateException("Not a target method: " + other)
      if futureResult && createsDependents then
        result match
          case f: Future[?] =>
            deferred = true
            f.onComplete(_ => cc.release())(using ExecutionContext.parasitic)
          case _ => ()
      result
    finally if !deferred then cc.release()

  private def dispatch(target: Any): Member =
    candidates
      .find(_.declaringClass.isInstance(target))
      .getOrElse(
        throw new IllegalArgumentException(
          "The invoker of " + subject + " cannot call it on an instance of " + target.getClass.getName +
            ": neither a contextual reference of " + bean.id + " nor an object of its class (S §10.2.1)"
        )
      )

  override def toString: String = "invoker of " + subject
