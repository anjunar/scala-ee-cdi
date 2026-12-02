//> using scala 3.9.0
// Evidence E-C9, part 5b: as part 5, with an inline given token like TypeToken.derived.
// Run: scala-cli run SelectionInline.scala   (PowerShell). Result: a compile error, U inferred as Nothing.
import scala.annotation.StaticAnnotation
final class Tok[T](val name: String)
object Tok:
  inline given derived[T]: Tok[T] = Tok[T](compiletime.summonInline[scala.reflect.ClassTag[T]].runtimeClass.getSimpleName)
final class Named(val value: String) extends StaticAnnotation
trait Instance[T]:
  def select[U <: T](qualifiers: StaticAnnotation*)(using Tok[U]): Instance[U]
  def get: T
trait Repo:
  def save(s: String): Unit
def use(i: Instance[Repo]): Unit =
  i.select(Named("x")).get.save("a")
@main def run(): Unit = ()
