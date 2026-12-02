//> using scala 3.9.0
// Evidence E-C9, part 5: the one polymorphic select of part 2 under a member selection (`.get.save(...)`), ClassTag as token.
// Run: scala-cli run Selection.scala   (PowerShell). Result: compiles; part 5b, with an inline given token, does not.
import scala.annotation.StaticAnnotation
import scala.reflect.ClassTag
final class Named(val value: String) extends StaticAnnotation
trait Instance[T]:
  def select[U <: T](qualifiers: StaticAnnotation*)(using ClassTag[U]): Instance[U]
  def get: T
trait Repo:
  def save(s: String): Unit
def use(i: Instance[Repo]): Unit =
  i.select(Named("x")).get.save("a")
@main def run(): Unit = ()
