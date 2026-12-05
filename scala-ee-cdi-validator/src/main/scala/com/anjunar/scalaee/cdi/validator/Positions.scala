package com.anjunar.scalaee.cdi.validator

import scala.util.Try

import com.anjunar.scalaee.reflection.{ClassDescriptor, ClassRegistry, SourcePosition, SourcePositions, SymbolId}

/** Where the subject of a diagnostic is declared (architecture document 12.5, RR-12, E-C50).
  *
  * Reflection's generator records the source positions of every described class and of its constructors, properties
  * and methods in a resource beside each module's build manifest (`SourcePositions.resource`); nothing reads it at run
  * time, and a native image does not contain it. The validation run is a build-time tool on the JVM, so it reads them
  * and places each diagnostic at the declaration its subject names:
  *
  *  - `a.B`: the class;
  *  - `a.B.m`: the property or method `m` of `a.B` (the first one declared, for overloads);
  *  - `a.B(p)`: the constructor of `a.B` with a parameter `p`;
  *  - `a.B.m(p)`: the method `m` with a parameter `p`.
  *
  * Parameters have no positions in Reflection 1.0, so a parameter's subject is placed at its constructor or method. A
  * subject whose member is not found (an extension's `addBean[0]`, a member of a trait) is placed at its class; one
  * that names no described class has no position. The file is relative to the build root of the build that compiled the
  * module, as the compiler names it (sbt sets the source root).
  */
private[validator] final class Positions(registry: ClassRegistry, positions: Map[SymbolId, SourcePosition]):

  def isEmpty: Boolean = positions.isEmpty

  /** The position of the declaration `subject` names, if any. */
  def of(subject: String): Option[SourcePosition] =
    val head  = subject.takeWhile(c => c != '(' && c != '[' && c != ' ')
    val param = parameter(subject.drop(head.length))
    val parts = head.split('.').toVector
    (parts.length to 1 by -1).iterator
      .flatMap(k => registry.find(parts.take(k).mkString(".")).map(d => (d, parts.drop(k))))
      .nextOption()
      .flatMap { (d, rest) =>
        val member = rest match
          case Vector()     => param.flatMap(p => constructor(d, p))
          case Vector(name) => named(d, name, param)
          case _            => None
        member.flatMap(positions.get).orElse(positions.get(d.id))
      }

  private def parameter(tail: String): Option[String] =
    if tail.startsWith("(") && tail.indexOf(')') > 1 then Some(tail.substring(1, tail.indexOf(')'))) else None

  private def constructor(d: ClassDescriptor[?], p: String): Option[SymbolId] =
    d.constructors.find(_.parameters.exists(_.name == p)).orElse(d.constructors.headOption).map(_.id)

  private def named(d: ClassDescriptor[?], name: String, param: Option[String]): Option[SymbolId] =
    val methods = d.methods.filter(_.name == name)
    val method  = param.flatMap(p => methods.find(_.parameters.exists(_.name == p))).orElse(methods.headOption)
    method.map(_.id).orElse(d.properties.find(_.name == name).map(_.id))

private[validator] object Positions:

  /** The positions of every module the registry lists that recorded them (a module generated before Reflection's
    * phase 6a has none), read from the validator's class path.
    */
  def load(registry: ClassRegistry): Positions =
    val loader = getClass.getClassLoader
    val all = registry.modules.flatMap { m =>
      Option(loader.getResourceAsStream(SourcePositions.resource(m.id))).flatMap { in =>
        try Try(SourcePositions.parse(new String(in.readAllBytes(), "UTF-8"), m.id)).toOption
        finally in.close()
      }
    }
    new Positions(registry, all.foldLeft(Map.empty[SymbolId, SourcePosition])(_ ++ _))

  /** The line printed after a diagnostic that has a position: `  at <file>:<line>:<column>`. */
  def line(p: SourcePosition): String = "  at " + p.toString
