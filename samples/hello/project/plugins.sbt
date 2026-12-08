// The one line that adds Scala EE CDI to a build. The version comes from the system property plugin.version when a
// script sets it (scripts/verify-ap0.sh), else it is the current snapshot.
addSbtPlugin("com.anjunar" % "sbt-scala-ee-cdi" % sys.props.getOrElse("plugin.version", "1.1.0-SNAPSHOT"))
