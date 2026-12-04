package com.anjunar.scalaee.cdi.runtime

import scala.collection.mutable

import com.anjunar.scalaee.reflection.{ClassDescriptor, ClassKind, ClassRegistry, Conformance, SymbolId, Type, TypeAlgebra, TypeInfo}

/** Answer of the assignability rules (5.1): sound before complete (ADR-C07). `Undecidable` is never a match. */
private[runtime] enum Assignable:
  case Yes, No
  case Undecidable(reason: String)

  def isYes: Boolean = this == Assignable.Yes
  def isNo: Boolean  = this == Assignable.No

  /** Three-valued conjunction: `No` if either side is `No`, else `Undecidable` if either is. Lazy after a `No`. */
  def &&(other: => Assignable): Assignable =
    if isNo then this
    else
      val o = other
      if o.isNo then o else if isYes then o else this

  /** Three-valued disjunction: `Yes` if either side is `Yes`, else `Undecidable` if either is. Lazy after a `Yes`. */
  def ||(other: => Assignable): Assignable =
    if isYes then this
    else
      val o = other
      if o.isYes then o else if isNo then o else this

private[runtime] object Assignable:

  /** All must hold: one `No` decides; otherwise one `Undecidable` makes the whole undecidable. */
  def all(answers: Seq[Assignable]): Assignable =
    if answers.contains(Assignable.No) then Assignable.No
    else answers.collectFirst { case u: Assignable.Undecidable => u }.getOrElse(Assignable.Yes)

  /** One must hold: one `Yes` decides; otherwise one `Undecidable` makes the whole undecidable. */
  def any(answers: Seq[Assignable]): Assignable =
    if answers.contains(Assignable.Yes) then Assignable.Yes
    else answers.collectFirst { case u: Assignable.Undecidable => u }.getOrElse(Assignable.No)

/** CDI's type rules on Reflection's `Type` (5.1, 5.3): bean types (4.2), primitive normalisation, and the assignability
  * of S §5.2.4 and §9.3.1, stage 2: CDI compares type arguments position by position and asks Reflection's conformance
  * algebra (phase 4, RR-6) only whether an argument lies within a bound. It never asks whether a whole bean type
  * conforms to a whole required type, which would be Scala subtyping with variance (Q-C2), and it does not use
  * `unify`, whose rules differ (E-C30 F3). Where the algebra answers `Unknown`, the answer is `Undecidable` with
  * Reflection's reason (ADR-C07).
  */
