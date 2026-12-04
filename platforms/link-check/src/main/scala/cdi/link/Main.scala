package cdi.link

import scala.concurrent.ExecutionContext

import com.anjunar.scalaee.annotation.Priority
import com.anjunar.scalaee.cdi.context.{
  ActivateRequestContext,
  BeforeDestroyed,
  Contexts,
  Dependent,
  Destroyed,
  Initialized,
  RequestContextController,
  RequestScoped,
  SessionContextController,
  SessionScoped,
  SessionState
}
import com.anjunar.scalaee.cdi.event.{Observes, Reception, TransactionPhase}
import com.anjunar.scalaee.cdi.inject.{Inject, Named, Singleton}
import com.anjunar.scalaee.cdi.interceptor.Interceptor
import com.anjunar.scalaee.cdi.spi.{BootstrapMode, CDIProvider, InterceptionType}
import com.anjunar.scalaee.reflection.{Annotation, AnnotationValue, Property, Reflection}

// Beans as an application writes them; this program reads them as the container does, without the container.
trait Repository
@Singleton class SqlRepository extends Repository
@Dependent class Shop(@Named("main") val repository: Repository):
  @Inject var audit: String = ""
  def onStart(@Observes @Priority(10) event: String): Unit = ()

/** The link check of `scala-ee-annotation` and `scala-ee-cdi-api` (architecture document 13.3, 18.4 M5): linked with
  * fastLinkJS and nativeLink and run on the JVM, on Node.js and natively, its lines compared (project/LinkCheck.scala).
  * It needs no runtime of Scala EE CDI, which phase C1 builds for the JVM only.
  */
object Main:

  private def show(a: Annotation): String =
    val values = a.values.toSeq.sortBy(_._1).map { (k, v) =>
      k + "=" + (v match
        case AnnotationValue.Str(s)         => s
        case AnnotationValue.Integral(n, _) => n.toString
        case other                          => other.toString)
    }
    "@" + a.annotationType.simpleName + (if values.isEmpty then "" else values.mkString("(", ",", ")"))

  def main(args: Array[String]): Unit =
    // 1. The API's annotation classes are described on every platform (reflectionScope Annotated, every one @reflect).
    val annotations = Seq(
      "com.anjunar.scalaee.annotation.Priority",
      "com.anjunar.scalaee.annotation.PostConstruct",
      "com.anjunar.scalaee.cdi.context.Dependent",
      "com.anjunar.scalaee.cdi.context.Initialized",
      "com.anjunar.scalaee.cdi.context.BeforeDestroyed",
      "com.anjunar.scalaee.cdi.context.Destroyed",
      "com.anjunar.scalaee.cdi.context.ActivateRequestContext",
      "com.anjunar.scalaee.cdi.context.SessionScoped",
      "com.anjunar.scalaee.cdi.decorator.Decorator",
      "com.anjunar.scalaee.cdi.decorator.Delegate",
      "com.anjunar.scalaee.cdi.event.Observes",
      "com.anjunar.scalaee.cdi.inject.Inject",
      "com.anjunar.scalaee.cdi.inject.Named",
      "com.anjunar.scalaee.cdi.inject.Singleton",
      "com.anjunar.scalaee.cdi.interceptor.InterceptorBinding",
      "com.anjunar.scalaee.cdi.spi.WithAnnotations"
    )
    for n <- annotations do println("described " + n + ": " + Reflection.registry.find(n).isDefined)

    // 2. A qualifier instance made in code, read structurally through its class's descriptor (4.3, A-C7).
    val named = Named("orders")
    Reflection.ofInstance(named) match
      case Some(d) =>
        val value = d.property("value").map(_.asInstanceOf[Property[AnyRef, Any]].get(named)).getOrElse("-")
        println("instance " + d.fullName + " value=" + value)
      case None => println("instance not described")

    // 3. A bean class's annotations, as the bootstrap reads them.
    Reflection.registry.find("cdi.link.Shop") match
      case None => println("Shop not described")
      case Some(shop) =>
        println("class Shop: " + shop.declaredAnnotations.map(show).mkString(" "))
        for c <- shop.primaryConstructor; p <- c.parameters do println("constructor parameter " + p.name + ": " + p.declaredAnnotations.map(show).mkString(" "))
        for p <- shop.properties.sortBy(_.name) if p.declaredAnnotations.nonEmpty do
          println("property " + p.name + ": " + p.declaredAnnotations.map(show).mkString(" "))
        for m <- shop.methods.sortBy(_.name); p <- m.parameters if p.declaredAnnotations.nonEmpty do
          println("method " + m.name + "(" + p.name + "): " + p.declaredAnnotations.map(show).mkString(" "))
    println("subtypes of Repository: " + Reflection.registry.subtypesOf[Repository].map(_.name).sorted.mkString(","))

    // 4. Values of the API.
    println("Interceptor.Priority.Application: " + Interceptor.Priority.Application)
    println("Reception: " + Reception.values.mkString(","))
    println("TransactionPhase: " + TransactionPhase.values.mkString(","))
    println("BootstrapMode: " + BootstrapMode.values.mkString(","))
    println("InterceptionType: " + InterceptionType.values.mkString(","))
    val initAnn = Initialized(classOf[RequestScoped])
    println("Initialized described: " + Reflection.ofInstance(initAnn).isDefined)
    val _ : ExecutionContext = Contexts.propagating(ExecutionContext.parasitic)
    println("RequestContextController type: " + Reflection.typeOf[RequestContextController].show)
    println("SessionContextController type: " + Reflection.typeOf[SessionContextController].show)
    println("SessionState type: " + Reflection.typeOf[SessionState].show + ", Initialized(SessionScoped) described: " +
      Reflection.ofInstance(Initialized(classOf[SessionScoped])).isDefined)

    // 5. No runtime in this program: the provider lookup, a platform seam (ServiceLoader on the JVM, Reflection's
    // discovery elsewhere), fails with the same message on every platform.
    val provider =
      try { CDIProvider.current; "found" }
      catch case e: IllegalStateException => e.getMessage
    println("provider: " + provider)
