//> using scala 3.9.0
// Evidence E-C9, part 1: CDI's two select forms as two Scala overloads (architecture document 11.3, draft 0.1).
// Run: scala-cli run Overload.scala   (PowerShell; scala-cli is not on Git Bash's path). Expected: "Ambiguous overload".
// Variant B moves the using clause first: def select[U <: T](using Tok[U])(qualifiers: StaticAnnotation*). Same result.
import scala.annotation.StaticAnnotation
final class Tok[T](val name: String)
object Tok:
  inline given derived[T]: Tok[T] = Tok[T](compiletime.codeOf(0))
final class Named(val value: String) extends StaticAnnotation
trait Instance[T]:
  def select(qualifiers: StaticAnnotation*): Instance[T]
  def select[U <: T](qualifiers: StaticAnnotation*)(using Tok[U]): Instance[U]
  def get: T
final class Impl[T](label: String) extends Instance[T]:
  def select(qualifiers: StaticAnnotation*): Instance[T] = Impl[T](label + " untyped" + qualifiers.size)
  def select[U <: T](qualifiers: StaticAnnotation*)(using Tok[U]): Instance[U] = Impl[U](label + " typed" + qualifiers.size)
  def get: T = { println(label); null.asInstanceOf[T] }
trait A; trait B extends A
@main def run(): Unit =
  val i: Instance[A] = Impl[A]("i")
  i.select(Named("x")).get
  i.select().get
  i.select[B](Named("x")).get
  i.select[B]().get
