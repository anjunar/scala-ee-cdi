package com.anjunar.scalaee.cdi.runtime

import java.util.concurrent.ConcurrentHashMap

import scala.annotation.StaticAnnotation

import com.anjunar.scalaee.cdi.inject.{Default, Named, Qualifiers}
import com.anjunar.scalaee.reflection.*

/** A qualifier as resolution compares it (architecture document 4.3): the annotation class and its structural member
  * values, `@Nonbinding` members removed. A `@Named` key always carries the effective name.
  */
private[runtime] final case class QualifierKey(annotationType: SymbolId, values: Map[String, AnnotationValue]):
  def show: String =
    "@" + annotationType.fullName.stripPrefix("com.anjunar.scalaee.cdi.inject.") +
      (if values.isEmpty then "" else values.toSeq.sortBy(_._1).map((k, v) => k + "=" + QualifierKey.show(v)).mkString("(", ", ", ")"))

private[runtime] object QualifierKey:
  val Default: QualifierKey = QualifierKey(Sym.Default, Map.empty)
  val AnyKey: QualifierKey  = QualifierKey(Sym.AnyQualifier, Map.empty)

  def named(name: String): QualifierKey = QualifierKey(Sym.Named, Map("value" -> AnnotationValue.Str(name)))

  def show(v: AnnotationValue): String = v match
    case AnnotationValue.Str(s)            => "\"" + s + "\""
    case AnnotationValue.Integral(n, _)    => n.toString
    case AnnotationValue.Floating(d, _)    => d.toString
    case AnnotationValue.Bool(b)           => b.toString
    case AnnotationValue.ClassRef(t)       => "classOf[" + t.show + "]"
    case AnnotationValue.EnumCase(_, name) => name
    case AnnotationValue.Arr(es)           => es.map(show).mkString("[", ", ", "]")
    case AnnotationValue.Nested(d)         => "@" + d.annotationType.simpleName
    case AnnotationValue.Unevaluated(src)  => src

/** An annotation that the container made in code: the `@Default`, `@Qualifiers.Any` and `@Named` it adds to beans, and
  * the qualifier instances given to `select` (A-C7). Reflection's structural view, so that the SPI shows one kind of
  * qualifier.
  */
private[runtime] final class CodeAnnotation(
    val annotationType: SymbolId,
    val values: Map[String, AnnotationValue],
    instanceValue: Option[Any],
    meta: () => Seq[Annotation]
) extends Annotation:
  def data: AnnotationData                    = AnnotationData(annotationType, values.keys.toSeq.sorted, values.toSeq.sortBy(_._1).map(_._2))
  def site: AnnotationSite                    = AnnotationSite.Class
  def targets: Seq[SymbolId]                  = Seq.empty
  def isExplicit(name: String): Boolean       = values.contains(name)
  def metaAnnotations: Seq[Annotation]        = meta()
  def instance: Option[Any]                   = instanceValue
  def source: SymbolId                        = annotationType
  def isInherited: Boolean                    = false
  override def equals(that: Any): Boolean     = that match
    case o: CodeAnnotation => o.annotationType == annotationType && o.values == values
    case _                 => false
  override def hashCode(): Int                = annotationType.hashCode * 31 + values.hashCode
  override def toString: String               = QualifierKey(annotationType, values).show

/** What a stereotype contributes (S §2.8), transitively through the stereotypes it carries. */
private[runtime] final case class StereotypeInfo(
    ids: Set[SymbolId],
    scopes: Seq[Annotation],
    named: Boolean,
    alternative: Boolean,
    priority: Option[Int],
    bindings: Seq[Annotation]
)

/** The annotation model over Reflection's registry: what kind of CDI annotation an annotation class is, through its
  * meta-annotations (4.3, 4.4, 4.5), qualifier keys from occurrences and from instances, and stereotypes. Thread-safe;
  * results are cached per annotation class.
  */
