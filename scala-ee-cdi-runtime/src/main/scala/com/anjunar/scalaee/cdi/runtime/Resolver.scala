package com.anjunar.scalaee.cdi.runtime

import java.util.concurrent.ConcurrentHashMap

import scala.collection.mutable
import scala.collection.mutable.ArrayBuffer

import com.anjunar.scalaee.reflection.{SymbolId, Type}

/** The outcome of typesafe resolution (S §5.2). */
private[runtime] enum Resolution:
  case Resolved(bean: BeanImpl[?])
  case Unsatisfied
  case Ambiguous(beans: Seq[BeanImpl[?]])
  case Undecidable(reasons: Seq[String])

/** The beans that match a required type and qualifiers before alternatives are applied, and the candidates whose
  * assignability Reflection's conformance cannot decide (5.3).
  */
private[runtime] final case class Matches(beans: Seq[BeanImpl[?]], undecidable: Seq[String])

/** Typesafe resolution as Weld's `TypeSafeBeanResolver` (architecture document 5.4): bean types indexed by class
  * symbol, arguments checked by [[Types.assignable]], then qualifiers, then alternative selection by priority
  * (S §5.2.2). Results are cached per required type and qualifier set; types are interned by the registry, so most
  * comparisons are reference checks.
  */
private[runtime] final class Resolver(types: Types, beans: Seq[BeanImpl[?]]):

  private val available: Seq[BeanImpl[?]] = beans.filter(_.isEnabled)

  // One pass over every bean type (E-C34): indexed by its class symbol (most keys have one or two beans, hence the small
  // buffers), or, without one (unions and other structural types), kept apart and matched by equality (5.1). Read-only
  // once built; the resolver is published through a volatile field.
  private val index   = mutable.HashMap.empty[SymbolId, ArrayBuffer[(BeanImpl[?], Type)]]
  private val unkeyed = ArrayBuffer.empty[(BeanImpl[?], Type)]
  for b <- available; t <- b.attributes.typeSeq do
    types.key(t) match
      case Some(k) => index.getOrElseUpdate(k, new ArrayBuffer(2)) += ((b, t))
      case None    => unkeyed += ((b, types.normalize(t)))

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
    val decided = candidates(types.normalize(requiredType)).toSeq.sortBy(_._1.id)
    val qualified = decided.filter((bean, _) => required.subsetOf(bean.attributes.keys))
    Matches(
      qualified.collect { case (b, Assignable.Yes) => b },
      qualified.collect { case (b, Assignable.Undecidable(reason)) => b.id + ": " + reason }
    )

  /** Every bean that may have a bean type assignable to `normalized`, with the answer for its best bean type: one
    * `Yes` decides, else one `Undecidable`. An intersection `A & B` needs each member satisfied by some bean type of the
    * same bean (5.3); a type without a class is satisfied by an equal bean type only (5.1).
    */
  private def candidates(normalized: Type): Map[BeanImpl[?], Assignable] = normalized match
    case Type.Intersection(ms) =>
      val perMember = ms.map(candidates)
      perMember.headOption.fold(Map.empty)(_.keySet.filter(b => perMember.forall(_.contains(b))).map(b => b -> Assignable.all(perMember.map(_(b)))).toMap)
    case _ =>
      types.key(normalized) match
        case None => unkeyed.collect { case (b, t) if t == normalized => b -> Assignable.Yes }.toMap
        case Some(k) =>
          index.get(k) match
            case None => Map.empty
            case Some(entries) =>
              // Per bean the disjunction over its bean types under this key; a `Yes` spares the rest.
              val answers = mutable.HashMap.empty[BeanImpl[?], Assignable]
              for (bean, t) <- entries do
                answers.updateWith(bean) {
                  case None       => Some(types.assignable(t, normalized))
                  case Some(prev) => Some(prev || types.assignable(t, normalized))
                }
              answers.toMap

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

/** Observer resolution (S §9.3, 8.1): one of the event types assignable to the observed type by S §9.3.1, and the
  * observer's qualifiers a subset of the event's. Where that is not decidable for an event, `resolve` throws
  * `IllegalArgumentException` with Reflection's reason instead of leaving the observer out (5.3, ADR-C07). Synchronous observers in priority order, then by method, so that the order never
  * depends on discovery (8.1).
  */
private[runtime] final class ObserverResolver(types: Types, observers: Seq[ObserverBase]):

  /** How many observers there are to choose from. */
  def size: Int = observers.size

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
          Assignable.any(eventTypes.map(types.observes(_, o.observedType))) match
            case Assignable.Yes => true
            case Assignable.Undecidable(reason) =>
              if runtimeClass.exists(c => o.observedType.typeArguments.isEmpty && o.eventClass.exists(_.isAssignableFrom(c))) then true
              else
                throw new IllegalArgumentException(
                  "whether the observer " + o.id + " of " + o.observedType.show + " is notified of an event of type " +
                    eventTypes.headOption.fold("?")(_.show) + " is not decidable (5.3, ADR-C07): " + reason
                )
            case Assignable.No =>
              runtimeClass.exists(c => o.observedType.typeArguments.isEmpty && o.eventClass.exists(_.isAssignableFrom(c)))
        }
        .sortBy(o => (o.priority, o.id))
      cache.putIfAbsent(key, result)
      result
