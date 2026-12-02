//> using scala 3.9.0
// Evidence E-C9, part 6: select(qualifiers*) keeps the type; select[U] (type argument, no value parameters) narrows it.
// Run: scala-cli run TypeOnly.scala   (PowerShell). Tok stands in for TypeToken (an inline given, as TypeToken.derived).
import scala.annotation.StaticAnnotation
final class Tok[T](val name: String)
object Tok:
  inline given derived[T]: Tok[T] = Tok[T](compiletime.summonInline[scala.reflect.ClassTag[T]].runtimeClass.getSimpleName)
final class Named(val value: String) extends StaticAnnotation
trait Instance[T]:
  def select(qualifiers: StaticAnnotation*): Instance[T]
  def select[U <: T](using Tok[U]): Instance[U]
  def get: T
  def describe: String
final class Impl[T](label: String, make: () => T) extends Instance[T]:
  def select(qualifiers: StaticAnnotation*): Instance[T] = Impl[T](label + " + " + qualifiers.size + " qualifier(s)", make)
  def select[U <: T](using t: Tok[U]): Instance[U] = Impl[U](label + " as " + t.name, make.asInstanceOf[() => U])
  def get: T = make()
  def describe: String = label
trait Repo:
  def save(s: String): String
class Journal extends Repo:
  def save(s: String): String = "journal saved " + s
@main def run(): Unit =
  val i: Instance[Repo] = Impl[Repo]("Instance[Repo]", () => Journal())
  println("6.1 " + i.select(Named("x")).get.save("a") + " | " + i.select(Named("x")).describe)
  println("6.2 " + i.select().describe)
  println("6.3 " + i.select[Journal].describe)
  println("6.4 " + i.select[Journal].get.save("b"))
  println("6.5 " + i.select[Journal].select(Named("x")).describe)
  println("6.6 " + i.select(Named("x")).select[Journal].get.save("c"))
  val any: Instance[Any] = Impl[Any]("Instance[Any]", () => Journal())
  println("6.7 " + any.select[Journal].get.save("d"))
  println("6.8 " + any.select(Named("x")).describe)