private[runtime] final class Meta(registry: ClassRegistry):

  private val metaCache       = new ConcurrentHashMap[String, Seq[Annotation]]()
  private val nonbindingCache = new ConcurrentHashMap[String, Set[String]]()

  /** The meta-annotations of an occurrence's annotation class; remembered for lookups by symbol. */
  def metaOf(a: Annotation): Seq[Annotation] =
    val key    = a.annotationType.value
    val cached = metaCache.get(key)
    if cached ne null then cached
    else
      val m = a.metaAnnotations
      val p = metaCache.putIfAbsent(key, m)
      if p == null then m else p

  /** The meta-annotations of an annotation class by symbol: remembered from an occurrence, or the declared annotations
    * of its descriptor; empty for a class that is neither.
    */
  def metaOf(s: SymbolId): Seq[Annotation] =
    val cached = metaCache.get(s.value)
    if cached ne null then cached
    else
      registry.bySymbol(s) match
        case Some(d) =>
          val m = d.declaredAnnotations
          val p = metaCache.putIfAbsent(s.value, m)
          if p == null then m else p
        case None => Seq.empty

  private def carries(meta: Seq[Annotation], s: SymbolId): Boolean = meta.exists(_.annotationType == s)

  def isQualifier(a: Annotation): Boolean          = carries(metaOf(a), Sym.Qualifier)
  def isQualifier(s: SymbolId): Boolean            = carries(metaOf(s), Sym.Qualifier)
  def isPseudoScope(a: Annotation): Boolean        = carries(metaOf(a), Sym.Scope)
  def isPseudoScope(s: SymbolId): Boolean          = carries(metaOf(s), Sym.Scope)
  def isNormalScope(a: Annotation): Boolean        = carries(metaOf(a), Sym.NormalScope)
  def isNormalScope(s: SymbolId): Boolean          = carries(metaOf(s), Sym.NormalScope)
  def isScope(a: Annotation): Boolean              = isPseudoScope(a) || isNormalScope(a)
  def isStereotype(a: Annotation): Boolean         = carries(metaOf(a), Sym.Stereotype)
  def isStereotype(s: SymbolId): Boolean           = carries(metaOf(s), Sym.Stereotype)
  def isInterceptorBinding(a: Annotation): Boolean = carries(metaOf(a), Sym.InterceptorBinding)
  def isInterceptorBinding(s: SymbolId): Boolean   = carries(metaOf(s), Sym.InterceptorBinding)

  /** Whether the annotation class carries CDI's `@Inherited` (4.8). */
  def isCdiInherited(a: Annotation): Boolean = carries(metaOf(a), Sym.Inherited)

  /** The members of a qualifier marked `@Nonbinding`, from the annotation class's descriptor (S §5.2.6). */
  def nonbinding(s: SymbolId): Set[String] =
    val cached = nonbindingCache.get(s.value)
    if cached ne null then cached
    else
      val names = registry.bySymbol(s).flatMap(_.primaryConstructor) match
        case Some(c) => c.parameters.filter(_.declaredAnnotations.exists(_.annotationType == Sym.Nonbinding)).map(_.name).toSet
        case None    => Set.empty[String]
      nonbindingCache.putIfAbsent(s.value, names)
      names

  /** The key of a qualifier occurrence. A `@Named` occurrence without a value gets `defaultName`. */
  def key(a: Annotation, defaultName: => String = ""): QualifierKey =
    if a.annotationType == Sym.Named then QualifierKey.named(namedValue(a).getOrElse(defaultName))
    else QualifierKey(a.annotationType, a.values -- nonbinding(a.annotationType))

  /** The value of a `@Named` occurrence, if one was written and is not empty. */
  def namedValue(a: Annotation): Option[String] =
    a.values.get("value").collect { case AnnotationValue.Str(s) if s.nonEmpty => s }

  /** The key and the structural view of a qualifier instance given in code (`Named("orders")`, A-C7): its members are
    * read through its class's descriptor.
    * @throws IllegalArgumentException if the class is not described or is not a qualifier
    */
  def ofInstance(instance: StaticAnnotation): (QualifierKey, Annotation) =
    val ann = annotationOf(instance)
    if !isQualifier(ann.annotationType) then
      throw new IllegalArgumentException(ann.annotationType.fullName + " is not a qualifier: its annotation class does not carry @Qualifier")
    (key(ann), ann)

  /** The structural view of any annotation instance given in code (an extension's configurator, `select`), read
    * through its class's descriptor (A-C7).
    * @throws IllegalArgumentException if the annotation class is not described
    */
  def annotationOf(instance: StaticAnnotation): Annotation =
    val d = Reflection.ofInstance(instance).getOrElse(
      throw new IllegalArgumentException(
        "The annotation " + instance.getClass.getName + " is not described by Scala EE Reflection: compile its module with the plugin"
      )
    )
    val names  = d.primaryConstructor.map(_.parameters.map(_.name)).getOrElse(Seq.empty)
    val values = names.flatMap { n =>
      d.property(n).map(p => n -> Meta.valueOf(p.asInstanceOf[Property[AnyRef, Any]].get(instance)))
    }.toMap
    CodeAnnotation(d.id, values, Some(instance), () => metaOf(d.id))

  // ---- BeforeBeanDiscovery (S §11.5.1): annotation classes declared as CDI annotations by an extension, by adding
  // the meta-annotation they lack to what this model reports as their meta-annotations.

  private def declare(s: SymbolId, extra: Seq[Annotation]): Unit =
    val current = metaOf(s)
    metaCache.put(s.value, current ++ extra.filterNot(e => current.exists(_.annotationType == e.annotationType)))

  def addQualifier(s: SymbolId): Unit = declare(s, Seq(made(new com.anjunar.scalaee.cdi.inject.Qualifier, Sym.Qualifier, Map.empty)))

  def addScope(s: SymbolId, normal: Boolean): Unit =
    if normal then declare(s, Seq(made(new com.anjunar.scalaee.cdi.context.NormalScope, Sym.NormalScope, Map.empty)))
    else declare(s, Seq(made(new com.anjunar.scalaee.cdi.inject.Scope, Sym.Scope, Map.empty)))

  def addInterceptorBinding(s: SymbolId): Unit =
    declare(s, Seq(made(new com.anjunar.scalaee.cdi.interceptor.InterceptorBinding, Sym.InterceptorBinding, Map.empty)))

  /** A stereotype and what it declares (S §11.5.1): `definition` stands in for the annotations on its class. */
  def addStereotype(s: SymbolId, definition: Seq[Annotation]): Unit =
    declare(s, definition :+ made(new com.anjunar.scalaee.cdi.inject.Stereotype, Sym.Stereotype, Map.empty))

  /** The structural view of an annotation the container adds itself. */
  def made(instance: StaticAnnotation, s: SymbolId, values: Map[String, AnnotationValue]): Annotation =
    CodeAnnotation(s, values, Some(instance), () => metaOf(s))

  def defaultAnnotation: Annotation = made(new Default, Sym.Default, Map.empty)

  def anyAnnotation: Annotation = made(new Qualifiers.Any, Sym.AnyQualifier, Map.empty)

  def namedAnnotation(name: String): Annotation = made(new Named(name), Sym.Named, Map("value" -> AnnotationValue.Str(name)))

  /** What a stereotype occurrence contributes, transitively (S §2.8.1). */
  def stereotype(a: Annotation): StereotypeInfo = stereotype(a, Set.empty)

  private def stereotype(a: Annotation, seen: Set[SymbolId]): StereotypeInfo =
    var info = StereotypeInfo(Set(a.annotationType), Seq.empty, named = false, alternative = false, priority = None, bindings = Seq.empty)
    for m <- metaOf(a) do
      if isScope(m) then info = info.copy(scopes = info.scopes :+ m)
      else if m.annotationType == Sym.Named then info = info.copy(named = true)
      else if m.annotationType == Sym.Alternative then info = info.copy(alternative = true)
      else if m.annotationType == Sym.Priority then info = info.copy(priority = info.priority.orElse(Meta.intValue(m, "value")))
      else if isInterceptorBinding(m) then info = info.copy(bindings = info.bindings :+ m)
      else if isStereotype(m) && !seen.contains(m.annotationType) then
        val nested = stereotype(m, seen + a.annotationType)
        info = StereotypeInfo(
          info.ids ++ nested.ids,
          info.scopes ++ nested.scopes,
          info.named || nested.named,
          info.alternative || nested.alternative,
          info.priority.orElse(nested.priority),
          info.bindings ++ nested.bindings
        )
    info

