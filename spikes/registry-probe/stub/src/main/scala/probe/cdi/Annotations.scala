package probe.cdi

import scala.annotation.StaticAnnotation
import com.anjunar.scalaee.reflection.annotation.reflect

// Stand-ins for CDI annotations, only to probe the registry. Not the API design of Scala EE CDI.
// Meta-annotation structure as in CDI 4.1: normal scopes and @Dependent and stereotypes are bean defining.
final class beanDefining extends StaticAnnotation
@beanDefining final class NormalScope extends StaticAnnotation
final class Qualifier extends StaticAnnotation
@beanDefining final class Stereotype extends StaticAnnotation

// @reflect on the scope annotations makes annotated classes roots of reflectionScope := Annotated (project scoped).
@reflect @NormalScope final class ApplicationScoped extends StaticAnnotation
@reflect @beanDefining final class Dependent extends StaticAnnotation
@reflect final class Singleton extends StaticAnnotation
@reflect final class Produces extends StaticAnnotation
final class Inject extends StaticAnnotation
final class Observes extends StaticAnnotation
final class PostConstruct extends StaticAnnotation
@Qualifier final class Named(val value: String = "") extends StaticAnnotation
