// The version of every artifact of this build; project/plugins.sbt reads it for the plugin the metabuild compiles.
// A snapshot until the release commit, which sets the release version and is tagged v<version> (docs/release.md); 1.0.0
// follows Scala EE Reflection's 1.0.0 on Maven Central (architecture document 18.8, part three).
ThisBuild / version := "1.0.1-SNAPSHOT"
