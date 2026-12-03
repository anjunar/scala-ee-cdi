package com.anjunar.scalaee.cdi.runtime

import java.util.concurrent.ConcurrentHashMap

import com.anjunar.scalaee.reflection.{SymbolId, Type}

/** The outcome of typesafe resolution (S §5.2). */
private[runtime] enum Resolution:
  case Resolved(bean: BeanImpl[?])
  case Unsatisfied
  case Ambiguous(beans: Seq[BeanImpl[?]])
  case Undecidable(reasons: Seq[String])

/** The beans that match a required type and qualifiers before alternatives are applied, and the candidates whose
  * assignability is not decidable before Reflection's phase 4.
  */
private[runtime] final case class Matches(beans: Seq[BeanImpl[?]], undecidable: Seq[String])

/** Typesafe resolution as Weld's `TypeSafeBeanResolver` (architecture document 5.4): bean types indexed by class
  * symbol, arguments checked by [[Types.assignable]], then qualifiers, then alternative selection by priority
  * (S §5.2.2). Results are cached per required type and qualifier set; types are interned by the registry, so most
  * comparisons are reference checks.
  */
private[runtime] final class Resolver(types: Types, beans: Seq[BeanImpl[?]]):

  private val available: Seq[BeanImpl[?]] = beans.filter(_.isEnabled)

  private val index: Map[SymbolId, Seq[(BeanImpl[?], Type)]] =
    available
      .flatMap(b => b.attributes.typeSeq.flatMap(t => types.key(t).map(k => (k, (b, t)))))
      .groupMap(_._1)(_._2)

  private val matchCache   = new ConcurrentHashMap[(Type, Set[QualifierKey]), Matches]()
  private val resolveCache = new ConcurrentHashMap[(Type, Set[QualifierKey]), Resolution]()

  /** The available beans with a bean type assignable to `required` and every required qualifier (S §5.2.1).
    * `required` are the effective qualifiers: `@Default` already added where nothing else is required.
    */
  def matching(requiredType: Type, required: Set[QualifierKey]): Matches =
    val key    = (requiredType, required)
    val cached = matchCache.get(key)
    if cached != null then cached
    else
      val result = compute(requiredType, required)
      matchCache.putIfAbsent(key, result)
      result

  private def compute(requiredType: Type, required: Set[QualifierKey]): Matches =
    val normalized = types.normalize(requiredType)
    types.key(normalized) match
      case None =>
        Matches(Seq.empty, Seq("the required type " + requiredType.show + " is not supported before Reflection phase 4"))
      case Some(k) =>
        val byBean = index.getOrElse(k, Seq.empty).groupMap(_._1)(_._2).toSeq.sortBy(_._1.id)
        val decided = byBean.map { (bean, beanTypes) =>
          val answers = beanTypes.map(t => types.assignable(t, normalized))
          val answer =
            if answers.exists(_.isYes) then Assignable.Yes
            else answers.collectFirst { case u: Assignable.Undecidable => u }.getOrElse(Assignable.No)
          (bean, answer)
        }
        val qualified = decided.filter((bean, _) => required.subsetOf(bean.attributes.keys))
        Matches(
          qualified.collect { case (b, Assignable.Yes) => b },
          qualified.collect { case (b, Assignable.Undecidable(reason)) => b.id + ": " + reason }
        )

  /** Resolution with alternative selection (S §5.2.2). */
  def resolve(requiredType: Type, required: Set[QualifierKey]): Resolution =
    val key    = (requiredType, required)
    val cached = resolveCache.get(key)
    if cached != null then cached
    else
      val m = matching(requiredType, required)
      val result =
        if m.undecidable.nonEmpty then Resolution.Undecidable(m.undecidable)
        else select(m.beans)
      resolveCache.putIfAbsent(key, result)
      result

  /** Alternative selection: when alternatives remain, the others are dropped; among alternatives the highest priority
    * wins (S §5.2.2, 4.6).
    */
  def select(candidates: Seq[BeanImpl[?]]): Resolution = candidates match
    case Seq()  => Resolution.Unsatisfied
    case Seq(b) => Resolution.Resolved(b)
    case many =>
      val alternatives = many.filter(_.isAlternative)
      if alternatives.isEmpty then Resolution.Ambiguous(many)
      else
        val top     = alternatives.flatMap(_.priority).max
        val winners = alternatives.filter(_.priority.contains(top))
        if winners.size == 1 then Resolution.Resolved(winners.head) else Resolution.Ambiguous(winners)

  /** The available beans with this name (S §5.3). */
  def byName(name: String): Seq[BeanImpl[?]] = available.filter(_.name.contains(name))

/** Observer resolution (S §9.3, 8.1): the observed type assignable from one of the event types, and the observer's
  * qualifiers a subset of the event's. Synchronous observers in priority order, then by method, so that the order never
  * depends on discovery (8.1).
  */
private[runtime] final class ObserverResolver(types: Types, observers: Seq[ObserverBase]):

  private val cache = new ConcurrentHashMap[(Seq[Type], Set[QualifierKey], Boolean, Option[Class[?]]), Seq[ObserverBase]]()

  /** `runtimeClass` is set for an event whose class has no descriptor: observers of a type without type arguments are
    * then also matched by the run-time class of their event parameter, which is exact for such types (8.1).
    */
  def resolve(eventTypes: Seq[Type], eventKeys: Set[QualifierKey], async: Boolean, runtimeClass: Option[Class[?]]): Seq[ObserverBase] =
    val key    = (eventTypes, eventKeys, async, runtimeClass)
    val cached = cache.get(key)
    if cached != null then cached
    else
      val result = observers
        .filter(o => o.async == async && o.keys.subsetOf(eventKeys))
        .filter { o =>
          eventTypes.exists(et => types.assignable(et, o.observedType).isYes) ||
          runtimeClass.exists(c => o.observedType.typeArguments.isEmpty && o.eventClass.exists(_.isAssignableFrom(c)))
        }
        .sortBy(o => (o.priority, o.id))
      cache.putIfAbsent(key, result)
      result
