//> using scala 3.9.0
// Evidence E-C9, part 2: one polymorphic select; which U does Scala 3 infer without a type argument?
// Run: scala-cli run Single.scala   (PowerShell). ClassTag stands in for TypeToken; part 3 uses the real TypeToken.
import scala.annotation.StaticAnnotation
import scala.reflect.ClassTag
final class Named(val value: String) extends StaticAnnotation
trait Instance[T]:
  def select[U <: T](qualifiers: StaticAnnotation*)(using ClassTag[U]): Instance[U]
  def get: T
final class Impl[T](label: String) extends Instance[T]:
  def select[U <: T](qualifiers: StaticAnnotation*)(using t: ClassTag[U]): Instance[U] = Impl[U](label + " -> " + t.runtimeClass.getName)
  def get: T = { println(label); null.asInstanceOf[T] }
class A; class B extends A
@main def run(): Unit =
  val i: Instance[A] = Impl[A]("i")
  i.select(Named("x")).get
  i.select().get
  i.select[B](Named("x")).get
  val r: Instance[A] = i.select(Named("y")); r.get
