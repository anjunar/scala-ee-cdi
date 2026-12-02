# E-C7: the owner's rules and decisions

## Rules of 2026-12-01 (from the brief of this work)

* Adopt Jakarta EE concepts and ergonomics, not its API; Jakarta API compatibility is not a goal. "We adopt the concepts
  of Jakarta EE, not necessarily its historical implementation mechanisms."
* "Use what the Java platform already provides. Build only what is missing."
* Proxies are JDK interface proxies (`java.lang.reflect.Proxy`) only; no generated subclass or delegation proxies, no
  bytecode generation, no Byte Buddy, CGLIB or Javassist, no GraalVM run-time class loading. A bean that needs
  contextual resolution or interception exposes a trait (Reflection's ADR-023). An explicit `Context[T]` wrapper instead
  of client proxies was considered and withdrawn; not to be proposed again.
* Application methods are invoked through Reflection's generated dispatchers, never through `Method.invoke`.
* Only Scala annotations are modelled (Reflection's ADR-022).
* Native image first, closed world, no class-path scanning at run time. Scala.js and Scala Native are goals after 1.0
  for Reflection's core, without proxies.
* Prefer a simple explicit Scala abstraction where it costs no established Jakarta ergonomics.

## Decisions of 2026-12-02 (messages of the owner in the session that wrote draft 0.1; German originals, then English)

1. "Nein wir nehmen Weld als vorlage, wir sollten uns auch an die CDI version von Java EE 11 halten von den Konzepten
   her, damit ein erfahrender Java EE Entwickler sich wiederfindet"
   — Weld is the template, and the concepts follow the CDI version of Jakarta EE 11 (CDI 4.1), so that an experienced
   Java EE developer finds his way. Applied in ADR-C01, sections 2.3, 3, 4 to 11.
2. "Also am besten währe es wenn wir die CDI API übernehmen, soweit sinnvoll, aber halt nur mit Scala Typen, damit es
   natürlich auch in ScalaJS läuft. Wenn es altlasten aus CDI gibt, schmeißen wir diese raus"
   — Adopt the CDI API where it makes sense, but with Scala types only, so that it also runs on Scala.js; legacy of CDI
   is removed. Applied in ADR-C01, ADR-C13, section 11 (11.4 lists the removals), 13.3.
3. The owner creates and manages the repository's remote himself; nothing is pushed and no remote is added.