private[runtime] final class Types(registry: ClassRegistry):

  private val NothingType: Type = Type.Class(Type.NothingSymbol)
  private val ArraySymbol       = SymbolId("scala/Array#")

  /** The symbol by which bean types are indexed (5.4); `None` for unions, intersections and other structural types. */
  def key(t: Type): Option[SymbolId] = t match
    case Type.Class(s)                  => Some(s)
    case Type.Applied(Type.Class(s), _) => Some(s)
    case Type.Singleton(s)              => Some(s)
    case Type.Opaque(s, _)              => Some(s)
    case Type.Annotated(u, _)           => key(u)
    case _                              => None

  /** Boxes to primitives, also inside type arguments and bounds (S §2.2.1); annotations dropped, which the shared type
    * conversion of Reflection's phase 4 keeps and the conformance algebra ignores (E-C30 F9).
    */
  def normalize(t: Type): Type = t match
    case Type.Annotated(u, _)    => normalize(u)
    case Type.Class(s)           => Sym.Boxes.get(s).map(Type.Class(_)).getOrElse(t)
    case Type.Applied(c, args)   => Type.Applied(normalize(c), args.map(normalize))
    case Type.Wildcard(lo, hi)   => Type.Wildcard(normalize(lo), normalize(hi))
    case Type.Opaque(s, args)    => Type.Opaque(s, args.map(normalize))
    case Type.Union(ms)          => Type.union(ms.map(normalize))
    case Type.Intersection(ms)   => Type.intersection(ms.map(normalize))
    case other                   => other

  private def isMarker(t: Type): Boolean = key(t).exists(Sym.Markers.contains)

  /** A legal bean type (S §2.2.1): not a type parameter on its own, no wildcard among the type arguments. */
  def isLegal(t: Type): Boolean = t match
    case Type.Param(_, _)       => false
    case Type.Applied(_, args)  => !args.exists(containsWildcard)
    case Type.Unsupported(_)    => false
    case _                      => true

  def containsWildcard(t: Type): Boolean = t match
    case Type.Wildcard(_, _)    => true
    case Type.Applied(c, args)  => containsWildcard(c) || args.exists(containsWildcard)
    case Type.Opaque(_, args)   => args.exists(containsWildcard)
    case _                      => false

  def containsParam(t: Type): Boolean = t match
    case Type.Param(_, _)       => true
    case Type.Applied(c, args)  => containsParam(c) || args.exists(containsParam)
    case Type.Opaque(_, args)   => args.exists(containsParam)
    case Type.Wildcard(lo, hi)  => containsParam(lo) || containsParam(hi)
    case _                      => false

  /** Whether the type contains something the rules cannot compare at all (a match type, a refinement). */
  def containsUnsupported(t: Type): Boolean = t match
    case Type.Unsupported(_)     => true
    case Type.Applied(c, args)   => containsUnsupported(c) || args.exists(containsUnsupported)
    case Type.Opaque(_, args)    => args.exists(containsUnsupported)
    case Type.Wildcard(lo, hi)   => containsUnsupported(lo) || containsUnsupported(hi)
    case Type.Annotated(u, _)    => containsUnsupported(u)
    case _                       => false

  /** The bean types of a managed bean or object (4.2): its base types without compiler markers and illegal types. */
  def ofClass(d: ClassDescriptor[?]): Seq[Type] =
    d.baseTypes.filterNot(isMarker).filter(isLegal).map(normalize).distinct

  /** The type and its supertypes (S §3.2.1, 4.2), as seen from the type's arguments: for a described class from its
    * descriptor, for any other class from `typeInfo` (a skeleton, RR-8) or the algebra's built-in classes. A primitive
    * or array type, an opaque type, an object and a structural type have only themselves. `None` if the type's class has
    * no type information: its supertypes are unknown, not absent (E-C30 F7).
    */
  def supertypes(t0: Type): Option[Seq[Type]] =
    val t    = normalize(t0)
    val args = t.typeArguments
    def asSeen(symbol: SymbolId, bases: Seq[Type]): Seq[Type] =
      bases.map(bt => if args.isEmpty then bt else bt.substitute(symbol, args)).map(normalize)
    t match
      case Type.Opaque(_, _) | Type.Singleton(_) => Some(Seq(t))
      case _ =>
        key(t) match
          case None                                              => Some(Seq(t))
          case Some(s) if Sym.Primitives.contains(s) || s == ArraySymbol => Some(Seq(t))
          case Some(s) =>
            registry.bySymbol(s) match
              case Some(d) => Some(if d.kind == ClassKind.Object then Seq(t) else asSeen(d.id, d.baseTypes))
              case None =>
                registry.typeInfo(s).orElse(TypeAlgebra.builtIn.get(s.value)) match
                  case Some(c: TypeInfo.ClassInfo) => Some(if c.kind == ClassKind.Object then Seq(t) else asSeen(c.symbol, c.baseTypes))
                  case Some(_)                     => Some(Seq(t))
                  case None                        => None

  /** [[supertypes]] completed with `Any`, and `AnyRef` for reference types, without markers. Where the supertypes are
    * unknown, the type alone (an event type, 8.1, whose observers the run-time class also matches).
    */
  def closure(t0: Type): Seq[Type] =
    val t = normalize(t0)
    complete(t, supertypes(t).getOrElse(Seq(t)))

  /** The type, `supers` without markers, `Any`, and `AnyRef` for a reference type. */
  def complete(t: Type, supers: Seq[Type]): Seq[Type] =
    val isReference = t match
      case Type.Opaque(_, _) => false
      case other             => key(other).exists(s => !Sym.Primitives.contains(s) && s != Type.AnySymbol)
    (t +: supers.filterNot(isMarker)).appended(Sym.AnyType).appendedAll(if isReference then Seq(Sym.AnyRefType) else Nil).distinct

  // ---- assignability (S §5.2.4, §9.3.1; 5.3 "Stage 2 as designed")

  /** Whether a bean of type `beanType` can be injected where `required` is required (S §5.2.4, 5.1). A required type
    * that is a type variable is a definition error (S §5.2.3, C130) and assignable from nothing.
    */
  def assignable(beanType: Type, required: Type): Assignable =
    val b = normalize(beanType)
    val r = normalize(required)
    if b == r then Assignable.Yes
    else
      r match
        case Type.Param(_, _)      => Assignable.No
        case Type.Intersection(ms) => Assignable.all(ms.map(assignable(b, _)))
        case _                     => Positions(observer = false).top(b, r)

  /** Whether an event of type `eventType` is delivered to an observer of `observedType` (S §9.3.1): the rules of
    * [[assignable]], except that an actual event argument is assignable to a variable of the observed type within its
    * bounds, and an observed type that is a variable accepts every event type within its bounds.
    */
  def observes(eventType: Type, observedType: Type): Assignable =
    val e = normalize(eventType)
    val o = normalize(observedType)
    if e == o || o == Sym.AnyType then Assignable.Yes
    else
      o match
        case Type.Intersection(ms) => Assignable.all(ms.map(observes(e, _)))
        case _                     => Positions(observer = true).top(e, o)

  /** Whether a decorator whose delegate injection point has type `delegateType` applies to a bean of type `beanType`
    * (S §20.3.1): the rules of [[assignable]], except that a bean variable against a wildcard is checked against the
    * wildcard's bounds in one direction, two variables in the other direction (the bean variable's upper bound within
    * the delegate variable's), an actual bean argument satisfies a delegate variable within its bounds, and a bean
    * variable never satisfies an actual delegate argument.
    */
  def decorates(beanType: Type, delegateType: Type): Assignable =
    val b = normalize(beanType)
    val r = normalize(delegateType)
    if b == r then Assignable.Yes
    else
      r match
        case Type.Param(_, _)      => Assignable.No
        case Type.Intersection(ms) => Assignable.all(ms.map(decorates(b, _)))
        case _                     => Positions(observer = false, delegate = true).top(b, r)

  /** The comparison of one bean (or event) type with one required (or observed) type, position by position. Variables
    * of the bean type bound to actual required arguments are bound once (5.3, E-C30 F3 c); their bounds, and every other
    * bound check, are evaluated after all positions, with the bindings substituted (`T <: Comparable[T]`).
    */
  private final class Positions(observer: Boolean, delegate: Boolean = false):
    private val bindings = mutable.LinkedHashMap.empty[Type.Param, Type]
    private val deferred = mutable.ArrayBuffer.empty[() => Assignable]

    def top(b: Type, r: Type): Assignable =
      val structural = r match
        case Type.Param(_, _) if observer => position(b, r)
        case _                            => same(b, r)
      structural && Assignable.all(deferred.toSeq.map(_()))

    /** Identical raw type and arguments by the position rules; at the top level and for actual type arguments. */
    private def same(b: Type, r: Type): Assignable =
      if b == r then Assignable.Yes
      else
        (b, r) match
          case (Type.Applied(bc, bargs), Type.Applied(rc, rargs)) if bc == rc && bargs.size == rargs.size =>
            Assignable.all(bargs.lazyZip(rargs).map(position))
          case (Type.Opaque(bs, bargs), Type.Opaque(rs, rargs)) if bs == rs && bargs.size == rargs.size =>
            Assignable.all(bargs.lazyZip(rargs).map(position))
          case _ => Assignable.No

    private def position(b: Type, r: Type): Assignable = (b, r) match
      case (_, w: Type.Wildcard) if w == Type.unbounded => Assignable.Yes
      case (p: Type.Param, Type.Wildcard(lo, hi)) if delegate =>
        // S §20.3.1: the variable's upper bound assignable to the wildcard's upper bound and from its lower bound.
        defer(bounds(p).map((_, vu) => conforms(vu, hi) && conforms(lo, vu)))
      case (p: Type.Param, Type.Wildcard(lo, hi)) =>
        // The variable's upper bound assignable to or from the wildcard's upper bound, and from its lower bound.
        defer(bounds(p).map((_, vu) => (conforms(vu, hi) || conforms(hi, vu)) && conforms(lo, vu)))
      case (_, Type.Wildcard(lo, hi)) =>
        defer(Right(conforms(b, hi) && conforms(lo, b)))
      case (p: Type.Param, q: Type.Param) if delegate =>
        // S §20.3.1: the bean variable's upper bound assignable to the delegate variable's.
        if p == q then Assignable.Yes
        else defer(for (_, ru) <- bounds(q); (_, bu) <- bounds(p) yield conforms(bu, ru))
      case (p: Type.Param, q: Type.Param) if !observer || p == q =>
        // The required variable's upper bound assignable to the bean variable's.
        if p == q then Assignable.Yes
        else defer(for (_, ru) <- bounds(q); (_, bu) <- bounds(p) yield conforms(ru, bu))
      case (_: Type.Param, _) if delegate          => Assignable.No
      case (p: Type.Param, _) if !observer         => bind(p, r)
      case (_, q: Type.Param) if observer || delegate => bind(q, b)
      case (_, Type.Param(_, _))                      => Assignable.No
      case _                                          => same(b, r)

    /** Binds a variable to an actual type once and checks the actual type against the variable's bounds later. */
    private def bind(p: Type.Param, actual: Type): Assignable =
      bindings.get(p) match
        case Some(existing) => if existing == actual then Assignable.Yes else Assignable.No
        case None =>
          bindings(p) = actual
          defer(bounds(p).map((lo, hi) => conforms(actual, hi) && conforms(lo, actual)))

    private def defer(check: => Either[String, Assignable]): Assignable =
      deferred += (() => check.fold(Assignable.Undecidable(_), identity))
      Assignable.Yes

    /** Lower and upper bound of a variable, class- or method-owned, with the bindings known at evaluation substituted. */
    private def bounds(p: Type.Param): Either[String, (Type, Type)] =
      registry.typeParameter(p.owner, p.index) match
        case None => Left("the bounds of " + p.show + " are unknown: no type information for " + p.owner.value)
        case Some(info) =>
          val subst = bindings.toMap
          Right((normalize(info.lowerBound.substitute(subst)), normalize(info.upperBound.substitute(subst))))

  /** `a` assignable to the bound `b` by Reflection's conformance, with `Int` and `java.lang.Integer` one type (S §2.2.1,
    * 5.3): a primitive also through its wrapper, whose type information RR-31 asks for; `AnyRef` decided here.
    */
  private def conforms(a: Type, b: Type): Assignable =
    if a == b || b == Sym.AnyType || a == NothingType then Assignable.Yes
    else
      val direct = answer(a, b, TypeAlgebra.conforms(a, b, registry))
      key(a).flatMap(Sym.Wrappers.get) match
        case None => direct
        case Some(wrapper) =>
          direct || (if b == Sym.AnyRefType then Assignable.Yes else answer(a, b, TypeAlgebra.conforms(Type.Class(wrapper), b, registry)))

  private def answer(a: Type, b: Type, c: Conformance): Assignable = c match
    case Conformance.Yes        => Assignable.Yes
    case Conformance.No         => Assignable.No
    case Conformance.Unknown(r) => Assignable.Undecidable("whether " + a.show + " conforms to " + b.show + " is unknown to Reflection (" + r + ")")
