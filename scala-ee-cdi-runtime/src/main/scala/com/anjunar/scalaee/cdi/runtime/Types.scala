package com.anjunar.scalaee.cdi.runtime

import com.anjunar.scalaee.reflection.{ClassDescriptor, ClassKind, ClassRegistry, SymbolId, Type}

/** Answer of the assignability rules (5.1): sound before complete (ADR-C07). `Undecidable` is never a match. */
private[runtime] enum Assignable:
  case Yes, No
  case Undecidable(reason: String)

  def isYes: Boolean = this == Assignable.Yes

private[runtime] object Assignable:

  /** All must hold: one `No` decides; otherwise one `Undecidable` makes the whole undecidable. */
  def all(answers: Seq[Assignable]): Assignable =
    if answers.contains(Assignable.No) then Assignable.No
    else answers.collectFirst { case u: Assignable.Undecidable => u }.getOrElse(Assignable.Yes)

/** CDI's type rules on Reflection's `Type`, stage 1 of 5.3: bean types (4.2), primitive normalisation, and the
  * assignability of S §5.2.4 with `Type` equality, unbounded wildcards and unbounded type parameters. Everything else is
  * `Undecidable` until Reflection's phase 4 (RR-6, RR-7). Resolution is invariant (Q-C2).
  */
private[runtime] final class Types(registry: ClassRegistry):

  /** The symbol by which bean types are indexed (5.4). */
  def key(t: Type): Option[SymbolId] = t match
    case Type.Class(s)                   => Some(s)
    case Type.Applied(Type.Class(s), _)  => Some(s)
    case Type.Singleton(s)               => Some(s)
    case Type.Opaque(s, _)               => Some(s)
    case _                               => None

  /** Boxes to primitives, also inside type arguments (S §2.2.1). */
  def normalize(t: Type): Type = t match
    case Type.Class(s)          => Sym.Boxes.get(s).map(Type.Class(_)).getOrElse(t)
    case Type.Applied(c, args)  => Type.Applied(c, args.map(normalize))
    case Type.Wildcard(lo, hi)  => Type.Wildcard(normalize(lo), normalize(hi))
    case other                  => other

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

  /** The bean types of a managed bean or object (4.2): its base types without compiler markers and illegal types. */
  def ofClass(d: ClassDescriptor[?]): Seq[Type] =
    d.baseTypes.filterNot(isMarker).filter(isLegal).map(normalize).distinct

  /** The type and its supertypes as far as Reflection knows them: a described class's base types with the type
    * arguments substituted; for anything else the type itself (RR-8). `Any` always, `AnyRef` for reference types.
    */
  def closure(t0: Type): Seq[Type] =
    val t = normalize(t0)
    val supers = key(t).flatMap(registry.bySymbol) match
      case Some(d) if d.kind != ClassKind.Object && !t.isInstanceOf[Type.Opaque] =>
        val args = t.typeArguments
        d.baseTypes.map(bt => if args.isEmpty then bt else bt.substitute(d.id, args)).map(normalize)
      case _ => Seq(t)
    val isReference = t match
      case Type.Opaque(_, _) => false
      case other             => key(other).exists(s => !Sym.Primitives.contains(s) && s != Type.AnySymbol)
    (t +: supers.filterNot(isMarker)).appended(Sym.AnyType).appendedAll(if isReference then Seq(Sym.AnyRefType) else Nil).distinct

  /** Whether a bean of type `beanType` can be injected where `required` is required (S §5.2.4, 5.1). */
  def assignable(beanType: Type, required: Type): Assignable =
    val b = normalize(beanType)
    val r = normalize(required)
    if b == r then Assignable.Yes
    else
      (b, r) match
        case (_, Type.Param(_, _)) =>
          Assignable.Undecidable("the required type " + r.show + " is a type variable, which needs Reflection's conformance (phase 4)")
        case (Type.Applied(bc, bargs), Type.Applied(rc, rargs)) if bc == rc && bargs.size == rargs.size =>
          Assignable.all(bargs.zip(rargs).map(argument))
        case _ => Assignable.No

  private def argument(b: Type, r: Type): Assignable = r match
    case w: Type.Wildcard if w == Type.unbounded => Assignable.Yes
    case w: Type.Wildcard =>
      Assignable.Undecidable("the bounded wildcard " + w.show + " needs Reflection's conformance (phase 4)")
    case Type.Param(_, _) =>
      Assignable.Undecidable("the type variable " + r.show + " needs Reflection's conformance (phase 4)")
    case _ =>
      b match
        case Type.Param(owner, index) =>
          if isUnbounded(owner, index) then Assignable.Yes
          else Assignable.Undecidable("the bounded type parameter " + b.show + " needs Reflection's conformance (phase 4)")
        case _ if normalize(b) == normalize(r) => Assignable.Yes
        case _ if containsParam(b) || containsWildcard(r) =>
          Assignable.Undecidable("the nested type argument " + b.show + " against " + r.show + " needs Reflection's matching (phase 4)")
        case _ => Assignable.No

  private def isUnbounded(owner: SymbolId, index: Int): Boolean =
    registry.bySymbol(owner).flatMap(_.typeParameters.lift(index)) match
      case Some(p) => p.upperBound == Sym.AnyType && p.lowerBound == Type.Class(Type.NothingSymbol)
      case None    => false
