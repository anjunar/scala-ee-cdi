package probe.app

import com.anjunar.scalaee.reflection.*
import probe.cdi.*

/** Probes what a CDI container needs from the Scala EE Reflection registry (architecture document of Scala EE CDI,
  * evidence E-C1). Public API of scala-ee-reflection only; no java.lang.reflect.
  */
object Probe:
  private val reg = Reflection.registry
  private def line(s: String): Unit = println(s)
  private def sym(a: Annotation): String = a.annotationType.simpleName
  private def anns(e: AnnotatedElement): String =
    e.annotations.map(a => sym(a) + (if a.isInherited then "<-" + a.source.simpleName else "") + "@" + a.site).mkString("[", ",", "]")

  def main(args: Array[String]): Unit =
    line("P1 modules: " + reg.modules.map(m => m.id + "/" + m.classes.size).mkString(", "))
    line("P1 described: " + reg.classes.map(_.name).sorted.mkString(" "))

    // P2 discovery by a transitive meta-annotation (bean defining annotations)
    val defining = reg.metaAnnotatedWith[beanDefining]
    line("P2 metaAnnotatedWith[beanDefining]: " + defining.map(d => d.name + ":" + d.kind).mkString(" "))
    val isAnnotationClass = (d: ClassDescriptor[?]) => d.baseTypes.exists(_.classSymbol.exists(_.value == "scala/annotation/Annotation#"))
    val beanClasses = defining.filterNot(isAnnotationClass).filter(d => d.kind == ClassKind.Class || d.kind == ClassKind.Object)
    line("P2 bean candidates: " + beanClasses.map(_.name).mkString(" "))
    reg.find("probe.app.ImplementsScopedTrait").foreach(d => line("P2 inherited from trait: ImplementsScopedTrait " + anns(d) + " declared=" + d.declaredAnnotations.size))

    // P3 bean types and type equality
    val jpa = Reflection.of[JpaUserRepository]
    line("P3 baseTypes JpaUserRepository: " + jpa.baseTypes.map(_.show).mkString(", "))
    line("P3 Repository[User] in baseTypes: " + jpa.baseTypes.contains(Reflection.typeOf[Repository[User]]))
    line("P3 typeArgumentsOf[Repository[?]]: " + jpa.typeArgumentsOf[Repository[?]].map(_.map(_.show)))
    line("P3 subtypesOf[Repository[?]]: " + reg.subtypesOf[Repository[?]].map(_.name).mkString(" "))
    line("P3 subtypesOf[Repository[User]]: " + reg.subtypesOf[Repository[User]].map(_.name).mkString(" "))
    val dog = Reflection.of[DogSource]
    line("P3 DogSource baseTypes: " + dog.baseTypes.map(_.show).mkString(", "))
    line("P3 Source[Animal] in DogSource.baseTypes (needs variance): " + dog.baseTypes.contains(Reflection.typeOf[Source[Animal]]))
    line("P3 InMemoryRepo[T] baseTypes: " + Reflection.of[InMemoryRepo[?]].baseTypes.map(_.show).mkString(", "))

    // P4 injection points
    val svc = Reflection.of[OrderService]
    svc.constructors.foreach { c =>
      line("P4 ctor primary=" + c.isPrimary + " " + anns(c) + " lists=" + c.parameterLists.map(l =>
        l.kind.toString + l.parameters.map(p => p.name + ":" + p.tpe.show + anns(p)).mkString("(", ", ", ")")).mkString(""))
    }
    svc.properties.foreach(p => line("P4 property " + p.name + ":" + p.tpe.show + " kind=" + p.kind + " writable=" + p.isWritable + " " + anns(p)))
    svc.methods.foreach(m => line("P4 method " + m.name + " " + anns(m) + " params=" + m.parameters.map(p => p.name + ":" + p.tpe.show + anns(p)).mkString(",")))
    Reflection.of[TwoCtors].constructors.foreach(c => line("P4 TwoCtors ctor primary=" + c.isPrimary + " " + anns(c) + " " + c.parameters.map(_.tpe.show).mkString(",")))

    // P5 producers, givens and objects
    reg.find("probe.app.Producers").foreach { d =>
      line("P5 Producers kind=" + d.kind)
      d.properties.foreach(p => line("P5 property " + p.name + ":" + p.tpe.show + " kind=" + p.kind + " " + anns(p)))
      d.methods.foreach(m => line("P5 method " + m.name + ":" + m.returnType.show + " " + anns(m) + " params=" + m.parameters.map(p => p.tpe.show).mkString(",")))
    }
    reg.find("probe.app.SystemInfo").foreach { d =>
      val o = d.asInstanceOf[ObjectDescriptor[AnyRef]]
      // a parameterless def is a property (Reflection 7.4), not a method
      line("P5 SystemInfo kind=" + o.kind + " " + anns(o) + " instance.name=" + o.property("name").get.get(o.instance))
    }

    // P7 opaque types (Reflection lists opaque types under phase 4): what is described, readable, invocable
    reg.find("probe.app.OpaqueProducers").foreach { d =>
      d.properties.foreach(p => line("P7 property " + p.name + ":" + p.tpe + " kind=" + p.kind + " readable=" + p.isReadable))
      d.methods.foreach(m => line("P7 method " + m.name + " params=" + m.parameters.map(_.tpe).mkString(",") + " invocability=" + m.invocability))
    }
    val uo = Reflection.of[UsesOpaque]
    uo.constructors.foreach(c => line("P7 ctor " + c.parameters.map(p => p.name + ":" + p.tpe).mkString(",") + " invocability=" + c.invocability))
    line("P7 typeOf[DatabaseUrl]=" + Reflection.typeOf[DatabaseUrl] + " equalsCtorParam=" + uo.constructors.head.parameters.exists(_.tpe == Reflection.typeOf[DatabaseUrl]))
    try
      val od  = reg.find("probe.app.OpaqueProducers").get.asInstanceOf[ObjectDescriptor[AnyRef]]
      val url = od.properties.head.asInstanceOf[Property[AnyRef, Any]].get(od.instance)
      line("P7 produced value read: " + url)
      val obj = uo.constructors.head.asInstanceOf[Constructor[AnyRef]].newInstance("label", url)
      line("P7 constructed: " + obj)
    catch case e: Throwable => line("P7 failed: " + e.getClass.getSimpleName + ": " + e.getMessage.take(160))

    // P6 a miniature container over the registry: @Dependent semantics, qualifiers, @Default, constructor, field and
    // using-clause injection, a given producer, @PostConstruct, an observer
    val c = MiniContainer(reg, beanClasses)
    c.report().foreach(line)
    val order = c.instance(Reflection.typeOf[OrderService], Nil).asInstanceOf[OrderService]
    line("P6 initialized=" + order.initialized + " place=" + order.place(java.util.UUID.fromString("00000000-0000-0000-0000-000000000001"), 7))
    c.fire(OrderPlaced(42), order)
    line("P6 audit=" + order.audit.entries.reverse.mkString(" | "))