private[runtime] object Meta:

  def intValue(a: Annotation, name: String): Option[Int] =
    a.values.get(name).collect { case AnnotationValue.Integral(v, _) => v.toInt }

  /** The structural value of a member of an annotation instance, as the generator records a written argument (8.1). */
  def valueOf(v: Any): AnnotationValue = v match
    case b: Boolean          => AnnotationValue.Bool(b)
    case i: Int              => AnnotationValue.Integral(i.toLong, IntegralWidth.Int)
    case l: Long             => AnnotationValue.Integral(l, IntegralWidth.Long)
    case s: Short            => AnnotationValue.Integral(s.toLong, IntegralWidth.Short)
    case b: Byte             => AnnotationValue.Integral(b.toLong, IntegralWidth.Byte)
    case c: Char             => AnnotationValue.Integral(c.toLong, IntegralWidth.Char)
    case d: Double           => AnnotationValue.Floating(d, isFloat = false)
    case f: Float            => AnnotationValue.Floating(f.toDouble, isFloat = true)
    case s: String           => AnnotationValue.Str(s)
    case e: scala.reflect.Enum =>
      Reflection.ofInstance(e.asInstanceOf[AnyRef]) match
        case Some(d) => AnnotationValue.EnumCase(d.id, e.toString)
        case None    => AnnotationValue.Unevaluated(e.toString)
    case c: Class[?] =>
      Reflection.registry.forClass(c) match
        case Some(d) => AnnotationValue.ClassRef(Type.Class(d.id))
        case None    => AnnotationValue.Unevaluated("classOf[" + c.getName + "]")
    case s: Seq[?]           => AnnotationValue.Arr(s.map(valueOf))
    case a: Array[?]         => AnnotationValue.Arr(a.toSeq.map(valueOf))
    case other               => AnnotationValue.Unevaluated(String.valueOf(other))
