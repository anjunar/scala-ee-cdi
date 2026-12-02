# Scala EE CDI

A dependency-injection container for Scala 3 with the concepts of CDI 4.1 (Jakarta EE 11), modelled on Weld, built on
[Scala EE Reflection](https://github.com/anjunar/scala-ee-reflection): no class-path scanning, no reflective
invocation, JDK interface proxies only, native image first.

Status: architecture draft 0.1, no code yet. Start with [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md).

* `docs/ARCHITECTURE.md`: the architecture, its decisions, the requirements on Scala EE Reflection, AP0 and the roadmap
* `docs/evidence/`: the experiments and records the document cites (E-C1 to E-C7)
* `spikes/registry-probe/`: an sbt build that probes the Reflection registry for what a container needs, on the JVM
  and in a native image (consumes `sbt-scala-ee-reflection` 0.1.0-SNAPSHOT from the local Ivy repository)
* `spikes/lang-facts/`: a scala-cli script for two language facts the design relies on

Organisation `com.anjunar`, root package `com.anjunar.scalaee.cdi`, artifacts `scala-ee-cdi-*`.
