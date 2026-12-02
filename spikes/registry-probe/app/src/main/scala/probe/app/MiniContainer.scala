package probe.app

import com.anjunar.scalaee.reflection.*

/** Throw-away resolution over the registry: enough to show that typesafe resolution, qualifiers and construction need
  * nothing but the public Reflection API. Bean types are compared by Type equality (no conformance before phase 4).
  */
final class MiniContainer(reg: ClassRegistry, beanClasses: Seq[ClassDescriptor[?]]):
  private val qualifierMeta = "probe/cdi/Qualifier#"
  private def isQualifier(a: Annotation): Boolean = a.metaAnnotations.exists(_.annotationType.value == qualifierMeta)
  private def named(e: AnnotatedElement, simpleName: String): Boolean = e.declaredAnnotations.exists(_.annotationType.simpleName == simpleName)
  private def qualifiers(e: AnnotatedElement): Set[String] =
    val q = e.declaredAnnotations.filter(isQualifier).map(_.annotationType.simpleName).toSet
    if q.isEmpty then Set("Default") else q

  sealed trait Bean:
    def types: Seq[Type]
    def quals: Set[String]
    def label: String
  final case class ClassBean(d: ClassDescriptor[?]) extends Bean:
    val types = d.baseTypes
    val quals = qualifiers(d)
    val label = d.name
  final case class PropertyProducer(owner: ObjectDescriptor[?], p: Property[?, ?]) extends Bean:
    val types = Seq(p.tpe)
    val quals = qualifiers(p)
    val label = owner.name + "." + p.name
  final case class MethodProducer(owner: ObjectDescriptor[?], m: Method[?]) extends Bean:
    val types = Seq(m.returnType)
    val quals = qualifiers(m)
    val label = owner.name + "." + m.name

  private val producers: Seq[Bean] = reg.classes.collect { case o: ObjectDescriptor[?] => o }.flatMap { o =>
    o.properties.filter(named(_, "Produces")).map(p => PropertyProducer(o, p)) ++
      o.methods.filter(named(_, "Produces")).map(m => MethodProducer(o, m))
  }
  val beans: Seq[Bean] = beanClasses.map(ClassBean(_)) ++ producers

  def resolve(t: Type, q: Set[String]): Seq[Bean] = beans.filter(b => b.types.contains(t) && q.subsetOf(b.quals))

  def report(): Seq[String] =
    beans.map(b => "P6 bean " + b.label + " quals=" + b.quals.toSeq.sorted.mkString(",") + " types=" + b.types.map(_.show).mkString(",")) ++
      Seq(
        ("PaymentGateway", Reflection.typeOf[PaymentGateway], Set("Default")),
        ("@Premium PaymentGateway", Reflection.typeOf[PaymentGateway], Set("Premium")),
        ("UserRepository", Reflection.typeOf[UserRepository], Set("Default")),
        ("Clock", Reflection.typeOf[java.time.Clock], Set("Default")),
        ("Source[Animal]", Reflection.typeOf[Source[Animal]], Set("Default")),
        ("Repository[User]", Reflection.typeOf[Repository[User]], Set("Default"))
      ).map((n, t, q) => "P6 resolve " + n + " -> " + resolve(t, q).map(_.label).mkString("[", ",", "]"))

  def instance(t: Type, q: Seq[Annotation]): Any =
    val qs = if q.isEmpty then Set("Default") else q.map(_.annotationType.simpleName).toSet
    resolve(t, qs) match
      case Seq(b) => create(b)
      case Seq()  => throw new IllegalStateException("unsatisfied: " + t.show + qs)
      case many   => throw new IllegalStateException("ambiguous: " + t.show + many.map(_.label))

  private def args(ps: Seq[Parameter]): Seq[Any] = ps.map(p => instance(p.tpe, p.declaredAnnotations.filter(isQualifier)))

  private def create(b: Bean): Any = b match
    case PropertyProducer(o, p) => p.asInstanceOf[Property[AnyRef, Any]].get(o.instance.asInstanceOf[AnyRef])
    case MethodProducer(o, m)   => m.asInstanceOf[Method[AnyRef]].invoke(o.instance.asInstanceOf[AnyRef], args(m.parameters)*)
    case ClassBean(d: ObjectDescriptor[?]) => d.instance
    case ClassBean(d) =>
      val desc = d.asInstanceOf[ClassDescriptor[AnyRef]]
      val ctor = desc.constructors.find(named(_, "Inject")).orElse(desc.primaryConstructor).get
      val obj  = ctor.newInstance(args(ctor.parameters)*)
      desc.properties.filter(named(_, "Inject")).foreach(p => p.setAny(obj, instance(p.tpe, Nil)))
      desc.methods.filter(named(_, "PostConstruct")).foreach(_.invoke(obj))
      obj

  def fire(event: AnyRef, target: AnyRef): Unit =
    val et = Reflection.ofInstance(event).get.tpe
    for
      d <- Reflection.ofInstance(target).toSeq
      m <- d.asInstanceOf[ClassDescriptor[AnyRef]].methods
      if m.parameters.exists(p => named(p, "Observes") && p.tpe == et)
    do m.invoke(target, event)
